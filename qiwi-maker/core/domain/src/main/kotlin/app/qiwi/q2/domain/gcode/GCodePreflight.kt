package app.qiwi.q2.domain.gcode

import app.qiwi.q2.model.AppText

import app.qiwi.q2.model.TargetPrinterProfile
import app.qiwi.q2.domain.io.BoundedLineReader
import java.io.File
import java.io.InputStream
import java.security.MessageDigest

enum class Severity { BLOCK, WARN, INFO }

/**
 * Problema achado pelo pré-voo. [text] é a linha original (cortada), para a seção "Detalhes" da UI:
 * o usuário vê a mensagem curta e pode copiar a linha exata que foi recusada.
 */
data class PreflightIssue(
    val code: String,
    val severity: Severity,
    val message: String,
    val line: Int? = null,
    val text: String? = null,
)

data class GCodeManifest(
    val sha256: String,
    val sizeBytes: Long,
    val targetProfileId: String,
    val engineId: String,
    val engineVersion: String?,
    val declaredPrinterModel: String?,
    val maxX: Double?, val maxY: Double?, val maxZ: Double?,
    val minX: Double?, val minY: Double?,
    val maxNozzleTempC: Double?, val maxBedTempC: Double?, val maxChamberTempC: Double?,
    val toolsUsed: Set<Int>,
    val estimatedTimeSec: Long?,
    val filamentUsedMm: Double?,
    val lineCount: Int,
    /** Slicer-declared mass only; never inferred from length or an assumed material density. */
    val filamentGrams: Double? = null,
)

data class PreflightReport(val manifest: GCodeManifest, val issues: List<PreflightIssue>) {
    val blocking: List<PreflightIssue> get() = issues.filter { it.severity == Severity.BLOCK }
    val passed: Boolean get() = blocking.isEmpty()

    /** Recusa mais importante primeiro: a causa raiz (destino, origem) antes dos sintomas (linhas). */
    val primaryBlocking: PreflightIssue? get() = blocking.minByOrNull { priorityOf(it.code) }

    /**
     * Motivo REAL e curto da recusa, para a tela (pt-BR). null se aprovado.
     * Ex.: "O arquivo usa \"M142\" (linha 350), que a Q2 não aceita. (+2 outros problemas em Detalhes)".
     */
    fun summary(): String? {
        val first = primaryBlocking ?: return null
        val others = blocking.count { it !== first }
        return if (others == 0) first.message else AppText.get("{0} (+{1} {2} em Detalhes)", first.message, others, if (others == 1) "outro problema" else AppText.get("outros problemas"))
    }

    /** Texto técnico copiável: cada recusa com código, linha e o conteúdo da linha. */
    fun details(maxIssues: Int = 40): String = buildString {
        appendLine(AppText.get("Verificação QIWI Maker (pré-voo) — {0}", if (passed) AppText.get("aprovado") else AppText.get("recusado")))
        appendLine("motor=${manifest.engineId}${manifest.engineVersion?.let { " $it" } ?: ""}; impressora declarada=${manifest.declaredPrinterModel ?: "—"}; linhas=${manifest.lineCount}; sha256=${manifest.sha256.take(16)}…")
        blocking.sortedBy { priorityOf(it.code) }.take(maxIssues).forEach { i ->
            append("• [${i.code}]")
            i.line?.let { append(" linha $it") }
            i.text?.let { append(": `$it`") }
            appendLine()
            appendLine("  ${i.message}")
        }
        if (blocking.size > maxIssues) appendLine("… e mais ${blocking.size - maxIssues} recusas.")
        issues.filter { it.severity != Severity.BLOCK }.distinctBy { it.code }.forEach { appendLine("aviso [${it.code}]: ${it.message}") }
    }.trimEnd()

    private companion object {
        fun priorityOf(code: String): Int = when {
            code == "WRONG_TARGET" -> 0
            code == "MULTI_TOOL_UNSUPPORTED" -> 1
            code.startsWith("FOREIGN_") -> 2
            code == "NO_TARGET_HEADER" -> 3
            code.startsWith("FORBIDDEN_") -> 4
            code.startsWith("UNKNOWN_") -> 5
            code == "LINE_TOO_LONG" || code == "TOO_LARGE" || code == "NO_MOTION" -> 6
            code.endsWith("_TEMP") || code.startsWith("OUT_OF_BOUNDS") -> 7
            code == "UNTRUSTED_ENGINE" -> 9 // só pede confirmação: o conteúdo vem antes
            else -> 8
        }
    }
}

