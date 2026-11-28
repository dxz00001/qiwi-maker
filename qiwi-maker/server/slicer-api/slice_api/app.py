"""FastAPI application: QIWI slice-api contract /v1 (Plano §38.1)."""

from __future__ import annotations

import asyncio
import hashlib
import json
import logging
import uuid
from contextlib import asynccontextmanager
from pathlib import Path

from fastapi import Depends, FastAPI, Request
from fastapi.responses import FileResponse, JSONResponse
from fastapi.security import HTTPBearer
from pydantic import ValidationError
from starlette.datastructures import UploadFile
from starlette.types import ASGIApp, Message, Receive, Scope, Send

from . import API_VERSION, __version__
from .autoprofile import AutoProfileStatus, ensure_auto_profiles
from .config import Settings
from .engines import EngineRunner, FakeEngineRunner, OrcaCliRunner
from .gcode_check import sha256_file
from .jobs import JobConflict, JobManager, QueueFull, iso, request_fingerprint
from .profiles import VALIDATED_PROFILES, ProfileError, ProfileRepository, support_overrides
from .project_process import project_process_overrides
from .schemas import (
    Capabilities,
    ErrorResponse,
    Health,
    PairingExchangeRequest,
    PairingExchangeResponse,
    SliceManifest,
    SliceStatus,
)
from .security import PairingStore, TokenStore
from .upload_validation import (
    UploadLimits,
    UploadRejected,
    format_from_filename,
    sanitize_display_name,
    validate_upload,
)

log = logging.getLogger("slice_api")

ORCA_FLAGS_VERIFIED_FOR = "2.4.2"
MANIFEST_MAX_BYTES = 64 * 1024
MULTIPART_OVERHEAD = 256 * 1024
PUBLIC_PATHS = {"/healthz", "/v1/pairing/exchange"}

FEATURES: list[dict[str, str]] = [
    {"id": "stl-input", "status": "implemented", "note": "STL binário/ASCII validado por magic bytes"},
    {"id": "3mf-input", "status": "implemented", "note": "3MF checado (zip bomb, path traversal); sem extração"},
    {
        "id": "bambu-3mf-input",
        "status": "implemented",
        "note": "3MF do Bambu Studio/MakerWorld: máquina/processo/filamento trocados pelos da Q2; placas e "
        "posições preservadas (INV-019, teste real com 3MF sintético, sem impressora)",
    },
    {"id": "plate-selection", "status": "implemented", "note": "plateIds -> --slice N (ou 0 + filtro)"},
    {"id": "gcode-static-check", "status": "implemented", "note": "checagem estática básica; não garante segurança"},
    {"id": "auto-profiles", "status": "implemented", "note": "perfil Q2 gerado dos perfis Qidi do OrcaSlicer"},
    {"id": "quality-presets", "status": "implemented", "note": "qualityPresets fast|balanced|detailed|strong"},
    {"id": "project-process-intent", "status": "implemented", "note": "preserveProjectProcess: camada, paredes, topo/base, preenchimento e suporte do 3MF, com parâmetros da máquina Q2"},
    {"id": "print-stats", "status": "implemented", "note": "tempo, filamento (g/mm), camadas e altura do G-code"},
    {
        "id": "preview-thumbnails",
        "status": "implemented",
        "note": "PNG da placa vindo do G-code ou do 3MF enviado (plate_N.png); STL não tem miniatura",
    },
    {
        "id": "painted-supports",
        "status": "implemented",
        "note": "pintura de suporte do 3MF é preservada; só gera suporte com supports=painted|auto (INV-019)",
    },
    {
        "id": "multicolor-to-single",
        "status": "implemented",
        "note": "3MF multicor/pintado vira UMA cor (objetos -> filamento 1, pintura de cor removida)",
    },
    {
        "id": "multi-filament-presets",
        "status": "unsupported",
        "note": "vários filamentos no mesmo G-code exigem QIDI Box (T1+ é bloqueado pela checagem)",
    },
    {"id": "multicolor-qidi-box", "status": "unsupported", "note": "QIDI Box/multicor não suportado"},
    {"id": "progress-streaming", "status": "unsupported", "note": "progresso é aproximado (polling)"},
]


