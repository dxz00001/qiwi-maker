#!/usr/bin/env python3
"""Achata (resolve ``inherits``) presets do QIDI Studio para uso no slice-api.

Roda NA MÁQUINA DO USUÁRIO, lendo a pasta de perfis da instalação local do
QIDI Studio (AGPL-3.0). O resultado vai para ``profiles/<profileId>/`` do
servidor, que NÃO é versionado no repositório QIWI.

Exemplo (Linux)::

    python tools/flatten_qidi_profile.py \
        --vendor-dir "/opt/QIDIStudio/resources/profiles/Q Series" \
        --machine "Q2 0.4 nozzle" \
        --process "0.20mm Standard @Q2" \
        --filament "QIDI PLA Rapido @Qidi Q2 0.4 nozzle" \
        --out profiles/qidi-q2

Também aceita presets de usuário exportados do QIDI Studio (``--extra-dir``),
desde que a cadeia ``inherits`` termine em presets do diretório do fabricante.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import sys
from pathlib import Path

KINDS = ("machine", "process", "filament")
BED_TYPES = (
    "Cool Plate",
    "Engineering Plate",
    "High Temp Plate",
    "Textured PEI Plate",
    "Textured Cool Plate",
    "Supertack Plate",
)
DROP_KEYS = {"inherits", "instantiation"}


def index_presets(dirs: list[Path]) -> dict[str, dict[str, tuple[Path, dict]]]:
    index: dict[str, dict[str, tuple[Path, dict]]] = {k: {} for k in (*KINDS, "machine_model")}
    for base in dirs:
        for path in sorted(base.rglob("*.json")):
            try:
                data = json.loads(path.read_text(encoding="utf-8"))
            except (OSError, UnicodeDecodeError, json.JSONDecodeError):
                continue
            if not isinstance(data, dict):
                continue
            kind = data.get("type")
            name = data.get("name")
            if kind in index and isinstance(name, str):
                index[kind][name] = (path, data)  # later dirs (user presets) win
    return index


def flatten(index: dict[str, dict[str, tuple[Path, dict]]], kind: str, name: str) -> tuple[dict, list[str]]:
    chain: list[dict] = []
    sources: list[str] = []
    current: str | None = name
    seen: set[str] = set()
    while current:
        if current in seen:
            raise SystemExit(f"ciclo de herança em {kind} '{current}'")
        seen.add(current)
        entry = index[kind].get(current)
        if entry is None:
            raise SystemExit(f"preset {kind} '{current}' não encontrado (cadeia: {' -> '.join(seen)})")
        path, data = entry
        chain.append(data)
        sources.append(f"{path.name} sha256={hashlib.sha256(path.read_bytes()).hexdigest()}")
        current = data.get("inherits") or None
    merged: dict = {}
    for data in reversed(chain):
        merged.update(data)
    for key in DROP_KEYS:
        merged.pop(key, None)
    merged["name"] = name
    merged["type"] = kind
    return merged, sources


def orca_compat_fixes(kind: str, data: dict) -> list[str]:
    """Traduções QIDI Studio -> OrcaSlicer 2.4.2 observadas em 2026-10-22 (ver INV no README).

    Aplicadas só com --orca-compat e sempre registradas em flatten-report.json.
    """
    applied = []
    if kind == "machine":
        for key, value in list(data.items()):
            if key.endswith("gcode") and isinstance(value, str) and "chamber_temperatures" in value:
                data[key] = value.replace("chamber_temperatures", "chamber_temperature")
                applied.append(f"{key}: placeholder chamber_temperatures -> chamber_temperature")
    if kind == "process" and str(data.get("tree_support_wall_count", "")).strip() == "-1":
        data["tree_support_wall_count"] = "0"
        applied.append("tree_support_wall_count: -1 -> 0 (HIPÓTESE: semântica de -1 no QIDI Studio não confirmada)")
    return applied


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--vendor-dir", required=True, type=Path, help="ex.: .../resources/profiles/Q Series")
    parser.add_argument("--extra-dir", action="append", type=Path, default=[], help="presets de usuário exportados")
    parser.add_argument("--machine", required=True)
    parser.add_argument("--process", required=True)
    parser.add_argument("--filament", action="append", required=True)
    parser.add_argument("--out", required=True, type=Path, help="ex.: profiles/qidi-q2")
    parser.add_argument(
        "--orca-compat",
        action="store_true",
        help="aplica traduções conhecidas QIDI Studio -> Orca 2.4.2 (registradas no relatório; paridade NÃO validada)",
    )
    parser.add_argument(
        "--bed-type",
        choices=BED_TYPES,
        help="tipo de placa padrão (grava qiwi-profile.json). Padrão: default_bed_type do modelo, se houver",
    )
    parser.add_argument(
        "--from-value",
        default="system",
        choices=["system", "User", "user"],
        help="valor do campo 'from' gravado (o Orca CLI só aceita system/User/user)",
    )
    args = parser.parse_args(argv)

    index = index_presets([args.vendor_dir, *args.extra_dir])
    plan = [("machine", args.machine)] + [("process", args.process)] + [("filament", f) for f in args.filament]
    report = []
    for kind, name in plan:
        merged, sources = flatten(index, kind, name)
        merged["from"] = args.from_value
        fixes = orca_compat_fixes(kind, merged) if args.orca_compat else []
        out_dir = args.out / kind
        out_dir.mkdir(parents=True, exist_ok=True)
        safe = "".join(ch if ch.isalnum() or ch in " ._@-" else "_" for ch in name).strip() or kind
        target = out_dir / f"{safe}.json"
        target.write_text(json.dumps(merged, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
        report.append({"kind": kind, "name": name, "file": str(target), "chain": sources, "orcaCompatFixes": fixes})
        print(f"[ok] {kind}: {name} -> {target}")
        for fix in fixes:
            print(f"     [compat] {fix}")
    machine_flat, _ = flatten(index, "machine", args.machine)
    model = index["machine_model"].get(str(machine_flat.get("printer_model")))
    bed_type = args.bed_type or (model[1].get("default_bed_type") if model else None)
    if bed_type in BED_TYPES:
        (args.out / "qiwi-profile.json").write_text(json.dumps({"defaultBedType": bed_type}) + "\n", "utf-8")
        print(f"[ok] defaultBedType = {bed_type} (qiwi-profile.json)")
    else:
        print("[aviso] sem tipo de placa padrão; o Orca CLI usará 'Cool Plate'. Use --bed-type.")
    (args.out / "flatten-report.json").write_text(json.dumps(report, indent=2, ensure_ascii=False) + "\n", "utf-8")
    print("Lembrete: estes arquivos são AGPL-3.0 (QIDI Studio). Não versione cópias no repositório QIWI.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
