package app.qiwi.q2.android.ui.prepare

import java.io.File

/**
 * Quadros de time-lapse no G-code (puro, testado): `TIMELAPSE_TAKE_FRAME` logo após cada `;LAYER_CHANGE`,
 * como o perfil da Q2 no QIDI Studio. A macro do Moonraker só fotografa com o time-lapse ligado na Q2,
 * e o Klipper só responde "Unknown command" (sem parar a impressão) se a macro não existir.
 */
internal object TimelapseFrames {
    const val COMMAND = "TIMELAPSE_TAKE_FRAME"

    fun isLayerChange(line: String): Boolean = line.trim() == ";LAYER_CHANGE"

    /** Arquivo que já tem quadros fica intacto. Nunca lança; devolve true se o arquivo mudou (recalcular o SHA-256). */
    fun ensure(gcode: File): Boolean = try {
        val already = gcode.bufferedReader().useLines { lines -> lines.any { it.trimStart().startsWith(COMMAND) } }
        if (already) false else {
            val tmp = File(gcode.parentFile, gcode.name + ".lapse")
            var added = 0
            gcode.bufferedReader().use { r ->
                tmp.bufferedWriter().use { w ->
                    r.lineSequence().forEach { line ->
                        w.write(line); w.newLine()
                        if (isLayerChange(line)) { w.write(COMMAND); w.newLine(); added++ }
                    }
                }
            }
            when {
                added == 0 -> { tmp.delete(); false }
                tmp.renameTo(gcode) -> true
                else -> { tmp.copyTo(gcode, overwrite = true); tmp.delete(); true }
            }
        }
    } catch (e: Exception) {
        File(gcode.parentFile, gcode.name + ".lapse").delete()
        false
    }
}