class ApiError(Exception):
    def __init__(self, status_code: int, code: str, message: str, detail: object = None, headers=None) -> None:
        super().__init__(message)
        self.status_code = status_code
        self.code = code
        self.message = message
        self.detail = detail
        self.headers = headers or {}


def error_response(status: int, code: str, message: str, detail: object = None, headers=None) -> JSONResponse:
    body = {"error": {"code": code, "message": message, "detail": detail}}
    return JSONResponse(status_code=status, content=body, headers=headers or {})


class BodyTooLarge(Exception):
    pass


class GatekeeperMiddleware:
    """Pure ASGI middleware: bearer auth for /v1/* and a hard cap on request bodies.

    Runs before any body is parsed, so unauthenticated or oversized uploads are
    rejected without being written to disk.
    """

    def __init__(self, app: ASGIApp, tokens: TokenStore, max_body_bytes: int) -> None:
        self.app = app
        self.tokens = tokens
        self.max_body_bytes = max_body_bytes

    async def __call__(self, scope: Scope, receive: Receive, send: Send) -> None:
        if scope["type"] != "http":
            await self.app(scope, receive, send)
            return
        path: str = scope.get("path", "")
        headers = {k.decode("latin-1").lower(): v.decode("latin-1") for k, v in scope.get("headers", [])}

        if path.startswith("/v1/") and path not in PUBLIC_PATHS:
            auth = headers.get("authorization", "")
            scheme, _, presented = auth.partition(" ")
            if scheme.lower() != "bearer" or not self.tokens.verify(presented.strip()):
                response = error_response(
                    401, "UNAUTHORIZED", "token Bearer ausente ou inválido", headers={"WWW-Authenticate": "Bearer"}
                )
                await response(scope, receive, send)
                return

        declared = headers.get("content-length")
        if declared is not None:
            try:
                too_big = int(declared) > self.max_body_bytes
            except ValueError:
                too_big = True
            if too_big:
                await error_response(413, "UPLOAD_TOO_LARGE", "corpo da requisição maior que o limite")(
                    scope, receive, send
                )
                return

        received = 0

        async def limited_receive() -> Message:
            nonlocal received
            message = await receive()
            if message["type"] == "http.request":
                received += len(message.get("body", b""))
                if received > self.max_body_bytes:
                    raise BodyTooLarge()
            return message

        response_started = False

        async def tracking_send(message: Message) -> None:
            nonlocal response_started
            if message["type"] == "http.response.start":
                response_started = True
            await send(message)

        try:
            await self.app(scope, limited_receive, tracking_send)
        except BodyTooLarge:
            if not response_started:
                await error_response(413, "UPLOAD_TOO_LARGE", "corpo da requisição maior que o limite")(
                    scope, receive, send
                )


def build_engine(settings: Settings) -> EngineRunner:
    if settings.engine == "fake":
        return FakeEngineRunner(delay_s=settings.fake_delay_s)
    return OrcaCliRunner(
        binary=settings.orca_binary,
        version=settings.orca_version,
        arrange_stl=settings.orca_arrange_stl,
    )


