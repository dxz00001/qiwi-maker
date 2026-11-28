from __future__ import annotations

import hashlib
import logging
import os
import stat
import uuid

from conftest import ASCII_STL, binary_stl, make_3mf, manifest, write_profile

from slice_api.engines import FakeEngineRunner, OrcaCliRunner

# ----------------------------------------------------------------------------- auth


def test_healthz_is_public_and_minimal(api):
    r = api.client.get("/healthz")
    assert r.status_code == 200
    assert r.json() == {"status": "ok", "apiVersion": "v1"}


def test_auth_required_everywhere(api):
    some_id = str(uuid.uuid4())
    for method, path in [
        ("GET", "/v1/capabilities"),
        ("GET", f"/v1/slices/{some_id}"),
        ("DELETE", f"/v1/slices/{some_id}"),
        ("GET", f"/v1/artifacts/{some_id}"),
        ("POST", "/v1/slices"),
    ]:
        r = api.client.request(method, path)
        assert r.status_code == 401, (method, path)
        assert r.headers["www-authenticate"] == "Bearer"
        assert r.json()["error"]["code"] == "UNAUTHORIZED"
        r = api.client.request(method, path, headers={"Authorization": "Bearer qs_wrong-token-value-123456"})
        assert r.status_code == 401
        r = api.client.request(method, path, headers={"Authorization": f"Basic {api.token}"})
        assert r.status_code == 401


def test_unauthenticated_upload_rejected_before_body(api):
    r = api.client.post(
        "/v1/slices",
        files={"file": ("cube.stl", b"x" * (3 * 1024 * 1024))},
        data={"manifest": manifest()},
    )
    assert r.status_code == 401
    assert not any(api.settings.jobs_dir.iterdir())


def test_token_file_is_private(api):
    mode = stat.S_IMODE(os.stat(api.settings.token_file).st_mode)
    assert mode == 0o600
    assert api.token.startswith("qs_") and len(api.token) > 40


def test_token_never_logged(make_api, caplog):
    caplog.set_level(logging.DEBUG)
    api = make_api()
    r = api.post_slice(binary_stl())
    api.wait(r.json()["id"])
    api.get("/v1/capabilities")
    assert api.token not in caplog.text


# ----------------------------------------------------------------------------- happy path


def test_valid_binary_stl_completes_with_fake_engine(api):
    data = binary_stl()
    r = api.post_slice(data, filename="../../etc/passwd.stl")
    assert r.status_code == 202, r.text
    body = r.json()
    job_id = body["id"]
    assert uuid.UUID(job_id)
    assert r.headers["location"] == f"/v1/slices/{job_id}"
    assert body["state"] in {"queued", "running", "completed"}
    assert body["sentToPrinter"] is False
    assert body["input"]["sha256"] == hashlib.sha256(data).hexdigest()
    assert body["input"]["triangles"] == 12
    assert body["input"]["originalName"] == "passwd.stl"

    done = api.wait(job_id)
    assert done["state"] == "completed", done
    assert done["progress"] == 1.0
    assert done["engine"] == {"id": "qiwi-fake", "version": "0.0.0-mock", "isMock": True}
    assert done["profile"]["validated"] is False
    assert len(done["artifacts"]) == 1
    art = done["artifacts"][0]
    assert art["plateId"] == 1 and art["isMock"] is True
    validation = art["validation"]
    assert validation["ok"] is False and validation["staticCheckOnly"] is True
    assert "MOCK_ARTIFACT" in {i["code"] for i in validation["issues"]}

    # Stored only under the UUID dir, never under the client name.
    job_dir = api.settings.jobs_dir / job_id
    assert (job_dir / "input.stl").read_bytes() == data
    assert not (api.settings.data_dir.parent / "etc").exists()

    dl = api.get(art["url"])
    assert dl.status_code == 200
    digest = hashlib.sha256(dl.content).hexdigest()
    assert dl.headers["x-content-sha256"] == digest == art["sha256"]
    assert dl.headers["x-qiwi-mock"] == "true"
    assert dl.headers["cache-control"] == "no-store"
    assert "MOCK-NAO-IMPRIMIR" in dl.headers["content-disposition"]
    assert "; QIWI MOCK — NAO IMPRIMIR" in dl.content.decode("utf-8")


