"""Perfis QIDI Q2 gerados automaticamente a partir dos perfis Qidi EMBUTIDOS no OrcaSlicer.

O OrcaSlicer traz, dentro da própria instalação, os presets do fabricante em
``resources/profiles/Qidi`` (índice ``resources/profiles/Qidi.json``). Eles são
AGPL-3.0 e NUNCA são versionados no repositório QIWI: este módulo os lê da
instalação local do Orca, resolve a herança (``inherits``) e grava presets
achatados num cache dentro do diretório de dados do servidor::

    <dados>/auto-profiles/<chave>/
        qidi-q2/            (bico 0.4)
        qidi-q2-0.2/        (bico 0.2)  ... um diretório por bico encontrado
            machine/*.json  process/*.json  filament/*.json
            qiwi-profile.json   (defaultBedType, defaultProcess, defaultFilament)
        qiwi-auto.json      (proveniência: versão do Orca, versão do vendor, sha256)

``<chave>`` é o sha256 de (versão do gerador + versão do Orca + todos os arquivos
de origem). Se nada mudou, o cache é reaproveitado; se o Orca for atualizado, um
novo diretório é gerado e os antigos são apagados.

Um perfil montado pelo usuário em ``profiles/<id>`` com o MESMO id sempre tem
prioridade sobre o gerado (ver ``ProfileRepository``).
"""

from __future__ import annotations

import contextlib
import hashlib
import json
import logging
import os
import re
import shutil
import subprocess
import tempfile
import time
from dataclasses import dataclass, field
from pathlib import Path
from typing import ClassVar

log = logging.getLogger("slice_api.autoprofile")

GENERATOR_VERSION = "1"
VENDOR = "Qidi"
MACHINE_MODEL = "Qidi Q2"
# profileId -> diâmetro do bico. "qidi-q2" é o bico 0.4 (o de fábrica da Q2).
NOZZLE_PROFILE_IDS = {"0.4": "qidi-q2", "0.2": "qidi-q2-0.2", "0.6": "qidi-q2-0.6", "0.8": "qidi-q2-0.8"}
# O modelo "Qidi Q2" do Orca 2.4.2 não declara default_bed_type; a Q2 sai de fábrica
# com placa PEI texturizada (mesma escolha do modelo Q2 no QIDI Studio, INV-018).
FALLBACK_BED_TYPE = "Textured PEI Plate"
MAX_SOURCE_FILE_BYTES = 2 * 1024 * 1024
DROP_KEYS = ("inherits", "instantiation")
AUTO_MARKER = "qiwi-auto.json"

# Preset "resistente" derivado pelo QIWI (o vendor Qidi do Orca não tem um para a Q2).
# Inspirado no "0.20mm Strength @BBL X1C" do próprio Orca (mais paredes e mais
# preenchimento), mais conservador. É marcado como derivado em /v1/capabilities.
STRENGTH_SUFFIX = " (QIWI)"
STRENGTH_OVERRIDES = {
    "wall_loops": "4",
    "sparse_infill_density": "25%",
    "top_shell_layers": "5",
    "bottom_shell_layers": "4",
}

_VERSION_RE = re.compile(r"OrcaSlicer[- ](\d+\.\d+\.\d+(?:[-.][0-9A-Za-z]+)?)")


class AutoProfileError(Exception):
    pass


@dataclass
class AutoProfileStatus:
    """Resultado do provisionamento, exposto (sem caminhos) em /v1/capabilities."""

    enabled: bool
    state: str  # ready | disabled | unavailable | error
    detail: str
    orca_version: str | None = None
    vendor: str | None = None
    vendor_version: str | None = None
    source_sha256: str | None = None
    generated_at: str | None = None
    profile_ids: list[str] = field(default_factory=list)
    root: Path | None = None
    reused_cache: bool = False

    def public(self) -> dict[str, object]:
        return {
            "enabled": self.enabled,
            "state": self.state,
            "detail": self.detail,
            "orcaVersion": self.orca_version,
            "vendor": self.vendor,
            "vendorVersion": self.vendor_version,
            "sourceSha256": self.source_sha256,
            "generatedAt": self.generated_at,
            "profileIds": self.profile_ids,
        }