def create_app(settings: Settings | None = None, engine: EngineRunner | None = None) -> FastAPI:
    settings = settings or Settings.from_env()
    engine = engine or build_engine(settings)
    tokens = TokenStore(settings.token_file)
    pairing = PairingStore(settings.pairing_file)
    profiles = ProfileRepository(settings.profiles_dir, settings.expected_printer_models)
    auto_status = AutoProfileStatus(
        enabled=settings.auto_profiles,
        state="pending" if settings.auto_profiles else "disabled",
        detail="aguardando inicialização" if settings.auto_profiles else "desligado (QIWI_SLICER_AUTO_PROFILES=0)",
    )
    manager = JobManager(settings, engine)
    limits = UploadLimits(
        max_upload_bytes=settings.max_upload_bytes,
        max_3mf_uncompressed_bytes=settings.max_3mf_uncompressed_bytes,
        max_3mf_entries=settings.max_3mf_entries,
        max_compression_ratio=settings.max_compression_ratio,
        max_stl_triangles=settings.max_stl_triangles,
    )

    @asynccontextmanager
    async def lifespan(_: FastAPI):
        settings.data_dir.mkdir(parents=True, exist_ok=True)
        _, created = tokens.ensure()
        if created:
            log.warning("token de pareamento criado em %s (use 'python -m slice_api pair')", settings.token_file)
        if settings.auto_profiles:
            status = await asyncio.to_thread(
                ensure_auto_profiles,
                settings.auto_profiles_dir,
                settings.orca_binary,
                settings.orca_version,
                settings.orca_resources_dir,
            )
            app.state.auto_profiles = status
            profiles.set_auto_root(status.root if status.state == "ready" else None)
            if status.state != "ready":
                log.warning("perfis automáticos indisponíveis: %s", status.detail)
        await manager.start()
        try:
            yield
        finally:
            await manager.stop()

    app = FastAPI(
        title="QIWI slice-api",
        version=__version__,
        summary="Servidor pessoal de fatiamento do QIWI Maker (OrcaSlicer CLI + perfil QIDI Q2).",
        description=(
            "Contrato próprio do QIWI (não é API da QIDI/Bambu/Creality). Recebe um modelo do app, "
            "fatia com OrcaSlicer CLI e devolve G-code verificável (sha256). **Nunca envia nada à impressora.** "
            "Paridade com o QIDI Studio NÃO comprovada (validatedProfiles vazio)."
        ),
        lifespan=lifespan,
        docs_url=None,
        redoc_url=None,
        openapi_url=None,
        responses={401: {"model": ErrorResponse}},
    )
    app.state.settings = settings
    app.state.manager = manager
    app.state.engine = engine
    app.state.tokens = tokens
    app.state.profiles = profiles
    app.state.auto_profiles = auto_status
    app.add_middleware(
        GatekeeperMiddleware,
        tokens=tokens,
        max_body_bytes=settings.max_upload_bytes + MANIFEST_MAX_BYTES + MULTIPART_OVERHEAD,
    )
    bearer = HTTPBearer(auto_error=False, description="Token de pareamento QIWI (python -m slice_api pair)")

    @app.exception_handler(ApiError)
    async def _api_error(_: Request, exc: ApiError) -> JSONResponse:
        return error_response(exc.status_code, exc.code, exc.message, exc.detail, exc.headers)

    def status_of(job) -> dict:
        return job.to_status(settings.job_ttl_s)

    # ------------------------------------------------------------------ health

    @app.get("/healthz", response_model=Health, tags=["diagnóstico"], summary="Saúde (sem dados sensíveis)")
    async def healthz() -> dict:
        return {"status": "ok", "apiVersion": API_VERSION}

    # ------------------------------------------------------------------ pairing

    @app.post(
        "/v1/pairing/exchange",
        response_model=PairingExchangeResponse,
        tags=["pareamento"],
        summary="Troca o código curto (ABCD-EFGH) ou o token do QR QIWI pelo token Bearer de longo prazo",
        description=(
            'Envie o código digitado no corpo JSON `{"code": "ABCD-EFGH"}` **ou** o token do QR em '
            "`Authorization: Bearer qp_…`. Código e token são de uso único; usar um invalida o outro."
        ),
        responses={401: {"model": ErrorResponse}, 422: {"model": ErrorResponse}},
    )
    async def pairing_exchange(
        request: Request, body: PairingExchangeRequest | None = None, _: object = Depends(bearer)
    ) -> dict:
        presented = body.code.strip() if body is not None else None
        if presented is None:
            auth = request.headers.get("authorization", "")
            scheme, _, value = auth.partition(" ")
            presented = value.strip() if scheme.lower() == "bearer" else None
        if not presented or not pairing.consume(presented):
            raise ApiError(
                401,
                "PAIRING_INVALID",
                "token de pareamento inválido, expirado ou já usado",
                headers={"WWW-Authenticate": "Bearer"},
            )
        return {"token": tokens.current(), "tokenType": "Bearer"}

    # ------------------------------------------------------------------ capabilities

    @app.get("/v1/capabilities", response_model=Capabilities, tags=["capacidades"])
    async def capabilities(_: object = Depends(bearer)) -> dict:
        info = engine.info()
        profile_list = []
        for profile in await asyncio.to_thread(profiles.list):
            machine = profile.machine()
            defaults = {
                "machine": machine.name if machine else None,
                "process": profile.default_process_name(),
                "filament": profile.default_filament_name(),
            }
            presets = [
                _preset_capability(p, profile.default_bed_type, defaults[kind])
                for kind in ("machine", "process", "filament")
                for p in profile.presets[kind]
            ]
            profile_list.append(
                {
                    "id": profile.id,
                    "targetPrinter": "qidi-q2",
                    "usable": profile.usable,
                    "validated": profile.id in VALIDATED_PROFILES,
                    "defaultBedType": profile.default_bed_type,
                    "printerModels": profile.printer_models,
                    "problems": profile.problems,
                    "presets": presets,
                    "source": profile.source,
                    "nozzleDiameterMm": machine.nozzle_diameter if machine else None,
                    "defaultProcess": defaults["process"],
                    "defaultFilament": defaults["filament"],
                    "qualityPresets": profile.quality_presets(),
                }
            )
        notes = [
            "Paridade com o QIDI Studio NÃO comprovada; nenhum perfil validado (Plano §37).",
            "Checagem de G-code é estática e básica; o pré-voo do app e a revisão humana continuam obrigatórios.",
            "Este serviço nunca envia arquivos ou comandos à impressora.",
        ]
        if info.is_mock:
            notes.insert(0, "MOTOR FALSO ATIVO: artefatos são marcadores 'QIWI MOCK — NAO IMPRIMIR'.")
        return {
            "apiVersion": API_VERSION,
            "serverVersion": __version__,
            "engine": {
                "id": info.id,
                "version": info.version,
                "isMock": info.is_mock,
                "available": info.available,
                "detail": info.detail,
                "flagsVerifiedFor": None if info.is_mock else ORCA_FLAGS_VERIFIED_FOR,
            },
            "inputFormats": ["stl", "3mf"],
            "outputFormats": ["gcode"],
            "targetPrinters": ["qidi-q2"],
            "features": FEATURES,
            "limits": {
                "maxUploadBytes": settings.max_upload_bytes,
                "max3mfUncompressedBytes": settings.max_3mf_uncompressed_bytes,
                "max3mfEntries": settings.max_3mf_entries,
                "maxStlTriangles": settings.max_stl_triangles,
                "maxConcurrentJobs": settings.workers,
                "maxQueuedJobs": settings.max_queued_jobs,
                "jobTimeoutSeconds": settings.job_timeout_s,
                "artifactTtlSeconds": settings.job_ttl_s,
            },
            "profiles": profile_list,
            "validatedProfiles": list(VALIDATED_PROFILES),
            "parityWithQidiStudio": "verified" if VALIDATED_PROFILES else "unverified",
            "sendsToPrinter": False,
            "notes": notes,
            "autoProfiles": app.state.auto_profiles.public(),
        }

    # ------------------------------------------------------------------ slices

    multipart_schema = {
        "requestBody": {
            "required": True,
            "content": {
                "multipart/form-data": {
                    "schema": {
                        "type": "object",
                        "required": ["file", "manifest"],
                        "properties": {
                            "file": {"type": "string", "format": "binary", "description": ".stl ou .3mf"},
                            "manifest": {
                                "type": "string",
                                "description": "JSON do SliceManifest (ver components.schemas.SliceManifest)",
                            },
                        },
                    },
                    "encoding": {"manifest": {"contentType": "application/json"}},
                }
            },
        }
    }

    @app.post(
        "/v1/slices",
        response_model=SliceStatus,
        status_code=202,
        tags=["fatiamento"],
        summary="Cria um job de fatiamento (multipart: file + manifest)",
        openapi_extra=multipart_schema,
        responses={
            200: {"model": SliceStatus, "description": "Repetição idempotente (mesmo idempotencyKey e conteúdo)"},
            404: {"model": ErrorResponse},
            409: {"model": ErrorResponse},
            413: {"model": ErrorResponse},
            415: {"model": ErrorResponse},
            422: {"model": ErrorResponse},
            503: {"model": ErrorResponse},
        },
    )
    async def create_slice(request: Request, _: object = Depends(bearer)):
        content_type = request.headers.get("content-type", "")
        if not content_type.startswith("multipart/form-data"):
            raise ApiError(415, "MULTIPART_REQUIRED", "envie multipart/form-data com 'file' e 'manifest'")
        try:
            form = await request.form(max_files=1, max_fields=4, max_part_size=MANIFEST_MAX_BYTES)
        except BodyTooLarge:
            raise
        except Exception as exc:
            raise ApiError(400, "MULTIPART_INVALID", "multipart inválido") from exc
        job_dir: Path | None = None
        try:
            upload = form.get("file")
            manifest_raw = form.get("manifest")
            if not isinstance(upload, UploadFile):
                raise ApiError(422, "FILE_MISSING", "campo 'file' ausente")
            if not isinstance(manifest_raw, str):
                raise ApiError(422, "MANIFEST_MISSING", "campo 'manifest' ausente")
            try:
                manifest_obj = SliceManifest.model_validate(json.loads(manifest_raw))
            except json.JSONDecodeError as exc:
                raise ApiError(422, "MANIFEST_INVALID", "manifest não é JSON válido") from exc
            except ValidationError as exc:
                errors = [{"loc": list(e["loc"]), "msg": e["msg"]} for e in exc.errors()]
                raise ApiError(422, "MANIFEST_INVALID", "manifest inválido", errors) from exc
            if not manifest_obj.consent:
                raise ApiError(422, "CONSENT_REQUIRED", "o usuário precisa consentir o envio do modelo a este servidor")
            manifest = manifest_obj.model_dump(mode="json")
            fmt = format_from_filename(upload.filename)

            job_id = str(uuid.uuid4())
            job_dir = manager.job_dir(job_id)
            job_dir.mkdir(parents=True, exist_ok=False)
            input_path = job_dir / f"input.{fmt}"
            digest = hashlib.sha256()
            size = 0
            with input_path.open("wb") as out:
                while chunk := await upload.read(1024 * 1024):
                    size += len(chunk)
                    if size > settings.max_upload_bytes:
                        raise UploadRejected("UPLOAD_TOO_LARGE", "arquivo maior que o limite configurado", 413)
                    digest.update(chunk)
                    out.write(chunk)
            file_sha = digest.hexdigest()
            fingerprint = request_fingerprint(file_sha, manifest)

            try:
                existing = manager.find_idempotent(manifest["idempotencyKey"], fingerprint)
            except JobConflict:
                raise ApiError(
                    409, "IDEMPOTENCY_CONFLICT", "idempotencyKey já usado com outro arquivo/manifest"
                ) from None
            if existing is not None:
                return JSONResponse(
                    status_code=200,
                    content=status_of(existing),
                    headers={"Idempotent-Replayed": "true", "Location": f"/v1/slices/{existing.id}"},
                )

            info = await asyncio.to_thread(validate_upload, input_path, fmt, limits)

            engine_info = engine.info()
            if manifest_obj.engineVersion and manifest_obj.engineVersion != engine_info.version:
                raise ApiError(
                    409,
                    "ENGINE_VERSION_MISMATCH",
                    "versão de motor diferente da solicitada",
                    {"requested": manifest_obj.engineVersion, "available": engine_info.version},
                )
            implemented = {f["id"] for f in FEATURES if f["status"] == "implemented"}
            missing = [f for f in manifest_obj.requiredFeatures if f not in implemented]
            if missing:
                raise ApiError(
                    422, "FEATURES_UNSUPPORTED", "recursos exigidos não são garantidos por este servidor", missing
                )
            preset_sel = manifest_obj.preset
            process_name = preset_sel.process if preset_sel else None
            if preset_sel and preset_sel.quality:
                quality_map = (await asyncio.to_thread(profiles.get, manifest_obj.profileId)).quality_presets()
                process_name = quality_map.get(preset_sel.quality)
                if process_name is None:
                    raise ApiError(
                        422,
                        "QUALITY_PRESET_UNAVAILABLE",
                        f"o perfil não tem preset para a qualidade '{preset_sel.quality}'",
                        quality_map,
                    )
            preset = await asyncio.to_thread(
                profiles.resolve,
                manifest_obj.profileId,
                preset_sel.machine if preset_sel else None,
                process_name,
                preset_sel.filaments if preset_sel else None,
            )
            if fmt == "stl" and any(p != 1 for p in manifest_obj.plateIds):
                raise ApiError(422, "PLATE_NOT_FOUND", "STL tem apenas a placa 1")
            known_plates = [p["id"] for p in info.plates]
            missing_plates = [p for p in manifest_obj.plateIds if known_plates and p not in known_plates]
            if fmt == "3mf" and missing_plates:
                raise ApiError(
                    422, "PLATE_NOT_FOUND", f"o 3MF não tem a(s) placa(s) {missing_plates}", {"plates": known_plates}
                )
            if fmt == "3mf" and len(preset.filaments) > 1:
                raise ApiError(
                    422,
                    "MULTI_FILAMENT_UNSUPPORTED",
                    "3MF é fatiado em UMA cor (sem QIDI Box): escolha um único filamento",
                    [f.name for f in preset.filaments],
                )
            overrides = {}
            if manifest_obj.preserveProjectProcess:
                if fmt != "3mf" or (preset_sel and (preset_sel.process or preset_sel.quality)):
                    raise ApiError(422, "PROJECT_PROCESS_CONFLICT", "preserveProjectProcess exige um 3MF sem preset de processo substituto")
                try:
                    overrides = project_process_overrides(info.source_process_settings)
                except ValueError as error:
                    raise ApiError(422, "PROJECT_PROCESS_UNSUPPORTED", f"ajuste do projeto incompatível com o perfil Q2: {error}") from None
            # An explicit support choice wins; omitted/profile retains the project's intent.
            if manifest_obj.supports not in (None, "profile"):
                overrides.update(support_overrides(manifest_obj.supports, preset.process))
            supports_enabled = (
                overrides["enable_support"] == "1" if "enable_support" in overrides else preset.process.supports_enabled
            )
            single_color = fmt == "3mf" and info.is_multicolor
            warnings = list(info.warnings) + _3mf_warnings(info, preset, single_color, supports_enabled, settings)
            if manifest_obj.preserveProjectProcess and overrides:
                warnings = [w for w in warnings if "NÃO são herdados" not in w and "3MF sem configurações de projeto" not in w]
                if info.source_printer_model and info.source_printer_model not in settings.expected_printer_models:
                    warnings.append("Processo compatível preservado; máquina e filamento adaptados para a QIDI Q2.")
            input_info = {
                "format": fmt,
                "sizeBytes": size,
                "sha256": file_sha,
                "originalName": sanitize_display_name(upload.filename),
                "triangles": info.triangles,
                "sourcePrinterModel": info.source_printer_model,
                "sourceApplication": info.source_application,
                "plates": info.plates,
                "sourceFilaments": info.source_filaments,
                "paintedSupports": info.painted_supports,
                "paintedColors": info.painted_colors,
                "sourceSupportsEnabled": info.source_supports_enabled,
                "singleColor": single_color,
                "warnings": warnings,
            }
            plan = {
                "filamentSlots": info.filament_slots if fmt == "3mf" else 1,
                "singleColor": single_color,
                "processOverrides": overrides,
                "supportsEnabled": supports_enabled,
            }
            try:
                job, created = await manager.submit(job_id, manifest, fingerprint, input_info, preset, plan)
            except JobConflict:
                job_dir = None
                raise ApiError(
                    409, "IDEMPOTENCY_CONFLICT", "idempotencyKey já usado com outro arquivo/manifest"
                ) from None
            except QueueFull:
                job_dir = None
                raise ApiError(
                    503, "QUEUE_FULL", "fila cheia; tente mais tarde", headers={"Retry-After": "30"}
                ) from None
            job_dir = None  # owned by the manager now
            headers = {"Location": f"/v1/slices/{job.id}"}
            if not created:
                headers["Idempotent-Replayed"] = "true"
            return JSONResponse(status_code=202 if created else 200, content=status_of(job), headers=headers)
        except UploadRejected as exc:
            raise ApiError(exc.status_code, exc.code, exc.message) from exc
        except ProfileError as exc:
            raise ApiError(exc.status_code, exc.code, exc.message, exc.details) from exc
        finally:
            await form.close()
            if job_dir is not None:
                JobManager._remove_path(job_dir)

    @app.get(
        "/v1/slices/{id}",
        response_model=SliceStatus,
        tags=["fatiamento"],
        summary="Estado do job (queued|running|cancelled|failed|completed)",
        responses={404: {"model": ErrorResponse}},
    )
    async def get_slice(id: uuid.UUID, _: object = Depends(bearer)) -> dict:
        job = manager.get(str(id))
        if job is None:
            raise ApiError(404, "JOB_NOT_FOUND", "job não encontrado ou expirado")
        return status_of(job)

    @app.delete(
        "/v1/slices/{id}",
        response_model=SliceStatus,
        tags=["fatiamento"],
        summary="Cancela (se ativo) e apaga arquivos do job",
        responses={404: {"model": ErrorResponse}},
    )
    async def delete_slice(id: uuid.UUID, _: object = Depends(bearer)) -> dict:
        job = await manager.delete(str(id))
        if job is None:
            raise ApiError(404, "JOB_NOT_FOUND", "job não encontrado ou expirado")
        return status_of(job)

    @app.get(
        "/v1/artifacts/{id}",
        tags=["artefatos"],
        summary="Baixa o G-code (header X-Content-SHA256)",
        response_class=FileResponse,
        responses={
            200: {"content": {"text/x-gcode": {}}, "description": "G-code"},
            404: {"model": ErrorResponse},
            410: {"model": ErrorResponse},
            500: {"model": ErrorResponse},
        },
    )
    async def get_artifact(id: uuid.UUID, _: object = Depends(bearer)):
        artifact_id = str(id)
        found = manager.artifact(artifact_id)
        if found is None:
            raise ApiError(404, "ARTIFACT_NOT_FOUND", "artefato não encontrado, apagado ou expirado")
        job, artifact, path = found
        if not path.is_file():
            raise ApiError(410, "ARTIFACT_GONE", "arquivo do artefato não existe mais")
        actual = await asyncio.to_thread(sha256_file, path)
        if actual != artifact["sha256"]:
            log.error("artifact %s integrity mismatch", artifact_id)
            raise ApiError(500, "ARTIFACT_INTEGRITY", "o arquivo no disco não confere com o sha256 registrado")
        is_mock = bool(artifact["validation"].get("isMock"))
        name = f"qiwi-{job.id[:8]}-plate{artifact['plateId']}{'-MOCK-NAO-IMPRIMIR' if is_mock else ''}.gcode"
        headers = {
            "X-Content-SHA256": artifact["sha256"],
            "X-QIWI-Job-Id": job.id,
            "X-QIWI-Plate-Id": str(artifact["plateId"]),
            "X-QIWI-Mock": "true" if is_mock else "false",
            "X-QIWI-Validation-Ok": "true" if artifact["validation"].get("ok") else "false",
            "Cache-Control": "no-store",
        }
        expires = job.expires_at(settings.job_ttl_s)
        if expires is not None:
            headers["X-QIWI-Expires-At"] = iso(expires) or ""
        return FileResponse(path, media_type="text/x-gcode", filename=name, headers=headers)

    @app.get(
        "/v1/artifacts/{id}/thumbnail",
        tags=["artefatos"],
        summary="Miniatura PNG da placa (header X-Content-SHA256)",
        response_class=FileResponse,
        responses={
            200: {"content": {"image/png": {}}, "description": "PNG"},
            404: {"model": ErrorResponse},
            410: {"model": ErrorResponse},
            500: {"model": ErrorResponse},
        },
    )
    async def get_thumbnail(id: uuid.UUID, _: object = Depends(bearer)):
        found = manager.thumbnail(str(id))
        if found is None:
            raise ApiError(404, "THUMBNAIL_NOT_FOUND", "artefato sem miniatura, apagado ou expirado")
        job, thumb, path = found
        if not path.is_file():
            raise ApiError(410, "ARTIFACT_GONE", "arquivo da miniatura não existe mais")
        actual = await asyncio.to_thread(sha256_file, path)
        if actual != thumb["sha256"]:
            raise ApiError(500, "ARTIFACT_INTEGRITY", "a miniatura no disco não confere com o sha256 registrado")
        headers = {
            "X-Content-SHA256": thumb["sha256"],
            "X-QIWI-Job-Id": job.id,
            "X-QIWI-Thumbnail-Source": thumb["source"],
            "Cache-Control": "no-store",
            "X-Content-Type-Options": "nosniff",
        }
        return FileResponse(path, media_type="image/png", headers=headers)

    return app


