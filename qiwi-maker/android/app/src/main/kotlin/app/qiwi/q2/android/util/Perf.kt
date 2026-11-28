package app.qiwi.q2.android.util

import android.os.Process
import android.os.SystemClock
import android.util.Log

/**
 * Medições de desempenho (logcat: `adb logcat -s QiwiPerf`). Tudo em milissegundos desde o início do
 * processo, para o CI mostrar: primeiro frame, primeiros itens do feed (cache e rede, por fonte),
 * duração de cada carga oculta.
 */
object Perf {
    const val TAG = "QiwiPerf"

    /** ms desde o início do processo (API 24+; minSdk é 26). */
    fun sinceProcessStart(): Long = SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime()

    private val marks = java.util.concurrent.ConcurrentHashMap<String, Long>()
    private val details = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** Registra um marco único (só o primeiro vale) e escreve no logcat. */
    fun mark(name: String, detail: String? = null) {
        val t = sinceProcessStart()
        if (marks.putIfAbsent(name, t) == null) {
            if (detail != null) details[name] = detail
            runCatching { Log.i(TAG, "$name t=${t}ms" + (detail?.let { " $it" } ?: "")) }
        }
    }

    /** Detalhe (ex.: "items=20") de cada marco. */
    fun details(): Map<String, String> = details.toMap()

    /** Só para os testes de velocidade: zera os marcos para medir uma segunda abertura do app. */
    fun resetForTest() { marks.clear(); details.clear() }

    /** Cópia dos marcos (ms desde o início do processo) para os testes de velocidade do CI. */
    fun snapshot(): Map<String, Long> = marks.toMap()

    /** Escreve uma duração medida (não é marco único). */
    fun duration(name: String, ms: Long, detail: String? = null) {
        runCatching { Log.i(TAG, "$name dur=${ms}ms" + (detail?.let { " $it" } ?: "")) }
    }

    inline fun <T> timed(name: String, detail: String? = null, block: () -> T): T {
        val t0 = SystemClock.elapsedRealtime()
        try {
            return block()
        } finally {
            duration(name, SystemClock.elapsedRealtime() - t0, detail)
        }
    }

    /** "2,3 s" / "850 ms" para a tela de diagnóstico (puro). */
    fun label(ms: Long?): String = when {
        ms == null -> "–"
        ms < 1000 -> "$ms ms"
        else -> String.format(java.util.Locale.forLanguageTag("pt-BR"), "%.1f s", ms / 1000.0)
    }
}
