"""Shared fixtures. Profiles here are SYNTHETIC test fixtures (not QIDI Studio copies)."""

from __future__ import annotations

import io
import json
import struct
import time
import zipfile
from collections.abc import Callable, Iterator
from pathlib import Path

import pytest
from fastapi.testclient import TestClient

from slice_api.app import create_app
from slice_api.config import MIB, Settings
from slice_api.engines import EngineRunner, FakeEngineRunner

FINAL = {"completed", "failed", "cancelled"}


def write_profile(root: Path, profile_id: str = "qidi-q2", printer_model: str = "Q2", **process_extra) -> Path:
    base = root / profile_id
    for kind in ("machine", "process", "filament"):
        (base / kind).mkdir(parents=True, exist_ok=True)
    machine = {
        "type": "machine",
        "from": "User",
        "name": "Test Q2 0.4 nozzle",
        "printer_model": printer_model,
        "default_print_profile": "Test 0.20mm",
        "default_filament_profile": ["Test PLA"],
        "machine_start_gcode": "PRINT_START BED=[bed_temperature_initial_layer_single]",
    }
    process = {"type": "process", "from": "User", "name": "Test 0.20mm", "layer_height": "0.2", **process_extra}
    filament = {"type": "filament", "from": "User", "name": "Test PLA", "filament_type": ["PLA"]}
    (base / "machine" / "machine.json").write_text(json.dumps(machine))
    (base / "process" / "process.json").write_text(json.dumps(process))
    (base / "filament" / "filament.json").write_text(json.dumps(filament))
    return base


def binary_stl(triangles: int = 12) -> bytes:
    out = io.BytesIO()
    out.write(b"qiwi test cube".ljust(80, b" "))
    out.write(struct.pack("<I", triangles))
    for i in range(triangles):
        out.write(struct.pack("<3f", 0, 0, 1))
        out.write(struct.pack("<9f", 0, 0, i, 10, 0, i, 0, 10, i))
        out.write(b"\x00\x00")
    return out.getvalue()


ASCII_STL = b"""solid cube
  facet normal 0 0 1
    outer loop
      vertex 0 0 0
      vertex 10 0 0
      vertex 0 10 0
    endloop
  endfacet
endsolid cube
"""


def make_3mf(extra: dict[str, bytes] | None = None, *, model: bool = True) -> bytes:
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w", zipfile.ZIP_DEFLATED) as zf:
        zf.writestr("[Content_Types].xml", '<?xml version="1.0"?><Types/>')
        zf.writestr("_rels/.rels", '<?xml version="1.0"?><Relationships/>')
        if model:
            zf.writestr("3D/3dmodel.model", '<?xml version="1.0"?><model unit="millimeter"/>')
        for name, data in (extra or {}).items():
            zf.writestr(zipfile.ZipInfo(name), data, compress_type=zipfile.ZIP_DEFLATED)
    return buf.getvalue()


def manifest(**overrides) -> str:
    body = {
        "profileId": "qidi-q2",
        "targetPrinter": "qidi-q2",
        "requiredFeatures": [],
        "plateIds": [],
        "idempotencyKey": f"test-{time.time_ns()}",
        "consent": True,
    }
    body.update(overrides)
    return json.dumps(body)


@pytest.fixture
def settings(tmp_path: Path) -> Settings:
    profiles = tmp_path / "profiles"
    write_profile(profiles)
    return Settings(
        data_dir=tmp_path / "data",
        profiles_dir=profiles,
        engine="fake",
        max_upload_bytes=1 * MIB,
        max_3mf_uncompressed_bytes=8 * MIB,
        job_timeout_s=10,
        job_ttl_s=3600,
        cleanup_interval_s=3600,
    )


