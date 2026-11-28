"""Perfis de fatiamento (ex.: ``qidi-q2``): montados pelo usuário ou gerados automaticamente.

Fontes, em ordem de prioridade (o primeiro que tiver o ``profileId`` vence):

1. ``profiles/<id>/`` montado pelo usuário (``QIWI_SLICER_PROFILES_DIR``), ex.: exportado
   do QIDI Studio com ``tools/flatten_qidi_profile.py``;
2. ``<dados>/auto-profiles/<chave>/<id>/`` gerado na inicialização a partir dos perfis
   Qidi embutidos no OrcaSlicer (``slice_api/autoprofile.py``).

Os perfis são AGPL-3.0; o repositório nunca traz cópias deles. Layout (um diretório por
``profileId``)::

    profiles/qidi-q2/
        machine/<any>.json    (or a single machine.json)
        process/<any>.json    (or a single process.json)
        filament/<any>.json   (or a single filament.json)
        qiwi-profile.json     (opcional) {"defaultBedType", "defaultProcess", "defaultFilament", "qualityPresets"}

Each JSON must be a *flattened* preset (no ``inherits`` chain) with ``type``
equal to machine/process/filament and ``from`` equal to system/User/user, which
is what the OrcaSlicer CLI (v2.4.2, ``load_config_file`` in src/OrcaSlicer.cpp)
accepts.

Preset names coming from the client are only ever matched against the names
discovered here; they are never used to build a filesystem path.
"""

from __future__ import annotations

import hashlib
import json
import math
import re
from dataclasses import dataclass, field
from pathlib import Path

PROFILE_ID_RE = re.compile(r"^[a-z0-9][a-z0-9._-]{0,63}$")
KINDS = ("machine", "process", "filament")
ALLOWED_FROM = {"system", "User", "user"}
MAX_PROFILE_FILE_BYTES = 5 * 1024 * 1024
MAX_FILES_PER_KIND = 500

# Profiles that passed a real parity test against QIDI Studio (Plano §37).
# Intentionally EMPTY: no profile has been validated yet. Adding an entry here
# requires evidence (golden comparison with QIDI Studio GUI) recorded in an ADR.
VALIDATED_PROFILES: tuple[str, ...] = ()

QUALITY_KEYS = ("fast", "balanced", "detailed", "strong")
# Regra documentada no README (seção "Presets de qualidade").
DETAILED_FACTOR = 0.6
FAST_FACTOR = 1.4
STRONG_NAME_RE = re.compile(r"(?i)\b(strength|strong|resistente|forte)\b")

SOURCE_USER = "user"
SOURCE_AUTO = "auto-orca"


# Incompatibilities between QIDI Studio presets and OrcaSlicer 2.4.2, observed on
# 2026-10-22 by running the real Orca 2.4.2 CLI on flattened QIDI Studio Q2
# presets (QIDIStudio commit 403b619d). Each one makes Orca abort, so they are
# reported up-front instead of failing later inside the engine.
def _orca_incompatibilities(kind: str, data: dict) -> list[str]:
    problems = []
    if kind == "process" and str(data.get("tree_support_wall_count", "")).strip() == "-1":
        problems.append(
            "tree_support_wall_count=-1 (QIDI Studio) é rejeitado pelo OrcaSlicer 2.4.2 (faixa 0..2, código -18)"
        )
    if kind == "machine":
        for key, value in data.items():
            if isinstance(value, str) and "chamber_temperatures" in value and key.endswith("gcode"):
                problems.append(
                    f"{key} usa o placeholder 'chamber_temperatures' do QIDI Studio; "
                    "o OrcaSlicer 2.4.2 usa 'chamber_temperature' (erro -100)"
                )
    return problems


class ProfileError(Exception):
    def __init__(self, code: str, message: str, status_code: int = 422, details: object = None) -> None:
        super().__init__(message)
        self.code = code
        self.message = message
        self.status_code = status_code
        self.details = details


BED_TYPES = (
    "Cool Plate",
    "Engineering Plate",
    "High Temp Plate",
    "Textured PEI Plate",
    "Textured Cool Plate",
    "Supertack Plate",
)
# curr_bed_type -> chave de temperatura da mesa no preset de filamento (Orca 2.4.2).
BED_TEMP_KEYS = {
    "Cool Plate": "cool_plate_temp",
    "Engineering Plate": "eng_plate_temp",
    "High Temp Plate": "hot_plate_temp",
    "Textured PEI Plate": "textured_plate_temp",
    "Textured Cool Plate": "textured_cool_plate_temp",
    "Supertack Plate": "supertack_plate_temp",
}
SIDECAR = "qiwi-profile.json"


