"""Miniatura/estatísticas do artefato, 3MF Bambu (uma cor, placas, suportes), pareamento curto e LAN."""

from __future__ import annotations

import base64
import hashlib
import io
import json
import re
import time
import zipfile

import pytest
from conftest import binary_stl, make_3mf, manifest

from slice_api.__main__ import main as cli_main
from slice_api.engines import FakeEngineRunner, OrcaCliRunner
from slice_api.engines.orca import _signed_exit_code
from slice_api.gcode_check import check_gcode, parse_duration_s, png_size
from slice_api.lan import SERVICE_TYPE, MdnsAdvertiser, lan_urls
from slice_api.security import (
    SHORT_CODE_ALPHABET,
    PairingStore,
    format_short_code,
    normalize_short_code,
)
from slice_api.threemf import make_single_color
from slice_api.thumbnails import encode_png, thumbnail_from_3mf
from slice_api.upload_validation import UploadLimits, validate_upload

MODELS = ("Q2", "Qidi Q2")
PNG_64 = encode_png(64, 32, bytes([10, 20, 30]) * 64 * 32)


def bambu_3mf(*, filaments: int = 2, plates: int = 2, painted: bool = True, png: bool = True) -> bytes:
    """3MF SINTÉTICO no formato Bambu Studio (não é arquivo de terceiros)."""
    settings = {
        "printer_model": "Bambu Lab X1 Carbon",
        "filament_settings_id": [f"Bambu PLA Basic {i}" for i in range(filaments)],
        "filament_type": ["PLA"] * filaments,
        "filament_colour": ["#F2754E", "#2E86DE", "#00FF00", "<script>"][:filaments],
        "enable_support": "1",
    }
    objects = "".join(
        f'<object id="{i + 1}"><metadata key="name" value="obj{i}"/><metadata key="extruder" value="{i + 1}"/></object>'
        for i in range(filaments)
    )
    plates_xml = "".join(
        f'<plate><metadata key="plater_id" value="{p}"/><metadata key="plater_name" value="Placa &amp; {p}"/></plate>'
        for p in range(1, plates + 1)
    )
    tri = '<triangle v1="0" v2="1" v3="2"{}/>'
    extra = {
        "Metadata/project_settings.config": json.dumps(settings).encode(),
        "Metadata/model_settings.config": f"<config>{objects}{plates_xml}</config>".encode(),
        "3D/Objects/a.model": (
            '<model><metadata name="Application">BambuStudio-02.06.00.51</metadata><mesh><triangles>'
            + tri.format(' paint_supports="4"' if painted else "")
            + tri.format(' paint_color="8"' if painted else "")
            + tri.format("")
            + "</triangles></mesh></model>"
        ).encode(),
    }
    if png:
        for p in range(1, plates + 1):
            extra[f"Metadata/plate_{p}.png"] = PNG_64
    return make_3mf(extra)


# ----------------------------------------------------------------------------- stats + thumbnail


def test_stl_artifact_has_stats_and_gcode_thumbnail(api):
    body = api.wait(api.post_slice(binary_stl()).json()["id"])
    assert body["state"] == "completed"
    art = body["artifacts"][0]
    assert art["stats"] == {
        "estimatedTimeSeconds": 61,
        "filamentUsedG": 0.37,
        "filamentUsedMm": 123.45,
        "layerCount": 5,
        "maxZHeightMm": 1.0,
    }
    thumb = art["thumbnail"]
    assert thumb["source"] == "gcode" and thumb["width"] == 16 and thumb["height"] == 16
    assert thumb["mediaType"] == "image/png" and thumb["url"] == f"/v1/artifacts/{art['id']}/thumbnail"
    r = api.get(thumb["url"])
    assert r.status_code == 200 and r.headers["content-type"] == "image/png"
    assert r.headers["x-content-sha256"] == hashlib.sha256(r.content).hexdigest() == thumb["sha256"]
    assert r.headers["x-qiwi-thumbnail-source"] == "gcode"
    assert png_size(r.content) == (16, 16)
    # validação continua dizendo que é mock
    assert art["validation"]["isMock"] is True and art["validation"]["estimatedTimeSeconds"] == 61


