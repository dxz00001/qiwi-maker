"""OrcaSlicer CLI runner (headless).

Flags confirmed for OrcaSlicer **v2.4.2** (tag v2.4.2, Linux AppImage
``OrcaSlicer_Linux_AppImage_Ubuntu2404_V2.4.2.AppImage``):

- by running ``orca-slicer --help`` on that binary (headless, no display), and
- by reading ``src/libslic3r/PrintConfig.cpp`` (``CLIActionsConfigDef`` /
  ``CLIMiscConfigDef``), ``src/libslic3r/Config.cpp`` (option key ``a_b`` ->
  ``--a-b``; list values split on ``;``) and ``src/OrcaSlicer.cpp`` (G-code is
  written as ``<outputdir>/plate_<N>.gcode``; settings JSON must have ``type``
  machine/process/filament and ``from`` system/User/user) at tag v2.4.2.

Other Orca versions may differ (Plano §37): the flag names live in
``OrcaCliFlags`` so they can be adjusted without touching the runner.

Security: argv is a list (never ``shell=True``), the process runs in its own
session with a timeout, a minimal environment and a per-job HOME/datadir, and
the whole process group is killed on timeout or cancellation.

Windows (``orca-slicer.exe``): same argv; the process tree is killed with
``taskkill /T /F`` and the environment keeps the variables Windows programs need
(SYSTEMROOT etc.). NOT tested on real Windows yet (INV-021).
"""

from __future__ import annotations

import asyncio
import contextlib
import json
import os
import shutil
import signal
import subprocess
import sys
from dataclasses import dataclass
from pathlib import Path

from .base import (
    EngineError,
    EngineInfo,
    EngineRequest,
    EngineResult,
    EngineRunner,
    ProgressCallback,
    collect_plate_outputs,
)