def _num(value: object) -> float | None:
    if isinstance(value, list):
        value = value[0] if value else None
    if value is None or isinstance(value, bool):
        return None
    try:
        number = float(str(value).strip().rstrip("%"))
    except ValueError:
        return None
    return None if math.isnan(number) else number


def _first(value: object) -> str | None:
    if isinstance(value, list) and value and isinstance(value[0], str):
        return value[0]
    if isinstance(value, str) and value:
        return value
    return None


@dataclass
class PresetFile:
    kind: str
    name: str
    path: Path
    sha256: str
    printer_model: str | None = None
    default_process: str | None = None
    default_filament: str | None = None
    problems: list[str] = field(default_factory=list)
    # Metadados exibidos pelo app (opcionais; None quando o preset não declara).
    layer_height: float | None = None
    nozzle_diameter: float | None = None
    filament_type: str | None = None
    filament_vendor: str | None = None
    nozzle_temp: float | None = None
    nozzle_temp_range: tuple[float, float] | None = None
    bed_temps: dict[str, float] = field(default_factory=dict)
    derived: bool = False
    supports_enabled: bool | None = None
    support_type: str | None = None


@dataclass
class Profile:
    id: str
    presets: dict[str, list[PresetFile]]
    problems: list[str]
    default_bed_type: str | None = None
    source: str = SOURCE_USER
    default_process: str | None = None
    default_filament: str | None = None
    quality_overrides: dict[str, str] = field(default_factory=dict)

    @property
    def usable(self) -> bool:
        if self.problems:
            return False
        return all(any(not p.problems for p in self.presets[k]) for k in KINDS)

    @property
    def printer_models(self) -> list[str]:
        return sorted({p.printer_model for p in self.presets["machine"] if p.printer_model})

    def machine(self) -> PresetFile | None:
        good = [p for p in self.presets["machine"] if not p.problems]
        return good[0] if len(good) == 1 else None

    def default_process_name(self) -> str | None:
        names = {p.name for p in self.presets["process"]}
        machine = self.machine()
        for candidate in (self.default_process, machine.default_process if machine else None):
            if candidate in names:
                return candidate
        return None

    def default_filament_name(self) -> str | None:
        names = {p.name for p in self.presets["filament"]}
        machine = self.machine()
        for candidate in (self.default_filament, machine.default_filament if machine else None):
            if candidate in names:
                return candidate
        return None

    def quality_presets(self) -> dict[str, str | None]:
        """Mapa estável fast|balanced|detailed|strong -> nome do preset de processo (ou None).

        Regra (documentada no README):
        - balanced: ``defaultProcess`` (qiwi-profile.json) ou ``default_print_profile`` da máquina;
          sem isso, a altura de camada mais próxima de bico/2;
        - detailed: entre os mais finos que balanced, o de altura mais próxima de 0,6 × balanced;
        - fast: entre os mais grossos que balanced, o de altura mais próxima de 1,4 × balanced;
        - strong: preset cujo nome contém Strength/Strong/Resistente (o mais próximo da altura
          de balanced); sem nenhum, None;
        - ``qualityPresets`` em qiwi-profile.json sobrepõe qualquer chave (só com nomes existentes).
        Presets com problemas ou sem ``layer_height`` são ignorados. Empates: menor altura, depois nome.
        """
        usable = {p.name: p.layer_height for p in self.presets["process"] if not p.problems and p.layer_height}
        result: dict[str, str | None] = dict.fromkeys(QUALITY_KEYS)
        strong = {n: lh for n, lh in usable.items() if STRONG_NAME_RE.search(n)}
        regular = {n: lh for n, lh in usable.items() if n not in strong}
        balanced = self.default_process_name()
        if balanced not in regular:
            machine = self.machine()
            nozzle = (machine.nozzle_diameter if machine else None) or 0.4
            balanced = _closest(regular, nozzle / 2)
        result["balanced"] = balanced
        if balanced is not None:
            lh = regular[balanced]
            result["detailed"] = (
                _closest({n: v for n, v in regular.items() if v < lh}, lh * DETAILED_FACTOR) or balanced
            )
            result["fast"] = _closest({n: v for n, v in regular.items() if v > lh}, lh * FAST_FACTOR) or balanced
            result["strong"] = _closest(strong, lh)
        for key, name in self.quality_overrides.items():
            if key in result and name in usable:
                result[key] = name
        return result


def support_overrides(mode: str | None, process: PresetFile) -> dict[str, str]:
    """``supports`` do manifest -> chaves aplicadas na cópia do preset de processo.

    profile/None = como está no preset; off = sem suporte; auto = suporte automático;
    painted = só os suportes PINTADOS no 3MF (``*(manual)`` no Orca). O estilo (tree/normal)
    do preset é mantido.
    """
    if mode in (None, "profile"):
        return {}
    if mode == "off":
        return {"enable_support": "0"}
    style = "normal" if (process.support_type or "").startswith("normal") else "tree"
    return {"enable_support": "1", "support_type": f"{style}({'manual' if mode == 'painted' else 'auto'})"}


