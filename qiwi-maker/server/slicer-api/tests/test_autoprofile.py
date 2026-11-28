"""Perfis Q2 automáticos (vendor Qidi do Orca), presets expostos e qualityPresets."""

from __future__ import annotations

import json

from conftest import binary_stl, manifest, write_profile

from slice_api.autoprofile import detect_orca_version, ensure_auto_profiles, find_profiles_root
from slice_api.profiles import ProfileRepository

MODELS = ("Q2", "Qidi Q2")


def test_find_profiles_root_from_binary_and_override(fake_orca, tmp_path):
    root = fake_orca.parent / "resources" / "profiles"
    assert find_profiles_root(str(fake_orca)) == root.resolve()
    assert find_profiles_root("/nonexistent/orca-slicer") is None
    assert find_profiles_root("/nonexistent/orca-slicer", override=root) == root
    # layout .../bin/orca-slicer -> .../resources/profiles
    bindir = fake_orca.parent / "bin"
    bindir.mkdir()
    exe = bindir / "orca-slicer"
    exe.write_text("")
    assert find_profiles_root(str(exe)) == root.resolve()


def test_detect_orca_version_from_help(fake_orca):
    assert detect_orca_version(str(fake_orca)) == "2.4.2"
    assert detect_orca_version("/nonexistent/orca") is None


def test_generation_flattens_and_caches(fake_orca, tmp_path):
    cache = tmp_path / "auto"
    status = ensure_auto_profiles(cache, str(fake_orca), "2.4.2")
    assert status.state == "ready", status.detail
    assert status.profile_ids == ["qidi-q2", "qidi-q2-0.6"]
    assert status.vendor == "Qidi" and status.vendor_version == "99.0.0.1" and status.orca_version == "2.4.2"
    assert len(status.source_sha256 or "") == 64 and not status.reused_cache
    base = status.root / "qidi-q2"
    machine = json.loads((base / "machine" / "Qidi Q2 0.4 nozzle.json").read_text())
    assert "inherits" not in machine and "instantiation" not in machine
    assert machine["from"] == "system" and machine["type"] == "machine"
    assert machine["printer_model"] == "Qidi Q2" and machine["machine_start_gcode"] == "PRINT_START"
    process = json.loads((base / "process" / "0.20mm Standard @Qidi Q2.json").read_text())
    assert process["wall_loops"] == "2" and process["layer_height"] == "0.20"
    # nome com '/' vira arquivo seguro, mas o nome do preset é preservado
    support = json.loads((base / "filament" / "QIDI Support For PET_PA @Qidi Q2 0.4 nozzle.json").read_text())
    assert support["name"] == "QIDI Support For PET/PA @Qidi Q2 0.4 nozzle"
    meta = json.loads((status.root / "qiwi-auto.json").read_text())
    assert meta["sourceSha256"] == status.source_sha256 and "AGPL" in meta["license"]
    sidecar = json.loads((base / "qiwi-profile.json").read_text())
    assert sidecar["defaultBedType"] == "Textured PEI Plate" and sidecar["source"] == "auto-orca"

    again = ensure_auto_profiles(cache, str(fake_orca), "2.4.2")
    assert again.reused_cache and again.root == status.root

    # Orca atualizado (arquivo de origem mudou) -> nova chave, cache antigo apagado
    src = fake_orca.parent / "resources/profiles/Qidi/process/0.20mm Standard @Qidi Q2.json"
    data = json.loads(src.read_text())
    data["layer_height"] = "0.2"
    src.write_text(json.dumps(data))
    new = ensure_auto_profiles(cache, str(fake_orca), "2.4.2")
    assert new.state == "ready" and not new.reused_cache and new.root != status.root
    assert not status.root.exists()
    # versão do Orca também entra na chave
    assert ensure_auto_profiles(cache, str(fake_orca), "2.5.0").source_sha256 != new.source_sha256


