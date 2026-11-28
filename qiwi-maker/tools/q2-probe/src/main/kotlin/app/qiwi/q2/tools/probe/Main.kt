package app.qiwi.q2.tools.probe

import app.qiwi.q2.model.Endpoint
import app.qiwi.q2.printer.moonraker.MoonrakerPrinterAdapter
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.time.Instant
import kotlin.system.exitProcess

/**
 * Sonda SOMENTE LEITURA da QIDI Q2 (Plano §18, Fase 0 / INV-001..INV-005).
 * Faz apenas GETs e uma consulta de objetos; nunca envia, inicia, aquece ou move.
 *
 * Uso: q2-probe <ip[:porta]> [--out relatorio.json]
 * Chave de API (se a impressora exigir): variável de ambiente QIWI_MOONRAKER_API_KEY.
 */
fun main(args: Array<String>) {
    if (args.isEmpty() || args[0] in setOf("-h", "--help")) {
        println("Uso: q2-probe <ip[:porta]> [--out relatorio.json]\nPorta padrão: ${Endpoint.DEFAULT_MOONRAKER_PORT}. Chave opcional em QIWI_MOONRAKER_API_KEY.")
        exitProcess(if (args.isEmpty()) 2 else 0)
    }
    val endpoint = runCatching { Endpoint.parse(args[0]) }.getOrElse { println("Endereço inválido: ${it.message}"); exitProcess(2) }
    val out = args.indexOf("--out").takeIf { it >= 0 }?.let { args.getOrNull(it + 1) }
    val adapter = MoonrakerPrinterAdapter(endpoint, System.getenv("QIWI_MOONRAKER_API_KEY"))

    println("QIWI Maker — sonda somente leitura de $endpoint (${Instant.now()})\n")
    val probe = runBlocking { adapter.probe() }
    println("%-24s %-6s %-36s %-5s %-7s %s".format("Etapa", "Método", "Caminho", "HTTP", "ms", "Suporta?"))
    probe.steps.forEach { s ->
        println("%-24s %-6s %-36s %-5s %-7s %s%s".format(s.name, s.method, s.path, s.httpStatus ?: "-", s.latencyMillis ?: "-",
            if (s.supported) "sim" else "não", s.note?.let { "  ($it)" } ?: ""))
    }
    println()
    if (!probe.reachable) { println("Impressora não acessível. Confira IP, porta e Wi‑Fi."); exitProcess(1) }
    println("Moonraker ${probe.moonrakerVersion} · API ${probe.apiVersion} · Klipper ${probe.klipperVersion} · klippy=${probe.klippyState} · host=${probe.hostname}")
    val caps = probe.capabilities
    println("Objetos Klipper (${caps.klipperObjects.size}): ${caps.klipperObjects.sorted().joinToString()}")
    println("Componentes: ${caps.moonrakerComponents.sorted().joinToString()}")
    println("Câmara: ${caps.hasChamberSensor} · Box (indício): ${caps.qidiBoxDetected ?: "desconhecido"} · Auth: ${caps.authRequired}")

    val snap = runBlocking { adapter.snapshotOnce() }
    snap.onSuccess { s ->
        println("\nEstado: ${s.state.label} · bico ${s.extruder?.current}/${s.extruder?.target} °C · mesa ${s.bed?.current}/${s.bed?.target} °C" +
            (s.chamber?.let { " · câmara ${it.current}/${it.target} °C" } ?: ""))
    }.onFailure { println("\nStatus: falhou (${it.message})") }
    val cams = runBlocking { adapter.cameras() }.getOrNull().orEmpty()
    cams.forEach { println("Câmera: ${it.name} [${it.service}] stream=${it.streamUrl} snapshot=${it.snapshotUrl}") }

    if (out != null) {
        // Relatório redigido: sem chave, sem número de série. Revise antes de compartilhar (contém IP local).
        val json = buildJsonObject {
            put("tool", "qiwi-q2-probe"); put("probedAt", Instant.ofEpochMilli(probe.probedAtMillis).toString())
            put("endpoint", endpoint.toString()); put("moonrakerVersion", probe.moonrakerVersion); put("apiVersion", probe.apiVersion)
            put("klipperVersion", probe.klipperVersion); put("klippyState", probe.klippyState); put("authRequired", caps.authRequired)
            put("objects", buildJsonArray { caps.klipperObjects.sorted().forEach { add(JsonPrimitive(it)) } })
            put("components", buildJsonArray { caps.moonrakerComponents.sorted().forEach { add(JsonPrimitive(it)) } })
            put("steps", buildJsonArray {
                probe.steps.forEach { s -> add(buildJsonObject {
                    put("name", s.name); put("method", s.method); put("path", s.path); put("http", s.httpStatus)
                    put("latencyMs", s.latencyMillis); put("supported", s.supported); put("note", s.note)
                }) }
            })
            put("cameras", buildJsonArray { cams.forEach { c -> add(buildJsonObject { put("name", c.name); put("service", c.service); put("stream", c.streamUrl); put("snapshot", c.snapshotUrl) }) } })
        }
        File(out).writeText(Json { prettyPrint = true }.encodeToString(kotlinx.serialization.json.JsonObject.serializer(), json))
        println("\nRelatório salvo em $out")
    }
    exitProcess(0)
}
