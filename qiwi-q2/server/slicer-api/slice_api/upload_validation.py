"""Validation of uploaded models: extension + magic bytes + container safety.

The uploaded file is always stored under the job UUID (``input.stl`` /
``input.3mf``); the client-supplied filename is used only to read the
extension and is never used as a path.

3MF files are never extracted by this service. They are inspected in place
(central directory + streamed decompression with hard caps) to reject zip
bombs, path traversal, symlinks and encrypted entries before the slicer sees
them.
"""

from __future__ import annotations

import html
import json
import re
import stat
import struct
import zipfile
from dataclasses import dataclass, field
from pathlib import Path, PurePosixPath

ALLOWED_EXTENSIONS = {".stl": "stl", ".3mf": "3mf"}
_ZIP_MAGIC = b"PK\x03\x04"
_WINDOWS_DRIVE = re.compile(r"^[A-Za-z]:")
_FOREIGN_SETTINGS = "Metadata/project_settings.config"
_MODEL_SETTINGS = "Metadata/model_settings.config"
_PLATE_BLOCK_RE = re.compile(rb"<plate>(.*?)</plate>", re.DOTALL)
_PLATER_ID_RE = re.compile(rb'<metadata key="plater_id" value="(\d{1,3})"\s*/>')
_PLATER_NAME_RE = re.compile(rb'<metadata key="plater_name" value="([^"]{0,200})"\s*/>')
# Pintura por triângulo no formato Bambu/Orca (paint_supports / paint_color) e PrusaSlicer.
_PAINT_MARKERS = {
    "supports": (b'paint_supports="', b'slic3rpe:custom_supports="'),
    "colors": (b'paint_color="', b'slic3rpe:mmu_segmentation="'),
}
_APPLICATION_RE = re.compile(rb'<metadata name="Application">([^<]{1,80})</metadata>')


class UploadRejected(Exception):
    def __init__(self, code: str, message: str, status_code: int = 422) -> None:
        super().__init__(message)
        self.code = code
        self.message = message
        self.status_code = status_code


@dataclass
class UploadInfo:
    format: str
    size_bytes: int
    triangles: int | None = None
    stl_encoding: str | None = None
    zip_entries: int | None = None
    zip_uncompressed_bytes: int | None = None
    source_printer_model: str | None = None
    warnings: list[str] = field(default_factory=list)
    # Metadados do projeto 3MF (Bambu Studio / Orca / MakerWorld), quando houver.
    plates: list[dict] = field(default_factory=list)
    source_filaments: list[dict] = field(default_factory=list)
    painted_supports: bool = False
    painted_colors: bool = False
    object_extruders: set[int] = field(default_factory=set)
    source_application: str | None = None
    source_supports_enabled: bool | None = None
    source_process_settings: dict = field(default_factory=dict)

    @property
    def filament_slots(self) -> int:
        return max(1, len(self.source_filaments))

    @property
    def is_multicolor(self) -> bool:
        return self.painted_colors or len(self.source_filaments) > 1 or any(e > 1 for e in self.object_extruders)


@dataclass(frozen=True)
class UploadLimits:
    max_upload_bytes: int
    max_3mf_uncompressed_bytes: int
    max_3mf_entries: int
    max_compression_ratio: int
    max_stl_triangles: int


def format_from_filename(filename: str | None) -> str:
    """Map the client filename to a supported format, by extension only."""
    if not filename:
        raise UploadRejected("FILENAME_MISSING", "o upload precisa de um nome de arquivo com extensão")
    name = filename.replace("\\", "/").rsplit("/", 1)[-1].strip().lower()
    for ext, fmt in ALLOWED_EXTENSIONS.items():
        if name.endswith(ext) and len(name) > len(ext):
            return fmt
    raise UploadRejected(
        "UNSUPPORTED_EXTENSION",
        "extensão não suportada; envie .stl ou .3mf",
        status_code=415,
    )


def sanitize_display_name(filename: str | None) -> str:
    """Display-only name (stored in job metadata, never used as a path)."""
    if not filename:
        return ""
    name = filename.replace("\\", "/").rsplit("/", 1)[-1]
    name = "".join(ch for ch in name if ch.isprintable())
    return name[:120]


