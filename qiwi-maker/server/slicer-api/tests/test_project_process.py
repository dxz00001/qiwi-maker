import json

import pytest
from conftest import make_3mf, manifest
from slice_api.engines import FakeEngineRunner, OrcaCliRunner
from slice_api.project_process import project_process_overrides


class CapturingEngine(FakeEngineRunner):
    request = None

    async def run(self, request, progress):
        self.request = request
        return await super().run(request, progress)


def test_project_process_reaches_staged_profile_without_foreign_machine_macros(make_api):
    engine = CapturingEngine()
    api = make_api(engine=engine)
    source = {"printer_model": "Bambu Lab X1 Carbon", "layer_height": "0.16", "wall_loops": "7",
              "sparse_infill_density": "22%", "sparse_infill_pattern": "gyroid",
              "machine_start_gcode": "M112", "nozzle_temperature": ["999"]}
    data = make_3mf({"Metadata/project_settings.config": json.dumps(source).encode()})
    response = api.post_slice(data, filename="model.3mf", preserveProjectProcess=True)
    assert response.status_code == 202, response.text
    result = api.wait(response.json()["id"])
    assert result["state"] == "completed"
    assert not any("NÃO são herdados" in warning for warning in result["warnings"])
    request = engine.request
    assert dict(request.process_overrides) == {"layer_height": "0.16", "wall_loops": "7", "sparse_infill_density": "22%", "sparse_infill_pattern": "gyroid"}
    machine, process, filaments = OrcaCliRunner("not-executed", "test").stage_profiles(request)
    assert machine.read_bytes() == request.preset.machine.path.read_bytes()
    assert json.loads(process.read_text())["layer_height"] == "0.16"
    assert json.loads(process.read_text())["wall_loops"] == "7"
    assert "M112" not in machine.read_text() + process.read_text()
    assert filaments[0].read_bytes() == request.preset.filaments[0].path.read_bytes()


def test_old_manifest_keeps_its_existing_preset_behavior(make_api):
    engine = CapturingEngine()
    api = make_api(engine=engine)
    data = make_3mf({"Metadata/project_settings.config": b'{"layer_height":"0.08"}'})
    response = api.post_slice(data, filename="model.3mf")
    assert response.status_code == 202
    api.wait(response.json()["id"])
    assert dict(engine.request.process_overrides) == {}


def test_explicit_support_choice_wins_over_original_support(make_api):
    engine = CapturingEngine()
    api = make_api(engine=engine)
    data = make_3mf({"Metadata/project_settings.config": b'{"layer_height":"0.24","enable_support":"1"}'})
    response = api.post_slice(data, filename="model.3mf", preserveProjectProcess=True, supports="off")
    assert response.status_code == 202
    api.wait(response.json()["id"])
    assert dict(engine.request.process_overrides) == {"layer_height": "0.24", "enable_support": "0"}


def test_prusa_percent_first_layer_is_preserved(make_api):
    engine = CapturingEngine()
    api = make_api(engine=engine)
    data = make_3mf({"Metadata/Slic3r_PE.config": b'; layer_height = 0.16\n; first_layer_height = 125%\n; perimeters = 4\n; fill_density = 35%\n'})
    response = api.post_slice(data, filename="project.3mf", preserveProjectProcess=True)
    assert response.status_code == 202
    result = api.wait(response.json()["id"])
    assert not any("sem configurações de projeto" in warning for warning in result["warnings"])
    assert dict(engine.request.process_overrides) == {"layer_height": "0.16", "initial_layer_print_height": "0.2", "wall_loops": "4", "sparse_infill_density": "35%"}


@pytest.mark.parametrize("settings", [{"layer_height": "NaN"}, {"layer_height": "0.6"}, {"wall_loops": "1000"},
    {"wall_loops": "2.5"}, {"sparse_infill_density": "101%"}, {"sparse_infill_pattern": {}}, {"enable_support": "maybe"},
    {"top_shell_thickness": "21"}, {"bottom_shell_thickness": "NaN"}])
def test_unrepresentable_settings_fail_explicitly(settings):
    with pytest.raises(ValueError):
        project_process_overrides(settings)


def test_preservation_cannot_be_combined_with_replacement_quality(api):
    response = api.post_slice(make_3mf(), filename="model.3mf", preserveProjectProcess=True, preset={"process": "Test 0.20mm"})
    assert response.status_code == 422
    assert response.json()["error"]["code"] == "PROJECT_PROCESS_CONFLICT"