# ----------------------------------------------------------------------------- discovery


def _resolve_binary(binary: str) -> Path | None:
    if os.sep in binary or (os.altsep and os.altsep in binary):
        path = Path(binary)
    else:
        found = shutil.which(binary)
        if not found:
            return None
        path = Path(found)
    with contextlib.suppress(OSError):
        path = path.resolve()
    return path if path.exists() else None


def find_profiles_root(orca_binary: str, override: Path | None = None) -> Path | None:
    """Acha ``resources/profiles`` da instalação do Orca (precisa conter ``Qidi.json``).

    - AppImage extraído / Docker: ``.../squashfs-root/AppRun`` -> ``.../squashfs-root/resources/profiles``
    - Windows (instalado ou portable): ``...\\OrcaSlicer\\orca-slicer.exe`` -> ``...\\OrcaSlicer\\resources\\profiles``
    - ``.../bin/orca-slicer`` -> ``.../resources/profiles`` ou ``.../share/OrcaSlicer/resources/profiles``
    """
    candidates: list[Path] = []
    if override is not None:
        candidates.append(override)
    binary = _resolve_binary(orca_binary)
    if binary is not None:
        base = binary.parent
        candidates += [
            base / "resources" / "profiles",
            base.parent / "resources" / "profiles",
            base.parent / "share" / "OrcaSlicer" / "resources" / "profiles",
            base.parent / "share" / "OrcaSlicer" / "profiles",
        ]
    for candidate in candidates:
        if (candidate / f"{VENDOR}.json").is_file() and (candidate / VENDOR).is_dir():
            return candidate
    return None


def detect_orca_version(orca_binary: str, timeout_s: float = 30.0) -> str | None:
    """Lê a versão de ``orca-slicer --help`` (primeira linha ``OrcaSlicer-2.4.2:``)."""
    binary = _resolve_binary(orca_binary)
    if binary is None:
        return None
    # O Orca grava result.json (e logs) no diretório atual: roda numa pasta temporária.
    with tempfile.TemporaryDirectory(prefix="qiwi-orca-version-") as tmp:
        env = dict(os.environ, HOME=tmp, TMPDIR=tmp, XDG_RUNTIME_DIR=tmp)
        try:
            proc = subprocess.run(
                [str(binary), "--help"],
                stdin=subprocess.DEVNULL,
                capture_output=True,
                timeout=timeout_s,
                check=False,
                cwd=tmp,
                env=env,
            )
        except (OSError, subprocess.SubprocessError):
            return None
    text = (proc.stdout + proc.stderr)[:20000].decode("utf-8", errors="replace")
    match = _VERSION_RE.search(text)
    return match.group(1) if match else None


# ----------------------------------------------------------------------------- vendor index


@dataclass
class _Entry:
    kind: str
    name: str
    path: Path
    data: dict


def _read_json(path: Path) -> dict:
    if path.stat().st_size > MAX_SOURCE_FILE_BYTES:
        raise AutoProfileError(f"arquivo de perfil grande demais: {path.name}")
    data = json.loads(path.read_text(encoding="utf-8"))
    if not isinstance(data, dict):
        raise AutoProfileError(f"perfil não é objeto JSON: {path.name}")
    return data