/** Só nasce de [GCodePreflight.verify] com relatório aprovado (Plano §16 invariantes). */
class VerifiedGCode internal constructor(val file: File, val remoteFileName: String, val report: PreflightReport) {
    val sha256: String get() = report.manifest.sha256
}

/** Proveniência do G-code. Só motores na lista confiável podem gerar arquivo enviável. */
data class GCodeProvenance(val engineId: String, val engineVersion: String?, val trustedEngine: Boolean)

/**
 * Verificador estático em duas etapas (Plano §21). Não garante impressão segura:
 * apenas recusa o que é comprovadamente incompatível ou perigoso.
 */
class GCodePreflight(
    private val profile: TargetPrinterProfile,
    private val supportsMultiTool: Boolean = false,
) {
    /**
     * [maxLineLength] vale para linhas com COMANDO. Linhas só de comentário podem ir até
     * [maxCommentLineLength]: o bloco de configuração do OrcaSlicer/QIDI Studio grava cada
     * template numa linha só (ex.: `; change_filament_gcode = …` da Q2 tem 3.636–3.724 bytes no
     * Orca 2.4.2 e no QIDI Studio), e o Klipper ignora comentários de qualquer tamanho.
     */
    data class Limits(
        val maxLineLength: Int = 4096,
        val maxCommentLineLength: Int = 64 * 1024,
        val maxBytes: Long = 512L * 1024 * 1024,
    )

    private val limits = Limits()

    fun analyze(input: InputStream, provenance: GCodeProvenance, sizeHint: Long? = null): PreflightReport {
        val digest = MessageDigest.getInstance("SHA-256")
        val counting = DigestCountingStream(input, digest)
        val issues = mutableListOf<PreflightIssue>()
        val st = ScanState()
        val reader = BoundedLineReader(counting, limits.maxCommentLineLength)
        var n = 0
        // Com recusas demais, para de registrar comandos mas continua lendo os comentários: o
        // printer_model do Orca/QIDI Studio fica no FIM do arquivo e é a causa raiz a mostrar.
        var saturated = false
        val discard = mutableListOf<PreflightIssue>()
        while (true) {
            val line = reader.next() ?: break
            n++
            if (counting.count > limits.maxBytes) {
                issues += PreflightIssue("TOO_LARGE", Severity.BLOCK, AppText.get("Arquivo excede {0} MB.", limits.maxBytes / (1024 * 1024)))
                break
            }
            when (line) {
                BoundedLineReader.Line.TooLong -> {
                    issues += PreflightIssue("LINE_TOO_LONG", Severity.BLOCK, AppText.get("Linha {0} muito longa (mais de {1} KB); o arquivo não parece G-code.", n, limits.maxCommentLineLength / 1024), n)
                    break
                }
                is BoundedLineReader.Line.Text -> {
                    val v = line.value
                    if (v.length > limits.maxLineLength && v.substringBefore(';').isNotBlank()) {
                        issues += PreflightIssue("LINE_TOO_LONG", Severity.BLOCK,
                            AppText.get("Linha {0} tem um comando com mais de {1} caracteres; o arquivo não parece G-code.", n, limits.maxLineLength), n, v.take(TEXT_MAX))
                        break
                    }
                    if (saturated) {
                        val semi = v.indexOf(';')
                        if (semi >= 0) { discard.clear(); scanComment(v.substring(semi + 1).trim(), n, st, discard) }
                    } else {
                        scanLine(v, n, st, issues)
                    }
                }
            }
            if (!saturated && issues.size > MAX_BLOCK_ISSUES && issues.count { it.severity == Severity.BLOCK } > MAX_BLOCK_ISSUES) saturated = true
        }
        st.lineCount = n
        if (st.lineCount == 0 || st.moves == 0) {
            issues += PreflightIssue("NO_MOTION", Severity.BLOCK, AppText.get("Arquivo sem movimentos de impressão."))
        }
        if (!provenance.trustedEngine) {
            issues += PreflightIssue("UNTRUSTED_ENGINE", Severity.BLOCK,
                AppText.get("G-code de origem não validada ({0}). Só envie arquivos fatiados por motor validado para a Q2.", provenance.engineId))
        }
        val declared = st.declaredModel
        if (declared == null) {
            issues += PreflightIssue("NO_TARGET_HEADER", Severity.BLOCK, AppText.get("O arquivo não declara a impressora de destino."))
        } else if (!profile.matchesPrinterModel(declared)) {
            issues += PreflightIssue("WRONG_TARGET", Severity.BLOCK,
                AppText.get("Este G-code foi gerado para \"{0}\", não para {1}.", declared, profile.displayName))
        }
        val eps = 0.5
        st.maxX?.let { if (it > profile.bedXmm + eps) issues += PreflightIssue("OUT_OF_BOUNDS_X", Severity.BLOCK, AppText.get("Movimento em X={0} mm excede a mesa ({1} mm).", fmt(it), fmt(profile.bedXmm))) }
        st.maxY?.let { if (it > profile.bedYmm + eps) issues += PreflightIssue("OUT_OF_BOUNDS_Y", Severity.BLOCK, AppText.get("Movimento em Y={0} mm excede a mesa ({1} mm).", fmt(it), fmt(profile.bedYmm))) }
        st.maxZ?.let { if (it > profile.maxZmm + eps) issues += PreflightIssue("OUT_OF_BOUNDS_Z", Severity.BLOCK, AppText.get("Altura Z={0} mm excede o volume ({1} mm).", fmt(it), fmt(profile.maxZmm))) }
        st.minX?.let { if (it < -5.0) issues += PreflightIssue("NEGATIVE_X", Severity.WARN, AppText.get("Movimento em X negativo ({0} mm); confira a purga/limpeza do perfil.", fmt(it))) }
        st.minY?.let { if (it < -5.0) issues += PreflightIssue("NEGATIVE_Y", Severity.WARN, AppText.get("Movimento em Y negativo ({0} mm); confira a purga/limpeza do perfil.", fmt(it))) }
        if (st.toolsUsed.size > 1 && !supportsMultiTool) {
            issues += PreflightIssue("MULTI_TOOL_UNSUPPORTED", Severity.BLOCK,
                AppText.get("O arquivo usa {0} ferramentas/cores, mas a QIDI Box não foi validada nesta impressora.", st.toolsUsed.size))
        }
        val bytes = counting.count
        val manifest = GCodeManifest(
            sha256 = digest.digest().toHex(),
            sizeBytes = sizeHint ?: bytes,
            targetProfileId = profile.id,
            engineId = provenance.engineId,
            engineVersion = provenance.engineVersion,
            declaredPrinterModel = declared,
            maxX = st.maxX, maxY = st.maxY, maxZ = st.maxZ, minX = st.minX, minY = st.minY,
            maxNozzleTempC = st.maxNozzle, maxBedTempC = st.maxBed, maxChamberTempC = st.maxChamber,
            toolsUsed = st.toolsUsed,
            estimatedTimeSec = st.estimatedTimeSec,
            filamentUsedMm = st.filamentMm,
            lineCount = st.lineCount,
            filamentGrams = st.totalFilamentGrams ?: st.filamentGrams,
        )
        return PreflightReport(manifest, issues.distinctBy { it.code to it.line })
    }

    /** Analisa o arquivo e devolve [VerifiedGCode] somente se nada bloqueia. */
    fun verify(file: File, remoteFileName: String, provenance: GCodeProvenance): Result<VerifiedGCode> {
        require(remoteFileName.matches(SAFE_NAME)) {
            AppText.get("Nome do arquivo na impressora inválido (\"{0}\"): use só letras sem acento, números, espaço, \".\", \"_\" ou \"-\", até 120 caracteres, terminando em .gcode.", remoteFileName.take(60))
        }
        val report = file.inputStream().use { analyze(it, provenance, file.length()) }
        return if (report.passed) Result.success(VerifiedGCode(file, remoteFileName, report))
        else Result.failure(PreflightFailed(report))
    }

    class PreflightFailed(val report: PreflightReport) :
        Exception(report.blocking.joinToString("\n") { it.message })

    private class ScanState {
        var absolute = true
        var x = 0.0; var y = 0.0; var z = 0.0
        var maxX: Double? = null; var maxY: Double? = null; var maxZ: Double? = null
        var minX: Double? = null; var minY: Double? = null
        var maxNozzle: Double? = null; var maxBed: Double? = null; var maxChamber: Double? = null
        val toolsUsed = sortedSetOf<Int>()
        var declaredModel: String? = null
        var estimatedTimeSec: Long? = null
        var filamentMm: Double? = null
        var filamentGrams: Double? = null
        var totalFilamentGrams: Double? = null
        var moves = 0
        var lineCount = 0
    }

    private fun scanLine(raw: String, n: Int, st: ScanState, all: MutableList<PreflightIssue>) {
        val before = all.size
        scanLineInner(raw, n, st, all)
        // Recusas desta linha levam o texto original (Detalhes copiáveis na UI).
        for (i in before until all.size) if (all[i].line == n && all[i].text == null) all[i] = all[i].copy(text = raw.trim().take(TEXT_MAX))
    }

    private fun scanLineInner(raw: String, n: Int, st: ScanState, issues: MutableList<PreflightIssue>) {
        val trimmed = raw.trim()
        val semi = trimmed.indexOf(';')
        val comment = if (semi >= 0) trimmed.substring(semi + 1).trim() else ""
        if (comment.isNotEmpty()) scanComment(comment, n, st, issues)
        val parsed = KlipperLine.parse(trimmed) ?: return
        val cmd = parsed.command
        if (cmd.isEmpty()) {
            issues += PreflightIssue("MALFORMED_$n", Severity.BLOCK, AppText.get("Linha {0} não é um comando G-code válido.", n), n)
            return
        }

        FORBIDDEN[cmd]?.let { issues += PreflightIssue("FORBIDDEN_$cmd", Severity.BLOCK, AppText.get("O arquivo usa \"{0}\" (linha {1}), que o QIWI Maker nunca envia: {2}.", cmd, n, AppText.get(it)), n); return }
        FOREIGN_VENDOR[cmd]?.let { issues += PreflightIssue("FOREIGN_$cmd", Severity.BLOCK, AppText.get("O arquivo usa \"{0}\" (linha {1}), comando de {2} que a Q2 não aceita — o G-code é de outra impressora.", cmd, n, it), n); return }
        val tool = TOOL.matchEntire(cmd)
        if (tool != null) { st.toolsUsed += tool.groupValues[1].toInt(); return }
        if (cmd in MULTI_TOOL_COMMANDS) {
            if (!supportsMultiTool) issues += PreflightIssue("MULTI_TOOL_UNSUPPORTED", Severity.BLOCK,
                AppText.get("O arquivo usa troca de filamento (\"{0}\"), mas a QIDI Box não foi validada nesta impressora.", cmd), n)
            return
        }
        if (cmd !in ALLOWED) {
            issues += PreflightIssue("UNKNOWN_$cmd", Severity.BLOCK,
                AppText.get("O arquivo usa \"{0}\" (linha {1}), que a Q2 não aceita (fora da lista de comandos permitidos).", cmd, n), n)
            return
        }

        fun num(key: String, value: String?): Double? {
            if (value == null) return null
            val d = value.toDoubleOrNull()
            if (d == null || !d.isFinite()) {
                issues += PreflightIssue("BAD_NUMBER_$n", Severity.BLOCK, AppText.get("Valor inválido \"{0}\" para {1} na linha {2}.", value, key, n), n)
            }
            return d?.takeIf { it.isFinite() }
        }
        fun checkTemp(kind: String, t: Double?) {
            if (t == null) return
            val (max, code, label) = when (kind) {
                "nozzle" -> Triple(profile.maxNozzleTempC, "NOZZLE_TEMP", AppText.get("Bico"))
                "bed" -> Triple(profile.maxBedTempC, "BED_TEMP", AppText.get("Mesa"))
                else -> Triple(profile.maxChamberTempC, "CHAMBER_TEMP", AppText.get("Câmara"))
            }
            when (kind) {
                "nozzle" -> st.maxNozzle = maxOf(st.maxNozzle ?: t, t)
                "bed" -> st.maxBed = maxOf(st.maxBed ?: t, t)
                else -> st.maxChamber = maxOf(st.maxChamber ?: t, t)
            }
            if (t < 0 || max == null || t > max) issues += PreflightIssue(code, Severity.BLOCK,
                AppText.get("{0} a {1} °C fora do limite ({2} °C), linha {3}.", label, fmt(t), max?.let { fmt(it) } ?: AppText.get("não suportado"), n), n)
        }

        val p = parsed.params
        if ("__MALFORMED__" in p) {
            issues += PreflightIssue("MALFORMED_$n", Severity.BLOCK, AppText.get("Parâmetros malformados em \"{0}\" na linha {1}.", cmd, n), n)
            return
        }
        when (cmd) {
            "G90" -> st.absolute = true
            "G91" -> st.absolute = false
            "G20" -> issues += PreflightIssue("INCH_UNITS", Severity.BLOCK, AppText.get("G20 (polegadas) não é suportado; os limites seriam calculados errado."), n)
            "G92" -> {
                num("X", p["X"])?.let { st.x = it }; num("Y", p["Y"])?.let { st.y = it }; num("Z", p["Z"])?.let { st.z = it }
            }
            "G0", "G1", "G2", "G3" -> {
                st.moves++
                num("X", p["X"])?.let { st.x = if (st.absolute) it else st.x + it; st.maxX = maxOf(st.maxX ?: st.x, st.x); st.minX = minOf(st.minX ?: st.x, st.x) }
                num("Y", p["Y"])?.let { st.y = if (st.absolute) it else st.y + it; st.maxY = maxOf(st.maxY ?: st.y, st.y); st.minY = minOf(st.minY ?: st.y, st.y) }
                num("Z", p["Z"])?.let { st.z = if (st.absolute) it else st.z + it; st.maxZ = maxOf(st.maxZ ?: st.z, st.z) }
            }
            "M104", "M109" -> checkTemp("nozzle", num("S", p["S"]))
            // A macro M204 da Q2 (gcode_macro.cfg V1.1.x) só define a aceleração com S, ou com P E T;
            // "M204 P5000" sozinho termina em "'s' is undefined" no meio da impressão.
            "M204" -> {
                val ok = (p["S"] != null && num("S", p["S"]) != null) ||
                    (p["P"] != null && p["T"] != null && num("P", p["P"]) != null && num("T", p["T"]) != null)
                if (!ok) issues += PreflightIssue("M204_PARAMS", Severity.BLOCK,
                    AppText.get("\"M204\" na linha {0} sem S (ou sem P e T juntos): a macro M204 da Q2 dá erro com esse formato.", n), n)
            }
            "M140", "M190" -> checkTemp("bed", num("S", p["S"]))
            "M141", "M191" -> checkTemp("chamber", num("S", p["S"]))
            "PRINT_START" -> {
                checkTemp("nozzle", num("HOTEND", p["HOTEND"]))
                checkTemp("bed", num("BED", p["BED"]))
                checkTemp("chamber", num("CHAMBER", p["CHAMBER"]))
            }
            "SET_HEATER_TEMPERATURE" -> {
                val heater = p["HEATER"]?.lowercase()
                val target = num("TARGET", p["TARGET"])
                when {
                    heater == null -> issues += PreflightIssue("HEATER_TEMP", Severity.BLOCK, AppText.get("SET_HEATER_TEMPERATURE sem HEATER na linha {0}.", n), n)
                    heater == "extruder" -> checkTemp("nozzle", target)
                    heater == "heater_bed" -> checkTemp("bed", target)
                    heater == "chamber" -> checkTemp("chamber", target)
                    else -> issues += PreflightIssue("HEATER_TEMP", Severity.BLOCK, AppText.get("Aquecedor \"{0}\" não permitido (linha {1}).", heater, n), n)
                }
            }
        }
    }

    private fun scanComment(c: String, n: Int, st: ScanState, issues: MutableList<PreflightIssue>) {
        val lower = c.lowercase()
        if (st.declaredModel == null) {
            PRINTER_MODEL_KEYS.firstNotNullOfOrNull { key ->
                if (lower.startsWith(key)) c.substring(key.length).trim().ifEmpty { null } else null
            }?.let { st.declaredModel = it }
        }
        val key = lower.substringBefore('=').trim()
        val value = c.substringAfter('=', "").trim()
        when (key) {
            "estimated printing time", "estimated printing time (normal mode)", "estimated_printing_time" ->
                st.estimatedTimeSec = parseDuration(value)
            "filament used [mm]", "filament_used_mm" ->
                st.filamentMm = parseNonNegativeAmounts(value)?.takeIf { it > 0.0 }
            "filament used [g]" -> st.filamentGrams = parseNonNegativeAmounts(value)
            "total filament used [g]" -> st.totalFilamentGrams =
                value.takeIf { DECIMAL_AMOUNT.matches(it) }?.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0.0 }
        }
        if (lower.contains("bambustudio") || lower.contains("bambu studio")) {
            issues += PreflightIssue("FOREIGN_SLICER_BAMBU", Severity.WARN, "Arquivo menciona Bambu Studio (linha $n); confira o destino.", n)
        }
    }

    companion object {
        private val TOOL = Regex("^T(\\d{1,2})$")
        private val DECIMAL_AMOUNT = Regex("""[+]?(?:\d+(?:\.\d*)?|\.\d+)(?:[eE][+-]?\d+)?""")
        private val DURATION_TOKEN = Regex("""([0-9]+)\s*([dhms])\s*""", RegexOption.IGNORE_CASE)

        /** An invalid extruder entry invalidates the entire declared total, rather than a partial sum. */
        private fun parseNonNegativeAmounts(raw: String): Double? {
            var total = 0.0
            for (entry in raw.split(',')) {
                val number = entry.trim()
                if (!DECIMAL_AMOUNT.matches(number)) return null
                val amount = number.toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0.0 } ?: return null
                total += amount
                if (!total.isFinite()) return null
            }
            return total
        }
        /**
         * Nome remoto aceito por [verify]; gere com [RemoteFileName.of]. Além do conjunto de
         * caracteres: não começa com "." (o Moonraker esconde arquivos ocultos da lista e da tela da
         * Q2) nem com espaço, não tem ".." e não termina em espaço/ponto antes de ".gcode" (o
         * Moonraker apara o nome, e o recibo viria com outro caminho).
         */
        val SAFE_NAME = Regex("^(?![ .])(?!.*\\.\\.)[A-Za-z0-9._ -]{0,119}[A-Za-z0-9_-]\\.gcode$")
        private val PRINTER_MODEL_KEYS = listOf("printer_model =", "printer_model=", "printer model:", "target_printer =")

        /** Comandos que alteram firmware, configuração persistente ou estado do sistema. */
        val FORBIDDEN = mapOf(
            "M997" to "atualização de firmware",
            "M502" to "restaura configuração de fábrica",
            "M500" to "grava configuração persistente",
            "M501" to "recarrega configuração persistente",
            "SAVE_CONFIG" to "grava printer.cfg e reinicia o Klipper",
            "FIRMWARE_RESTART" to "reinicia o firmware",
            "RESTART" to "reinicia o host Klipper",
            "M112" to "parada de emergência embutida no arquivo",
            "SET_KINEMATIC_POSITION" to "força posição sem homing",
            "FORCE_MOVE" to "movimento forçado sem limites",
            "SDCARD_RESET_FILE" to "manipula a fila de impressão",
            "RUN_SHELL_COMMAND" to "executa script no sistema da impressora",
            "SAVE_VARIABLE" to "grava variável persistente (ex.: z_offset)",
            "SET_GCODE_OFFSET" to "desloca o Z além do rastreado",
            "M303" to "calibração PID com alvo arbitrário",
            "PID_CALIBRATE" to "calibração PID com alvo arbitrário",
            "SET_PIN" to "aciona saída de hardware",
            "MANUAL_STEPPER" to "move motor fora do controle de cinemática",
            "SET_STEPPER_ENABLE" to "desliga/liga motores no meio da impressão",
            "SET_FILAMENT_SENSOR" to "desativa sensor de filamento",
            "M18" to "desliga motores",
            "M999" to "reinicia após parada",
        )

        /**
         * Lista PERMITIDA (ADR-020). Derivada da saída real do OrcaSlicer 2.4.2 com o perfil Q2
         * de fábrica + macros documentadas da Q2. Qualquer outro comando bloqueia o envio.
         */
        val ALLOWED = setOf(
            "G0", "G1", "G2", "G3", "G4", "G17", "G18", "G19", "G21", "G28", "G90", "G91", "G92", "G10", "G11",
            "M82", "M83", "M84", "M104", "M109", "M140", "M190", "M141", "M191", "M106", "M107",
            "M73", "M117", "M118", "M400", "M204", "M205", "M220", "M221", "M486", "G20",
            "PRINT_START", "PRINT_END", "SET_PRINT_STATS_INFO", "SET_PRINT_MAIN_STATUS", "TIMELAPSE_TAKE_FRAME",
            "SET_VELOCITY_LIMIT", "SET_PRESSURE_ADVANCE", "SET_RETRACTION", "SET_FAN_SPEED",
            "EXCLUDE_OBJECT_DEFINE", "EXCLUDE_OBJECT_START", "EXCLUDE_OBJECT_END",
            "SET_HEATER_TEMPERATURE", "M600", "PAUSE",
            // Presentes no G-code inicial/final da Q2 (Orca 2.4.2); relacionados ao Box/sensores.
            "UNLOAD_FILAMENT", "DISABLE_BOX_HEATER", "DISABLE_ALL_SENSOR", "ENABLE_ALL_SENSOR", "BUFFER_MONITORING",
        )

        /** Troca de filamento via QIDI Box: só com multi-ferramenta validada (P1-02). */
        val MULTI_TOOL_COMMANDS = setOf(
            "TOOL_CHANGE_START", "TOOL_CHANGE_END", "MOVE_TO_TRASH", "CUT_FILAMENT", "INIT_SYNC_BUFFER_STATE", "CLEAR_OOZE",
        ) + (0..15).map { "UNLOAD_T$it" }

        private const val MAX_BLOCK_ISSUES = 200
        private const val TEXT_MAX = 160

        /** Comandos de outras marcas (AMS Bambu, etc.) — sinal de G-code estrangeiro. */
        val FOREIGN_VENDOR = mapOf(
            "M620" to "Bambu Lab (AMS)",
            "M621" to "Bambu Lab (AMS)",
            "M622" to "Bambu Lab",
            "M623" to "Bambu Lab",
            "M1002" to "Bambu Lab",
            "M975" to "Bambu Lab",
            "M982" to "Bambu Lab",
            "M970" to "Bambu Lab",
            "M971" to "Bambu Lab",
            "M972" to "Bambu Lab",
            "M960" to "Bambu Lab",
            "M1003" to "Bambu Lab",
            "G29.1" to "Bambu Lab",
            "G29.2" to "Bambu Lab",
        )

        internal fun parseDuration(s: String): Long? {
            val input = s.trim()
            if (input.isEmpty()) return null
            if (input.all { it in '0'..'9' }) return input.toLongOrNull()
            var total = 0L
            var consumed = 0
            for (token in DURATION_TOKEN.findAll(input)) {
                // A substring match must never turn malformed metadata such as "1.5h" into "5h".
                if (token.range.first != consumed) return null
                val value = token.groupValues[1].toLongOrNull() ?: return null
                val factor = when (token.groupValues[2].lowercase()) {
                    "d" -> 86_400L
                    "h" -> 3_600L
                    "m" -> 60L
                    else -> 1L
                }
                if (value > Long.MAX_VALUE / factor) return null
                val seconds = value * factor
                if (total > Long.MAX_VALUE - seconds) return null
                total += seconds
                consumed = token.range.last + 1
            }
            return total.takeIf { consumed == input.length }
        }

        private fun fmt(d: Double) = if (d % 1.0 == 0.0) d.toLong().toString() else String.format(java.util.Locale.ROOT, "%.1f", d)
    }
}

internal fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

private class DigestCountingStream(private val inner: InputStream, private val md: MessageDigest) : InputStream() {
    var count = 0L
        private set
    override fun read(): Int { val b = inner.read(); if (b >= 0) { md.update(b.toByte()); count++ }; return b }
    override fun read(b: ByteArray, off: Int, len: Int): Int {
        val r = inner.read(b, off, len); if (r > 0) { md.update(b, off, r); count += r }; return r
    }
    override fun close() = inner.close()
}

fun sha256Of(file: File): String = file.inputStream().use { input ->
    val md = MessageDigest.getInstance("SHA-256")
    val buf = ByteArray(64 * 1024)
    while (true) { val r = input.read(buf); if (r < 0) break; md.update(buf, 0, r) }
    md.digest().toHex()
}
