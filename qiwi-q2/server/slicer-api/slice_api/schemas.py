"""Public API schemas (contract /v1, Plano §38.1). Field names are camelCase on purpose."""

from __future__ import annotations

from typing import Annotated, Literal

from pydantic import BaseModel, ConfigDict, Field, field_validator, model_validator

JobState = Literal["queued", "running", "cancelled", "failed", "completed"]
FeatureStatus = Literal["implemented", "unverified", "unsupported"]

ProfileIdStr = Annotated[str, Field(pattern=r"^[a-z0-9][a-z0-9._-]{0,63}$")]
FeatureIdStr = Annotated[str, Field(pattern=r"^[a-z0-9][a-z0-9-]{0,47}$")]
PresetNameStr = Annotated[str, Field(min_length=1, max_length=200)]
QualityKey = Literal["fast", "balanced", "detailed", "strong"]


class PresetSelection(BaseModel):
    """Optional preset names inside the profile; omitted = the single/default one."""

    model_config = ConfigDict(extra="forbid")
    machine: PresetNameStr | None = None
    process: PresetNameStr | None = None
    quality: QualityKey | None = Field(
        default=None,
        description="Atalho: usa qualityPresets[quality] do perfil como processo. Não combine com 'process'.",
    )
    filaments: list[PresetNameStr] | None = Field(default=None, max_length=16)

    @model_validator(mode="after")
    def _process_xor_quality(self) -> PresetSelection:
        if self.process is not None and self.quality is not None:
            raise ValueError("informe preset.process OU preset.quality, não os dois")
        return self


class SliceManifest(BaseModel):
    """JSON sent in the multipart field ``manifest`` of ``POST /v1/slices``."""

    model_config = ConfigDict(extra="forbid")
    profileId: ProfileIdStr
    targetPrinter: Literal["qidi-q2"]
    requiredFeatures: list[FeatureIdStr] = Field(default_factory=list, max_length=32)
    plateIds: list[Annotated[int, Field(ge=1, le=64)]] = Field(default_factory=list, max_length=64)
    preset: PresetSelection | None = None
    preserveProjectProcess: bool = Field(default=False, description="Preserva parâmetros portáveis de processo do 3MF; máquina, filamento e macros continuam sendo os da QIDI Q2.")
    bedType: (
        Literal[
            "Cool Plate",
            "Engineering Plate",
            "High Temp Plate",
            "Textured PEI Plate",
            "Textured Cool Plate",
            "Supertack Plate",
        ]
        | None
    ) = Field(default=None, description="Tipo de placa (curr_bed_type). Omitido = padrão do perfil.")
    supports: Literal["profile", "off", "auto", "painted"] | None = Field(
        default=None,
        description=(
            "Suportes: profile/omitido = como no preset Q2 (os da Qidi vêm desligados); off; auto; "
            "painted = só os suportes pintados no 3MF. Configurações de suporte do projeto 3MF NÃO são herdadas."
        ),
    )
    idempotencyKey: str = Field(pattern=r"^[A-Za-z0-9._:-]{8,128}$")
    consent: bool = Field(description="O usuário consentiu enviar o modelo a ESTE servidor (obrigatório true).")
    engineVersion: str | None = Field(default=None, max_length=64, description="Se informado, precisa bater.")
    printerFingerprint: str | None = Field(default=None, max_length=128, description="Apenas registrado.")

    @field_validator("plateIds")
    @classmethod
    def _unique_plates(cls, value: list[int]) -> list[int]:
        if len(set(value)) != len(value):
            raise ValueError("plateIds repetidos")
        return value

    @field_validator("requiredFeatures")
    @classmethod
    def _unique_features(cls, value: list[str]) -> list[str]:
        return sorted(set(value))


class ErrorBody(BaseModel):
    code: str
    message: str
    detail: object | None = None


class ErrorResponse(BaseModel):
    error: ErrorBody


class EngineRef(BaseModel):
    id: str
    version: str | None
    isMock: bool


class PresetRef(BaseModel):
    name: str
    sha256: str