class VendorIndex:
    """Índice ``<vendor>.json`` do Orca: nome do preset -> arquivo."""

    LISTS: ClassVar[dict[str, str]] = {
        "machine_model_list": "machine_model",
        "machine_list": "machine",
        "process_list": "process",
        "filament_list": "filament",
    }

    def __init__(self, profiles_root: Path, vendor: str) -> None:
        self.root = profiles_root
        self.vendor = vendor
        self.index_path = profiles_root / f"{vendor}.json"
        meta = _read_json(self.index_path)
        self.version = str(meta.get("version") or "")
        self.entries: dict[str, dict[str, _Entry]] = {k: {} for k in self.LISTS.values()}
        self.files: list[Path] = [self.index_path]
        vendor_dir = (profiles_root / vendor).resolve()
        for list_key, kind in self.LISTS.items():
            for item in meta.get(list_key) or []:
                if not isinstance(item, dict):
                    continue
                name, sub = item.get("name"), item.get("sub_path")
                if not isinstance(name, str) or not isinstance(sub, str):
                    continue
                path = (profiles_root / vendor / sub).resolve()
                if vendor_dir not in path.parents or not path.is_file():
                    continue  # nunca segue caminhos para fora do vendor
                self.entries[kind][name] = _Entry(kind, name, path, {})
                self.files.append(path)

    def data(self, kind: str, name: str) -> dict:
        entry = self.entries[kind].get(name)
        if entry is None:
            raise AutoProfileError(f"preset {kind} '{name}' não existe no vendor {self.vendor}")
        if not entry.data:
            entry.data = _read_json(entry.path)
        return entry.data

    def flatten(self, kind: str, name: str) -> tuple[dict, list[dict[str, str]]]:
        chain: list[dict] = []
        sources: list[dict[str, str]] = []
        current: str | None = name
        seen: set[str] = set()
        while current:
            if current in seen:
                raise AutoProfileError(f"ciclo de herança em {kind} '{current}'")
            seen.add(current)
            data = self.data(kind, current)
            entry = self.entries[kind][current]
            chain.append(data)
            sources.append({"name": current, "sha256": _sha256_file(entry.path)})
            parent = data.get("inherits")
            current = parent if isinstance(parent, str) and parent else None
        merged: dict = {}
        for data in reversed(chain):
            merged.update(data)
        for key in DROP_KEYS:
            merged.pop(key, None)
        merged["name"] = name
        merged["type"] = kind
        merged["from"] = "system"
        return merged, sources

    def instantiable(self, kind: str, compatible_with: str) -> list[str]:
        names = []
        for name in sorted(self.entries[kind]):
            data = self.data(kind, name)
            if str(data.get("instantiation", "")).lower() != "true":
                continue
            compat = data.get("compatible_printers") or []
            if isinstance(compat, list) and compatible_with in compat:
                names.append(name)
        return names


def _sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as fh:
        while chunk := fh.read(1024 * 1024):
            digest.update(chunk)
    return digest.hexdigest()


def source_key(index: VendorIndex, orca_version: str | None) -> str:
    digest = hashlib.sha256()
    digest.update(f"gen={GENERATOR_VERSION};orca={orca_version or '?'};vendor={index.vendor}\n".encode())
    for path in sorted(set(index.files)):
        digest.update(f"{path.relative_to(index.root.resolve()).as_posix()}={_sha256_file(path)}\n".encode())
    return digest.hexdigest()


# ----------------------------------------------------------------------------- generation


def _first_float(value: object) -> float | None:
    if isinstance(value, list):
        value = value[0] if value else None
    try:
        return float(str(value).strip().rstrip("%"))
    except (TypeError, ValueError):
        return None


def _safe_filename(name: str, used: set[str]) -> str:
    safe = "".join(ch if ch.isalnum() or ch in " ._@+-()" else "_" for ch in name).strip(" .") or "preset"
    candidate, n = safe, 2
    while candidate.lower() in used:
        candidate = f"{safe}_{n}"
        n += 1
    used.add(candidate.lower())
    return candidate + ".json"


def _closest(presets: dict[str, float], target: float, *, prefer_low: bool = True) -> str | None:
    if not presets:
        return None
    return min(presets, key=lambda n: (abs(presets[n] - target), presets[n] if prefer_low else -presets[n], n))


def _pick_default_filament(names: list[str], declared: list[str]) -> str | None:
    for name in declared:
        if name in names:
            return name
    for prefix in ("QIDI PLA Rapido @", "Generic PLA @", "QIDI PLA Basic @"):
        for name in names:
            if name.startswith(prefix):
                return name
    return names[0] if names else None


def _write_json(path: Path, data: dict) -> str:
    raw = (json.dumps(data, indent=2, ensure_ascii=False) + "\n").encode("utf-8")
    path.write_bytes(raw)
    return hashlib.sha256(raw).hexdigest()