def test_generation_unavailable_and_error(tmp_path, fake_orca):
    status = ensure_auto_profiles(tmp_path / "auto", "/nonexistent/orca", "2.4.2")
    assert status.state == "unavailable" and status.root is None
    (fake_orca.parent / "resources/profiles/Qidi.json").write_text("{not json")
    broken = ensure_auto_profiles(tmp_path / "auto", str(fake_orca), "2.4.2")
    assert broken.state == "error" and broken.root is None


def test_quality_presets_rule_and_defaults(fake_orca, tmp_path):
    status = ensure_auto_profiles(tmp_path / "auto", str(fake_orca), "2.4.2")
    repo = ProfileRepository(tmp_path / "none", MODELS, status.root)
    q2 = repo.get("qidi-q2")
    assert q2.source == "auto-orca" and q2.usable
    assert q2.quality_presets() == {
        "fast": "0.28mm Extra Draft @Qidi Q2",
        "balanced": "0.20mm Standard @Qidi Q2",
        "detailed": "0.12mm Fine @Qidi Q2",
        "strong": "0.20mm Strength @Qidi Q2 (QIWI)",
    }
    strong = next(p for p in q2.presets["process"] if p.name == "0.20mm Strength @Qidi Q2 (QIWI)")
    assert strong.derived and strong.layer_height == 0.2
    data = json.loads(strong.path.read_text())
    assert data["wall_loops"] == "4" and data["sparse_infill_density"] == "25%" and "setting_id" not in data
    assert q2.default_filament_name() == "QIDI PLA Rapido @Qidi Q2 0.4 nozzle"

    # bico 0.6: defaults do Orca apontam para nomes inexistentes -> altura mais próxima de bico/2
    q06 = repo.get("qidi-q2-0.6")
    assert q06.default_process_name() == "0.30mm Standard @Qidi Q2 0.6 nozzle"
    quality = q06.quality_presets()
    assert quality["balanced"] == "0.30mm Standard @Qidi Q2 0.6 nozzle"
    assert quality["detailed"] == "0.18mm Standard @Qidi Q2 0.6 nozzle"
    assert quality["fast"] == "0.42mm Standard @Qidi Q2 0.6 nozzle"
    resolved = repo.resolve("qidi-q2-0.6", None, None, None)
    assert resolved.process.name == "0.30mm Standard @Qidi Q2 0.6 nozzle"
    assert resolved.filaments[0].name == "QIDI PLA Rapido @Qidi Q2 0.4 nozzle"  # 1º com prefixo preferido


def test_quality_presets_user_profile_without_strength(tmp_path):
    base = write_profile(tmp_path / "profiles")
    for lh in ("0.12", "0.28"):
        (base / "process" / f"p{lh}.json").write_text(
            json.dumps({"type": "process", "from": "User", "name": f"{lh}mm Teste", "layer_height": lh})
        )
    repo = ProfileRepository(tmp_path / "profiles", MODELS)
    profile = repo.get("qidi-q2")
    assert profile.quality_presets() == {
        "fast": "0.28mm Teste",
        "balanced": "Test 0.20mm",
        "detailed": "0.12mm Teste",
        "strong": None,
    }
    (base / "qiwi-profile.json").write_text(json.dumps({"qualityPresets": {"strong": "0.28mm Teste", "x": "y"}}))
    assert repo.get("qidi-q2").quality_presets()["strong"] == "0.28mm Teste"
    (base / "qiwi-profile.json").write_text(json.dumps({"qualityPresets": {"fast": "nao existe"}}))
    assert repo.get("qidi-q2").quality_presets()["fast"] == "0.28mm Teste"


def test_user_profile_has_priority_over_auto(make_api, settings, fake_orca):
    api = make_api(orca_binary=str(fake_orca), orca_version="2.4.2")
    caps = api.get("/v1/capabilities").json()
    auto = caps["autoProfiles"]
    assert auto["state"] == "ready" and auto["profileIds"] == ["qidi-q2", "qidi-q2-0.6"]
    assert auto["vendorVersion"] == "99.0.0.1" and len(auto["sourceSha256"]) == 64
    assert "root" not in auto  # caminhos locais não vazam
    by_id = {p["id"]: p for p in caps["profiles"]}
    assert by_id["qidi-q2"]["source"] == "user"  # write_profile() do conftest
    assert by_id["qidi-q2-0.6"]["source"] == "auto-orca"
    assert by_id["qidi-q2-0.6"]["usable"] is True