class ProfileRef(BaseModel):
    id: str
    machine: PresetRef
    process: PresetRef
    filaments: list[PresetRef]
    bedType: str | None = Field(description="curr_bed_type aplicado; null = padrão do motor (Orca: Cool Plate)")
    validated: bool = Field(description="true apenas se o perfil passou paridade real com o QIDI Studio")
    source: Literal["user", "auto-orca"] | None = Field(
        default=None, description="user = montado em profiles/; auto-orca = gerado dos perfis Qidi do OrcaSlicer"
    )
    supports: str | None = Field(default=None, description="modo de suporte aplicado (manifest.supports)")
    supportsEnabled: bool | None = Field(default=None, description="enable_support efetivo do processo")


class PlateRef(BaseModel):
    id: int
    name: str


class SourceFilament(BaseModel):
    slot: int
    name: str | None
    type: str | None
    colour: str | None


class InputRef(BaseModel):
    format: Literal["stl", "3mf"]
    sizeBytes: int
    sha256: str
    originalName: str
    triangles: int | None = None
    sourcePrinterModel: str | None = None
    sourceApplication: str | None = Field(None, description="ex.: BambuStudio-02.06.00.51 (metadado do 3MF)")
    plates: list[PlateRef] = Field(default_factory=list, description="placas declaradas no 3MF (vazio = 1 placa)")
    sourceFilaments: list[SourceFilament] = Field(default_factory=list, description="filamentos/cores do projeto")
    paintedSupports: bool = False
    paintedColors: bool = False
    sourceSupportsEnabled: bool | None = Field(None, description="enable_support do projeto 3MF original")
    singleColor: bool = Field(False, description="true = o servidor converteu o projeto multicor para UMA cor")


class ValidationIssue(BaseModel):
    code: str
    severity: Literal["error", "warning"]
    message: str


class GcodeValidation(BaseModel):
    ok: bool
    staticCheckOnly: bool = Field(description="Sempre true: checagem estática não garante impressão segura.")
    isMock: bool
    sha256: str
    sizeBytes: int
    printerModel: str | None
    generator: str | None
    estimatedTime: str | None
    filamentUsedG: str | None
    layerCount: int | None
    bedType: str | None
    maxNozzleTempC: float | None
    maxBedTempC: float | None
    hasPrintStart: bool
    issues: list[ValidationIssue]
    estimatedTimeSeconds: int | None = None
    filamentUsedGrams: float | None = None
    filamentUsedMm: float | None = None
    maxZHeightMm: float | None = None
    toolChanges: int = Field(0, description="comandos T1+ fora de comentário (trocas de filamento)")


class ArtifactStats(BaseModel):
    """Números lidos dos comentários do G-code (estimativas do fatiador, não medições)."""

    estimatedTimeSeconds: int | None = Field(description="'estimated printing time (normal mode)' em segundos")
    filamentUsedG: float | None = Field(description="soma de todos os filamentos, em gramas")
    filamentUsedMm: float | None = Field(description="soma de todos os filamentos, em mm")
    layerCount: int | None
    maxZHeightMm: float | None = Field(description="altura máxima impressa (max_z_height), em mm")


class ThumbnailInfo(BaseModel):
    url: str = Field(description="GET com o mesmo Bearer; resposta image/png com X-Content-SHA256")
    sha256: str
    sizeBytes: int
    width: int
    height: int
    mediaType: Literal["image/png"]
    source: Literal["gcode", "input-3mf"] = Field(
        description="gcode = bloco thumbnail do G-code; input-3mf = Metadata/plate_N.png do 3MF enviado"
    )


class ArtifactInfo(BaseModel):
    id: str
    plateId: int
    sha256: str
    sizeBytes: int
    isMock: bool
    url: str
    expiresAt: str | None
    validation: GcodeValidation
    stats: ArtifactStats
    thumbnail: ThumbnailInfo | None = Field(description="null quando não há miniatura (ex.: STL)")


class SliceStatus(BaseModel):
    id: str
    state: JobState
    progress: float = Field(ge=0, le=1)
    deleted: bool
    createdAt: str
    startedAt: str | None
    finishedAt: str | None
    expiresAt: str | None
    plateIds: list[int]
    engine: EngineRef
    profile: ProfileRef
    input: InputRef
    warnings: list[str]
    error: ErrorBody | None
    artifacts: list[ArtifactInfo]
    sentToPrinter: Literal[False] = Field(False, description="Este serviço nunca envia nada à impressora.")


