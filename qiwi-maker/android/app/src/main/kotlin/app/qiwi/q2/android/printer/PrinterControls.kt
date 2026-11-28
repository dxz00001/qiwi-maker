package app.qiwi.q2.android.printer

import app.qiwi.q2.model.AppText

import app.qiwi.q2.domain.PrinterAction
import app.qiwi.q2.domain.gcode.GCodePreflight
import app.qiwi.q2.domain.gcode.KlipperLine
import app.qiwi.q2.model.PrinterSnapshot
import app.qiwi.q2.model.PrinterState
import app.qiwi.q2.model.TargetPrinterProfile
import java.util.Locale

enum class Heater(private val labelSource: String, val klipperName: String, val feminine: Boolean) {
    NOZZLE("Bico", "extruder", false),
    BED("Mesa", "heater_bed", true),
    CHAMBER("Câmara", "chamber", true),
;
    val label: String get() = AppText.get(labelSource)
}

/** Predefinições de material (bico/mesa/câmara, °C). Valores de referência comuns, não perfis validados. */
enum class MaterialPreset(private val labelSource: String, val nozzle: Int, val bed: Int, val chamber: Int) {
    PLA("PLA", 210, 60, 0),
    PETG("PETG", 240, 75, 0),
    ABS("ABS", 250, 100, 50),
    ASA("ASA", 255, 100, 50),
    TPU("TPU", 225, 50, 0),
    ;
    val label: String get() = AppText.get(labelSource)


    fun targetFor(h: Heater): Int = when (h) { Heater.NOZZLE -> nozzle; Heater.BED -> bed; Heater.CHAMBER -> chamber }
}

/**
 * Comandos manuais da impressora. Cada um declara a [action] da OperationPolicy que precisa permitir
 * (aquecer/ventilar/luz = HEAT; mover/extrudar/motores/velocidade = MOVE), valida limites e gera o
 * G-code exato que vai para `/printer/gcode/script`. Puro e testado.
 */
sealed class ControlCommand {
    abstract val action: PrinterAction
    /** Texto curto para a confirmação de um toque ("o que vai acontecer"). */
    abstract fun describe(): String
    abstract fun gcode(): String

    /** null = pode; senão o motivo em pt-BR. */
    open fun validate(s: PrinterSnapshot?, profile: TargetPrinterProfile = TargetPrinterProfile.QIDI_Q2): String? = null

    data class SetTemp(val heater: Heater, val target: Int) : ControlCommand() {
        override val action = PrinterAction.HEAT
        override fun describe() = if (target == 0) AppText.get("Desligar o aquecimento: {0}", heater.label.lowercase())
        else "Aquecer ${heater.label.lowercase()} a $target °C"
        override fun gcode() = when (heater) {
            Heater.NOZZLE -> "M104 S$target"
            Heater.BED -> "M140 S$target"
            Heater.CHAMBER -> "SET_HEATER_TEMPERATURE HEATER=chamber TARGET=$target"
        }
        override fun validate(s: PrinterSnapshot?, profile: TargetPrinterProfile): String? {
            val max = when (heater) {
                Heater.NOZZLE -> profile.maxNozzleTempC
                Heater.BED -> profile.maxBedTempC
                Heater.CHAMBER -> profile.maxChamberTempC ?: return AppText.get("A câmara desta impressora não tem aquecedor conhecido.")
            }
            if (heater == Heater.CHAMBER && s?.chamber == null) return AppText.get("Sensor da câmara não encontrado.")
            return when {
                target < 0 -> AppText.get("Temperatura inválida.")
                target > max -> AppText.get("Máximo para {0}: {1} °C.", heater.label.lowercase(), max.toInt())
                else -> null
            }
        }
    }

    data class SetFan(val fanName: String?, val label: String, val percent: Int) : ControlCommand() {
        override val action = PrinterAction.HEAT
        override fun describe() = AppText.get("Ventoinha {0} em {1}%", label, percent)
        override fun gcode(): String {
            val v = percent.coerceIn(0, 100)
            return if (fanName == null) "M106 S${(v * 255 + 50) / 100}"
            else "SET_FAN_SPEED FAN=$fanName SPEED=${String.format(Locale.US, "%.2f", v / 100.0)}"
        }
        override fun validate(s: PrinterSnapshot?, profile: TargetPrinterProfile): String? = when {
            percent !in 0..100 -> "Use 0 a 100%."
            fanName != null && !SAFE_NAME.matches(fanName) -> AppText.get("Nome de ventoinha inválido.")
            else -> null
        }
    }

