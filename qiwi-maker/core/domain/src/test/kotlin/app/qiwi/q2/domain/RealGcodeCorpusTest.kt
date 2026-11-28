package app.qiwi.q2.domain

import app.qiwi.q2.domain.gcode.GCodePreflight
import app.qiwi.q2.domain.gcode.GCodeProvenance
import app.qiwi.q2.model.TargetPrinterProfile
import org.junit.jupiter.api.Assumptions.assumeTrue
import java.io.File
import kotlin.test.Test
import kotlin.test.fail

/**
 * Corpus local (não versionado) de G-code REAL fatiado para a Q2 (OrcaSlicer CLI, Kiri:Moto do
 * celular, QIDI Studio). Rode com QIWI_REAL_GCODE_DIR=/caminho. Sem a variável, o teste é ignorado.
 *
 * Para cada arquivo imprime uma linha `passed=`; para cada recusa imprime `RECUSA arquivo:linha
 * código | texto da linha | motivo`, que é o que a UI mostraria. Falha se qualquer arquivo for recusado.
 * A proveniência é tratada como confiável (o usuário confirmou), para testar só o conteúdo.
 */
class RealGcodeCorpusTest {
    @Test fun `real q2 gcode passes preflight without false positives`() {
        val dir = System.getenv("QIWI_REAL_GCODE_DIR")?.let(::File)
        assumeTrue(dir != null && dir.isDirectory, "QIWI_REAL_GCODE_DIR não definido")
        val files = dir!!.walkTopDown().filter { it.isFile && it.extension == "gcode" && it.length() > 1024 }.sortedBy { it.name }.toList()
        assumeTrue(files.isNotEmpty())
        val pre = GCodePreflight(TargetPrinterProfile.QIDI_Q2)
        val refused = mutableListOf<String>()
        for (f in files) {
            val head = f.bufferedReader().useLines { it.take(40).joinToString("\n") }
            val engine = when {
                head.contains("Kiri", ignoreCase = true) || head.contains("QIWI", ignoreCase = true) -> "kiri-local"
                head.contains("QIDIStudio", ignoreCase = true) -> "qidistudio"
                else -> "orca-cli"
            }
            val r = f.inputStream().use { pre.analyze(it, GCodeProvenance(engine, null, true)) }
            println(
                "${f.name}: passed=${r.passed} engine=$engine model=${r.manifest.declaredPrinterModel} " +
                    "maxXYZ=${r.manifest.maxX}/${r.manifest.maxY}/${r.manifest.maxZ} bico=${r.manifest.maxNozzleTempC} " +
                    "mesa=${r.manifest.maxBedTempC} camara=${r.manifest.maxChamberTempC} tempo=${r.manifest.estimatedTimeSec}s " +
                    "linhas=${r.manifest.lineCount} warn=${r.issues.filter { it !in r.blocking }.map { it.code }.distinct()}",
            )
            if (!r.passed) {
                val wanted = r.blocking.mapNotNull { it.line }.toSet()
                val text = if (wanted.isEmpty()) emptyMap() else f.bufferedReader().useLines { seq ->
                    seq.withIndex().filter { (it.index + 1) in wanted }.associate { (it.index + 1) to it.value.take(160) }
                }
                r.blocking.forEach { i ->
                    val line = "RECUSA ${f.name}:${i.line ?: "-"} ${i.code} | ${i.line?.let { text[it] } ?: ""} | ${i.message}"
                    println(line)
                    refused += line
                }
            }
        }
        println("TOTAL arquivos=${files.size} recusados=${refused.map { it.substringBefore(':') }.distinct().size}")
        if (refused.isNotEmpty()) fail("Recusas no corpus real:\n" + refused.take(50).joinToString("\n"))
    }
}