class Api:
    def __init__(self, client: TestClient, settings: Settings) -> None:
        self.client = client
        self.settings = settings
        self.token = settings.token_file.read_text().strip()
        self.headers = {"Authorization": f"Bearer {self.token}"}

    def post_slice(self, data: bytes, filename: str = "cube.stl", man: str | None = None, **kw):
        return self.client.post(
            "/v1/slices",
            headers=self.headers,
            files={"file": (filename, data, "application/octet-stream")},
            data={"manifest": man or manifest(**kw)},
        )

    def get(self, path: str):
        return self.client.get(path, headers=self.headers)

    def delete(self, path: str):
        return self.client.delete(path, headers=self.headers)

    def wait(self, job_id: str, states: set[str] = FINAL, timeout: float = 10.0) -> dict:
        deadline = time.monotonic() + timeout
        while True:
            body = self.get(f"/v1/slices/{job_id}").json()
            if body["state"] in states or time.monotonic() > deadline:
                return body
            time.sleep(0.02)


@pytest.fixture
def make_api(settings: Settings) -> Iterator[Callable[..., Api]]:
    clients: list[TestClient] = []

    def factory(engine: EngineRunner | None = None, **overrides) -> Api:
        s = settings.with_overrides(**overrides) if overrides else settings
        client = TestClient(create_app(s, engine or FakeEngineRunner()))
        client.__enter__()
        clients.append(client)
        return Api(client, s)

    yield factory
    for client in clients:
        client.__exit__(None, None, None)


@pytest.fixture
def api(make_api) -> Api:
    return make_api()


# ----------------------------------------------------------------------------- synthetic Orca install
# Árvore SINTÉTICA no formato resources/profiles/<vendor> do OrcaSlicer (não é cópia dos perfis AGPL).


def _dump(path: Path, data: dict) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(data))


