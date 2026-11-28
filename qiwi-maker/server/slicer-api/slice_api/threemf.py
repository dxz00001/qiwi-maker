"""Preparação de 3MF (Bambu Studio / Orca / MakerWorld) para a Q2 em UMA cor.

Achado real (INV-019, Orca 2.4.2): num 3MF com 2+ filamentos, o Orca CLI mantém a
atribuição de filamento de cada objeto/pintura e gera trocas de ferramenta (``T1``,
``TOOL_CHANGE_START``) mesmo quando recebe um único filamento — e ainda reaproveita o
preset de filamento Bambu do próprio 3MF para os slots não informados. ``--load-filament-ids``
não vale para 3MF. Como a QIDI Box não é suportada pelo QIWI, o servidor gera uma cópia
do 3MF em que:

- todo ``<metadata key="extruder" value="N"/>`` de ``Metadata/model_settings.config`` vira ``1``;
- atributos de pintura de cor por triângulo (``paint_color``, ``slic3rpe:mmu_segmentation``)
  são removidos dos ``3D/*.model``.

Geometria, placas, posições, ajustes por objeto e suportes PINTADOS (``paint_supports``)
ficam intactos. O arquivo original do usuário não é alterado. O 3MF já passou por
``upload_validation`` (limites, path traversal); aqui só regravamos entradas existentes.
"""

from __future__ import annotations

import re
import shutil
import zipfile
from dataclasses import dataclass
from pathlib import Path

_EXTRUDER_RE = re.compile(rb'(<metadata key="extruder" value=")(\d{1,2})("\s*/>)')
_PAINT_COLOR_RE = re.compile(rb'\s(?:paint_color|slic3rpe:mmu_segmentation)="[^"]*"')
CHUNK = 1024 * 1024


@dataclass
class SingleColorReport:
    extruders_remapped: int = 0
    painted_attributes_removed: int = 0


def _strip_stream(src, dst) -> int:
    """Remove atributos de pintura de cor em streaming (corta sempre após o último '>')."""
    removed = 0
    carry = b""
    while chunk := src.read(CHUNK):
        buf = carry + chunk
        cut = buf.rfind(b">") + 1
        if cut == 0:
            carry = buf
            if len(carry) > 64 * CHUNK:  # atributo absurdo: não segura tudo em memória
                dst.write(carry)
                carry = b""
            continue
        head, carry = buf[:cut], buf[cut:]
        head, n = _PAINT_COLOR_RE.subn(b"", head)
        removed += n
        dst.write(head)
    if carry:
        carry, n = _PAINT_COLOR_RE.subn(b"", carry)
        removed += n
        dst.write(carry)
    return removed


def make_single_color(src: Path, dst: Path) -> SingleColorReport:
    report = SingleColorReport()
    with zipfile.ZipFile(src) as zin, zipfile.ZipFile(dst, "w", zipfile.ZIP_DEFLATED) as zout:
        for info in zin.infolist():
            if info.is_dir():
                continue
            target = zipfile.ZipInfo(info.filename, date_time=info.date_time)
            target.compress_type = zipfile.ZIP_DEFLATED
            target.external_attr = 0o644 << 16
            name = info.filename.lower()
            with zin.open(info) as fin, zout.open(target, "w") as fout:
                if name == "metadata/model_settings.config":
                    data = fin.read()

                    def remap(match: re.Match[bytes]) -> bytes:
                        if match.group(2) != b"1":
                            report.extruders_remapped += 1
                        return match.group(1) + b"1" + match.group(3)

                    fout.write(_EXTRUDER_RE.sub(remap, data))
                elif name.endswith(".model"):
                    report.painted_attributes_removed += _strip_stream(fin, fout)
                else:
                    shutil.copyfileobj(fin, fout, CHUNK)
    return report