def test_ascii_stl_accepted(api):
    r = api.post_slice(ASCII_STL, filename="cube.STL")
    assert r.status_code == 202, r.text
    assert api.wait(r.json()["id"])["state"] == "completed"


def test_valid_3mf_accepted_with_foreign_printer_warning(api):
    data = make_3mf({"Metadata/project_settings.config": b'{"printer_model": "Bambu Lab X1 Carbon"}'})
    r = api.post_slice(data, filename="leaper.3mf", plateIds=[1, 2])
    assert r.status_code == 202, r.text
    body = api.wait(r.json()["id"])
    assert body["state"] == "completed"
    assert body["input"]["sourcePrinterModel"] == "Bambu Lab X1 Carbon"
    assert any("Bambu Lab X1 Carbon" in w for w in body["warnings"])
    assert sorted(a["plateId"] for a in body["artifacts"]) == [1, 2]


# ----------------------------------------------------------------------------- idempotency


def test_idempotency_replay_and_conflict(api):
    man = manifest(idempotencyKey="phone-abc-123")
    first = api.post_slice(binary_stl(), man=man)
    assert first.status_code == 202
    again = api.post_slice(binary_stl(), man=man)
    assert again.status_code == 200
    assert again.headers["idempotent-replayed"] == "true"
    assert again.json()["id"] == first.json()["id"]
    assert len(list(api.settings.jobs_dir.iterdir())) == 1

    conflict = api.post_slice(binary_stl(24), man=man)
    assert conflict.status_code == 409
    assert conflict.json()["error"]["code"] == "IDEMPOTENCY_CONFLICT"
    assert len(list(api.settings.jobs_dir.iterdir())) == 1


# ----------------------------------------------------------------------------- cancel / delete


def test_cancel_running_job_deletes_files(make_api):
    api = make_api(FakeEngineRunner(delay_s=5.0))
    r = api.post_slice(binary_stl())
    job_id = r.json()["id"]
    api.wait(job_id, {"running"})
    d = api.delete(f"/v1/slices/{job_id}")
    assert d.status_code == 200
    assert d.json()["state"] == "cancelled"
    assert d.json()["deleted"] is True
    assert not (api.settings.jobs_dir / job_id).exists()
    after = api.get(f"/v1/slices/{job_id}").json()
    assert after["state"] == "cancelled" and after["artifacts"] == []


def test_cancel_queued_job(make_api):
    api = make_api(FakeEngineRunner(delay_s=5.0))
    first = api.post_slice(binary_stl()).json()["id"]
    second = api.post_slice(binary_stl(13)).json()["id"]
    assert api.get(f"/v1/slices/{second}").json()["state"] == "queued"
    assert api.delete(f"/v1/slices/{second}").json()["state"] == "cancelled"
    api.delete(f"/v1/slices/{first}")


def test_delete_completed_removes_artifact(api):
    job_id = api.post_slice(binary_stl()).json()["id"]
    url = api.wait(job_id)["artifacts"][0]["url"]
    d = api.delete(f"/v1/slices/{job_id}")
    assert d.status_code == 200 and d.json()["state"] == "completed" and d.json()["deleted"]
    assert api.get(url).status_code == 404


def test_unknown_job_and_invalid_id(api):
    assert api.get(f"/v1/slices/{uuid.uuid4()}").status_code == 404
    assert api.get("/v1/slices/..%2F..%2Fetc").status_code in (404, 422)
    assert api.delete(f"/v1/slices/{uuid.uuid4()}").status_code == 404


def test_queue_full_returns_503(make_api):
    api = make_api(FakeEngineRunner(delay_s=5.0), max_queued_jobs=1)
    first = api.post_slice(binary_stl()).json()["id"]
    r = api.post_slice(binary_stl(13))
    assert r.status_code == 503
    assert r.json()["error"]["code"] == "QUEUE_FULL"
    api.delete(f"/v1/slices/{first}")


