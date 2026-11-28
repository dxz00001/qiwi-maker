"""Job store + asyncio queue with a bounded number of workers.

- Jobs live under ``<data_dir>/jobs/<uuid4>/`` (never under a client name).
- Idempotency: same ``idempotencyKey`` + same file/manifest -> same job;
  same key + different content -> conflict.
- TTL cleanup removes finished jobs and their files.
- On restart, finished jobs are reloaded from ``job.json``; jobs that were
  queued/running are marked failed (``SERVER_RESTARTED``).
"""

from __future__ import annotations

import asyncio
import contextlib
import hashlib
import json
import logging
import os
import shutil
import time
import uuid
from dataclasses import asdict, dataclass, field
from datetime import UTC, datetime
from pathlib import Path

from .config import Settings
from .engines.base import EngineError, EngineRequest, EngineRunner
from .gcode_check import check_gcode, png_size
from .profiles import VALIDATED_PROFILES, ResolvedPreset
from .threemf import make_single_color
from .thumbnails import thumbnail_from_3mf

log = logging.getLogger("slice_api.jobs")

ACTIVE_STATES = ("queued", "running")
FINAL_STATES = ("cancelled", "failed", "completed")


class JobConflict(Exception):
    pass


class QueueFull(Exception):
    pass


def iso(ts: float | None) -> str | None:
    if ts is None:
        return None
    return datetime.fromtimestamp(ts, tz=UTC).isoformat().replace("+00:00", "Z")


def request_fingerprint(file_sha256: str, manifest: dict) -> str:
    body = {k: v for k, v in manifest.items() if k != "idempotencyKey"}
    canonical = json.dumps({"file": file_sha256, "manifest": body}, sort_keys=True, separators=(",", ":"))
    return hashlib.sha256(canonical.encode("utf-8")).hexdigest()


def is_uuid(value: str) -> bool:
    try:
        return str(uuid.UUID(value)) == value
    except ValueError:
        return False


_EMPTY_STATS = {
    "estimatedTimeSeconds": None,
    "filamentUsedG": None,
    "filamentUsedMm": None,
    "layerCount": None,
    "maxZHeightMm": None,
}


def _public_thumbnail(artifact: dict) -> dict | None:
    thumb = artifact.get("thumbnail")
    if not thumb:
        return None
    return {
        "url": f"/v1/artifacts/{artifact['id']}/thumbnail",
        "sha256": thumb["sha256"],
        "sizeBytes": thumb["sizeBytes"],
        "width": thumb["width"],
        "height": thumb["height"],
        "mediaType": "image/png",
        "source": thumb["source"],
    }


@dataclass
class Job:
    id: str
    state: str
    created_at: float
    idempotency_key: str
    fingerprint: str
    manifest: dict
    input: dict
    profile: dict
    engine: dict
    plate_ids: list[int]
    progress: float = 0.0
    started_at: float | None = None
    finished_at: float | None = None
    error: dict | None = None
    warnings: list[str] = field(default_factory=list)
    artifacts: list[dict] = field(default_factory=list)
    deleted: bool = False
    # Plano interno do motor (não exposto): filamentSlots, singleColor, processOverrides.
    plan: dict = field(default_factory=dict)

    def expires_at(self, ttl_s: int) -> float | None:
        return self.finished_at + ttl_s if self.finished_at is not None else None

    def to_status(self, ttl_s: int) -> dict:
        expires = iso(self.expires_at(ttl_s))
        return {
            "id": self.id,
            "state": self.state,
            "progress": round(self.progress, 3),
            "deleted": self.deleted,
            "createdAt": iso(self.created_at),
            "startedAt": iso(self.started_at),
            "finishedAt": iso(self.finished_at),
            "expiresAt": expires,
            "plateIds": self.plate_ids,
            "engine": self.engine,
            "profile": self.profile,
            "input": self.input,
            "warnings": self.warnings,
            "error": self.error,
            "artifacts": [
                {
                    "id": a["id"],
                    "plateId": a["plateId"],
                    "sha256": a["sha256"],
                    "sizeBytes": a["sizeBytes"],
                    "isMock": a["validation"]["isMock"],
                    "url": f"/v1/artifacts/{a['id']}",
                    "expiresAt": expires,
                    "validation": a["validation"],
                    "stats": a.get("stats") or _EMPTY_STATS,
                    "thumbnail": _public_thumbnail(a),
                }
                for a in self.artifacts
            ],
            "sentToPrinter": False,
        }