def test_thumbnail_requires_auth_and_integrity(api):
    body = api.wait(api.post_slice(binary_stl()).json()["id"])
    art = body["artifacts"][0]
    assert api.client.get(art["thumbnail"]["url"]).status_code == 401
    path = api.settings.jobs_dir / body["id"] / "output" / "plate_1.png"
    path.write_bytes(path.read_bytes() + b"x")
    r = api.get(art["thumbnail"]["url"])
    assert r.status_code == 500 and r.json()["error"]["code"] == "ARTIFACT_INTEGRITY"


def test_stl_without_thumbnail(make_api):
    api = make_api(FakeEngineRunner(thumbnails=False))
    body = api.wait(api.post_slice(binary_stl()).json()["id"])
    art = body["artifacts"][0]
    assert art["thumbnail"] is None
    r = api.get(f"/v1/artifacts/{art['id']}/thumbnail")
    assert r.status_code == 404 and r.json()["error"]["code"] == "THUMBNAIL_NOT_FOUND"


def test_3mf_plate_thumbnail_and_metadata(make_api):
    api = make_api(FakeEngineRunner(thumbnails=False))
    r = api.post_slice(bambu_3mf(), filename="makerworld.3mf", plateIds=[2])
    assert r.status_code == 202, r.text
    body = api.wait(r.json()["id"])
    assert body["state"] == "completed"
    inp = body["input"]
    assert inp["plates"] == [{"id": 1, "name": "Placa & 1"}, {"id": 2, "name": "Placa & 2"}]
    assert [f["colour"] for f in inp["sourceFilaments"]] == ["#F2754E", "#2E86DE"]
    assert inp["paintedSupports"] and inp["paintedColors"] and inp["sourceSupportsEnabled"] is True
    assert inp["sourceApplication"] == "BambuStudio-02.06.00.51" and inp["singleColor"] is True
    warnings = " ".join(body["warnings"])
    assert "Bambu Lab X1 Carbon" in warnings and "UMA cor" in warnings and "PINTADOS" in warnings
    (art,) = body["artifacts"]
    assert art["plateId"] == 2
    assert art["thumbnail"]["source"] == "input-3mf" and art["thumbnail"]["width"] == 64
    assert api.get(art["thumbnail"]["url"]).content == PNG_64


def test_3mf_plate_and_filament_rules(api):
    r = api.post_slice(bambu_3mf(), filename="m.3mf", plateIds=[3])
    assert r.status_code == 422 and r.json()["error"]["code"] == "PLATE_NOT_FOUND"
    assert r.json()["error"]["detail"] == {"plates": [1, 2]}
    (api.settings.profiles_dir / "qidi-q2" / "filament" / "f2.json").write_text(
        json.dumps({"type": "filament", "from": "User", "name": "Test PETG", "filament_type": ["PETG"]})
    )
    r = api.post_slice(bambu_3mf(), filename="m.3mf", preset={"filaments": ["Test PLA", "Test PETG"]})
    assert r.status_code == 422 and r.json()["error"]["code"] == "MULTI_FILAMENT_UNSUPPORTED"
    ok = api.post_slice(bambu_3mf(), filename="m.3mf", supports="painted")
    assert ok.status_code == 202
    body = api.wait(ok.json()["id"])
    assert body["profile"]["supports"] == "painted" and body["profile"]["supportsEnabled"] is True
    assert not any("PINTADOS" in w for w in body["warnings"])