def test_engine_failure_reported(make_api):
    api = make_api(FakeEngineRunner(fail_code="ORCA_SLICING_ERROR"))
    body = api.wait(api.post_slice(binary_stl()).json()["id"])
    assert body["state"] == "failed"
    assert body["error"]["code"] == "ORCA_SLICING_ERROR"
    assert body["artifacts"] == []


# ----------------------------------------------------------------------------- rejections


def test_upload_too_large_rejected(api):
    big = binary_stl(30_000)  # ~1.5 MB > 1 MB limit
    r = api.post_slice(big)
    assert r.status_code == 413
    assert r.json()["error"]["code"] == "UPLOAD_TOO_LARGE"
    assert not any(api.settings.jobs_dir.iterdir())


def test_upload_slightly_over_limit_caught_while_streaming(make_api):
    api = make_api(max_upload_bytes=600 * 1024)
    r = api.post_slice(binary_stl(13_000))  # ~650 KB: passes body cap, fails file cap
    assert r.status_code == 413
    assert not any(api.settings.jobs_dir.iterdir())


def test_zip_bomb_ratio_rejected(api):
    bomb = make_3mf({"3D/huge.bin": b"\x00" * (5 * 1024 * 1024)})
    assert len(bomb) < 100_000
    r = api.post_slice(bomb, filename="bomb.3mf")
    assert r.status_code == 413
    assert r.json()["error"]["code"] == "ZIP_BOMB"
    assert not any(api.settings.jobs_dir.iterdir())


def test_zip_total_uncompressed_limit(make_api):
    api = make_api(max_3mf_uncompressed_bytes=512 * 1024)
    data = make_3mf({f"Metadata/r{i}.bin": os.urandom(200 * 1024) for i in range(4)})
    assert len(data) < 1024 * 1024
    r = api.post_slice(data, filename="big.3mf")
    assert r.status_code == 413
    assert r.json()["error"]["code"] == "ZIP_BOMB"


def test_zip_path_traversal_rejected(api):
    for evil in ["../evil.txt", "/abs/evil.txt", "3D/../../evil.model", "C:/win.txt", "a\\b.txt"]:
        r = api.post_slice(make_3mf({evil: b"x"}), filename="evil.3mf")
        assert r.status_code == 422, evil
        assert r.json()["error"]["code"] == "ZIP_PATH_TRAVERSAL", evil
    assert not any(api.settings.jobs_dir.iterdir())


def test_fake_extensions_rejected(api):
    png = b"\x89PNG\r\n\x1a\n" + b"\x00" * 200
    cases = [
        (png, "model.stl", 422, "CONTENT_MISMATCH"),
        (make_3mf(), "model.stl", 422, "CONTENT_MISMATCH"),
        (binary_stl(), "model.3mf", 422, "CONTENT_MISMATCH"),
        (b"PK\x03\x04garbage" * 10, "model.3mf", 422, "CONTENT_MISMATCH"),
        (make_3mf(model=False), "model.3mf", 422, "NOT_3MF"),
        (binary_stl(), "model.exe", 415, "UNSUPPORTED_EXTENSION"),
        (binary_stl(), "model.stl.exe", 415, "UNSUPPORTED_EXTENSION"),
        (binary_stl()[:-10], "trunc.stl", 422, "CONTENT_MISMATCH"),
        (b"", "empty.stl", 422, "EMPTY_FILE"),
    ]
    for data, name, status, code in cases:
        r = api.post_slice(data, filename=name)
        assert r.status_code == status, (name, r.text)
        assert r.json()["error"]["code"] == code, (name, r.text)
    assert not any(api.settings.jobs_dir.iterdir())


