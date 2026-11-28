package app.qiwi.q2.android

import app.qiwi.q2.android.printer.AppRouting
import app.qiwi.q2.android.printer.DiagnosticExport
import app.qiwi.q2.android.printer.FilamentDetect
import app.qiwi.q2.android.printer.PrinterFilament
import app.qiwi.q2.android.slicer.RemoteSlicerRules
import app.qiwi.q2.domain.slicing.EngineLocation
import app.qiwi.q2.domain.slicing.RouteDecision
import app.qiwi.q2.domain.slicing.RouteMode
import app.qiwi.q2.domain.slicing.SliceCapabilities
import app.qiwi.q2.domain.slicing.SliceFeature
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FilamentAndRoutingTest {

    private val objects = setOf(
        "webhooks", "extruder", "filament_switch_sensor fila", "filament_motion_sensor runout",
        "save_variables", "box_extras", "gcode_macro LOAD_FILAMENT", "gcode_macro UNLOAD_FILAMENT", "heater_generic chamber",
    )

    @Test
    fun detectsSensorsBoxAndMacros() {
        assertEquals(listOf("filament_motion_sensor runout", "filament_switch_sensor fila"), FilamentDetect.sensorObjects(objects))
        assertEquals(listOf("box_extras"), FilamentDetect.boxObjects(objects))
        assertTrue("LOAD_FILAMENT" in FilamentDetect.macros(objects))
        assertTrue("save_variables" in FilamentDetect.queryNames(objects))
        val q = """{"result":{"status":{
            "filament_switch_sensor fila":{"filament_detected":true,"enabled":true},
            "save_variables":{"variables":{"slot0_filament_type":"PLA","slot0_color":"FFFFFF","z_offset":-0.1,"box_count":1}}}}}"""
        val sensors = FilamentDetect.sensors(q, FilamentDetect.queryNames(objects))
        assertEquals(true, sensors.first { it.name == "fila" }.detected)
        val vars = FilamentDetect.boxVariables(q)
        assertTrue(vars.any { it.first.contains("slot 0", ignoreCase = true) && it.second == "PLA" })
        assertTrue(vars.none { it.first.contains("offset", ignoreCase = true) }) // só o que é de filamento
        assertEquals("Filamento presente", PrinterFilament(sensors = sensors).sensorLabel)
        assertEquals("QIDI Box", PrinterFilament(boxVariables = vars).sourceLabel)
    }

    @Test
    fun fileFilamentFromMetadataAndSpoolSuggestion() {
        val meta = """{"result":{"filament_type":"PETG;PETG","filament_name":"Generic PETG","filament_colors":["#1E88E5FF"],
            "filament_weight_total":12.5,"filament_total":4100.0}}"""
        val f = FilamentDetect.fileFilament(meta)!!
        assertEquals("PETG", f.type)
        assertEquals("#1E88E5", f.colorHex)
        assertEquals(12.5, f.weightGrams!!, 0.0)
        assertNull(FilamentDetect.fileFilament("""{"result":{"size":10}}"""))
        assertEquals("#00FF00", FilamentDetect.normalizeHex("00ff00"))
        assertNull(FilamentDetect.normalizeHex("verde"))
        data class Sp(val m: String, val c: String)
        val spools = listOf(Sp("PLA", "#1E88E5"), Sp("PETG", "#FF0000"), Sp("PETG", "#2080E0"))
        assertEquals(Sp("PETG", "#2080E0"), FilamentDetect.suggest(spools, { it.m }, { it.c }, "petg", "#1E88E5"))
        assertNull(FilamentDetect.suggest(spools, { it.m }, { it.c }, "TPU", null))
        assertEquals("informado pelo arquivo", PrinterFilament(file = f).sourceLabel)
    }

    @Test
    fun diagnosticExportMasksIdentity() {
        val info = """{"result":{"hostname":"q2-casa","cpu_info":{"serial":"ABC123","model":"rk3328"},
            "ip_address":"192.168.1.50","software_version":"v0.12.0-123-gabc","klipper_path":"/home/mks/klipper",
            "note":"veja http://192.168.1.50:7125 ou q2-casa.local, mac aa:bb:cc:dd:ee:ff, dono@exemplo.com"}}"""
        val out = DiagnosticExport.build("0.3", mapOf("printer_info" to info, "faltou" to null), listOf("192.168.1.50", "q2-casa", "segredo-api-key"))
        assertFalse(out.contains("192.168.1.50"))
        assertFalse(out.contains("q2-casa"))
        assertFalse(out.contains("ABC123"))
        assertFalse(out.contains("aa:bb:cc:dd:ee:ff"))
        assertFalse(out.contains("dono@exemplo.com"))
        assertTrue(out.contains("v0.12.0-123-gabc")) // versões continuam
        assertTrue(out.contains("indisponível"))
        assertEquals("ok ${DiagnosticExport.MASK}", DiagnosticExport.sanitizeText("ok segredo-api-key", listOf("segredo-api-key")))
        assertEquals("1.2.3.999", DiagnosticExport.sanitizeText("1.2.3.999", emptyList())) // não é IP
    }

    private fun caps(loc: EngineLocation, validated: Boolean, available: Boolean = true) = SliceCapabilities(
        engineId = "e-$loc", engineVersion = "2.4.2", location = loc,
        features = setOf(SliceFeature.STL, SliceFeature.THREE_MF), validatedProfiles = if (validated) setOf("qidi-q2") else emptySet(),
        available = available, requiresConsent = loc == EngineLocation.CLOUD,
    )

    @Test
    fun autoPrefersPcThenCloudThenPhone() {
        val req = setOf(SliceFeature.STL)
        val all = listOf(caps(EngineLocation.PHONE, false), caps(EngineLocation.HOME_SERVER, false), caps(EngineLocation.CLOUD, false))
        val pick = AppRouting.route(RouteMode.AUTO, "qidi-q2", req, all, cloudConsentGiven = true, allowUnvalidated = true) as RouteDecision.Use
        assertEquals(EngineLocation.HOME_SERVER, pick.engine.location)
        val noPc = listOf(caps(EngineLocation.PHONE, false), caps(EngineLocation.HOME_SERVER, false, available = false), caps(EngineLocation.CLOUD, false))
        assertEquals(EngineLocation.CLOUD, (AppRouting.route(RouteMode.AUTO, "qidi-q2", req, noPc, true, true) as RouteDecision.Use).engine.location)
        // Sem consentimento do remoto (não pareado), cai para o celular.
        assertEquals(EngineLocation.PHONE, (AppRouting.route(RouteMode.AUTO, "qidi-q2", req, noPc, false, true) as RouteDecision.Use).engine.location)
        // Motor validado vence experimental, mesmo fora da ordem.
        val validatedCloud = listOf(caps(EngineLocation.HOME_SERVER, false), caps(EngineLocation.CLOUD, true))
        assertEquals(EngineLocation.CLOUD, (AppRouting.route(RouteMode.AUTO, "qidi-q2", req, validatedCloud, true, true) as RouteDecision.Use).engine.location)
        // Sem modo experimental, nada não validado é usado (allowlist do core).
        assertTrue(AppRouting.route(RouteMode.AUTO, "qidi-q2", req, all, true, allowUnvalidated = false) is RouteDecision.NoEngine)
    }

    @Test
    fun remoteOnlyHttps() {
        assertNull(RemoteSlicerRules.problem("https"))
        assertNotNull(RemoteSlicerRules.problem("http"))
        assertNotNull(RemoteSlicerRules.problem(null))
    }
}
