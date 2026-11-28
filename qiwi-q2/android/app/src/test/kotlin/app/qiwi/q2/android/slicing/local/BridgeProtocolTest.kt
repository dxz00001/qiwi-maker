package app.qiwi.q2.android.slicing.local

import app.qiwi.q2.domain.gcode.sha256Of
import app.qiwi.q2.domain.slicing.SliceFeature
import app.qiwi.q2.domain.slicing.SliceRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BridgeProtocolTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun `json round trip with escapes`() {
        val v = linkedMapOf("a" to "linha\n\"aspas\" \\ \u0001 ç", "n" to 1.5, "i" to 3, "l" to listOf(true, null, 0.12))
        val text = MiniJson.write(v)
        assertEquals("""{"a":"linha\n\"aspas\" \\ \u0001 ç","n":1.5,"i":3,"l":[true,null,0.12]}""", text)
        val back = MiniJson.parse(text) as Map<*, *>
        assertEquals("linha\n\"aspas\" \\ \u0001 ç", back["a"])
        assertEquals(listOf(true, null, 0.12), back["l"])
        assertEquals(3.0, back["i"])
    }

    @Test fun `json rejects garbage`() {
        for (bad in listOf("{", "[1,]", "{\"a\" 1}", "tru", "\"x", "{} x", "[" .repeat(100) + "]".repeat(100))) {
            try { MiniJson.parse(bad); fail(bad) } catch (e: IllegalArgumentException) { /* ok */ }
        }
    }

    @Test fun `slice message embeds settings as an object`() {
        val settings = Q2LocalProfile.settingsJson(LocalSliceOptions())
        val msg = MiniJson.parse(BridgeProtocol.sliceMessage("job-1", "a".repeat(32), settings, 1000)) as Map<*, *>
        assertEquals("slice", msg["type"])
        assertEquals("/job/${"a".repeat(32)}/model.stl", msg["input"])
        assertEquals(1000.0, msg["maxGcodeBytes"])
        assertEquals(270.0, ((msg["settings"] as Map<*, *>)["device"] as Map<*, *>)["bedWidth"])
        assertEquals("""{"type":"cancel","jobId":"j"}""", BridgeProtocol.cancelMessage("j"))
    }

    @Test fun `parses bridge events and ignores junk`() {
        assertEquals(BridgeEvent.Ready("kiri-moto", "4.7.0"), BridgeProtocol.parse("""{"type":"ready","engine":"kiri-moto","version":"4.7.0"}"""))
        assertEquals(BridgeEvent.Progress("j", 99, "x"), BridgeProtocol.parse("""{"type":"progress","jobId":"j","percent":250,"stage":"x"}"""))
        assertEquals(BridgeEvent.Chunk("j", 2, "G1 X1\n"), BridgeProtocol.parse("""{"type":"chunk","jobId":"j","seq":2,"data":"G1 X1\n"}"""))
        val done = BridgeProtocol.parse("""{"type":"done","jobId":"j","stats":{"timeSec":1038,"filamentMm":1170.22,"layers":100,"bytes":5,"lines":2},"warnings":["w"]}""")
        assertEquals(BridgeEvent.Done("j", SliceStats(1038, 1170.22, 100, 5, 2), listOf("w")), done)
        val err = BridgeProtocol.parse("""{"type":"error","jobId":"j","code":"too_big","message":"300 × 20"}""") as BridgeEvent.Error
        assertTrue(BridgeProtocol.userMessage(err).contains("não cabe"))
        assertEquals(BridgeEvent.Boot("loading", "ua"), BridgeProtocol.parse("""{"type":"boot","module":"loading","ua":"ua"}"""))
        assertEquals(BridgeEvent.Log("error", "x"), BridgeProtocol.parse("""{"type":"log","level":"error","message":"x"}"""))
        assertEquals(BridgeEvent.Heartbeat("j", "s"), BridgeProtocol.parse("""{"type":"heartbeat","jobId":"j","stage":"s"}"""))
        assertNull(BridgeProtocol.parse("not json"))
        assertNull(BridgeProtocol.parse("""{"type":"eval","code":"x"}"""))
        assertNull(BridgeProtocol.parse("""{"type":"chunk","jobId":"j"}"""))
        assertNull(BridgeProtocol.parse("[1,2]"))
    }

    @Test fun `gcode sink writes in order and hashes`() {
        val f = tmp.newFile("g.gcode")
        val sink = GcodeSink(f, 1000)
        sink.append(0, "G1 X1\n")
        sink.append(1, "G1 X2 ; ç\n")
        val sha = sink.finish()
        assertEquals("G1 X1\nG1 X2 ; ç\n", f.readText())
        assertEquals(sha256Of(f), sha)
    }

    @Test fun `gcode sink refuses out of order and oversize`() {
        GcodeSink(tmp.newFile(), 1000).use { s ->
            s.append(0, "a")
            try { s.append(2, "b"); fail() } catch (e: IllegalStateException) { /* ok */ }
        }
        GcodeSink(tmp.newFile(), 5).use { s ->
            try { s.append(0, "123456"); fail() } catch (e: IllegalStateException) { /* ok */ }
        }
    }

    @Test fun `asset routes only serve bundle and current job`() {
        val r = { p: String -> AssetRoutes.resolve("https", "appassets.androidplatform.net", p) }
        assertEquals(AssetRoutes.Route.Asset("slicer-local/qiwi-slice.html", "text/html"), r("/qiwi-slice.html"))
        assertEquals(AssetRoutes.Route.Asset("slicer-local/kiri/kiri-work.js", "application/javascript"), r("/kiri/kiri-work.js"))
        assertEquals(AssetRoutes.Route.Asset("slicer-local/wasm/manifold.wasm", "application/wasm"), r("/wasm/manifold.wasm"))
        val token = "0123456789abcdef0123456789abcdef"
        assertEquals(AssetRoutes.Route.JobModel(token), r("/job/$token/model.stl"))
        for (bad in listOf("/../secrets.txt", "/kiri/../../x.js", "/job/xyz/model.stl", "/job/$token/other.stl", "/", "/x.exe", "/a/b/c/d/e.js", "/%2e%2e/x.js")) {
            assertEquals(bad, AssetRoutes.Route.Denied, r(bad))
        }
        assertEquals(AssetRoutes.Route.Denied, AssetRoutes.resolve("https", "example.com", "/qiwi-slice.html"))
        assertEquals(AssetRoutes.Route.Denied, AssetRoutes.resolve("http", "appassets.androidplatform.net", "/qiwi-slice.html"))
        assertEquals(AssetRoutes.Route.Denied, AssetRoutes.resolve("file", null, "/android_asset/x.js"))
        val t = AssetRoutes.newToken()
        assertTrue(t.matches(Regex("^[a-f0-9]{32}$")))
    }

    @Test fun `requirements evaluate webview and assets`() {
        assertTrue(LocalSlicerRequirements.evaluate(34, "com.google.android.webview", "131.0.6778.39", emptyList()).available)
        assertEquals(131, LocalSlicerRequirements.chromiumMajor("131.0.6778.39"))
        assertNotNull(LocalSlicerRequirements.evaluate(34, "com.google.android.webview", "90.0.1", emptyList()).reason)
        assertNotNull(LocalSlicerRequirements.evaluate(34, null, null, emptyList()).reason)
        assertNotNull(LocalSlicerRequirements.evaluate(34, "w", "131", listOf("kiri/kiri-eng.js")).reason)
        assertNotNull(LocalSlicerRequirements.evaluate(25, "w", "131", emptyList()).reason)
    }

    private fun req(target: String = "qidi-q2", features: Set<SliceFeature> = setOf(SliceFeature.STL), plates: List<Int> = listOf(1)) =
        SliceRequest("id", "sha", target, features, plates, "balanced")

    @Test fun `rules reject what the phone engine cannot do`() {
        assertNull(LocalSliceRules.rejectReason(req()))
        assertNull(LocalSliceRules.rejectReason(req(features = setOf(SliceFeature.THREE_MF))))
        assertNotNull(LocalSliceRules.rejectReason(req(target = "bambu-x1")))
        assertNotNull(LocalSliceRules.rejectReason(req(features = setOf(SliceFeature.STL, SliceFeature.MULTI_COLOR))))
        assertNotNull(LocalSliceRules.rejectReason(req(features = setOf(SliceFeature.PAINTED_SUPPORTS))))
        assertNotNull(LocalSliceRules.rejectReason(req(plates = listOf(1, 2))))
        assertEquals("abc-1", LocalSliceRules.safeName("../abc-1/"))
        assertEquals("job", LocalSliceRules.safeName("///"))
        assertTrue(LocalSliceRules.tooBigMessage(MeshBounds(0.0, 0.0, 0.0, 300.0, 20.0, 20.0)).contains("300,0 × 20,0 × 20,0"))
    }
}
