package app.qiwi.q2.printer.moonraker

import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Servidor Moonraker FAKE para testes de contrato. Respostas copiadas dos formatos documentados
 * em docs/integration/moonraker-api-reference.md (docs oficiais + fork QIDI V1.1.1).
 * NÃO é evidência de hardware.
 */
class FakeMoonraker {
    val server = MockWebServer()
    val requests = CopyOnWriteArrayList<RecordedRequest>()

    @Volatile var printState = "standby"
    @Volatile var klippyState = "ready"
    @Volatile var requireApiKey: String? = null
    @Volatile var down = false
    @Volatile var webcamsJson = """{"webcams": []}"""
    @Volatile var uploadStatus = 201
    @Volatile var printStartedOnUpload = false
    @Volatile var withChamber = true
    @Volatile var notMoonraker = false
    /** Simula servidores HTTP/1.0 (ex.: http.server do Python) que fecham a conexão após responder. */
    @Volatile var closeAfterEachResponse = false
    @Volatile var commandStatus = 200
    /** O `start` recebe o pedido e a conexão cai sem resposta (resultado desconhecido). */
    @Volatile var dropStart = false
    @Volatile var hostname = "qidi-q2-fake"

    fun start(): FakeMoonraker { server.dispatcher = dispatcher; server.start(); return this }
    fun shutdown() = server.shutdown()
    val host: String get() = server.hostName
    val port: Int get() = server.port

    private fun ok(result: String) = MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody("""{"result": $result}""")
    private fun err(code: Int, msg: String) = MockResponse().setResponseCode(code).setBody("""{"error": {"code": $code, "message": "$msg"}}""")

    private val dispatcher = object : Dispatcher() {
        override fun dispatch(request: RecordedRequest): MockResponse {
            val r = route(request)
            return if (closeAfterEachResponse) r.setSocketPolicy(okhttp3.mockwebserver.SocketPolicy.DISCONNECT_AT_END) else r
        }

        private fun route(request: RecordedRequest): MockResponse {
            requests += request
            if (down) return MockResponse().setSocketPolicy(okhttp3.mockwebserver.SocketPolicy.DISCONNECT_AFTER_REQUEST)
            val key = requireApiKey
            val path = request.requestUrl!!.encodedPath
            if (notMoonraker) return MockResponse().setResponseCode(200).setBody("<html>roteador</html>")
            if (key != null && path != "/access/info" && request.getHeader("X-Api-Key") != key) return err(401, "Unauthorized")
            // Como o Moonraker real: com o Klipper iniciando/desconectado, /printer/objects/* responde 503.
            if ((klippyState == "startup" || klippyState == "disconnected") && path.startsWith("/printer/objects/")) return err(503, "Klippy Host not connected")
            return when (path) {
                "/server/info" -> ok("""{"klippy_connected": true, "klippy_state": "$klippyState", "components": ["klippy_connection","application","websockets","file_manager","history","webcam"],
                    "failed_components": [], "registered_directories": ["config","logs","gcodes"], "warnings": [], "websocket_count": 1,
                    "moonraker_version": "v0.8.0-qidi", "missing_klippy_requirements": [], "api_version": [1, 4, 0], "api_version_string": "1.4.0"}""")
                "/printer/info" -> ok("""{"state": "$klippyState", "state_message": "Printer is ready", "hostname": "$hostname",
                    "software_version": "v0.12.0-qidi", "cpu_info": "4 core ?"}""")
                "/printer/objects/list" -> ok("""{"objects": ["webhooks","print_stats","virtual_sdcard","display_status","extruder","heater_bed"${if (withChamber) ",\"heater_generic chamber\"" else ""},"fan_generic cooling_fan","fan_generic chamber_circulation_fan","output_pin caselight","save_variables"]}""")
                "/printer/objects/query" -> ok(statusJson())
                "/server/files/list" -> ok("""[{"path": "cubo.gcode", "modified": 1700000000.5, "size": 4926481, "permissions": "rw"},
                    {"path": "suporte.gcode", "modified": 1710000000.0, "size": 1000, "permissions": "rw"}]""")
                "/server/history/list" -> ok("""{"count": 2, "jobs": [
                    {"job_id": "000002", "exists": true, "end_time": 1700003600.0, "filament_used": 7.83, "filename": "cubo.gcode", "metadata": {}, "print_duration": 3500.0, "status": "completed", "start_time": 1700000000.0, "total_duration": 3600.0, "user": null},
                    {"job_id": "000001", "exists": false, "end_time": null, "filament_used": 1.0, "filename": "x.gcode", "metadata": {}, "print_duration": 10.0, "status": "klippy_shutdown", "start_time": 1690000000.0, "total_duration": 12.0, "user": null}]}""")
                "/server/webcams/list" -> ok(webcamsJson)
                "/access/info" -> ok("""{"default_source": "moonraker", "available_sources": ["moonraker"], "login_required": ${requireApiKey != null}, "trusted": ${requireApiKey == null}}""")
                "/server/files/upload" -> when (uploadStatus) {
                    201 -> MockResponse().setResponseCode(201).setBody("""{"item": {"path": "cubo.gcode", "root": "gcodes", "modified": 1676984527.6, "size": 71973, "permissions": "rw"},
                        "print_started": $printStartedOnUpload, "print_queued": false, "action": "create_file"}""")
                    else -> err(uploadStatus, "Checksum mismatch")
                }
                "/printer/print/start" -> if (dropStart) MockResponse().setSocketPolicy(okhttp3.mockwebserver.SocketPolicy.DISCONNECT_AFTER_REQUEST)
                    else if (commandStatus == 200) ok("\"ok\"") else err(commandStatus, "Service Unavailable").setHeader("Retry-After", "0")
                "/printer/print/pause", "/printer/print/resume", "/printer/print/cancel" ->
                    if (commandStatus == 200) ok("\"ok\"") else err(commandStatus, "Service Unavailable").setHeader("Retry-After", "0")
                "/not-moonraker" -> MockResponse().setResponseCode(200).setBody("<html>ok</html>")
                else -> err(404, "Not Found")
            }
        }
    }

    private fun statusJson(): String {
        val printing = printState == "printing" || printState == "paused"
        return """{"eventtime": 578243.57, "status": {
            "webhooks": {"state": "$klippyState", "state_message": "Printer is ready"},
            "print_stats": {"state": "$printState", "filename": "${if (printing) "cubo.gcode" else ""}", "print_duration": ${if (printing) 120.5 else 0.0},
                "total_duration": ${if (printing) 130.0 else 0.0}, "message": "", "info": {"total_layer": ${if (printing) 100 else null}, "current_layer": ${if (printing) 12 else null}}},
            "virtual_sdcard": {"progress": ${if (printing) 0.12 else 0.0}, "is_active": $printing},
            "display_status": {"progress": ${if (printing) 0.15 else 0.0}, "message": null},
            "extruder": {"temperature": ${if (printing) 219.8 else 26.1}, "target": ${if (printing) 220.0 else 0.0}},
            "heater_bed": {"temperature": ${if (printing) 59.9 else 25.0}, "target": ${if (printing) 60.0 else 0.0}}
            ${if (withChamber) ""","heater_generic chamber": {"temperature": 35.0, "target": 0.0}""" else ""},
            "fan_generic cooling_fan": {"speed": ${if (printing) 0.8 else 0.0}, "rpm": null},
            "fan_generic chamber_circulation_fan": {"speed": 0.3},
            "output_pin caselight": {"value": 1.0}
        }}"""
    }
}