def validate_upload(path: Path, declared_format: str, limits: UploadLimits) -> UploadInfo:
    size = path.stat().st_size
    if size == 0:
        raise UploadRejected("EMPTY_FILE", "arquivo vazio")
    if size > limits.max_upload_bytes:
        raise UploadRejected("UPLOAD_TOO_LARGE", "arquivo maior que o limite configurado", 413)
    with path.open("rb") as fh:
        head = fh.read(512)
    if declared_format == "stl":
        if head.startswith(_ZIP_MAGIC):
            raise UploadRejected("CONTENT_MISMATCH", "extensão .stl mas o conteúdo é um ZIP/3MF")
        return _validate_stl(path, size, head, limits)
    if declared_format == "3mf":
        if not head.startswith(_ZIP_MAGIC):
            raise UploadRejected("CONTENT_MISMATCH", "extensão .3mf mas o conteúdo não é um contêiner ZIP")
        return _validate_3mf(path, size, limits)
    raise UploadRejected("UNSUPPORTED_EXTENSION", "formato não suportado", 415)


# --------------------------------------------------------------------------- STL


def _validate_stl(path: Path, size: int, head: bytes, limits: UploadLimits) -> UploadInfo:
    # Binary STL: 80-byte header + uint32 count + 50 bytes per triangle. Checked
    # first because binary headers are allowed to start with "solid" too.
    if size >= 84:
        (count,) = struct.unpack_from("<I", head, 80) if len(head) >= 84 else (None,)
        if count is not None and count > 0 and size == 84 + 50 * count:
            if count > limits.max_stl_triangles:
                raise UploadRejected("MESH_TOO_LARGE", "malha excede o limite de triângulos", 413)
            return UploadInfo(format="stl", size_bytes=size, triangles=count, stl_encoding="binary")
    stripped = head.lstrip()
    if stripped[:5].lower() == b"solid":
        return _validate_ascii_stl(path, size, limits)
    raise UploadRejected("CONTENT_MISMATCH", "conteúdo não é um STL binário nem ASCII válido")


def _validate_ascii_stl(path: Path, size: int, limits: UploadLimits) -> UploadInfo:
    facets = 0
    saw_vertex = False
    saw_end = False
    with path.open("rb") as fh:
        for raw in fh:
            if len(raw) > 4096:
                raise UploadRejected("CONTENT_MISMATCH", "STL ASCII com linha anormalmente longa")
            try:
                line = raw.decode("ascii").strip().lower()
            except UnicodeDecodeError as exc:
                raise UploadRejected("CONTENT_MISMATCH", "STL ASCII com bytes não-ASCII") from exc
            if line.startswith("facet"):
                facets += 1
                if facets > limits.max_stl_triangles:
                    raise UploadRejected("MESH_TOO_LARGE", "malha excede o limite de triângulos", 413)
            elif line.startswith("vertex"):
                saw_vertex = True
            elif line.startswith("endsolid"):
                saw_end = True
    if facets == 0 or not saw_vertex:
        raise UploadRejected("CONTENT_MISMATCH", "STL ASCII sem facetas")
    info = UploadInfo(format="stl", size_bytes=size, triangles=facets, stl_encoding="ascii")
    if not saw_end:
        info.warnings.append("STL ASCII sem 'endsolid' (arquivo possivelmente truncado)")
    return info


# --------------------------------------------------------------------------- 3MF


def _unsafe_member_name(name: str) -> bool:
    if not name or "\x00" in name or "\\" in name:
        return True
    if name.startswith("/") or _WINDOWS_DRIVE.match(name):
        return True
    parts = PurePosixPath(name).parts
    return any(part in ("..",) for part in parts)


