"""Engine abstraction: everything the job queue needs from a slicer."""

from __future__ import annotations

import abc
from collections.abc import Callable
from dataclasses import dataclass, field
from pathlib import Path

from ..profiles import ResolvedPreset

ProgressCallback = Callable[[float], None]


@dataclass(frozen=True)
class EngineInfo:
    id: str
    version: str | None
    is_mock: bool
    available: bool
    detail: str


@dataclass(frozen=True)
class EngineRequest:
    input_path: Path
    input_format: str  # "stl" | "3mf"
    work_dir: Path  # private scratch dir for this job (profile copies, datadir, logs)
    output_dir: Path  # where plate_N.gcode files must appear
    preset: ResolvedPreset
    plate_ids: tuple[int, ...]  # empty = every plate
    timeout_s: int
    # Orca "curr_bed_type" (e.g. "Textured PEI Plate"). None = engine default
    # (Orca 2.4.2 CLI falls back to "Cool Plate", which changes bed temperatures).
    bed_type: str | None = None
    # Quantos filamentos o projeto 3MF declara; o preset escolhido é repetido até esse número
    # (o Orca 2.4.2 completa os slots faltantes com os presets Bambu do próprio 3MF).
    filament_slots: int = 1
    # Ajustes aplicados à CÓPIA do preset de processo (ex.: enable_support/support_type).
    process_overrides: tuple[tuple[str, str], ...] = ()


@dataclass(frozen=True)
class EngineOutput:
    plate_id: int
    path: Path


@dataclass
class EngineResult:
    outputs: list[EngineOutput]
    warnings: list[str] = field(default_factory=list)


class EngineError(Exception):
    """Slicing failed in a way the client should see (code is stable, message pt-BR)."""

    def __init__(self, code: str, message: str, detail: str | None = None) -> None:
        super().__init__(message)
        self.code = code
        self.message = message
        self.detail = detail


class EngineRunner(abc.ABC):
    """A slicer backend. Implementations must be cancellable (asyncio.CancelledError)."""

    @abc.abstractmethod
    def info(self) -> EngineInfo: ...

    @abc.abstractmethod
    async def run(self, request: EngineRequest, progress: ProgressCallback) -> EngineResult: ...


def collect_plate_outputs(output_dir: Path, wanted: tuple[int, ...]) -> list[EngineOutput]:
    """Find ``plate_N.gcode`` files (the naming used by OrcaSlicer --outputdir)."""
    found: dict[int, Path] = {}
    for path in output_dir.glob("plate_*.gcode"):
        stem = path.stem.removeprefix("plate_")
        if stem.isdigit() and path.is_file() and not path.is_symlink():
            found[int(stem)] = path
    if wanted:
        missing = [p for p in wanted if p not in found]
        if missing:
            raise EngineError(
                "PLATE_NOT_PRODUCED",
                f"o motor não gerou G-code para a(s) placa(s) {missing}",
            )
        return [EngineOutput(p, found[p]) for p in wanted]
    if not found:
        raise EngineError("NO_OUTPUT", "o motor terminou sem gerar G-code")
    return [EngineOutput(p, found[p]) for p in sorted(found)]
