"""Miniatura (PNG) da placa para o app.

Fontes, em ordem:

1. bloco ``; thumbnail begin WxH N`` dentro do G-code (o maior PNG). O OrcaSlicer 2.4.2
   CLI **não** grava miniaturas no G-code (chama ``export_gcode(..., nullptr)``, sem
   renderizador OpenGL), mas versões futuras ou outros motores podem gravar;
2. ``Metadata/plate_<N>.png`` do 3MF de entrada (formato Bambu/Orca, ex.: MakerWorld);
3. ``Metadata/thumbnail.png`` do 3MF (formato PrusaSlicer/3MF genérico), só para a placa 1.

STL não traz miniatura: o app deve desenhar a prévia localmente.
O 3MF já passou por ``upload_validation`` (zip bomb, path traversal); aqui só lemos UMA
entrada com nome fixo, com limite de tamanho, e conferimos a assinatura PNG.
"""

from __future__ import annotations

import struct
import zipfile
import zlib
from pathlib import Path

from .gcode_check import png_size

MAX_THUMBNAIL_BYTES = 4 * 1024 * 1024


def thumbnail_from_3mf(path: Path, plate_id: int) -> bytes | None:
    names = [f"Metadata/plate_{plate_id}.png"]
    if plate_id == 1:
        names.append("Metadata/thumbnail.png")
    try:
        with zipfile.ZipFile(path) as zf:
            available = {info.filename: info for info in zf.infolist()}
            for name in names:
                info = available.get(name)
                if info is None or info.file_size > MAX_THUMBNAIL_BYTES or info.is_dir():
                    continue
                with zf.open(info) as fh:
                    data = fh.read(MAX_THUMBNAIL_BYTES + 1)
                if len(data) <= MAX_THUMBNAIL_BYTES and png_size(data):
                    return data
    except (OSError, zipfile.BadZipFile, RuntimeError, NotImplementedError):
        return None
    return None


def encode_png(width: int, height: int, rgb: bytes) -> bytes:
    """PNG RGB 8 bits mínimo (usado pelo motor falso e pelos testes)."""
    if len(rgb) != width * height * 3:
        raise ValueError("tamanho do buffer RGB não confere")

    def chunk(kind: bytes, data: bytes) -> bytes:
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data) & 0xFFFFFFFF)

    stride = width * 3
    raw = b"".join(b"\x00" + rgb[y * stride : (y + 1) * stride] for y in range(height))
    header = struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0)
    return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", header) + chunk(b"IDAT", zlib.compress(raw)) + chunk(b"IEND", b"")