class JobManager:
    def __init__(self, settings: Settings, engine: EngineRunner) -> None:
        self.settings = settings
        self.engine = engine
        self._jobs: dict[str, Job] = {}
        self._idempotency: dict[str, str] = {}
        self._artifacts: dict[str, str] = {}  # artifact id -> job id
        self._presets: dict[str, ResolvedPreset] = {}
        self._running: dict[str, asyncio.Task] = {}
        self._queue: asyncio.Queue[str] | None = None
        self._tasks: list[asyncio.Task] = []
        self._lock = asyncio.Lock()
        self._stopping = False

    # ------------------------------------------------------------------ lifecycle

    @property
    def jobs_dir(self) -> Path:
        return self.settings.jobs_dir

    def job_dir(self, job_id: str) -> Path:
        if not is_uuid(job_id):
            raise ValueError("job id must be a UUID")
        return self.jobs_dir / job_id

    async def start(self) -> None:
        self.jobs_dir.mkdir(parents=True, exist_ok=True)
        os.chmod(self.settings.data_dir, 0o700)
        self._queue = asyncio.Queue()
        self._recover()
        self._stopping = False
        for index in range(self.settings.workers):
            self._tasks.append(asyncio.create_task(self._worker(), name=f"slice-worker-{index}"))
        self._tasks.append(asyncio.create_task(self._cleanup_loop(), name="slice-cleanup"))

    async def stop(self) -> None:
        self._stopping = True
        for task in self._tasks:
            task.cancel()
        for task in list(self._running.values()):
            task.cancel()
        await asyncio.gather(*self._tasks, *self._running.values(), return_exceptions=True)
        self._tasks.clear()

    def _recover(self) -> None:
        for path in self.jobs_dir.iterdir():
            if not path.is_dir() or path.is_symlink() or not is_uuid(path.name):
                self._remove_path(path)
                continue
            try:
                job = Job(**json.loads((path / "job.json").read_text(encoding="utf-8")))
            except (OSError, ValueError, TypeError):
                self._remove_path(path)
                continue
            if job.state in ACTIVE_STATES:
                job.state = "failed"
                job.finished_at = time.time()
                job.error = {
                    "code": "SERVER_RESTARTED",
                    "message": "o servidor reiniciou durante o job",
                    "detail": None,
                }
                job.artifacts = []
                self._persist(job)
            artifacts = []
            for artifact in job.artifacts:
                if (path / artifact["path"]).is_file():
                    artifacts.append(artifact)
                    self._artifacts[artifact["id"]] = job.id
            job.artifacts = artifacts
            self._jobs[job.id] = job
            self._idempotency[job.idempotency_key] = job.id

    # ------------------------------------------------------------------ persistence

    def _persist(self, job: Job) -> None:
        directory = self.jobs_dir / job.id
        if job.deleted or not directory.is_dir():
            return
        tmp = directory / "job.json.tmp"
        tmp.write_text(json.dumps(asdict(job), indent=1), encoding="utf-8")
        os.replace(tmp, directory / "job.json")

    @staticmethod
    def _remove_path(path: Path) -> None:
        if path.is_symlink() or path.is_file():
            with contextlib.suppress(FileNotFoundError):
                path.unlink()
        elif path.is_dir():
            shutil.rmtree(path, ignore_errors=True)

    # ------------------------------------------------------------------ queries

    def get(self, job_id: str) -> Job | None:
        return self._jobs.get(job_id)

    def active_count(self) -> int:
        return sum(1 for j in self._jobs.values() if j.state in ACTIVE_STATES)

    def find_idempotent(self, key: str, fingerprint: str) -> Job | None:
        job_id = self._idempotency.get(key)
        if job_id is None:
            return None
        job = self._jobs.get(job_id)
        if job is None:
            return None
        if job.fingerprint != fingerprint:
            raise JobConflict(key)
        return job

    def thumbnail(self, artifact_id: str) -> tuple[Job, dict, Path] | None:
        found = self.artifact(artifact_id)
        if found is None:
            return None
        job, artifact, _ = found
        thumb = artifact.get("thumbnail")
        if not thumb:
            return None
        return job, thumb, self.jobs_dir / job.id / thumb["path"]

    def artifact(self, artifact_id: str) -> tuple[Job, dict, Path] | None:
        job_id = self._artifacts.get(artifact_id)
        job = self._jobs.get(job_id) if job_id else None
        if job is None or job.deleted:
            return None
        for artifact in job.artifacts:
            if artifact["id"] == artifact_id:
                return job, artifact, self.jobs_dir / job.id / artifact["path"]
        return None

    # ------------------------------------------------------------------ commands

    async def submit(
        self,
        job_id: str,
        manifest: dict,
        fingerprint: str,
        input_info: dict,
        preset: ResolvedPreset,
        plan: dict | None = None,
    ) -> tuple[Job, bool]:
        """Register a new job whose input is already at ``<job_dir>/input.<fmt>``."""
        assert self._queue is not None, "JobManager not started"
        async with self._lock:
            key = manifest["idempotencyKey"]
            try:
                existing = self.find_idempotent(key, fingerprint)
            except JobConflict:
                self._remove_path(self.job_dir(job_id))
                raise
            if existing is not None:
                self._remove_path(self.job_dir(job_id))
                return existing, False
            if self.active_count() >= self.settings.max_queued_jobs:
                self._remove_path(self.job_dir(job_id))
                raise QueueFull()
            info = self.engine.info()
            job = Job(
                id=job_id,
                state="queued",
                created_at=time.time(),
                idempotency_key=key,
                fingerprint=fingerprint,
                manifest=manifest,
                input=input_info,
                profile={
                    "id": preset.profile_id,
                    "machine": {"name": preset.machine.name, "sha256": preset.machine.sha256},
                    "process": {"name": preset.process.name, "sha256": preset.process.sha256},
                    "filaments": [{"name": f.name, "sha256": f.sha256} for f in preset.filaments],
                    "bedType": manifest.get("bedType") or preset.default_bed_type,
                    "validated": preset.profile_id in VALIDATED_PROFILES,
                    "source": preset.source,
                    "supports": manifest.get("supports") or "profile",
                    "supportsEnabled": (plan or {}).get("supportsEnabled"),
                },
                engine={"id": info.id, "version": info.version, "isMock": info.is_mock},
                plate_ids=list(manifest.get("plateIds") or []),
                warnings=list(input_info.pop("warnings", [])),
                plan=dict(plan or {}),
            )
            if not job.profile["bedType"]:
                job.warnings.append(
                    "Tipo de placa não definido (bedType): o OrcaSlicer 2.4.2 usa 'Cool Plate', o que muda a "
                    "temperatura da mesa. Informe bedType ou defaultBedType em qiwi-profile.json."
                )
            if info.is_mock:
                job.warnings.insert(0, "Motor FALSO ativo: resultado não é um fatiamento real (NÃO IMPRIMIR).")
            self._jobs[job.id] = job
            self._idempotency[key] = job.id
            self._presets[job.id] = preset
            self._persist(job)
            self._queue.put_nowait(job.id)
            log.info("job %s queued (engine=%s %s)", job.id, info.id, info.version)
            return job, True

    async def delete(self, job_id: str) -> Job | None:
        job = self._jobs.get(job_id)
        if job is None:
            return None
        task = None
        async with self._lock:
            if job.state in ACTIVE_STATES:
                job.state = "cancelled"
                job.finished_at = time.time()
                task = self._running.get(job_id)
            self._presets.pop(job_id, None)
        if task is not None:
            task.cancel()
            with contextlib.suppress(asyncio.CancelledError, Exception):
                await asyncio.wait({task}, timeout=15)
        async with self._lock:
            for artifact in job.artifacts:
                self._artifacts.pop(artifact["id"], None)
            job.artifacts = []
            job.deleted = True
            self._remove_path(self.job_dir(job_id))
        log.info("job %s deleted (state=%s)", job_id, job.state)
        return job

    # ------------------------------------------------------------------ execution

    async def _worker(self) -> None:
        assert self._queue is not None
        while True:
            job_id = await self._queue.get()
            try:
                job = self._jobs.get(job_id)
                if job is None or job.state != "queued":
                    continue
                task = asyncio.create_task(self._execute(job), name=f"slice-{job_id}")
                self._running[job_id] = task
                try:
                    await task
                except asyncio.CancelledError:
                    if self._stopping:
                        raise
                finally:
                    self._running.pop(job_id, None)
            finally:
                self._queue.task_done()

    def _fail(self, job: Job, code: str, message: str, detail: str | None = None) -> None:
        if job.state == "cancelled":
            return
        job.state = "failed"
        job.finished_at = time.time()
        job.error = {"code": code, "message": message, "detail": detail[-2000:] if detail else None}
        self._persist(job)
        log.info("job %s failed: %s", job.id, code)

    async def _execute(self, job: Job) -> None:
        preset = self._presets.pop(job.id, None)
        if preset is None:
            self._fail(job, "PRESET_LOST", "preset indisponível para o job")
            return
        job_dir = self.job_dir(job.id)
        work_dir = job_dir / "work"
        output_dir = job_dir / "output"
        work_dir.mkdir(parents=True, exist_ok=True)
        job.state = "running"
        job.started_at = time.time()
        job.progress = 0.05
        self._persist(job)

        def on_progress(value: float) -> None:
            job.progress = max(job.progress, min(0.95, float(value)))

        original_input = job_dir / f"input.{job.input['format']}"
        engine_input = original_input
        if job.plan.get("singleColor") and job.input["format"] == "3mf":
            engine_input = work_dir / "input-single-color.3mf"
            try:
                report = await asyncio.to_thread(make_single_color, original_input, engine_input)
            except (OSError, ValueError, RuntimeError) as exc:
                self._fail(job, "INPUT_PREPARE_FAILED", "não foi possível preparar o 3MF em uma cor", str(exc))
                self._finish_workdir(job_dir, work_dir)
                return
            log.info(
                "job %s: 3MF em uma cor (%d objeto(s) remapeado(s), %d pintura(s) de cor removida(s))",
                job.id,
                report.extruders_remapped,
                report.painted_attributes_removed,
            )
        request = EngineRequest(
            input_path=engine_input,
            input_format=job.input["format"],
            work_dir=work_dir,
            output_dir=output_dir,
            preset=preset,
            plate_ids=tuple(job.plate_ids),
            timeout_s=self.settings.job_timeout_s,
            bed_type=job.profile.get("bedType"),
            filament_slots=int(job.plan.get("filamentSlots") or 1),
            process_overrides=tuple(sorted((job.plan.get("processOverrides") or {}).items())),
        )
        try:
            result = await asyncio.wait_for(
                self.engine.run(request, on_progress), timeout=self.settings.job_timeout_s + 30
            )
        except EngineError as exc:
            self._fail(job, exc.code, exc.message, exc.detail)
            self._finish_workdir(job_dir, work_dir)
            return
        except TimeoutError:
            self._fail(job, "ENGINE_TIMEOUT", f"fatiamento excedeu {self.settings.job_timeout_s}s")
            self._finish_workdir(job_dir, work_dir)
            return
        except asyncio.CancelledError:
            self._finish_workdir(job_dir, work_dir)
            raise
        except Exception:  # pragma: no cover - defensive
            log.exception("job %s crashed", job.id)
            self._fail(job, "INTERNAL_ERROR", "erro interno no servidor de fatiamento")
            self._finish_workdir(job_dir, work_dir)
            return

        if job.state == "cancelled":
            return
        artifacts = []
        for output in result.outputs:
            report = await asyncio.to_thread(check_gcode, output.path, self.settings.expected_printer_models)
            thumbnail = await asyncio.to_thread(
                self._store_thumbnail, job_dir, original_input, job.input["format"], output, report.thumbnail_png
            )
            artifacts.append(
                {
                    "id": str(uuid.uuid4()),
                    "plateId": output.plate_id,
                    "sha256": report.sha256,
                    "sizeBytes": report.sizeBytes,
                    "path": output.path.relative_to(job_dir).as_posix(),
                    "validation": report.to_dict(),
                    "stats": report.stats(),
                    "thumbnail": thumbnail,
                }
            )
            for issue in report.issues:
                if issue.severity == "error":
                    job.warnings.append(f"placa {output.plate_id}: {issue.code} — {issue.message}")
        if job.state == "cancelled":
            return
        job.warnings.extend(result.warnings)
        job.artifacts = artifacts
        for artifact in artifacts:
            self._artifacts[artifact["id"]] = job.id
        job.state = "completed"
        job.progress = 1.0
        job.finished_at = time.time()
        self._finish_workdir(job_dir, work_dir)
        self._persist(job)
        log.info("job %s completed with %d artifact(s)", job.id, len(artifacts))

    @staticmethod
    def _store_thumbnail(job_dir: Path, input_path: Path, fmt: str, output, embedded: bytes | None) -> dict | None:
        """Grava ``output/plate_N.png`` (G-code > 3MF de entrada) e devolve seus metadados."""
        source, data = None, None
        if embedded:
            source, data = "gcode", embedded
        elif fmt == "3mf":
            data = thumbnail_from_3mf(input_path, output.plate_id)
            source = "input-3mf" if data else None
        size = png_size(data) if data else None
        if not data or size is None:
            return None
        path = output.path.with_name(f"plate_{output.plate_id}.png")
        path.write_bytes(data)
        return {
            "path": path.relative_to(job_dir).as_posix(),
            "sha256": hashlib.sha256(data).hexdigest(),
            "sizeBytes": len(data),
            "width": size[0],
            "height": size[1],
            "source": source,
        }

    @staticmethod
    def _finish_workdir(job_dir: Path, work_dir: Path) -> None:
        """Keep the engine log, drop staged profiles / Orca datadir / temp files."""
        log_file = work_dir / "engine.log"
        if log_file.is_file():
            with contextlib.suppress(OSError):
                os.replace(log_file, job_dir / "engine.log")
        shutil.rmtree(work_dir, ignore_errors=True)

    # ------------------------------------------------------------------ cleanup

    def purge_expired(self, now: float | None = None) -> int:
        now = time.time() if now is None else now
        removed = 0
        for job in list(self._jobs.values()):
            expires = job.expires_at(self.settings.job_ttl_s)
            if expires is not None and expires <= now:
                for artifact in job.artifacts:
                    self._artifacts.pop(artifact["id"], None)
                self._remove_path(self.jobs_dir / job.id)
                self._jobs.pop(job.id, None)
                if self._idempotency.get(job.idempotency_key) == job.id:
                    self._idempotency.pop(job.idempotency_key, None)
                removed += 1
        if removed:
            log.info("cleanup removed %d expired job(s)", removed)
        return removed

    async def _cleanup_loop(self) -> None:
        while True:
            await asyncio.sleep(self.settings.cleanup_interval_s)
            try:
                self.purge_expired()
            except Exception:  # pragma: no cover - defensive
                log.exception("cleanup failed")