def test_capabilities_expose_presets_and_quality(make_api, settings, fake_orca):
    import shutil

    shutil.rmtree(settings.profiles_dir / "qidi-q2")
    api = make_api(orca_binary=str(fake_orca), orca_version="2.4.2")
    caps = api.get("/v1/capabilities").json()
    q2 = next(p for p in caps["profiles"] if p["id"] == "qidi-q2")
    assert q2["source"] == "auto-orca" and q2["usable"] and q2["defaultBedType"] == "Textured PEI Plate"
    assert q2["nozzleDiameterMm"] == 0.4
    assert q2["defaultProcess"] == "0.20mm Standard @Qidi Q2"
    assert q2["qualityPresets"]["strong"] == "0.20mm Strength @Qidi Q2 (QIWI)"
    presets = {(p["kind"], p["name"]): p for p in q2["presets"]}
    std = presets[("process", "0.20mm Standard @Qidi Q2")]
    assert std["layerHeightMm"] == 0.2 and std["isDefault"] is True and std["supportsEnabled"] is False
    assert presets[("process", "0.20mm Strength @Qidi Q2 (QIWI)")]["derived"] is True
    petg = presets[("filament", "Generic PETG @Qidi Q2 0.4 nozzle")]
    assert petg["filamentType"] == "PETG" and petg["filamentVendor"] == "QIDI"
    assert petg["nozzleTempRange"] == {"min": 190.0, "max": 270.0}
    assert petg["nozzleTemp"] == 245.0 and petg["bedTemp"] == 80.0
    assert len(petg["sha256"]) == 64
    assert presets[("machine", "Qidi Q2 0.4 nozzle")]["nozzleDiameterMm"] == 0.4

    # slice usando o atalho de qualidade
    r = api.post_slice(binary_stl(), preset={"quality": "strong"})
    assert r.status_code == 202, r.text
    body = api.wait(r.json()["id"])
    assert body["profile"]["process"]["name"] == "0.20mm Strength @Qidi Q2 (QIWI)"
    assert body["profile"]["source"] == "auto-orca"
    bad = api.post_slice(binary_stl(13), preset={"quality": "strong", "process": "0.12mm Fine @Qidi Q2"})
    assert bad.status_code == 422 and bad.json()["error"]["code"] == "MANIFEST_INVALID"
    bad = api.post_slice(binary_stl(13), preset={"quality": "turbo"})
    assert bad.status_code == 422 and bad.json()["error"]["code"] == "MANIFEST_INVALID"


def test_quality_unavailable_is_reported(api):
    r = api.post_slice(binary_stl(), man=manifest(preset={"quality": "strong"}))
    assert r.status_code == 422
    assert r.json()["error"]["code"] == "QUALITY_PRESET_UNAVAILABLE"


def test_auto_profiles_disabled_and_unavailable(make_api):
    caps = make_api(auto_profiles=False).get("/v1/capabilities").json()
    assert caps["autoProfiles"]["state"] == "disabled" and caps["autoProfiles"]["enabled"] is False
    caps = make_api(orca_binary="/nonexistent/orca").get("/v1/capabilities").json()
    assert caps["autoProfiles"]["state"] == "unavailable"
    assert [p["id"] for p in caps["profiles"]] == ["qidi-q2"]


def test_detect_version_does_not_write_into_cwd(fake_orca, tmp_path, monkeypatch):
    fake_orca.write_text("#!/bin/sh\necho '{}' > result.json\necho 'OrcaSlicer-2.4.2:'\n")
    monkeypatch.chdir(tmp_path)
    assert detect_orca_version(str(fake_orca)) == "2.4.2"
    assert not (tmp_path / "result.json").exists()