def _validate_3mf(path: Path, size: int, limits: UploadLimits) -> UploadInfo:
    try:
        zf = zipfile.ZipFile(path)
    except (zipfile.BadZipFile, OSError) as exc:
        raise UploadRejected("CONTENT_MISMATCH", "3MF corrompido ou não é ZIP") from exc
    with zf:
        infos = zf.infolist()
        if len(infos) > limits.max_3mf_entries:
            raise UploadRejected("ZIP_TOO_MANY_ENTRIES", "3MF com entradas demais", 413)
        names: set[str] = set()
        declared_total = 0
        for info in infos:
            name = info.filename
            if _unsafe_member_name(name):
                raise UploadRejected("ZIP_PATH_TRAVERSAL", "3MF contém caminho inseguro")
            if name in names:
                raise UploadRejected("ZIP_DUPLICATE_ENTRY", "3MF contém entradas duplicadas")
            names.add(name)
            if info.flag_bits & 0x1:
                raise UploadRejected("ZIP_ENCRYPTED", "3MF contém entrada criptografada")
            unix_mode = info.external_attr >> 16
            if unix_mode and stat.S_ISLNK(unix_mode):
                raise UploadRejected("ZIP_SYMLINK", "3MF contém link simbólico")
            if info.compress_type not in (zipfile.ZIP_STORED, zipfile.ZIP_DEFLATED):
                raise UploadRejected("ZIP_UNSUPPORTED_COMPRESSION", "3MF usa compressão não suportada")
            declared_total += info.file_size
            if declared_total > limits.max_3mf_uncompressed_bytes:
                raise UploadRejected("ZIP_BOMB", "3MF descompactado excede o limite", 413)
            if info.file_size > 1024 * 1024 and info.compress_size > 0:
                if info.file_size / info.compress_size > limits.max_compression_ratio:
                    raise UploadRejected("ZIP_BOMB", "taxa de compressão suspeita (zip bomb)", 413)

        lower = {n.lower(): n for n in names}
        if "[content_types].xml" not in lower:
            raise UploadRejected("NOT_3MF", "ZIP sem [Content_Types].xml; não é um 3MF")
        models = [n for n in names if n.lower().startswith("3d/") and n.lower().endswith(".model")]
        if not models:
            raise UploadRejected("NOT_3MF", "3MF sem modelo 3D (3D/*.model)")

        # Headers can lie: decompress everything in streaming mode with hard caps.
        actual_total = 0
        painted = {"supports": False, "colors": False}
        application: str | None = None
        for info in infos:
            if info.is_dir():
                continue
            entry_total = 0
            is_model = info.filename.lower().endswith(".model")
            tail = b""
            try:
                with zf.open(info) as member:
                    while chunk := member.read(1024 * 1024):
                        entry_total += len(chunk)
                        actual_total += len(chunk)
                        if entry_total > info.file_size or actual_total > limits.max_3mf_uncompressed_bytes:
                            raise UploadRejected("ZIP_BOMB", "conteúdo descompactado maior que o declarado", 413)
                        if is_model:
                            window = tail + chunk
                            for kind, markers in _PAINT_MARKERS.items():
                                if not painted[kind] and any(m in window for m in markers):
                                    painted[kind] = True
                            if application is None and (m := _APPLICATION_RE.search(window)):
                                application = m.group(1).decode("utf-8", "replace")
                            tail = chunk[-64:]
            except UploadRejected:
                raise
            except (zipfile.BadZipFile, OSError, EOFError, RuntimeError) as exc:
                raise UploadRejected("CONTENT_MISMATCH", "3MF com entrada corrompida") from exc

        info_out = UploadInfo(
            format="3mf",
            size_bytes=size,
            zip_entries=len(infos),
            zip_uncompressed_bytes=actual_total,
        )
        info_out.painted_supports = painted["supports"]
        info_out.painted_colors = painted["colors"]
        info_out.source_application = _printable(application, 80)
        settings_name = lower.get(_FOREIGN_SETTINGS.lower())
        if settings_name:
            _read_project_settings(zf, settings_name, info_out)
        elif lower.get("metadata/slic3r_pe.config"):
            _read_prusa_settings(zf, lower["metadata/slic3r_pe.config"], info_out)
        model_settings = lower.get(_MODEL_SETTINGS.lower())
        if model_settings:
            _read_model_settings(zf, model_settings, info_out)
        return info_out