    /** Luz da câmara: só o pino "caselight", valor 0 ou 1. */
    data class Light(val on: Boolean) : ControlCommand() {
        override val action = PrinterAction.HEAT
        override fun describe() = if (on) AppText.get("Acender a luz") else AppText.get("Apagar a luz")
        override fun gcode() = "SET_PIN PIN=caselight VALUE=${if (on) 1 else 0}"
    }

    data class Jog(val axis: Char, val mm: Double) : ControlCommand() {
        override val action = PrinterAction.MOVE
        override fun describe() = AppText.get("Mover {0} {1}{2} mm", axis, if (mm > 0) "+" else "", fmt(mm))
        override fun gcode() = "G91\nG1 $axis${fmt(mm)} F${if (axis == 'Z') 600 else 6000}\nG90"
        override fun validate(s: PrinterSnapshot?, profile: TargetPrinterProfile): String? = when {
            axis !in "XYZ" -> AppText.get("Eixo inválido.")
            kotlin.math.abs(mm) !in JOG_STEPS.min()..JOG_STEPS.max() -> AppText.get("Passo inválido.")
            busy(s) -> AppText.get("Bloqueado durante a impressão.")
            else -> null
        }
    }

    data class Home(val axes: String = "") : ControlCommand() {
        override val action = PrinterAction.MOVE
        override fun describe() = if (axes.isEmpty()) AppText.get("Levar todos os eixos à origem") else AppText.get("Levar {0} à origem", axes.toList().joinToString("/"))
        override fun gcode() = if (axes.isEmpty()) "G28" else "G28 " + axes.toList().joinToString(" ")
        override fun validate(s: PrinterSnapshot?, profile: TargetPrinterProfile): String? = when {
            axes.any { it !in "XYZ" } -> AppText.get("Eixo inválido.")
            busy(s) -> AppText.get("Bloqueado durante a impressão.")
            else -> null
        }
    }

    /** Extrudar (+) ou retrair (−) filamento: só com o bico a ≥ 170 °C. */
    data class Extrude(val mm: Int) : ControlCommand() {
        override val action = PrinterAction.MOVE
        override fun describe() = if (mm > 0) "Extrudar $mm mm" else "Retrair ${-mm} mm"
        override fun gcode() = "M83\nG1 E$mm F300"
        override fun validate(s: PrinterSnapshot?, profile: TargetPrinterProfile): String? = when {
            mm == 0 || kotlin.math.abs(mm) > 100 -> AppText.get("Use até 100 mm.")
            busy(s) -> AppText.get("Bloqueado durante a impressão.")
            (s?.extruder?.current ?: 0.0) < MIN_EXTRUDE_TEMP -> AppText.get("Aqueça o bico a pelo menos {0} °C antes de extrudar.", MIN_EXTRUDE_TEMP)
            else -> null
        }
    }

    data object MotorsOff : ControlCommand() {
        override val action = PrinterAction.MOVE
        override fun describe() = AppText.get("Desligar os motores")
        override fun gcode() = "M84"
        override fun validate(s: PrinterSnapshot?, profile: TargetPrinterProfile): String? = if (busy(s)) AppText.get("Bloqueado durante a impressão.") else null
    }

    data class Speed(val percent: Int) : ControlCommand() {
        override val action = PrinterAction.MOVE
        override fun describe() = AppText.get("Velocidade da impressão em {0}%", percent)
        override fun gcode() = "M220 S$percent"
        override fun validate(s: PrinterSnapshot?, profile: TargetPrinterProfile): String? = when {
            percent !in 10..300 -> "Use 10 a 300%."
            !printing(s) -> AppText.get("Só durante a impressão.")
            else -> null
        }
    }

    data class Flow(val percent: Int) : ControlCommand() {
        override val action = PrinterAction.MOVE
        override fun describe() = AppText.get("Fluxo de filamento em {0}%", percent)
        override fun gcode() = "M221 S$percent"
        override fun validate(s: PrinterSnapshot?, profile: TargetPrinterProfile): String? = when {
            percent !in 50..150 -> "Use 50 a 150%."
            !printing(s) -> AppText.get("Só durante a impressão.")
            else -> null
        }
    }