def test_manifest_rules(api):
    cases = [
        (manifest(consent=False), "CONSENT_REQUIRED"),
        (manifest(targetPrinter="bambu-x1c"), "MANIFEST_INVALID"),
        (manifest(unknownField=1), "MANIFEST_INVALID"),
        (manifest(idempotencyKey="short"), "MANIFEST_INVALID"),
        (manifest(plateIds=[1, 1]), "MANIFEST_INVALID"),
        (manifest(profileId="../etc"), "MANIFEST_INVALID"),
        ("not json", "MANIFEST_INVALID"),
        (manifest(requiredFeatures=["multicolor-qidi-box"]), "FEATURES_UNSUPPORTED"),
        (manifest(requiredFeatures=["multi-filament-presets"]), "FEATURES_UNSUPPORTED"),
        (manifest(plateIds=[2]), "PLATE_NOT_FOUND"),
        (manifest(engineVersion="9.9.9"), "ENGINE_VERSION_MISMATCH"),
        (manifest(preset={"process": "Nope"}), "PRESET_NOT_FOUND"),
    ]
    for man, code in cases:
        r = api.post_slice(binary_stl(), man=man)
        assert r.status_code in (409, 422), (code, r.text)
        assert r.json()["error"]["code"] == code, r.text
    r = api.post_slice(binary_stl(), man=manifest(profileId="not-mounted"))
    assert r.status_code == 404 and r.json()["error"]["code"] == "PROFILE_NOT_FOUND"
    ok = api.post_slice(binary_stl(), man=manifest(requiredFeatures=["stl-input", "gcode-static-check"]))
    assert ok.status_code == 202
    assert not [p for p in api.settings.jobs_dir.iterdir() if p.name != ok.json()["id"]]


def test_multipart_required(api):
    r = api.client.post("/v1/slices", headers=api.headers, json={"x": 1})
    assert r.status_code == 415
    r = api.client.post("/v1/slices", headers=api.headers, data={"manifest": manifest()})
    assert r.status_code == 415  # urlencoded, not multipart
    r = api.client.post("/v1/slices", headers=api.headers, files={"manifest": (None, manifest())})
    assert r.status_code == 422 and r.json()["error"]["code"] == "FILE_MISSING"


def test_incompatible_qidi_studio_preset_rejected(make_api, settings):
    write_profile(settings.profiles_dir, "qidi-q2-studio", tree_support_wall_count="-1")
    api = make_api()
    r = api.post_slice(binary_stl(), man=manifest(profileId="qidi-q2-studio"))
    assert r.status_code == 422
    assert r.json()["error"]["code"] == "PRESET_INVALID"
    assert "tree_support_wall_count" in str(r.json()["error"]["detail"])


def test_wrong_printer_profile_rejected(make_api, settings):
    write_profile(settings.profiles_dir, "other", printer_model="Bambu Lab X1 Carbon")
    api = make_api()
    r = api.post_slice(binary_stl(), man=manifest(profileId="other"))
    assert r.status_code == 422
    assert r.json()["error"]["code"] in {"PROFILE_INVALID", "PRESET_INVALID"}


# ----------------------------------------------------------------------------- artifacts


def test_artifact_integrity_checked(api):
    job_id = api.post_slice(binary_stl()).json()["id"]
    art = api.wait(job_id)["artifacts"][0]
    path = api.settings.jobs_dir / job_id / "output" / "plate_1.gcode"
    path.write_text(path.read_text() + "G1 X999\n")
    r = api.get(art["url"])
    assert r.status_code == 500
    assert r.json()["error"]["code"] == "ARTIFACT_INTEGRITY"


def test_ttl_cleanup_purges_jobs(api):
    job_id = api.post_slice(binary_stl()).json()["id"]
    url = api.wait(job_id)["artifacts"][0]["url"]
    manager = api.client.app.state.manager
    assert manager.purge_expired(now=10**12) == 1
    assert api.get(f"/v1/slices/{job_id}").status_code == 404
    assert api.get(url).status_code == 404
    assert not (api.settings.jobs_dir / job_id).exists()