def _printable(value: object, limit: int) -> str | None:
    if not isinstance(value, str):
        return None
    return "".join(ch for ch in value if ch.isprintable())[:limit] or None


def _read_project_settings(zf: zipfile.ZipFile, name: str, out: UploadInfo) -> None:
    info = zf.getinfo(name)
    if info.file_size > 8 * 1024 * 1024:
        return
    try:
        data = json.loads(zf.read(name).decode("utf-8"))
    except (ValueError, UnicodeDecodeError):
        return
    if not isinstance(data, dict):
        return
    # Kept bounded by the container's 8 MiB settings limit. Only the process allowlist is applied.
    out.source_process_settings = data
    out.source_printer_model = _printable(data.get("printer_model") or data.get("printer_settings_id"), 80)
    names = data.get("filament_settings_id")
    if isinstance(names, list) and 0 < len(names) <= 64:
        types = data.get("filament_type") if isinstance(data.get("filament_type"), list) else []
        colours = data.get("filament_colour") if isinstance(data.get("filament_colour"), list) else []
        for index, filament in enumerate(names):
            colour = colours[index] if index < len(colours) else None
            out.source_filaments.append(
                {
                    "slot": index + 1,
                    "name": _printable(filament, 80),
                    "type": _printable(types[index], 20) if index < len(types) else None,
                    "colour": colour
                    if isinstance(colour, str) and re.fullmatch(r"#[0-9A-Fa-f]{6,8}", colour)
                    else None,
                }
            )
    support = data.get("enable_support")
    if support in ("0", "1", 0, 1, True, False):
        out.source_supports_enabled = str(support) in ("1", "True")


def _read_prusa_settings(zf: zipfile.ZipFile, name: str, out: UploadInfo) -> None:
    if zf.getinfo(name).file_size > 8 * 1024 * 1024:
        return
    try:
        text = zf.read(name).decode("utf-8")
    except UnicodeDecodeError:
        return
    values = {}
    for line in text.splitlines():
        key, sep, value = line.strip().removeprefix(";").strip().partition("=")
        if sep:
            values[key.strip()] = value.strip()
    aliases = {"layer_height": "layer_height", "wall_loops": "perimeters", "top_shell_layers": "top_solid_layers",
               "bottom_shell_layers": "bottom_solid_layers", "sparse_infill_density": "fill_density",
               "sparse_infill_pattern": "fill_pattern", "enable_support": "support_material"}
    out.source_process_settings = {key: values[alias] for key, alias in aliases.items() if alias in values}
    first = values.get("first_layer_height")
    if first:
        if first.endswith("%"):
            try:
                first = str(float(first[:-1]) * float(values.get("layer_height", "nan")) / 100)
            except ValueError:
                pass
        out.source_process_settings["initial_layer_print_height"] = first
    out.source_printer_model = _printable(values.get("printer_model") or values.get("printer_settings_id"), 80)
    support = values.get("support_material")
    if support in ("0", "1"):
        out.source_supports_enabled = support == "1"


def _read_model_settings(zf: zipfile.ZipFile, name: str, out: UploadInfo) -> None:
    info = zf.getinfo(name)
    if info.file_size > 16 * 1024 * 1024:
        return
    raw = zf.read(name)
    seen: set[int] = set()
    for block in _PLATE_BLOCK_RE.finditer(raw):
        id_match = _PLATER_ID_RE.search(block.group(1))
        if id_match is None:
            continue
        plate_id = int(id_match.group(1))
        if plate_id in seen or not 1 <= plate_id <= 64:
            continue
        seen.add(plate_id)
        name_match = _PLATER_NAME_RE.search(block.group(1))
        label = html.unescape(name_match.group(1).decode("utf-8", "replace")) if name_match else ""
        out.plates.append({"id": plate_id, "name": _printable(label, 80) or ""})
    out.plates.sort(key=lambda p: p["id"])
    out.object_extruders = {
        int(v) for v in re.findall(rb'<metadata key="extruder" value="(\d{1,2})"/>', raw) if 0 < int(v) <= 64
    }