    /** Ajuste fino de Z (babystep) durante a impressão: ±0.01/0.05 mm. */
    data class Babystep(val mm: Double) : ControlCommand() {
        override val action = PrinterAction.MOVE
        override fun describe() = AppText.get("Ajuste fino de Z {0}{1} mm", if (mm > 0) "+" else "", fmt(mm))
        override fun gcode() = "SET_GCODE_OFFSET Z_ADJUST=${fmt(mm)} MOVE=1"
        override fun validate(s: PrinterSnapshot?, profile: TargetPrinterProfile): String? = when {
            kotlin.math.abs(mm) > 0.05 || mm == 0.0 -> AppText.get("Use passos de até 0,05 mm.")
            !printing(s) -> AppText.get("Só durante a impressão.")
            else -> null
        }
    }

    /** Macro de filamento da QIDI (se existir) ou alternativa aquecer + extrudar/retrair. */
    data class Macro(val name: String, val label: String) : ControlCommand() {
        override val action = PrinterAction.MOVE
        override fun describe() = label
        override fun gcode() = name
        override fun validate(s: PrinterSnapshot?, profile: TargetPrinterProfile): String? = when {
            name !in FILAMENT_MACROS -> AppText.get("Macro não permitida.")
            busy(s) -> AppText.get("Bloqueado durante a impressão.")
            else -> null
        }
    }

    /** Linha do Console (já conferida por [ConsoleRules]). */
    data class Console(val line: String) : ControlCommand() {
        override val action = PrinterAction.MOVE
        override fun describe() = AppText.get("Console: {0}", line)
        override fun gcode() = line.trim()
        override fun validate(s: PrinterSnapshot?, profile: TargetPrinterProfile): String? = ConsoleRules.check(line)
    }

    /**
     * Escolhe o slot do QIDI Box para a próxima impressão (`SAVE_VARIABLE`, igual ao QIDI Studio). Parâmetros FIXOS:
     * o nome do slot precisa ser "slot" + 1–2 dígitos (vindo da leitura da própria Q2). Só com a Q2 parada.
     */
    data class SetBoxSlot(val slotName: String) : ControlCommand() {
        override val action = PrinterAction.HEAT
        override fun describe() = AppText.get("Usar o {0} do QIDI Box", slotName.replace("slot", "slot "))
        override fun gcode() = "SAVE_VARIABLE VARIABLE=value_t0 VALUE=\"'$slotName'\""
        override fun validate(s: PrinterSnapshot?, profile: TargetPrinterProfile): String? = when {
            !Regex("slot\\d{1,2}").matches(slotName) -> AppText.get("Slot inválido.")
            s == null || s.state != PrinterState.READY && s.state != PrinterState.COMPLETED && s.state != PrinterState.CANCELLED -> AppText.get("Só com a Q2 parada (em standby).")
            else -> null
        }
    }

    /** Liga/desliga o QIDI Box (desligado = bobina externa). `SAVE_VARIABLE VARIABLE=enable_box`. */
    data class SetBoxEnabled(val on: Boolean) : ControlCommand() {
        override val action = PrinterAction.HEAT
        override fun describe() = if (on) AppText.get("Alimentar pelo QIDI Box") else AppText.get("Usar a bobina externa")
        override fun gcode() = "SAVE_VARIABLE VARIABLE=enable_box VALUE=${if (on) 1 else 0}"
        override fun validate(s: PrinterSnapshot?, profile: TargetPrinterProfile): String? =
            if (s == null || s.state != PrinterState.READY && s.state != PrinterState.COMPLETED && s.state != PrinterState.CANCELLED) AppText.get("Só com a Q2 parada (em standby).") else null
    }

    companion object {
        val JOG_STEPS = listOf(0.1, 1.0, 10.0, 50.0)
        const val MIN_EXTRUDE_TEMP = 170
        val FILAMENT_MACROS = setOf("LOAD_FILAMENT", "UNLOAD_FILAMENT")
        private val SAFE_NAME = Regex("[A-Za-z0-9_]{1,40}")

        fun fmt(v: Double): String = String.format(Locale.US, "%.2f", v).trimEnd('0').trimEnd('.')
        fun printing(s: PrinterSnapshot?) = s?.state == PrinterState.PRINTING || s?.state == PrinterState.PAUSED
        fun busy(s: PrinterSnapshot?) = s?.state == PrinterState.PRINTING || s?.state == PrinterState.HEATING || s?.state == PrinterState.PAUSED
    }
}

/** Linha única digitada no Console: passa pelas mesmas listas do pré-voo (proibidos/permitidos). */
object ConsoleRules {
    private val EXTRA_READ_ONLY = setOf("M114", "M115", "GET_POSITION", "QUERY_ENDSTOPS", "STATUS", "HELP", "M105")

