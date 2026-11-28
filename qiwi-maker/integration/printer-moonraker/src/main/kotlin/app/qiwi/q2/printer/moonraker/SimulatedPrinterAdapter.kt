package app.qiwi.q2.printer.moonraker

import app.qiwi.q2.model.AppText

import app.qiwi.q2.domain.PrinterAdapter
import app.qiwi.q2.domain.PrinterError
import app.qiwi.q2.domain.UserApproval
import app.qiwi.q2.domain.gcode.VerifiedGCode
import app.qiwi.q2.model.CameraEndpoint
import app.qiwi.q2.model.DataOrigin
import app.qiwi.q2.model.Endpoint
import app.qiwi.q2.model.PrintJobId
import app.qiwi.q2.model.PrintRecord
import app.qiwi.q2.model.PrinterCapabilities
import app.qiwi.q2.model.PrinterFile
import app.qiwi.q2.model.PrinterSnapshot
import app.qiwi.q2.model.PrinterState
import app.qiwi.q2.model.ProbeResult
import app.qiwi.q2.model.ProbeStep
import app.qiwi.q2.model.RemoteJobStatus
import app.qiwi.q2.model.Temperature
import app.qiwi.q2.model.UploadReceipt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlin.math.sin

/**
 * Simulador rotulado (DataOrigin.MOCK) para demonstração e testes de UI.
 * Não fala com rede e recusa qualquer comando: OperationPolicy também nega ações com MOCK.
 */
class SimulatedPrinterAdapter(
    override val endpoint: Endpoint = Endpoint("simulador.local", 7125),
    private val clock: () -> Long = System::currentTimeMillis,
    private val periodMs: Long = 1_000L,
) : PrinterAdapter {

    private val caps = PrinterCapabilities(
        klipperObjects = setOf("webhooks", "print_stats", "virtual_sdcard", "display_status", "extruder", "heater_bed", SnapshotMapper.CHAMBER_OBJECT),
        moonrakerComponents = setOf("file_manager", "history", "webcam"),
        hasFileManager = true, hasHistory = true, hasWebcamApi = false, hasChamberSensor = true,
        qidiBoxDetected = null, authRequired = false,
    )

    override suspend fun probe(): ProbeResult = ProbeResult(
        endpoint, true, "SIMULADOR", "1.4.0", "ready", "SIMULADOR", "qiwi-simulador", caps,
        listOf(ProbeStep(AppText.get("Simulador"), "-", "-", null, 0, true, AppText.get("Dados de demonstração — nenhuma impressora real"))), clock(),
    )

    override suspend fun capabilities(): PrinterCapabilities = caps

    override suspend fun snapshotOnce(): Result<PrinterSnapshot> = Result.success(snapshotAt(clock()))

    override fun status(): Flow<PrinterSnapshot> = flow {
        while (true) { emit(snapshotAt(clock())); delay(periodMs) }
    }

    /** Ciclo determinístico de 10 min: pronta → aquecendo → imprimindo → concluída. */
    internal fun snapshotAt(now: Long): PrinterSnapshot {
        val t = (now / 1000) % 600
        val (state, progress) = when {
            t < 60 -> PrinterState.READY to null
            t < 120 -> PrinterState.HEATING to 0.0
            t < 540 -> PrinterState.PRINTING to (t - 120) / 420.0
            else -> PrinterState.COMPLETED to 1.0
        }
        val active = state == PrinterState.HEATING || state == PrinterState.PRINTING
        val nozzleTarget = if (active) 220.0 else 0.0
        val bedTarget = if (active) 60.0 else 0.0
        val heatFrac = if (state == PrinterState.HEATING) (t - 60) / 60.0 else 1.0
        val nozzle = if (active) 25 + (nozzleTarget - 25) * heatFrac + sin(t / 3.0) * 0.4 else 26.0
        val bed = if (active) 25 + (bedTarget - 25) * heatFrac else 25.5
        return PrinterSnapshot(
            state = state, klippyState = "ready", stateMessage = AppText.get("Simulador QIWI Maker — dados fictícios"),
            extruder = Temperature(nozzle, nozzleTarget), bed = Temperature(bed, bedTarget), chamber = Temperature(31.0, 0.0),
            progress = progress, filename = if (state == PrinterState.READY) null else "[Demo] cubo_calibracao.gcode",
            printDurationSec = if (state == PrinterState.PRINTING) (t - 120).toDouble() else null, totalDurationSec = null,
            currentLayer = progress?.let { (it * 100).toInt() }, totalLayers = if (progress != null) 100 else null,
            receivedAtMillis = now, origin = DataOrigin.MOCK,
        )
    }

    override suspend fun listFiles(): Result<List<PrinterFile>> =
        Result.success(listOf(PrinterFile("[Demo] cubo_calibracao.gcode", 1_234_567, clock() / 1000.0)))

    override suspend fun getHistory(limit: Int): Result<List<PrintRecord>> = Result.success(
        listOf(
            PrintRecord("demo-2", "[Demo] suporte_celular.gcode", RemoteJobStatus.COMPLETED, 1.7e9, 1.7e9 + 5400, 5400.0, 4200.0),
            PrintRecord("demo-1", "[Demo] engrenagem.gcode", RemoteJobStatus.CANCELLED, 1.69e9, 1.69e9 + 900, 900.0, 600.0),
        ).take(limit),
    )

    override suspend fun cameras(): Result<List<CameraEndpoint>> = Result.success(emptyList())

    private fun refuse(): Nothing = throw PrinterError.Blocked(AppText.get("Simulador: nenhum comando é executado em modo demonstração."))
    override suspend fun upload(gcode: VerifiedGCode): Result<UploadReceipt> = runCatching { refuse() }
    override suspend fun confirmUploaded(receipt: UploadReceipt): Result<app.qiwi.q2.model.RemoteFile> = runCatching { refuse() }
    override suspend fun start(receipt: UploadReceipt, approval: UserApproval): Result<PrintJobId> = runCatching { refuse() }
    override suspend fun awaitPrintStart(timeoutMs: Long): Result<app.qiwi.q2.domain.PrintStartObserved> = runCatching { refuse() }
    override suspend fun pause(approval: UserApproval): Result<Unit> = runCatching { refuse() }
    override suspend fun resume(approval: UserApproval): Result<Unit> = runCatching { refuse() }
    override suspend fun cancel(approval: UserApproval): Result<Unit> = runCatching { refuse() }
}
