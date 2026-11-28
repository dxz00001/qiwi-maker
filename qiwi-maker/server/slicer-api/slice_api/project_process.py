"""Bounded portable process intent; never import machine, temperatures or G-code macros."""

import math


def project_process_overrides(source: dict) -> dict[str, str]:
    ranges = {
        "layer_height": (0.04, 0.32), "initial_layer_print_height": (0.04, 0.40),
        "wall_loops": (1, 20), "top_shell_layers": (0, 50), "bottom_shell_layers": (0, 50),
        "top_shell_thickness": (0, 20), "bottom_shell_thickness": (0, 20),
        "sparse_infill_density": (0, 100),
    }
    integers = {"wall_loops", "top_shell_layers", "bottom_shell_layers"}
    out = {}
    for key, bounds in ranges.items():
        raw = source.get(key)
        if isinstance(raw, list):
            raw = raw[0] if raw else None
        if raw is None or raw == "":
            continue
        try:
            value = float(str(raw).strip().removesuffix("%").replace(",", "."))
        except (TypeError, ValueError):
            raise ValueError(key) from None
        if not math.isfinite(value) or not bounds[0] <= value <= bounds[1] or (key in integers and not value.is_integer()):
            raise ValueError(key)
        out[key] = format(value, ".15g") + ("%" if key == "sparse_infill_density" else "")
    support = source.get("enable_support")
    if isinstance(support, list):
        support = support[0] if support else None
    if support is not None:
        if str(support).lower() not in {"0", "1", "true", "false"}:
            raise ValueError("enable_support")
        out["enable_support"] = "1" if str(support).lower() in {"1", "true"} else "0"
    pattern = source.get("sparse_infill_pattern")
    if isinstance(pattern, list):
        pattern = pattern[0] if pattern else None
    if pattern is not None:
        if not isinstance(pattern, str) or pattern not in {"grid", "gyroid", "cubic", "adaptivecubic", "supportcubic", "triangles", "trihexagon", "honeycomb", "3dhoneycomb", "rectilinear", "line", "concentric", "lightning", "crosshatch"}:
            raise ValueError("sparse_infill_pattern")
        out["sparse_infill_pattern"] = pattern
    return out