def _closest(candidates: dict[str, float], target: float) -> str | None:
    if not candidates:
        return None
    return min(candidates, key=lambda n: (round(abs(candidates[n] - target), 6), candidates[n], n))


def _read_sidecar(base: Path, problems: list[str]) -> dict:
    """``qiwi-profile.json`` opcional; valores inválidos viram problema do perfil."""
    path = base / SIDECAR
    if not path.is_file() or path.is_symlink():
        return {}
    try:
        data = json.loads(path.read_text(encoding="utf-8"))
    except (OSError, UnicodeDecodeError, json.JSONDecodeError):
        problems.append(f"{SIDECAR} inválido")
        return {}
    if not isinstance(data, dict):
        problems.append(f"{SIDECAR} inválido")
        return {}
    out: dict = {}
    bed = data.get("defaultBedType")
    if bed is not None:
        if bed in BED_TYPES:
            out["defaultBedType"] = bed
        else:
            problems.append(f"{SIDECAR}: defaultBedType desconhecido")
    for key in ("defaultProcess", "defaultFilament"):
        if isinstance(data.get(key), str):
            out[key] = data[key]
    quality = data.get("qualityPresets")
    if isinstance(quality, dict):
        out["qualityPresets"] = {k: v for k, v in quality.items() if k in QUALITY_KEYS and isinstance(v, str)}
    return out


@dataclass(frozen=True)
class ResolvedPreset:
    profile_id: str
    machine: PresetFile
    process: PresetFile
    filaments: tuple[PresetFile, ...]
    default_bed_type: str | None = None
    source: str = SOURCE_USER

    def hashes(self) -> dict[str, object]:
        return {
            "machine": {"name": self.machine.name, "sha256": self.machine.sha256},
            "process": {"name": self.process.name, "sha256": self.process.sha256},
            "filaments": [{"name": f.name, "sha256": f.sha256} for f in self.filaments],
        }


def _load_preset(kind: str, path: Path, expected_models: tuple[str, ...]) -> PresetFile:
    raw = path.read_bytes()
    digest = hashlib.sha256(raw).hexdigest()
    preset = PresetFile(kind=kind, name=path.stem, path=path, sha256=digest)
    if len(raw) > MAX_PROFILE_FILE_BYTES:
        preset.problems.append("arquivo grande demais")
        return preset
    try:
        data = json.loads(raw.decode("utf-8"))
    except (UnicodeDecodeError, json.JSONDecodeError):
        preset.problems.append("JSON inválido")
        return preset
    if not isinstance(data, dict):
        preset.problems.append("JSON não é um objeto")
        return preset
    if isinstance(data.get("name"), str) and data["name"].strip():
        preset.name = data["name"].strip()
    if data.get("type") != kind:
        preset.problems.append(f"campo 'type' deveria ser '{kind}'")
    if data.get("from") not in ALLOWED_FROM:
        preset.problems.append("campo 'from' deve ser system/User/user (exigido pelo Orca CLI)")
    if data.get("inherits"):
        preset.problems.append("preset não achatado ('inherits' presente); use tools/flatten_qidi_profile.py")
    preset.problems.extend(_orca_incompatibilities(kind, data))
    if kind == "machine":
        preset.printer_model = data.get("printer_model") if isinstance(data.get("printer_model"), str) else None
        if preset.printer_model not in expected_models:
            preset.problems.append(
                f"printer_model {preset.printer_model!r} não é QIDI Q2 ({', '.join(expected_models)})"
            )
        preset.default_process = _first(data.get("default_print_profile"))
        preset.default_filament = _first(data.get("default_filament_profile"))
        preset.nozzle_diameter = _num(data.get("nozzle_diameter"))
    elif kind == "process":
        preset.layer_height = _num(data.get("layer_height"))
        preset.derived = "Derivado pelo QIWI" in str(data.get("description", ""))
        if (support := _first(data.get("enable_support"))) in ("0", "1"):
            preset.supports_enabled = support == "1"
        preset.support_type = _first(data.get("support_type"))
    else:
        preset.filament_type = _first(data.get("filament_type"))
        preset.filament_vendor = _first(data.get("filament_vendor"))
        preset.nozzle_temp = _num(data.get("nozzle_temperature"))
        low, high = _num(data.get("nozzle_temperature_range_low")), _num(data.get("nozzle_temperature_range_high"))
        if low is not None and high is not None:
            preset.nozzle_temp_range = (low, high)
        for bed, key in BED_TEMP_KEYS.items():
            if (value := _num(data.get(key))) is not None:
                preset.bed_temps[bed] = value
    return preset