def _3mf_warnings(info, preset, single_color: bool, supports_enabled: bool | None, settings: Settings) -> list[str]:
    """Avisos em pt-BR sobre o que muda ao trazer um projeto 3MF para a Q2 (INV-019)."""
    if info.format != "3mf":
        return []
    warnings = []
    source = info.source_printer_model
    if source and source not in settings.expected_printer_models:
        warnings.append(
            f"3MF feito para '{source}': máquina, processo e filamento foram trocados pelos presets da QIDI Q2. "
            "Placas, posições e ajustes POR OBJETO são preservados; ajustes de processo do projeto "
            "(paredes, preenchimento, suportes) NÃO são herdados."
        )
    elif not source:
        warnings.append("3MF sem configurações de projeto: fatiado só com os presets da Q2.")
    if single_color:
        if len(info.source_filaments) > 1:
            colours = ", ".join(
                f"{f.get('type') or '?'} {f.get('colour') or ''}".strip() for f in info.source_filaments
            )
            what = f"Projeto multicor ({len(info.source_filaments)} filamentos: {colours})"
        else:
            what = "Projeto com pintura de cor"
        warnings.append(f"{what}. Sem QIDI Box, será fatiado em UMA cor com '{preset.filaments[0].name}'.")
    if info.painted_supports and not supports_enabled:
        warnings.append(
            "O 3MF tem suportes PINTADOS, mas os suportes estão desligados neste preset. "
            "Use supports='painted' (só os pintados) ou 'auto'."
        )
    elif info.source_supports_enabled and not supports_enabled:
        warnings.append(
            "O projeto original usava suportes e o preset da Q2 está sem suporte. Se a peça tiver balanços, "
            "use supports='auto'."
        )
    return warnings


