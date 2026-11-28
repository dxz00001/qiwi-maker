package app.qiwi.q2.android.notify

import androidx.core.content.edit
import app.qiwi.q2.model.AppText

import android.app.Notification
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequest
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.qiwi.q2.android.QiwiApp
import app.qiwi.q2.android.printer.KlipperText
import app.qiwi.q2.android.printer.PrintTimes
import app.qiwi.q2.model.PrinterState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.TimeUnit

/** Evento de impressão que vale uma notificação. */
enum class WatchEvent(private val titleSource: String) { DONE("Impressão concluída"), ERROR("Erro na impressora"), PAUSED("Impressão pausada"), CANCELLED("Impressão cancelada") ;
    val title: String get() = AppText.get(titleSource)
}

/** Transições que notificam (puro, testado). Primeira leitura nunca notifica; nada se repete. */
object PrintWatchRules {
    private val ACTIVE = setOf(PrinterState.PRINTING, PrinterState.PAUSED, PrinterState.HEATING)

    fun event(prev: PrinterState?, now: PrinterState): WatchEvent? = when {
        prev == null || prev == now -> null
        now == PrinterState.COMPLETED && prev in ACTIVE -> WatchEvent.DONE
        now == PrinterState.CANCELLED && prev in ACTIVE -> WatchEvent.CANCELLED
        now == PrinterState.ERROR -> WatchEvent.ERROR
        now == PrinterState.PAUSED && prev == PrinterState.PRINTING -> WatchEvent.PAUSED
        else -> null
    }

    fun isActive(s: PrinterState) = s in ACTIVE
}

/** Último estado visto por impressora (compartilhado entre o Worker e o serviço: sem aviso repetido). */
class PrintWatchStore(context: Context) {
    private val prefs = context.getSharedPreferences("print_watch", Context.MODE_PRIVATE)
    fun last(printerId: String): PrinterState? = prefs.getString(printerId, null)?.let { n -> PrinterState.entries.firstOrNull { it.name == n } }
    @Synchronized
    fun update(printerId: String, now: PrinterState): WatchEvent? {
        val ev = PrintWatchRules.event(last(printerId), now)
        prefs.edit { putString(printerId, now.name) }
        return ev
    }
}

/** Verificação periódica (15 min) com o app fechado: só leitura do status das impressoras salvas. */
class PrintWatchWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as? QiwiApp ?: return Result.success()
        val c = app.container
        if (!c.settings.current().notifyPrintEvents) return Result.success()
        val store = PrintWatchStore(applicationContext)
        c.printers.observeAll().first().filter { !it.isSimulated }.forEach { p ->
            val snap = withTimeoutOrNull(15_000) { runCatching { c.connections.adapterFor(p).snapshotOnce().getOrNull() }.getOrNull() } ?: return@forEach
            if (snap.state == PrinterState.OFFLINE || snap.state == PrinterState.UNKNOWN) return@forEach
            store.update(p.id, snap.state)?.let { ev ->
                c.notifier.message(ev.title, "${p.name}: ${KlipperText.cleanFileName(snap.filename)}".removeSuffix(": –"))
            }
        }
        return Result.success()
    }

    companion object {
        private const val NAME = "qiwi_print_watch"

        fun schedule(context: Context) {
            val req = PeriodicWorkRequest.Builder(PrintWatchWorker::class.java, 15, TimeUnit.MINUTES)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            runCatching { WorkManager.getInstance(context).enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.KEEP, req) }
        }

        fun cancel(context: Context) {
            runCatching { WorkManager.getInstance(context).cancelUniqueWork(NAME) }
        }
    }
}

/**
 * Serviço leve em primeiro plano enquanto há impressão: progresso na notificação (leitura a cada 10 s)
 * e encerra sozinho quando a impressão termina, com o aviso final. Só leitura; nunca envia comando.
 */
class PrintProgressService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val printerId = intent?.getStringExtra(EXTRA_PRINTER) ?: run { stopSelf(); return START_NOT_STICKY }
        val notifier = Notifier(this)
        val first = notifier.progressNotification(AppText.get("Imprimindo"), AppText.get("Lendo o status…"), null)
        if (Build.VERSION.SDK_INT >= 29) startForeground(Notifier.ID_PROGRESS, first, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else startForeground(Notifier.ID_PROGRESS, first)
        if (job?.isActive == true) return START_NOT_STICKY
        job = scope.launch {
            val c = (application as? QiwiApp)?.container ?: return@launch stopSelf()
            val store = PrintWatchStore(this@PrintProgressService)
            var failures = 0
            while (true) {
                val p = c.printers.get(printerId) ?: break
                val snap = withTimeoutOrNull(15_000) { runCatching { c.connections.adapterFor(p).snapshotOnce().getOrNull() }.getOrNull() }
                if (snap == null || snap.state == PrinterState.OFFLINE) {
                    if (++failures >= 6) break
                } else {
                    failures = 0
                    val ev = store.update(p.id, snap.state)
                    if (!PrintWatchRules.isActive(snap.state)) {
                        ev?.let { notifier.message(it.title, "${p.name}: ${KlipperText.cleanFileName(snap.filename)}") }
                        break
                    }
                    val pct = snap.progress?.let { (it * 100).toInt().coerceIn(0, 100) }
                    val eta = PrintTimes.remainingSec(snap)?.let { " · " + PrintTimes.finishLabel(System.currentTimeMillis(), it) }.orEmpty()
                    notifier.updateProgress(
                        "${p.name}: ${KlipperText.cleanFileName(snap.filename)}",
                        (pct?.let { "$it%" } ?: AppText.get("Imprimindo")) + eta,
                        pct,
                    )
                }
                delay(10_000)
            }
            stopSelf()
        }
        return START_NOT_STICKY
    }

    /** Android 15+ grants dataSync services six background hours; missing this crashes the app. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        job?.cancel()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_PRINTER = "printerId"

        fun start(context: Context, printerId: String) {
            runCatching {
                context.startForegroundService(Intent(context, PrintProgressService::class.java).putExtra(EXTRA_PRINTER, printerId))
            }
        }
    }
}
