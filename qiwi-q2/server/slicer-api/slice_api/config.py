"""Runtime settings, read from environment variables (prefix ``QIWI_SLICER_``)."""

from __future__ import annotations

import os
from dataclasses import dataclass, field, replace
from pathlib import Path

ENV_PREFIX = "QIWI_SLICER_"
MIB = 1024 * 1024

LOOPBACK_HOSTS = frozenset({"127.0.0.1", "::1", "localhost"})


def _env(name: str, default: str | None = None) -> str | None:
    value = os.environ.get(ENV_PREFIX + name)
    if value is None or value.strip() == "":
        return default
    return value.strip()


def _env_int(name: str, default: int, minimum: int = 0) -> int:
    raw = _env(name)
    if raw is None:
        return default
    try:
        value = int(raw)
    except ValueError as exc:
        raise ValueError(f"{ENV_PREFIX}{name} must be an integer, got {raw!r}") from exc
    if value < minimum:
        raise ValueError(f"{ENV_PREFIX}{name} must be >= {minimum}, got {value}")
    return value


def _env_float(name: str, default: float) -> float:
    raw = _env(name)
    if raw is None:
        return default
    try:
        return float(raw)
    except ValueError as exc:
        raise ValueError(f"{ENV_PREFIX}{name} must be a number, got {raw!r}") from exc


def _env_bool(name: str, default: bool) -> bool:
    raw = _env(name)
    if raw is None:
        return default
    return raw.lower() in {"1", "true", "yes", "on"}


def default_data_dir() -> Path:
    return Path.home() / ".qiwi-slicer"


@dataclass(frozen=True)
class Settings:
    data_dir: Path = field(default_factory=default_data_dir)
    profiles_dir: Path = field(default_factory=lambda: Path("profiles"))

    # Engine selection: "orca" (real) or "fake" (tests / demos, always isMock=true).
    engine: str = "orca"
    orca_binary: str = "orca-slicer"
    # Declared version of the pinned OrcaSlicer binary (set by the Dockerfile ARG).
    orca_version: str | None = None
    # --arrange value passed to Orca for STL inputs; None = do not pass the flag.
    orca_arrange_stl: int | None = 1
    # Pasta resources/profiles do Orca (None = descobrir a partir do binário).
    orca_resources_dir: Path | None = None
    # Gera perfis QIDI Q2 a partir dos perfis Qidi embutidos no Orca (slice_api/autoprofile.py).
    auto_profiles: bool = True

    # Upload limits.
    max_upload_bytes: int = 200 * MIB
    max_3mf_uncompressed_bytes: int = 1024 * MIB
    max_3mf_entries: int = 10_000
    max_compression_ratio: int = 200
    max_stl_triangles: int = 20_000_000

    # Queue / jobs.
    workers: int = 1
    max_queued_jobs: int = 16
    job_timeout_s: int = 900
    job_ttl_s: int = 3600
    cleanup_interval_s: int = 60

    # G-code validation: accepted values of "; printer_model = ..." in the output.
    # QIDI Studio profiles use "Q2"; OrcaSlicer's bundled Qidi profiles use "Qidi Q2".
    expected_printer_models: tuple[str, ...] = ("Q2", "Qidi Q2")

    # Pairing.
    pairing_ttl_s: int = 300
    # Código curto digitável (ex.: ABCD-EFGH): validade padrão 10 min, uso único.
    pairing_code_ttl_s: int = 600
    # URL que o celular usa (ex.: http://192.168.0.10:8787). None = detectar IPs da LAN.
    public_url: str | None = None

    # Descoberta na LAN (mDNS/zeroconf, _qiwi-slicer._tcp). None = ligado só com bind na LAN.
    mdns: bool | None = None

    # Fake engine (tests only).
    fake_delay_s: float = 0.0

    def __post_init__(self) -> None:
        # Caminhos absolutos: o Orca roda com cwd = pasta do job e quebra com caminhos relativos.
        for name in ("data_dir", "profiles_dir", "orca_resources_dir"):
            value = getattr(self, name)
            if value is not None and not value.is_absolute():
                object.__setattr__(self, name, value.absolute())

    @property
    def jobs_dir(self) -> Path:
        return self.data_dir / "jobs"

    @property
    def token_file(self) -> Path:
        return self.data_dir / "token"

    @property
    def pairing_file(self) -> Path:
        return self.data_dir / "pairing.json"

    @property
    def auto_profiles_dir(self) -> Path:
        return self.data_dir / "auto-profiles"

    def with_overrides(self, **kwargs: object) -> Settings:
        return replace(self, **kwargs)  # type: ignore[arg-type]

    @classmethod
    def from_env(cls) -> Settings:
        data_dir = _env("DATA_DIR")
        profiles_dir = _env("PROFILES_DIR")
        arrange_raw = _env("ORCA_ARRANGE_STL", "1")
        models = _env("EXPECTED_PRINTER_MODELS")
        engine = (_env("ENGINE", "orca") or "orca").lower()
        resources = _env("ORCA_RESOURCES_DIR")
        mdns_raw = _env("MDNS")
        if engine not in {"orca", "fake"}:
            raise ValueError(f"{ENV_PREFIX}ENGINE must be 'orca' or 'fake', got {engine!r}")
        return cls(
            data_dir=Path(data_dir).expanduser() if data_dir else default_data_dir(),
            profiles_dir=Path(profiles_dir).expanduser() if profiles_dir else Path("profiles"),
            engine=engine,
            orca_binary=_env("ORCA_BINARY", "orca-slicer") or "orca-slicer",
            orca_version=_env("ORCA_VERSION"),
            orca_arrange_stl=None if arrange_raw in {None, "none", "off"} else int(arrange_raw),
            orca_resources_dir=Path(resources).expanduser() if resources else None,
            auto_profiles=_env_bool("AUTO_PROFILES", True),
            max_upload_bytes=_env_int("MAX_UPLOAD_MB", 200, minimum=1) * MIB,
            max_3mf_uncompressed_bytes=_env_int("MAX_3MF_UNCOMPRESSED_MB", 1024, minimum=1) * MIB,
            max_3mf_entries=_env_int("MAX_3MF_ENTRIES", 10_000, minimum=1),
            max_compression_ratio=_env_int("MAX_COMPRESSION_RATIO", 200, minimum=2),
            max_stl_triangles=_env_int("MAX_STL_TRIANGLES", 20_000_000, minimum=1),
            workers=_env_int("WORKERS", 1, minimum=1),
            max_queued_jobs=_env_int("MAX_QUEUED_JOBS", 16, minimum=1),
            job_timeout_s=_env_int("JOB_TIMEOUT_S", 900, minimum=5),
            job_ttl_s=_env_int("JOB_TTL_S", 3600, minimum=60),
            cleanup_interval_s=_env_int("CLEANUP_INTERVAL_S", 60, minimum=1),
            expected_printer_models=tuple(m.strip() for m in models.split(",") if m.strip())
            if models
            else ("Q2", "Qidi Q2"),
            pairing_ttl_s=_env_int("PAIRING_TTL_S", 300, minimum=30),
            pairing_code_ttl_s=_env_int("PAIRING_CODE_TTL_S", 600, minimum=60),
            public_url=_env("PUBLIC_URL"),
            mdns=None if mdns_raw is None else mdns_raw.lower() in {"1", "true", "yes", "on"},
            fake_delay_s=_env_float("FAKE_DELAY_S", 0.0),
        )


def lan_allowed_from_env() -> bool:
    return _env_bool("ALLOW_LAN", False)
