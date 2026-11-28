#!/usr/bin/env python3
"""Gera docs/openapi.json a partir do app FastAPI (contrato /v1).

Uso (a partir de server/slicer-api/): python scripts/export_openapi.py
O teste tests/test_units.py::test_openapi_document_is_current falha se o
arquivo versionado ficar desatualizado.
"""

from __future__ import annotations

import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT))

from slice_api.__main__ import main  # noqa: E402

if __name__ == "__main__":
    sys.exit(main(["openapi", "--output", str(ROOT / "docs" / "openapi.json")]))