def _preset_capability(p, bed_type: str | None, default_name: str | None) -> dict:
    data: dict[str, object] = {
        "kind": p.kind,
        "name": p.name,
        "sha256": p.sha256,
        "printerModel": p.printer_model,
        "problems": p.problems,
        "isDefault": p.name == default_name,
        "derived": p.derived,
    }
    if p.kind == "machine":
        data["nozzleDiameterMm"] = p.nozzle_diameter
    elif p.kind == "process":
        data["layerHeightMm"] = p.layer_height
        data["supportsEnabled"] = p.supports_enabled
    else:
        data["filamentType"] = p.filament_type
        data["filamentVendor"] = p.filament_vendor
        data["nozzleTemp"] = p.nozzle_temp
        data["nozzleTempRange"] = (
            {"min": p.nozzle_temp_range[0], "max": p.nozzle_temp_range[1]} if p.nozzle_temp_range else None
        )
        data["bedTemp"] = p.bed_temps.get(bed_type) if bed_type else None
    return data


def build_openapi(app: FastAPI) -> dict:
    from fastapi.openapi.utils import get_openapi

    schema = get_openapi(
        title=app.title,
        version=app.version,
        summary=app.summary,
        description=app.description,
        routes=app.routes,
        tags=None,
    )
    components = schema.setdefault("components", {}).setdefault("schemas", {})
    components["SliceManifest"] = SliceManifest.model_json_schema(ref_template="#/components/schemas/{model}")
    for name, sub in list(components["SliceManifest"].pop("$defs", {}).items()):
        components.setdefault(name, sub)
    return schema