def test_3mf_plan_reaches_orca_argv(make_api, tmp_path):
    """Stand-in do Orca: 3MF de 3 filamentos -> filamento repetido 3x, cópia em uma cor, suportes."""
    import sys
    import textwrap

    script = tmp_path / "orca-stand-in"
    script.write_text(
        textwrap.dedent(
            f"""\
            #!{sys.executable}
            import json, os, sys, zipfile
            a = sys.argv[1:]
            o = {{a[i]: a[i + 1] for i in range(0, len(a) - 1, 2) if a[i].startswith("--")}}
            out = o["--outputdir"]
            model = a[-1]
            with zipfile.ZipFile(model) as z:
                ms = z.read("Metadata/model_settings.config").decode()
                mesh = z.read("3D/Objects/a.model").decode()
            proc = json.load(open(o["--load-settings"].split(";")[1]))
            json.dump({{"argv": a, "ms": ms, "mesh": mesh, "proc": proc}}, open(os.path.join(out, "..", "seen.json"), "w"))
            open(os.path.join(out, "plate_1.gcode"), "w").write("; printer_model = Qidi Q2\\nPRINT_START\\nT0\\n")
            json.dump({{"return_code": 0, "sliced_plates": []}}, open(os.path.join(out, "result.json"), "w"))
            """
        )
    )
    script.chmod(0o755)
    api = make_api(OrcaCliRunner(binary=str(script), version="2.4.2"))
    job_id = api.post_slice(bambu_3mf(filaments=3, plates=1), filename="m.3mf", plateIds=[1], supports="auto").json()[
        "id"
    ]
    body = api.wait(job_id)
    assert body["state"] == "completed", body
    seen_path = api.settings.jobs_dir / job_id / "seen.json"
    seen = json.loads(seen_path.read_text())
    filaments = seen["argv"][seen["argv"].index("--load-filaments") + 1].split(";")
    assert len(filaments) == 3 and len(set(filaments)) == 1
    assert seen["argv"][-1].endswith("input-single-color.3mf")
    assert 'value="2"' not in seen["ms"] and 'value="3"' not in seen["ms"]
    assert "paint_color" not in seen["mesh"] and 'paint_supports="4"' in seen["mesh"]
    assert seen["proc"]["enable_support"] == "1" and seen["proc"]["support_type"] == "tree(auto)"
    # o 3MF original do usuário fica intacto
    original = api.settings.jobs_dir / job_id / "input.3mf"
    with zipfile.ZipFile(original) as z:
        assert "paint_color" in z.read("3D/Objects/a.model").decode()


def test_make_single_color_unit(tmp_path):
    src = tmp_path / "in.3mf"
    src.write_bytes(bambu_3mf(filaments=2))
    dst = tmp_path / "out.3mf"
    report = make_single_color(src, dst)
    assert report.extruders_remapped == 1 and report.painted_attributes_removed == 1
    with zipfile.ZipFile(src) as a, zipfile.ZipFile(dst) as b:
        assert sorted(a.namelist()) == sorted(b.namelist())
        assert a.read("Metadata/plate_1.png") == b.read("Metadata/plate_1.png")
    limits = UploadLimits(10**8, 10**8, 100, 200, 10**6)
    info = validate_upload(dst, "3mf", limits)
    assert info.object_extruders == {1} and info.painted_supports and not info.painted_colors


def test_thumbnail_from_3mf_rejects_non_png(tmp_path):
    path = tmp_path / "x.3mf"
    path.write_bytes(make_3mf({"Metadata/plate_1.png": b"GIF89a not png"}))
    assert thumbnail_from_3mf(path, 1) is None
    path.write_bytes(make_3mf({"Metadata/thumbnail.png": PNG_64}))
    assert thumbnail_from_3mf(path, 1) == PNG_64 and thumbnail_from_3mf(path, 2) is None


# ----------------------------------------------------------------------------- gcode stats unit


def test_parse_duration():
    assert parse_duration_s("15m 51s") == 951
    assert parse_duration_s("1d 2h 3m 4s") == 93784
    assert parse_duration_s("") is None and parse_duration_s("n/a") is None