# Exit codes from src/libslic3r/Utils.hpp (v2.4.2), as seen by the parent
# process (negative codes wrap to 256 + code on POSIX).
ORCA_EXIT_CODES: dict[int, tuple[str, str]] = {
    -1: ("ORCA_ENVIRONMENT_ERROR", "erro de ambiente do OrcaSlicer"),
    -2: ("ORCA_INVALID_PARAMS", "parâmetros inválidos para o OrcaSlicer"),
    -3: ("ORCA_FILE_NOT_FOUND", "arquivo não encontrado pelo OrcaSlicer"),
    -4: ("ORCA_FILELIST_INVALID_ORDER", "ordem de arquivos inválida para o OrcaSlicer"),
    -5: ("ORCA_CONFIG_FILE_ERROR", "perfil rejeitado pelo OrcaSlicer (type/from/JSON)"),
    -6: ("ORCA_DATA_FILE_ERROR", "modelo não pôde ser lido pelo OrcaSlicer"),
    -7: ("ORCA_INVALID_PRINTER_TECH", "tecnologia de impressora inválida no perfil"),
    -8: ("ORCA_UNSUPPORTED_OPERATION", "operação não suportada pelo OrcaSlicer CLI"),
    -14: ("ORCA_OUT_OF_MEMORY", "OrcaSlicer ficou sem memória"),
    -15: ("ORCA_3MF_MACHINE_CHANGE_UNSUPPORTED", "este 3MF não permite trocar a impressora"),
    -16: ("ORCA_3MF_NEW_MACHINE_UNSUPPORTED", "o OrcaSlicer não aceita trocar este 3MF para a Q2"),
    -17: ("ORCA_PROCESS_NOT_COMPATIBLE", "preset de processo incompatível com a máquina"),
    -18: ("ORCA_INVALID_CONFIG_VALUES", "valores de perfil fora da faixa aceita pelo OrcaSlicer"),
    -19: ("ORCA_POSTPROCESS_NOT_SUPPORTED", "3MF pede script de pós-processamento (recusado)"),
    -20: ("ORCA_PRINTABLE_SIZE_REDUCED", "área imprimível reduzida"),
    -21: ("ORCA_ARRANGE_FAILED", "não foi possível organizar os objetos na placa"),
    -22: ("ORCA_ORIENT_FAILED", "não foi possível orientar os objetos"),
    -23: ("ORCA_MODIFIED_PARAMS_TO_PRINTER", "3MF altera parâmetros da impressora"),
    -24: ("ORCA_3MF_VERSION_NOT_SUPPORTED", "3MF de versão mais nova que este OrcaSlicer"),
    -50: ("ORCA_NO_SUITABLE_OBJECTS", "nenhum objeto imprimível dentro do volume da Q2"),
    -51: ("ORCA_VALIDATE_ERROR", "validação do OrcaSlicer falhou"),
    -52: ("ORCA_OBJECTS_PARTLY_INSIDE", "objeto parcialmente fora da área imprimível"),
    -58: ("ORCA_SLICING_TIME_EXCEEDS_LIMIT", "tempo de fatiamento excedeu o limite"),
    -59: ("ORCA_TRIANGLE_COUNT_EXCEEDS_LIMIT", "malha com triângulos demais"),
    -60: ("ORCA_NO_OBJECTS_AFTER_SKIP", "nenhum objeto restou para fatiar"),
    -61: ("ORCA_FILAMENT_NOT_MATCH_BED_TYPE", "filamento incompatível com o tipo de placa"),
    -62: ("ORCA_FILAMENTS_DIFFERENT_TEMP", "filamentos com temperaturas incompatíveis entre si"),
    -63: ("ORCA_COLLISION_SEQUENTIAL", "colisão de objetos na impressão sequencial"),
    -64: ("ORCA_COLLISION_LAYER", "colisão de objetos"),
    -65: ("ORCA_SPIRAL_MODE_INVALID", "parâmetros inválidos para o modo vaso"),
    -66: ("ORCA_FILAMENT_CAN_NOT_MAP", "não foi possível mapear os filamentos do 3MF"),
    -67: ("ORCA_ONLY_ONE_TPU", "só um TPU é suportado"),
    -68: ("ORCA_FILAMENT_NOT_SUPPORTED_BY_EXTRUDER", "filamento não suportado pelo extrusor"),
    -100: ("ORCA_SLICING_ERROR", "erro de fatiamento"),
    -101: ("ORCA_GCODE_PATH_CONFLICTS", "conflito de trajetórias no G-code"),
    -102: ("ORCA_GCODE_IN_UNPRINTABLE_AREA", "G-code em área não imprimível"),
}


@dataclass(frozen=True)
class OrcaCliFlags:
    """CLI flag names. Defaults confirmed for OrcaSlicer v2.4.2 (see module doc)."""

    slice: str = "--slice"
    load_settings: str = "--load-settings"
    load_filaments: str = "--load-filaments"
    outputdir: str = "--outputdir"
    datadir: str = "--datadir"
    arrange: str = "--arrange"
    debug: str = "--debug"
    list_separator: str = ";"


IS_WINDOWS = sys.platform == "win32"
# Variáveis que programas Windows precisam para iniciar (sem elas o .exe pode falhar).
WINDOWS_ENV_KEEP = ("SYSTEMROOT", "SYSTEMDRIVE", "WINDIR", "COMSPEC", "PATHEXT", "PROGRAMDATA", "NUMBER_OF_PROCESSORS")


def _signed_exit_code(returncode: int) -> int:
    if returncode > 0x7FFFFFFF:  # Windows: DWORD sem sinal (-100 -> 4294967196)
        return returncode - 0x100000000
    return returncode - 256 if returncode > 127 else returncode


def _tail(path: Path, limit: int = 2000) -> str:
    try:
        with path.open("rb") as fh:
            fh.seek(0, os.SEEK_END)
            size = fh.tell()
            fh.seek(max(0, size - limit))
            return fh.read().decode("utf-8", errors="replace")
    except OSError:
        return ""


def read_result_json(output_dir: Path) -> dict:
    """Orca writes ``<outputdir>/result.json`` (error_string, return_code, sliced_plates)."""
    path = output_dir / "result.json"
    try:
        if path.stat().st_size > 1024 * 1024:
            return {}
        data = json.loads(path.read_text(encoding="utf-8"))
    except (OSError, ValueError):
        return {}
    return data if isinstance(data, dict) else {}