def generate(index: VendorIndex, out_dir: Path, orca_version: str | None, key: str) -> dict:
    """Gera os perfis em ``out_dir`` (que não deve existir). Devolve o conteúdo de qiwi-auto.json."""
    out_dir.mkdir(parents=True)
    model = index.entries["machine_model"].get(MACHINE_MODEL)
    model_data = index.data("machine_model", MACHINE_MODEL) if model else {}
    bed_type = model_data.get("default_bed_type") or FALLBACK_BED_TYPE
    profiles_meta = []
    for nozzle, profile_id in NOZZLE_PROFILE_IDS.items():
        machine_name = f"{MACHINE_MODEL} {nozzle} nozzle"
        if machine_name not in index.entries["machine"]:
            continue
        processes = index.instantiable("process", machine_name)
        filaments = index.instantiable("filament", machine_name)
        if not processes or not filaments:
            continue
        base = out_dir / profile_id
        report: list[dict] = []
        machine, chain = index.flatten("machine", machine_name)
        (base / "machine").mkdir(parents=True)
        used: set[str] = set()
        sha = _write_json(base / "machine" / _safe_filename(machine_name, used), machine)
        report.append({"kind": "machine", "name": machine_name, "sha256": sha, "chain": chain})

        (base / "process").mkdir()
        used = set()
        layer_heights: dict[str, float] = {}
        flattened_processes: dict[str, dict] = {}
        for name in processes:
            data, chain = index.flatten("process", name)
            flattened_processes[name] = data
            sha = _write_json(base / "process" / _safe_filename(name, used), data)
            report.append({"kind": "process", "name": name, "sha256": sha, "chain": chain})
            if (lh := _first_float(data.get("layer_height"))) is not None:
                layer_heights[name] = lh

        nozzle_d = _first_float(machine.get("nozzle_diameter")) or float(nozzle)
        declared_process = machine.get("default_print_profile")
        if isinstance(declared_process, str) and declared_process in flattened_processes:
            default_process = declared_process
        else:
            # O Orca 2.4.2 referencia nomes inexistentes nos bicos 0.2/0.6/0.8
            # (ex.: "0.30mm Standard @Q2 0.6 nozzle"); usa a altura mais próxima de bico/2.
            default_process = _closest(layer_heights, nozzle_d / 2) or processes[0]

        strength_name = None
        base_process = flattened_processes.get(default_process)
        if base_process is not None:
            lh = layer_heights.get(default_process, nozzle_d / 2)
            strength_name = f"{lh:.2f}mm Strength @{MACHINE_MODEL}{'' if nozzle == '0.4' else f' {nozzle} nozzle'}"
            strength_name += STRENGTH_SUFFIX
            derived = dict(base_process)
            derived.update(STRENGTH_OVERRIDES)
            derived["name"] = strength_name
            derived["print_settings_id"] = strength_name
            derived["description"] = (
                f"Derivado pelo QIWI de '{default_process}': {', '.join(f'{k}={v}' for k, v in STRENGTH_OVERRIDES.items())}. "
                "Não é um preset da QIDI nem do OrcaSlicer."
            )
            derived.pop("setting_id", None)
            sha = _write_json(base / "process" / _safe_filename(strength_name, used), derived)
            report.append(
                {
                    "kind": "process",
                    "name": strength_name,
                    "sha256": sha,
                    "derivedFrom": default_process,
                    "overrides": STRENGTH_OVERRIDES,
                }
            )

        (base / "filament").mkdir()
        used = set()
        for name in filaments:
            data, chain = index.flatten("filament", name)
            sha = _write_json(base / "filament" / _safe_filename(name, used), data)
            report.append({"kind": "filament", "name": name, "sha256": sha, "chain": chain})
        declared = machine.get("default_filament_profile") or []
        default_filament = _pick_default_filament(filaments, declared if isinstance(declared, list) else [declared])

        sidecar = {
            "defaultBedType": bed_type,
            "defaultProcess": default_process,
            "defaultFilament": default_filament,
            "source": "auto-orca",
        }
        if strength_name:
            sidecar["qualityPresets"] = {"strong": strength_name}
        _write_json(base / "qiwi-profile.json", sidecar)
        _write_json(base / "flatten-report.json", {"profileId": profile_id, "presets": report})
        profiles_meta.append(
            {
                "id": profile_id,
                "machine": machine_name,
                "nozzleDiameterMm": nozzle_d,
                "processes": len(processes) + (1 if strength_name else 0),
                "filaments": len(filaments),
            }
        )
    if not profiles_meta:
        raise AutoProfileError(f"nenhum preset '{MACHINE_MODEL}' encontrado no vendor {index.vendor}")
    meta = {
        "generator": f"qiwi-slice-api autoprofile v{GENERATOR_VERSION}",
        "orcaVersion": orca_version,
        "vendor": index.vendor,
        "vendorVersion": index.version,
        "sourceSha256": key,
        "generatedAt": time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime()),
        "license": "Presets derivados dos perfis do OrcaSlicer (AGPL-3.0). Gerados localmente; não redistribuir.",
        "profiles": profiles_meta,
    }
    _write_json(out_dir / AUTO_MARKER, meta)
    return meta


