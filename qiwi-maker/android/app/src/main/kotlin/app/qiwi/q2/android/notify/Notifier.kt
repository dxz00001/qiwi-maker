package app.qiwi.q2.android.notify

import app.qiwi.q2.model.AppText

import android.Manifest
import android.app.Activity
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.app.Notification
import app.qiwi.q2.android.MainActivity
import app.qiwi.q2.android.R

/** App em primeiro plano? (contador de Activities iniciadas; sem dependências extras). */
object AppForeground : Application.ActivityLifecycleCallbacks {
    @Volatile var started = 0
        private set
    val isForeground: Boolean get() = started > 0

    override fun onActivityStarted(activity: Activity) { started++ }
    override fun onActivityStopped(activity: Activity) { started = (started - 1).coerceAtLeast(0) }
    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
    override fun onActivityResumed(activity: Activity) = Unit
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit
}

/**
 * Notificações locais: progresso do "Imprimir na Q2" em segundo plano, "Pronto para enviar à Q2"
 * e fim/erro de impressão. Sem rede própria; nada sai do aparelho.
 */
class Notifier(private val context: Context) {
    init {
        nm()?.createNotificationChannel(NotificationChannel(CH_PROGRESS, AppText.get("Preparando impressões"), NotificationManager.IMPORTANCE_LOW))
        nm()?.createNotificationChannel(NotificationChannel(CH_DONE, AppText.get("Impressões"), NotificationManager.IMPORTANCE_DEFAULT))
    }

    private fun nm(): NotificationManager? = context.getSystemService(NotificationManager::class.java)

    private fun allowed(): Boolean =
        Build.VERSION.SDK_INT < 33 || context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun openApp(): PendingIntent = PendingIntent.getActivity(
        context, 0,
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun post(id: Int, b: Notification.Builder) {
        if (!allowed()) return
        runCatching { nm()?.notify(id, b.build()) }
    }

    fun progress(title: String, text: String, percent: Int? = null) {
        if (AppForeground.isForeground) return
        post(
            ID_PROGRESS,
            Notification.Builder(context, CH_PROGRESS).setSmallIcon(R.drawable.ic_stat_qiwi)
                .setContentTitle(title).setContentText(text).setOngoing(true).setOnlyAlertOnce(true)
                .setProgress(100, percent ?: 0, percent == null).setContentIntent(openApp()),
        )
    }

    /** Notificação do serviço de progresso (sempre visível enquanto o serviço roda). */
    fun progressNotification(title: String, text: String, percent: Int?): Notification =
        Notification.Builder(context, CH_PROGRESS).setSmallIcon(R.drawable.ic_stat_qiwi)
            .setContentTitle(title).setContentText(text).setOngoing(true).setOnlyAlertOnce(true)
            .setProgress(100, percent ?: 0, percent == null).setContentIntent(openApp()).build()

    fun updateProgress(title: String, text: String, percent: Int?) {
        if (!allowed()) return
        runCatching { nm()?.notify(ID_PROGRESS, progressNotification(title, text, percent)) }
    }

    fun clearProgress() { runCatching { nm()?.cancel(ID_PROGRESS) } }

    fun ready(modelTitle: String) {
        clearProgress()
        if (AppForeground.isForeground) return
        post(
            ID_DONE,
            Notification.Builder(context, CH_DONE).setSmallIcon(R.drawable.ic_stat_qiwi)
                .setContentTitle(AppText.get("Pronto para enviar à Q2")).setContentText(modelTitle).setAutoCancel(true).setContentIntent(openApp()),
        )
    }

    fun message(title: String, text: String) {
        clearProgress()
        post(
            ID_DONE + 1,
            Notification.Builder(context, CH_DONE).setSmallIcon(R.drawable.ic_stat_qiwi)
                .setContentTitle(title).setContentText(text).setAutoCancel(true).setContentIntent(openApp()),
        )
    }

    companion object {
        const val CH_PROGRESS = "qiwi_progress"
        const val CH_DONE = "qiwi_done"
        const val ID_PROGRESS = 4101
        const val ID_DONE = 4102
    }
}
