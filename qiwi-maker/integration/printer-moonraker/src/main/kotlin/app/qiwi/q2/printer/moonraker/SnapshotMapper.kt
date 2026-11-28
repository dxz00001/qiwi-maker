package app.qiwi.q2.printer.moonraker

import app.qiwi.q2.model.DataOrigin
import app.qiwi.q2.model.FanRole
import app.qiwi.q2.model.PrinterSnapshot
import app.qiwi.q2.model.PrinterState
import app.qiwi.q2.model.RemoteJobStatus
import app.qiwi.q2.model.Temperature
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * Converte objetos Klipper em [PrinterSnapshot]. Campos ausentes viram null — nunca zeros falsos.
 * Referência: docs/integration/moonraker-api-reference.md §5.
 */
object SnapshotMapper {
    const val CHAMBER_OBJECT = "heater_generic chamber"

    /** Objetos da Q2 (printer.cfg do fork QIDI V1.1.1); `fan` genérico de Klipper como alternativa. */
    val FAN_OBJECTS = linkedMapOf(
        "fan_generic cooling_fan" to FanRole.PART,
        "fan" to FanRole.PART,
        "fan_generic auxiliary_cooling_fan" to FanRole.AUXILIARY,
        "fan_generic chamber_circulation_fan" to FanRole.CHAMBER,
    )
    const val LIGHT_OBJECT = "output_pin caselight"

    private val WANTED = linkedMapOf(
        "webhooks" to listOf("state", "state_message"),
        "print_stats" to listOf("state", "filename", "print_duration", "total_duration", "message", "info"),
        "virtual_sdcard" to listOf("progress", "is_active"),
        "display_status" to listOf("progress", "message"),
        "extruder" to listOf("temperature", "target"),
        "heater_bed" to listOf("temperature", "target"),
        CHAMBER_OBJECT to listOf("temperature", "target"),
    ) + FAN_OBJECTS.keys.associateWith { listOf("speed") } + mapOf(LIGHT_OBJECT to listOf("value"))

    /** Objetos opcionais: só pedidos quando a lista da máquina é conhecida e os contém. */
    private val OPTIONAL = setOf(CHAMBER_OBJECT, LIGHT_OBJECT) + FAN_OBJECTS.keys

    /** Corpo de `POST /printer/objects/query` pedindo só objetos que existem nesta máquina. */
    fun queryBody(available: Set<String>?): JsonObject = buildJsonObject {
        put("objects", buildJsonObject {
            WANTED.forEach { (name, attrs) ->
                if (available == null && name in OPTIONAL) return@forEach
                if (available == null || name in available) putJsonArray(name) { attrs.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } }
            }
        })
    }

    fun map(status: JsonObject, receivedAtMillis: Long, origin: DataOrigin = DataOrigin.LIVE): PrinterSnapshot {
        val webhooks = status["webhooks"].obj()
        val ps = status["print_stats"].obj()
        val sd = status["virtual_sdcard"].obj()
        val ds = status["display_status"].obj()
        val extruder = temp(status["extruder"])
        val bed = temp(status["heater_bed"])
        val chamber = temp(status[CHAMBER_OBJECT])
        val klippy = webhooks?.get("state").str()
        val psState = ps?.get("state").str()
        val printDuration = ps?.get("print_duration").dbl()

        val state = when (klippy) {
            "shutdown", "error" -> PrinterState.ERROR
            "startup" -> PrinterState.CONNECTING
            else -> when (psState) {
                "printing" -> if ((printDuration ?: 0.0) <= 0.0 && (extruder?.isHeating == true || bed?.isHeating == true)) PrinterState.HEATING else PrinterState.PRINTING
                "paused" -> PrinterState.PAUSED
                "complete" -> PrinterState.COMPLETED
                "cancelled" -> PrinterState.CANCELLED
                "error" -> PrinterState.ERROR
                "standby" -> PrinterState.READY
                null -> if (klippy == "ready") PrinterState.READY else PrinterState.UNKNOWN
                else -> PrinterState.UNKNOWN
            }
        }
        val info = ps?.get("info").obj()
        val progress = (ds?.get("progress").dbl() ?: sd?.get("progress").dbl())?.coerceIn(0.0, 1.0)
        return PrinterSnapshot(
            state = state,
            klippyState = klippy,
            stateMessage = ps?.get("message").str()?.ifBlank { null } ?: webhooks?.get("state_message").str()?.ifBlank { null },
            extruder = extruder,
            bed = bed,
            chamber = chamber,
            progress = progress,
            filename = ps?.get("filename").str()?.ifBlank { null },
            printDurationSec = printDuration,
            totalDurationSec = ps?.get("total_duration").dbl(),
            currentLayer = info?.get("current_layer").int(),
            totalLayers = info?.get("total_layer").int(),
            receivedAtMillis = receivedAtMillis,
            origin = origin,
            fans = buildMap {
                FAN_OBJECTS.forEach { (obj, role) ->
                    if (role !in this) status[obj].obj()?.get("speed").dbl()?.let { put(role, it.coerceIn(0.0, 1.0)) }
                }
            },
            light = status[LIGHT_OBJECT].obj()?.get("value").dbl()?.coerceIn(0.0, 1.0),
        )
    }

    fun historyStatus(s: String?): RemoteJobStatus = when (s) {
        "completed" -> RemoteJobStatus.COMPLETED
        "cancelled" -> RemoteJobStatus.CANCELLED
        "error" -> RemoteJobStatus.ERROR
        "klippy_shutdown" -> RemoteJobStatus.KLIPPY_SHUTDOWN
        "klippy_disconnect" -> RemoteJobStatus.KLIPPY_DISCONNECT
        "in_progress" -> RemoteJobStatus.IN_PROGRESS
        "interrupted" -> RemoteJobStatus.INTERRUPTED
        else -> RemoteJobStatus.UNKNOWN
    }

    private fun temp(e: JsonElement?): Temperature? {
        val o = e.obj() ?: return null
        if (o == JsonNull) return null
        val cur = o["temperature"].dbl() ?: return null
        return Temperature(cur, o["target"].dbl() ?: 0.0)
    }
}