def ensure_auto_profiles(
    cache_root: Path,
    orca_binary: str,
    orca_version: str | None,
    resources_override: Path | None = None,
) -> AutoProfileStatus:
    """Gera (ou reaproveita) os perfis automáticos. Nunca levanta exceção: devolve o status."""
    profiles_root = find_profiles_root(orca_binary, resources_override)
    if profiles_root is None:
        return AutoProfileStatus(
            enabled=True,
            state="unavailable",
            detail=(
                "pasta resources/profiles do OrcaSlicer não encontrada a partir do binário configurado "
                "(QIWI_SLICER_ORCA_BINARY) nem em QIWI_SLICER_ORCA_RESOURCES_DIR"
            ),
            orca_version=orca_version,
        )
    try:
        index = VendorIndex(profiles_root, VENDOR)
        key = source_key(index, orca_version)
        target = cache_root / key[:16]
        reused = (target / AUTO_MARKER).is_file()
        if reused:
            meta = json.loads((target / AUTO_MARKER).read_text(encoding="utf-8"))
        else:
            cache_root.mkdir(parents=True, exist_ok=True)
            tmp = cache_root / f".tmp-{key[:16]}-{os.getpid()}"
            shutil.rmtree(tmp, ignore_errors=True)
            try:
                meta = generate(index, tmp, orca_version, key)
                shutil.rmtree(target, ignore_errors=True)
                os.replace(tmp, target)
            finally:
                shutil.rmtree(tmp, ignore_errors=True)
        for old in cache_root.iterdir():
            if old.name != target.name and old.is_dir() and not old.is_symlink():
                shutil.rmtree(old, ignore_errors=True)
    except (OSError, ValueError, AutoProfileError) as exc:
        log.error("falha ao gerar perfis automáticos: %s", exc)
        return AutoProfileStatus(
            enabled=True, state="error", detail=f"falha ao gerar perfis: {exc}"[:300], orca_version=orca_version
        )
    ids = [p["id"] for p in meta.get("profiles", [])]
    log.info(
        "perfis automáticos %s (vendor %s %s, Orca %s): %s",
        "reaproveitados" if reused else "gerados",
        meta.get("vendor"),
        meta.get("vendorVersion"),
        orca_version,
        ", ".join(ids),
    )
    return AutoProfileStatus(
        enabled=True,
        state="ready",
        detail=f"gerados a partir do vendor {meta.get('vendor')} {meta.get('vendorVersion')} do OrcaSlicer",
        orca_version=meta.get("orcaVersion"),
        vendor=meta.get("vendor"),
        vendor_version=meta.get("vendorVersion"),
        source_sha256=meta.get("sourceSha256"),
        generated_at=meta.get("generatedAt"),
        profile_ids=ids,
        root=target,
        reused_cache=reused,
    )