def test_gcode_stats_toolchange_and_thumbnail(tmp_path):
    b64 = base64.b64encode(PNG_64).decode()
    small = base64.b64encode(encode_png(8, 8, bytes(8 * 8 * 3))).decode()
    text = "\n".join(
        [
            "; HEADER_BLOCK_START",
            "; total layer number: 100",
            "; max_z_height: 20.00",
            "; HEADER_BLOCK_END",
            f"; thumbnail begin 8x8 {len(small)}",
            f"; {small}",
            "; thumbnail end",
            f"; thumbnail begin 64x32 {len(b64)}",
            *[f"; {b64[i : i + 78]}" for i in range(0, len(b64), 78)],
            "; thumbnail end",
            "PRINT_START",
            "T0",
            "T1 ; troca",
            "; filament used [mm] = 1000.5, 228.29",
            "; filament used [g] = 3.0, 0.66",
            "; total filament used [g] = 3.66",
            "; estimated printing time (normal mode) = 1h 0m 5s",
            "; printer_model = Qidi Q2",
        ]
    )
    path = tmp_path / "plate_1.gcode"
    path.write_text(text)
    r = check_gcode(path, MODELS)
    assert r.stats() == {
        "estimatedTimeSeconds": 3605,
        "filamentUsedG": 3.66,
        "filamentUsedMm": 1228.79,
        "layerCount": 100,
        "maxZHeightMm": 20.0,
    }
    assert r.thumbnail_png == PNG_64  # o maior bloco
    assert r.toolChanges == 1 and not r.ok and "TOOL_CHANGE" in {i.code for i in r.issues}
    assert "thumbnail_png" not in r.to_dict()


def test_windows_exit_code_mapping():
    assert _signed_exit_code(4294967196) == -100
    assert _signed_exit_code(156) == -100
    assert _signed_exit_code(0) == 0


# ----------------------------------------------------------------------------- pairing short code


def test_short_code_format_and_normalization(tmp_path):
    store = PairingStore(tmp_path / "pairing.json")
    code, exp = store.create_short(600)
    assert len(code) == 8 and set(code) <= set(SHORT_CODE_ALPHABET)
    assert not set(code) & set("01ILOU")
    assert 590 <= exp - time.time() <= 601
    assert format_short_code("ABCDEFGH") == "ABCD-EFGH"
    assert normalize_short_code(" abcd-efgh ") == "ABCDEFGH"
    assert normalize_short_code("ABCD-EFG0") is None and normalize_short_code("ABC") is None
    assert code not in (tmp_path / "pairing.json").read_text()  # só hash no disco
    assert store.consume(format_short_code(code).lower()) is True
    assert store.consume(code) is False  # uso único


def test_short_code_and_qr_share_one_use(tmp_path):
    store = PairingStore(tmp_path / "pairing.json")
    token, _, code, _ = store.create_pair(300, 600)
    assert store.consume(code) is True
    assert store.consume(token) is False  # usar o código queima o QR
    token2, _, code2, _ = store.create_pair(300, 600)
    assert store.consume(token2) is True and store.consume(code2) is False


def test_short_code_expires_and_legacy_file(tmp_path):
    path = tmp_path / "pairing.json"
    store = PairingStore(path)
    code, _ = store.create_short(60)
    data = json.loads(path.read_text())
    path.write_text(json.dumps({k: {**v, "exp": 1.0} for k, v in data.items()}))
    assert store.consume(code) is False
    # formato antigo {hash: exp} continua legível
    legacy_token, _ = store.create(120)
    data = json.loads(path.read_text())
    path.write_text(json.dumps({k: v["exp"] for k, v in data.items()}))
    assert store.consume(legacy_token) is True