    /** null = pode enviar; senão motivo. Comandos de estado/config persistente são sempre bloqueados. */
    fun check(line: String): String? {
        val t = line.trim()
        if (t.isEmpty()) return AppText.get("Digite um comando.")
        if (t.contains('\n') || t.length > 200) return AppText.get("Um comando por vez (até 200 caracteres).")
        val parsed = KlipperLine.parse(t) ?: return AppText.get("Comando não reconhecido.")
        val cmd = parsed.command
        GCodePreflight.FORBIDDEN[cmd]?.let { return AppText.get("Comando proibido: {0}.", AppText.get(it)) }
        if (cmd !in GCodePreflight.ALLOWED && cmd !in EXTRA_READ_ONLY) return AppText.get("Comando \"{0}\" não está na lista permitida.", cmd)
        return null
    }
}

/** Liberação dos controles remotos (P0-01), por impressora: checklist + declaração do dono. Puro e testado. */
object ControlUnlock {
    val CHECKLIST get() = listOf(
        AppText.get("Inspecionei a parte elétrica e a fonte"),
        AppText.get("Conferi o cabo de energia e a tomada"),
        AppText.get("As ventoinhas estão funcionando"),
        AppText.get("Identifiquei a causa do desligamento inesperado"),
    )
    const val OWNER_STATEMENT = "Eu, dono da impressora, libero os controles remotos"
    val LOCKED_TITLE: String get() = AppText.get("Controles bloqueados por segurança")
    val LOCKED_BODY: String get() = AppText.get("A Q2 teve um desligamento inesperado.")

    fun canUnlock(checked: Set<Int>, ownerConfirmed: Boolean): Boolean =
        ownerConfirmed && checked.containsAll(CHECKLIST.indices.toSet())

    fun auditDetail(printerName: String, atText: String): String =
        AppText.get("Controles liberados para \"{0}\" em {1}. Checklist: ", printerName, atText) + CHECKLIST.joinToString("; ") + ". " + OWNER_STATEMENT + "."
}

/** "Printer is ready" → "Impressora pronta" etc. Puro e testado. */
object KlipperText {
    private val EXACT get() = mapOf(
        "printer is ready" to AppText.get("Impressora pronta"),
        "ready" to AppText.get("Pronta"),
        "standby" to "Em espera",
        "printing" to AppText.get("Imprimindo"),
        "paused" to AppText.get("Pausada"),
        "complete" to AppText.get("Concluída"),
        "completed" to AppText.get("Concluída"),
        "cancelled" to AppText.get("Cancelada"),
        "error" to AppText.get("Erro"),
        "startup" to AppText.get("Iniciando"),
        "shutdown" to AppText.get("Desligada por segurança"),
        "disconnected" to "Desconectada",
    )

    fun translate(msg: String?): String? {
        val raw = msg?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        EXACT[raw.lowercase().trimEnd('.')]?.let { return it }
        return when {
            raw.startsWith("Klipper reports: SHUTDOWN", true) -> AppText.get("O Klipper desligou a impressora por segurança (SHUTDOWN). Veja a tela da impressora.")
            raw.contains("Printer is shutdown", true) -> AppText.get("Impressora desligada por segurança. Veja a tela da impressora.")
            raw.contains("Klipper state: Startup", true) || raw.contains("Printer is not ready", true) -> AppText.get("O Klipper está iniciando…")
            raw.contains("Klipper state: Disconnect", true) -> AppText.get("O Klipper está desconectado.")
            raw.contains("Lost communication with MCU", true) -> AppText.get("Perdeu comunicação com a placa da impressora (MCU).")
            raw.contains("Move out of range", true) -> AppText.get("Movimento fora dos limites.")
            raw.contains("Must home axis first", true) -> AppText.get("Leve os eixos à origem primeiro.")
            raw.contains("Extrude below minimum temp", true) -> AppText.get("Bico frio demais para extrudar.")
            raw.contains("Heater", true) && raw.contains("not heating at expected rate", true) -> AppText.get("Aquecedor não está esquentando como esperado.")
            else -> raw
        }
    }

    /** "cauda_removida_0.2mm.gcode.3mf" → "cauda removida 0.2mm". */
    fun cleanFileName(name: String?): String {
        val base = name?.substringAfterLast('/')?.trim().orEmpty()
        if (base.isEmpty()) return "–"
        val noExt = base.replace(Regex("(\\.gcode)?\\.3mf$|\\.gcode$|\\.g$", RegexOption.IGNORE_CASE), "")
        return noExt.replace('_', ' ').replace(Regex("\\s+"), " ").trim().ifEmpty { base }
    }
}