class ProfileRepository:
    """Perfis do usuário (``root``) e, opcionalmente, gerados automaticamente (``auto_root``)."""

    def __init__(self, root: Path, expected_models: tuple[str, ...], auto_root: Path | None = None) -> None:
        self.root = root
        self.expected_models = expected_models
        self.auto_root = auto_root

    def set_auto_root(self, auto_root: Path | None) -> None:
        self.auto_root = auto_root

    def _roots(self) -> list[tuple[Path, str]]:
        roots = [(self.root, SOURCE_USER)]
        if self.auto_root is not None:
            roots.append((self.auto_root, SOURCE_AUTO))
        return roots

    def _files(self, base: Path, kind: str) -> list[Path]:
        files: list[Path] = []
        single = base / f"{kind}.json"
        if single.is_file() and not single.is_symlink():
            files.append(single)
        sub = base / kind
        if sub.is_dir() and not sub.is_symlink():
            files.extend(sorted(p for p in sub.glob("*.json") if p.is_file() and not p.is_symlink()))
        return files[:MAX_FILES_PER_KIND]

    def list(self) -> list[Profile]:
        seen: set[str] = set()
        profiles = []
        for root, source in self._roots():
            if not root.is_dir():
                continue
            for base in sorted(root.iterdir()):
                if base.name in seen:
                    continue
                if base.is_dir() and not base.is_symlink() and PROFILE_ID_RE.match(base.name):
                    seen.add(base.name)
                    profiles.append(self._load(base, source))
        return profiles

    def _load(self, base: Path, source: str) -> Profile:
        presets: dict[str, list[PresetFile]] = {}
        problems: list[str] = []
        for kind in KINDS:
            items = [_load_preset(kind, p, self.expected_models) for p in self._files(base, kind)]
            names = [p.name for p in items]
            if len(names) != len(set(names)):
                problems.append(f"nomes de preset '{kind}' duplicados")
            if not items:
                problems.append(f"nenhum preset '{kind}' encontrado")
            presets[kind] = items
        sidecar = _read_sidecar(base, problems)
        return Profile(
            id=base.name,
            presets=presets,
            problems=problems,
            default_bed_type=sidecar.get("defaultBedType"),
            source=source,
            default_process=sidecar.get("defaultProcess"),
            default_filament=sidecar.get("defaultFilament"),
            quality_overrides=sidecar.get("qualityPresets", {}),
        )

    def get(self, profile_id: str) -> Profile:
        if not PROFILE_ID_RE.match(profile_id):
            raise ProfileError("PROFILE_NOT_FOUND", "profileId inválido", 404)
        for root, source in self._roots():
            base = root / profile_id
            if base.is_dir() and not base.is_symlink():
                return self._load(base, source)
        raise ProfileError("PROFILE_NOT_FOUND", f"perfil '{profile_id}' não está disponível no servidor", 404)

    def resolve(
        self,
        profile_id: str,
        machine: str | None,
        process: str | None,
        filaments: list[str] | None,
    ) -> ResolvedPreset:
        profile = self.get(profile_id)
        if profile.problems:
            raise ProfileError("PROFILE_INVALID", "perfil incompleto ou inválido", details=profile.problems)

        machine_preset = _pick(profile, "machine", machine, None)
        process_default = profile.default_process or machine_preset.default_process
        if process_default not in {p.name for p in profile.presets["process"]}:
            process_default = profile.quality_presets().get("balanced")
        process_preset = _pick(profile, "process", process, process_default)
        if filaments:
            filament_presets = tuple(_pick(profile, "filament", name, None) for name in filaments)
        else:
            default_filament = profile.default_filament or machine_preset.default_filament
            filament_presets = (_pick(profile, "filament", None, default_filament),)
        return ResolvedPreset(
            profile.id, machine_preset, process_preset, filament_presets, profile.default_bed_type, profile.source
        )


def _pick(profile: Profile, kind: str, requested: str | None, default: str | None) -> PresetFile:
    candidates = profile.presets[kind]
    by_name = {p.name: p for p in candidates}
    if requested is not None:
        chosen = by_name.get(requested)
        if chosen is None:
            raise ProfileError(
                "PRESET_NOT_FOUND",
                f"preset {kind} '{requested}' não existe no perfil",
                details=sorted(by_name),
            )
    elif len(candidates) == 1:
        chosen = candidates[0]
    elif default and default in by_name:
        chosen = by_name[default]
    else:
        raise ProfileError(
            "PRESET_AMBIGUOUS",
            f"mais de um preset {kind}; informe preset.{kind if kind != 'filament' else 'filaments'}",
            details=sorted(by_name),
        )
    if chosen.problems:
        raise ProfileError("PRESET_INVALID", f"preset {kind} '{chosen.name}' inválido", details=chosen.problems)
    return chosen