class OrcaCliRunner(EngineRunner):
    def __init__(
        self,
        binary: str,
        version: str | None,
        arrange_stl: int | None = 1,
        flags: OrcaCliFlags | None = None,
        debug_level: int = 2,
    ) -> None:
        self.binary = binary
        self.version = version
        self.arrange_stl = arrange_stl
        self.flags = flags or OrcaCliFlags()
        self.debug_level = debug_level

    def resolved_binary(self) -> str | None:
        if os.sep in self.binary:
            path = Path(self.binary)
            return str(path) if path.is_file() and os.access(path, os.X_OK) else None
        return shutil.which(self.binary)

    def info(self) -> EngineInfo:
        binary = self.resolved_binary()
        detail = "OrcaSlicer CLI headless"
        if binary is None:
            detail = "binário do OrcaSlicer não encontrado (QIWI_SLICER_ORCA_BINARY)"
        elif not self.version:
            detail = "versão do OrcaSlicer não declarada (QIWI_SLICER_ORCA_VERSION)"
        return EngineInfo(
            id="orcaslicer-cli",
            version=self.version,
            is_mock=False,
            available=binary is not None,
            detail=detail,
        )

    def stage_profiles(self, request: EngineRequest) -> tuple[Path, Path, list[Path]]:
        """Copy presets into the job dir under fixed names (no ';' or user text in argv paths)."""
        prof_dir = request.work_dir / "profiles"
        prof_dir.mkdir(parents=True, exist_ok=True)
        machine = prof_dir / "machine.json"
        process = prof_dir / "process.json"
        shutil.copyfile(request.preset.machine.path, machine)
        if request.bed_type or request.process_overrides:
            data = json.loads(request.preset.process.path.read_text(encoding="utf-8"))
            if request.bed_type:
                data["curr_bed_type"] = request.bed_type
            for key, value in request.process_overrides:
                data[key] = value
            process.write_text(json.dumps(data, ensure_ascii=False), encoding="utf-8")
        else:
            shutil.copyfile(request.preset.process.path, process)
        filaments = []
        for index, preset in enumerate(request.preset.filaments):
            target = prof_dir / f"filament_{index}.json"
            shutil.copyfile(preset.path, target)
            filaments.append(target)
        if len(filaments) == 1 and request.filament_slots > 1:
            # Mesmo arquivo repetido: o Orca "mapeia todos os filamentos para o mesmo" (sem torre).
            filaments = filaments * request.filament_slots
        return machine, process, filaments

    def build_argv(self, request: EngineRequest, machine: Path, process: Path, filaments: list[Path]) -> list[str]:
        f = self.flags
        binary = self.resolved_binary() or self.binary
        plate = request.plate_ids[0] if len(request.plate_ids) == 1 else 0
        argv = [
            binary,
            f.datadir,
            str(request.work_dir / "orca-datadir"),
            f.load_settings,
            f.list_separator.join([str(machine), str(process)]),
            f.load_filaments,
            f.list_separator.join(str(p) for p in filaments),
            f.slice,
            str(plate),
            f.outputdir,
            str(request.output_dir),
            f.debug,
            str(self.debug_level),
        ]
        if request.input_format == "stl" and self.arrange_stl is not None:
            argv += [f.arrange, str(self.arrange_stl)]
        argv.append(str(request.input_path))
        for arg in argv:
            if "\x00" in arg:
                raise EngineError("ENGINE_ARGV_INVALID", "argumento inválido para o motor")
        return argv

    def _env(self, request: EngineRequest) -> dict[str, str]:
        home = request.work_dir / "home"
        tmp = request.work_dir / "tmp"
        runtime = request.work_dir / "run"
        for directory in (home, tmp, runtime):
            directory.mkdir(parents=True, exist_ok=True)
        runtime.chmod(0o700)
        env = {
            "PATH": os.environ.get("PATH", "/usr/local/bin:/usr/bin:/bin"),
            "HOME": str(home),
            "TMPDIR": str(tmp),
            "XDG_RUNTIME_DIR": str(runtime),
            "LC_ALL": "C",
            "LANG": "C",
        }
        if IS_WINDOWS:
            env.pop("XDG_RUNTIME_DIR")
            env.update({k: os.environ[k] for k in WINDOWS_ENV_KEEP if k in os.environ})
            appdata = home / "AppData"
            (appdata / "Roaming").mkdir(parents=True, exist_ok=True)
            (appdata / "Local").mkdir(parents=True, exist_ok=True)
            env.update(
                {
                    "USERPROFILE": str(home),
                    "APPDATA": str(appdata / "Roaming"),
                    "LOCALAPPDATA": str(appdata / "Local"),
                    "TEMP": str(tmp),
                    "TMP": str(tmp),
                }
            )
        return env

    async def run(self, request: EngineRequest, progress: ProgressCallback) -> EngineResult:
        if self.resolved_binary() is None:
            raise EngineError("ENGINE_UNAVAILABLE", "OrcaSlicer não está instalado neste servidor")
        machine, process, filaments = self.stage_profiles(request)
        request.output_dir.mkdir(parents=True, exist_ok=True)
        argv = self.build_argv(request, machine, process, filaments)
        log_path = request.work_dir / "engine.log"
        progress(0.1)
        with log_path.open("wb") as log_fh:
            extra: dict = (
                {"creationflags": subprocess.CREATE_NEW_PROCESS_GROUP | subprocess.CREATE_NO_WINDOW}
                if IS_WINDOWS
                else {"start_new_session": True}
            )
            proc = await asyncio.create_subprocess_exec(
                *argv,
                stdin=asyncio.subprocess.DEVNULL,
                stdout=log_fh,
                stderr=asyncio.subprocess.STDOUT,
                cwd=str(request.work_dir),
                env=self._env(request),
                **extra,
            )
            try:
                returncode = await asyncio.wait_for(proc.wait(), timeout=request.timeout_s)
            except TimeoutError:
                await self._kill(proc)
                raise EngineError("ENGINE_TIMEOUT", f"fatiamento excedeu {request.timeout_s}s") from None
            except asyncio.CancelledError:
                await self._kill(proc)
                raise
        progress(0.85)
        result = read_result_json(request.output_dir)
        if returncode != 0:
            code = _signed_exit_code(returncode)
            err_code, message = ORCA_EXIT_CODES.get(code, ("ORCA_FAILED", f"OrcaSlicer saiu com código {code}"))
            orca_msg = result.get("error_string")
            detail = _tail(log_path)
            if isinstance(orca_msg, str) and orca_msg:
                detail = f"{orca_msg[:300]}\n{detail}"
            raise EngineError(err_code, message, detail=detail)
        warnings = []
        for plate in result.get("sliced_plates") or []:
            if isinstance(plate, dict) and isinstance(plate.get("warning_message"), str) and plate["warning_message"]:
                warnings.append(f"placa {plate.get('id')}: {plate['warning_message'][:300]}")
        # One plate -> "--slice N" writes plate_N.gcode; several -> "--slice 0" and we keep
        # only the requested ones; none -> every plate produced.
        return EngineResult(outputs=collect_plate_outputs(request.output_dir, request.plate_ids), warnings=warnings)

    @staticmethod
    async def _kill(proc: asyncio.subprocess.Process) -> None:
        if proc.returncode is not None:
            return
        if IS_WINDOWS:
            with contextlib.suppress(OSError, TimeoutError):
                killer = await asyncio.create_subprocess_exec(
                    "taskkill",
                    "/T",
                    "/F",
                    "/PID",
                    str(proc.pid),
                    stdout=asyncio.subprocess.DEVNULL,
                    stderr=asyncio.subprocess.DEVNULL,
                )
                await asyncio.wait_for(killer.wait(), timeout=15)
            with contextlib.suppress(ProcessLookupError, OSError):
                proc.kill()
        else:
            with contextlib.suppress(ProcessLookupError, PermissionError):
                os.killpg(proc.pid, signal.SIGKILL)
        with contextlib.suppress(Exception):
            await asyncio.shield(proc.wait())