def test_restart_recovers_completed_jobs(make_api):
    api = make_api()
    job_id = api.post_slice(binary_stl()).json()["id"]
    sha = api.wait(job_id)["artifacts"][0]["sha256"]
    api.client.__exit__(None, None, None)
    api2 = make_api()
    body = api2.get(f"/v1/slices/{job_id}").json()
    assert body["state"] == "completed"
    assert api2.get(body["artifacts"][0]["url"]).headers["x-content-sha256"] == sha


# ----------------------------------------------------------------------------- capabilities


def test_capabilities_are_honest_with_fake_engine(api):
    caps = api.get("/v1/capabilities").json()
    assert caps["apiVersion"] == "v1"
    assert caps["engine"]["isMock"] is True
    assert caps["engine"]["flagsVerifiedFor"] is None
    assert caps["validatedProfiles"] == []
    assert caps["parityWithQidiStudio"] == "unverified"
    assert caps["sendsToPrinter"] is False
    assert caps["inputFormats"] == ["stl", "3mf"]
    assert caps["limits"]["maxUploadBytes"] == api.settings.max_upload_bytes
    assert caps["limits"]["maxConcurrentJobs"] == 1
    statuses = {f["id"]: f["status"] for f in caps["features"]}
    assert statuses["multicolor-qidi-box"] == "unsupported"
    assert statuses["painted-supports"] == "implemented"
    assert statuses["multi-filament-presets"] == "unsupported"
    assert statuses["preview-thumbnails"] == "implemented" and statuses["auto-profiles"] == "implemented"
    (profile,) = caps["profiles"]
    assert profile["id"] == "qidi-q2" and profile["usable"] is True and profile["validated"] is False
    assert any("MOTOR FALSO" in n for n in caps["notes"])


def test_capabilities_orca_without_binary(make_api):
    api = make_api(OrcaCliRunner(binary="/nonexistent/orca-slicer", version=None))
    caps = api.get("/v1/capabilities").json()
    assert caps["engine"]["id"] == "orcaslicer-cli"
    assert caps["engine"]["isMock"] is False
    assert caps["engine"]["available"] is False
    assert caps["engine"]["version"] is None
    assert caps["validatedProfiles"] == []
    body = api.wait(api.post_slice(binary_stl()).json()["id"])
    assert body["state"] == "failed" and body["error"]["code"] == "ENGINE_UNAVAILABLE"


def test_bed_type_default_and_override(make_api, settings):
    api = make_api()
    body = api.wait(api.post_slice(binary_stl()).json()["id"])
    assert body["profile"]["bedType"] is None
    assert any("Cool Plate" in w for w in body["warnings"])

    (settings.profiles_dir / "qidi-q2" / "qiwi-profile.json").write_text('{"defaultBedType": "Textured PEI Plate"}')
    body = api.wait(api.post_slice(binary_stl(13)).json()["id"])
    assert body["profile"]["bedType"] == "Textured PEI Plate"
    assert body["artifacts"][0]["validation"]["bedType"] == "Textured PEI Plate"
    caps = api.get("/v1/capabilities").json()
    assert caps["profiles"][0]["defaultBedType"] == "Textured PEI Plate"

    body = api.wait(api.post_slice(binary_stl(14), bedType="Cool Plate").json()["id"])
    assert body["profile"]["bedType"] == "Cool Plate"
    bad = api.post_slice(binary_stl(15), bedType="Glass")
    assert bad.status_code == 422 and bad.json()["error"]["code"] == "MANIFEST_INVALID"


def test_chunked_body_without_length_is_capped(api):
    def body():
        yield b'--xyz\r\nContent-Disposition: form-data; name="file"; filename="big.stl"\r\n\r\n'
        for _ in range(40):
            yield b"\x00" * (64 * 1024)  # 2.5 MB total, no Content-Length header

    r = api.client.post(
        "/v1/slices",
        headers={**api.headers, "Content-Type": "multipart/form-data; boundary=xyz"},
        content=body(),
    )
    assert r.status_code == 413
    assert r.json()["error"]["code"] == "UPLOAD_TOO_LARGE"
    assert not any(api.settings.jobs_dir.iterdir())