def test_short_code_bruteforce_throttled(tmp_path):
    store = PairingStore(tmp_path / "pairing.json")
    code, _ = store.create_short(600)
    for _ in range(10):
        assert store.consume("ZZZZ-ZZZZ") is False
    assert store.consume(code) is False  # bloqueado no minuto


def test_pairing_exchange_with_short_code_body(api):
    store = PairingStore(api.settings.pairing_file)
    token, _, code, _ = store.create_pair(300, 600)
    r = api.client.post("/v1/pairing/exchange", json={"code": format_short_code(code).lower()})
    assert r.status_code == 200, r.text
    assert r.json() == {"token": api.token, "tokenType": "Bearer"}
    again = api.client.post("/v1/pairing/exchange", json={"code": code})
    assert again.status_code == 401 and again.json()["error"]["code"] == "PAIRING_INVALID"
    assert api.client.post("/v1/pairing/exchange", headers={"Authorization": f"Bearer {token}"}).status_code == 401
    bad = api.client.post("/v1/pairing/exchange", json={"code": "x", "extra": 1})
    assert bad.status_code == 422


def test_pair_cli_prints_short_code_and_lan_urls(tmp_path, monkeypatch, capsys):
    monkeypatch.setenv("QIWI_SLICER_DATA_DIR", str(tmp_path))
    monkeypatch.delenv("QIWI_SLICER_PUBLIC_URL", raising=False)
    monkeypatch.setattr("slice_api.__main__.lan_addresses", lambda: ["192.168.0.10", "10.0.0.5"])
    assert cli_main(["pair", "--port", "8787"]) == 0
    out = capsys.readouterr().out
    assert "http://192.168.0.10:8787" in out and "http://10.0.0.5:8787" in out
    match = re.search(r"Código de pareamento:\s+([A-Z2-9]{4}-[A-Z2-9]{4})", out)
    assert match, out
    token = (tmp_path / "token").read_text().strip()
    assert token not in out  # token longo só com --show-token
    assert PairingStore(tmp_path / "pairing.json").consume(match.group(1)) is True
    assert cli_main(["pair", "--show-token"]) == 0
    assert token in capsys.readouterr().out


def test_pair_cli_public_url_and_container_warning(tmp_path, monkeypatch, capsys):
    monkeypatch.setenv("QIWI_SLICER_DATA_DIR", str(tmp_path))
    monkeypatch.setenv("QIWI_SLICER_PUBLIC_URL", "http://192.168.1.50:8787")
    assert cli_main(["pair", "--json"]) == 0
    assert json.loads(capsys.readouterr().out)["url"] == "http://192.168.1.50:8787"
    monkeypatch.delenv("QIWI_SLICER_PUBLIC_URL")
    monkeypatch.setattr("slice_api.__main__.lan_addresses", lambda: ["172.18.0.2"])
    assert cli_main(["pair"]) == 0
    assert "QIWI_PUBLIC_URL" in capsys.readouterr().out


# ----------------------------------------------------------------------------- LAN / mDNS


def test_lan_urls_and_mdns_service_info():
    assert lan_urls(8787, ["192.168.0.10"]) == ["http://192.168.0.10:8787"]
    pytest.importorskip("zeroconf")
    info = MdnsAdvertiser(8787, "0.2.0", "v1", ["192.168.0.10"]).service_info()
    assert info.type == SERVICE_TYPE and info.port == 8787
    assert info.properties == {b"api": b"v1", b"ver": b"0.2.0", b"path": b"/v1"}
    assert info.parsed_addresses() == ["192.168.0.10"]
    assert MdnsAdvertiser(8787, "0.2.0", "v1", []).start() is False


def test_manifest_supports_values(api):
    bad = api.post_slice(binary_stl(), man=manifest(supports="sempre"))
    assert bad.status_code == 422 and bad.json()["error"]["code"] == "MANIFEST_INVALID"


def test_make_3mf_helper_is_zip():
    assert zipfile.is_zipfile(io.BytesIO(bambu_3mf()))