def write_fake_orca(root: Path, *, with_06: bool = True) -> Path:
    """Cria ``root/AppRun`` + ``root/resources/profiles/Qidi`` e devolve o caminho do binário."""
    prof = root / "resources" / "profiles"
    vendor = prof / "Qidi"
    machines = [
        ("fdm_q_common", "machine/fdm_q_common.json"),
        ("Qidi Q2 0.4 nozzle", "machine/Qidi Q2 0.4 nozzle.json"),
    ]
    _dump(
        vendor / "machine/fdm_q_common.json",
        {
            "type": "machine",
            "name": "fdm_q_common",
            "from": "system",
            "instantiation": "false",
            "printer_model": "Qidi Q2",
            "gcode_flavor": "klipper",
            "machine_start_gcode": "PRINT_START",
            "nozzle_diameter": ["0.4"],
        },
    )
    _dump(
        vendor / "machine/Qidi Q2 0.4 nozzle.json",
        {
            "type": "machine",
            "name": "Qidi Q2 0.4 nozzle",
            "inherits": "fdm_q_common",
            "from": "system",
            "instantiation": "true",
            "default_print_profile": "0.20mm Standard @Qidi Q2",
            "default_filament_profile": ["QIDI PLA Rapido @Qidi Q2 0.4 nozzle"],
        },
    )
    processes = [("fdm_process_q_common", "process/fdm_process_q_common.json")]
    _dump(
        vendor / "process/fdm_process_q_common.json",
        {
            "type": "process",
            "name": "fdm_process_q_common",
            "from": "system",
            "instantiation": "false",
            "wall_loops": "2",
            "sparse_infill_density": "15%",
            "enable_support": "0",
            "support_type": "tree(auto)",
        },
    )
    for lh, label in [
        ("0.12", "Fine"),
        ("0.16", "Optimal"),
        ("0.20", "Standard"),
        ("0.24", "Draft"),
        ("0.28", "Extra Draft"),
    ]:
        name = f"{lh}mm {label} @Qidi Q2"
        processes.append((name, f"process/{name}.json"))
        _dump(
            vendor / f"process/{name}.json",
            {
                "type": "process",
                "name": name,
                "inherits": "fdm_process_q_common",
                "from": "system",
                "instantiation": "true",
                "layer_height": lh,
                "compatible_printers": ["Qidi Q2 0.4 nozzle"],
            },
        )
    filaments = [("fdm_filament_common", "filament/fdm_filament_common.json")]
    _dump(
        vendor / "filament/fdm_filament_common.json",
        {
            "type": "filament",
            "name": "fdm_filament_common",
            "from": "system",
            "instantiation": "false",
            "nozzle_temperature_range_low": ["190"],
            "nozzle_temperature_range_high": ["240"],
            "textured_plate_temp": ["60"],
            "cool_plate_temp": ["35"],
        },
    )
    for name, ftype, temp, high, bed in [
        ("QIDI PLA Rapido @Qidi Q2 0.4 nozzle", "PLA", "220", "240", "60"),
        ("Generic PETG @Qidi Q2 0.4 nozzle", "PETG", "245", "270", "80"),
        ("QIDI Support For PET/PA @Qidi Q2 0.4 nozzle", "PA-S", "270", "280", "80"),
    ]:
        filaments.append((name, f"filament/{name.replace('/', '_')}.json"))
        _dump(
            vendor / f"filament/{name.replace('/', '_')}.json",
            {
                "type": "filament",
                "name": name,
                "inherits": "fdm_filament_common",
                "from": "system",
                "instantiation": "true",
                "filament_type": [ftype],
                "filament_vendor": ["QIDI"],
                "nozzle_temperature": [temp],
                "nozzle_temperature_range_high": [high],
                "textured_plate_temp": [bed],
                "compatible_printers": ["Qidi Q2 0.4 nozzle", "Qidi Q2 0.6 nozzle"],
            },
        )
    if with_06:
        machines.append(("Qidi Q2 0.6 nozzle", "machine/Qidi Q2 0.6 nozzle.json"))
        _dump(
            vendor / "machine/Qidi Q2 0.6 nozzle.json",
            {
                "type": "machine",
                "name": "Qidi Q2 0.6 nozzle",
                "inherits": "fdm_q_common",
                "from": "system",
                "instantiation": "true",
                "nozzle_diameter": ["0.6"],
                # nomes inexistentes, como no Orca 2.4.2 real -> o gerador escolhe sozinho
                "default_print_profile": "0.30mm Standard @Q2 0.6 nozzle",
                "default_filament_profile": ["QIDI PLA Rapido"],
            },
        )
        for lh in ("0.18", "0.30", "0.42"):
            name = f"{lh}mm Standard @Qidi Q2 0.6 nozzle"
            processes.append((name, f"process/{name}.json"))
            _dump(
                vendor / f"process/{name}.json",
                {
                    "type": "process",
                    "name": name,
                    "inherits": "fdm_process_q_common",
                    "from": "system",
                    "instantiation": "true",
                    "layer_height": lh,
                    "compatible_printers": ["Qidi Q2 0.6 nozzle"],
                },
            )
    _dump(vendor / "machine/Qidi Q2.json", {"type": "machine_model", "name": "Qidi Q2", "nozzle_diameter": "0.4;0.6"})
    index = {
        "name": "Qidi",
        "version": "99.0.0.1",
        "machine_model_list": [{"name": "Qidi Q2", "sub_path": "machine/Qidi Q2.json"}],
        "machine_list": [{"name": n, "sub_path": p} for n, p in machines],
        "process_list": [{"name": n, "sub_path": p} for n, p in processes],
        "filament_list": [{"name": n, "sub_path": p} for n, p in filaments],
    }
    _dump(prof / "Qidi.json", index)
    binary = root / "AppRun"
    binary.write_text("#!/bin/sh\necho 'OrcaSlicer-2.4.2:'\n")
    binary.chmod(0o755)
    return binary


@pytest.fixture
def fake_orca(tmp_path: Path) -> Path:
    return write_fake_orca(tmp_path / "orca")