class FeatureInfo(BaseModel):
    id: str
    status: FeatureStatus
    note: str


class EngineCapability(BaseModel):
    id: str
    version: str | None
    isMock: bool
    available: bool
    detail: str
    flagsVerifiedFor: str | None = Field(description="Versão do Orca cujas flags CLI foram conferidas")


class TempRange(BaseModel):
    min: float
    max: float


class PresetCapability(BaseModel):
    kind: Literal["machine", "process", "filament"]
    name: str
    sha256: str
    printerModel: str | None = None
    problems: list[str]
    isDefault: bool = Field(False, description="preset usado quando o manifest não escolhe outro")
    derived: bool = Field(False, description="true = criado pelo QIWI (ex.: Strength), não vem da QIDI/Orca")
    nozzleDiameterMm: float | None = Field(None, description="só machine")
    layerHeightMm: float | None = Field(None, description="só process")
    supportsEnabled: bool | None = Field(None, description="só process: enable_support do preset")
    filamentType: str | None = Field(None, description="só filament (PLA, PETG, ABS, ASA, TPU, PLA-CF…)")
    filamentVendor: str | None = Field(None, description="só filament")
    nozzleTemp: float | None = Field(None, description="só filament: temperatura do bico (°C)")
    nozzleTempRange: TempRange | None = Field(None, description="só filament: faixa recomendada (°C)")
    bedTemp: float | None = Field(None, description="só filament: mesa (°C) no defaultBedType do perfil")


class QualityPresets(BaseModel):
    """Mapa estável qualidade -> nome do preset de processo (null = não há preset adequado)."""

    fast: str | None
    balanced: str | None
    detailed: str | None
    strong: str | None


class ProfileCapability(BaseModel):
    id: str
    targetPrinter: Literal["qidi-q2"]
    usable: bool
    validated: bool
    defaultBedType: str | None
    printerModels: list[str]
    problems: list[str]
    presets: list[PresetCapability]
    source: Literal["user", "auto-orca"] = "user"
    nozzleDiameterMm: float | None = None
    defaultProcess: str | None = None
    defaultFilament: str | None = None
    qualityPresets: QualityPresets


class AutoProfilesInfo(BaseModel):
    enabled: bool
    state: Literal["ready", "disabled", "unavailable", "error", "pending"]
    detail: str
    orcaVersion: str | None = None
    vendor: str | None = None
    vendorVersion: str | None = None
    sourceSha256: str | None = Field(None, description="sha256 dos arquivos de origem + versões (chave do cache)")
    generatedAt: str | None = None
    profileIds: list[str] = Field(default_factory=list)


class Limits(BaseModel):
    maxUploadBytes: int
    max3mfUncompressedBytes: int
    max3mfEntries: int
    maxStlTriangles: int
    maxConcurrentJobs: int
    maxQueuedJobs: int
    jobTimeoutSeconds: int
    artifactTtlSeconds: int


class Capabilities(BaseModel):
    apiVersion: Literal["v1"]
    serverVersion: str
    engine: EngineCapability
    inputFormats: list[str]
    outputFormats: list[str]
    targetPrinters: list[str]
    features: list[FeatureInfo]
    limits: Limits
    profiles: list[ProfileCapability]
    validatedProfiles: list[str] = Field(description="Vazio até haver paridade comprovada com o QIDI Studio.")
    parityWithQidiStudio: Literal["unverified", "verified"]
    sendsToPrinter: Literal[False] = False
    notes: list[str]
    autoProfiles: AutoProfilesInfo


class Health(BaseModel):
    status: Literal["ok"]
    apiVersion: Literal["v1"]


class PairingExchangeRequest(BaseModel):
    model_config = ConfigDict(extra="forbid")
    code: str = Field(
        min_length=8,
        max_length=64,
        description="Código curto do 'pair' (ex.: 'ABCD-EFGH'; hífen/espaço/minúsculas aceitos) ou o token qp_ do QR",
    )


class PairingExchangeResponse(BaseModel):
    token: str
    tokenType: Literal["Bearer"]
