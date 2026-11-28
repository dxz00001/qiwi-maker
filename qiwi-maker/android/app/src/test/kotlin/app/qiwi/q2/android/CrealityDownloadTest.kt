package app.qiwi.q2.android

import app.qiwi.q2.android.catalog.feed.Capture
import app.qiwi.q2.android.catalog.feed.DownloadKind
import app.qiwi.q2.android.catalog.feed.DownloadSteps
import app.qiwi.q2.android.catalog.feed.PageDriver
import app.qiwi.q2.android.catalog.feed.StepResult
import app.qiwi.q2.android.catalog.feed.sites.CrealityDownload
import app.qiwi.q2.android.catalog.feed.sites.CrealityLink
import app.qiwi.q2.android.catalog.feed.sites.CrealityLinkOutcome
import app.qiwi.q2.android.catalog.feed.sites.CrealityListing
import app.qiwi.q2.android.catalog.feed.sites.CrealityPlan
import app.qiwi.q2.android.catalog.feed.sites.SiteDownloads
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Creality Cloud: escolha do arquivo e passos do download com trechos REAIS da API (test/resources/sites/creality,
 * capturados em 2026-11-07 e reduzidos; mapa em docs/integration/creality-cloud-download-map.md).
 */
class CrealityDownloadTest {
    private fun res(name: String): String =
        requireNotNull(requireNotNull(javaClass.classLoader).getResource("sites/creality/$name")) { "falta o recurso $name" }.readText()

    private fun list(name: String): JsonArray = Json.parseToJsonElement(res(name)).jsonObject["result"]!!.jsonObject["list"]!!.jsonArray

    /** Estado no formato do creality.js, montado com as listas reais da API. */
    private fun state(
        files: String?, profiles: String?, loggedIn: Boolean, group: JsonObject = buildJsonObject { put("isPay", false); put("totalPrice", 0) },
        link: JsonObject? = null, modelId: String = "686a58f07e1047767c14037a",
    ): String = buildJsonObject {
        put("v", 1); put("site", "creality"); put("url", "https://www.crealitycloud.com/model-detail/x"); put("loggedIn", loggedIn); put("ua", "UA-teste")
        put("list", buildJsonObject {
            put("status", "done"); put("modelId", modelId); put("group", group)
            put("files", files?.let { list(it) } ?: JsonArray(emptyList()))
            put("profiles", profiles?.let { list(it) } ?: JsonArray(emptyList()))
        })
        put("link", link ?: buildJsonObject { put("status", "idle") })
    }.toString()

    private fun listing(files: String?, profiles: String?, group: JsonObject = buildJsonObject { put("isPay", false) }): CrealityListing =
        requireNotNull(CrealityDownload.parseState(state(files, profiles, true, group))?.listing)

    @Test fun chosenProfileKeepsItsIdentityWhenSourceOrderingChanges() {
        val original = listing("fileListPage-stl-only.json", "3mfList.json")
        val id = original.profiles.first().id
        val reordered = original.copy(profiles = original.profiles.reversed())
        val selected = requireNotNull(CrealityDownload.selectedProfile(reordered, id))
        assertEquals(id, reordered.profiles[selected.index - reordered.files.size].id)
        assertEquals(null, CrealityDownload.selectedProfile(reordered, "missing"))
        assertEquals(null, CrealityDownload.selectedProfile(original.copy(paid = true), id))
    }

    @Test
    fun handlesOnlyModelPages() {
        assertTrue(CrealityDownload.handles("https://www.crealitycloud.com/model-detail/vanta-vase?profileId=6839d134d9bc4f366d12f639"))
        assertTrue(CrealityDownload.handles("https://www.crealitycloud.com/pt/model-detail/6839d106d9bc4f366d12f49c"))
        assertFalse(CrealityDownload.handles("https://www.crealitycloud.com/search?keyword=vase"))
        assertFalse(CrealityDownload.handles("https://evil.example/model-detail/x?h=crealitycloud.com"))
        assertFalse(CrealityDownload.handles("https://makerworld.com/pt/models/1"))
        assertEquals(CrealityDownload, SiteDownloads.forUrl("https://www.crealitycloud.com/model-detail/lotus-vase"))
    }

    @Test
    fun parsesRealListsWithExtensions() {
        val l = listing("fileListPage-stl-only.json", "3mfList.json")
        assertEquals(3, l.files.size)
        assertEquals("vanta_275.stl", CrealityDownload.fileName(l.files[0])) // a API manda "vanta_275" + ".stl"
        assertEquals(6, l.profiles.size)
        assertTrue(l.profiles[0].byAuthor)
    }

    @Test
    fun prefersAuthor3mfOverProfilesAndStl() {
        // 5 arquivos 3MF do autor + 1 STL: pergunta entre os 3MF (os do autor antes de qualquer perfil).
        val l = listing("fileListPage-3mf-and-stl.json", "3mfList.json")
        val p = CrealityDownload.plan(l, emptySet(), null, allowAsk = true)
        assertTrue(p is CrealityPlan.Ask)
        val opts = (p as CrealityPlan.Ask).targets
        assertTrue(opts.all { it.kind == DownloadKind.THREE_MF })
        assertFalse(opts.first().profile)
        assertTrue(opts.first().fileName.endsWith(".3mf"))
        // Sem poder perguntar: o recomendado (primeiro arquivo 3MF do autor).
        val f = CrealityDownload.plan(l, emptySet(), null, allowAsk = false) as CrealityPlan.Fetch
        assertEquals(opts.first().index, f.target.index)
    }

    @Test
    fun stlOnlyModelUsesAuthorProfile3mfFirstThenStl() {
        val l = listing("fileListPage-stl-only.json", "3mfList.json")
        val first = CrealityDownload.plan(l, emptySet(), null, allowAsk = false) as CrealityPlan.Fetch
        assertTrue(first.target.profile)
        assertTrue(first.target.label.contains("do autor"))
        assertEquals(3 /* depois dos 3 arquivos */, first.target.index)
        // 3MF recusado pela validação → próximo: STL.
        val next = CrealityDownload.plan(l, setOf(DownloadKind.THREE_MF), null, allowAsk = false) as CrealityPlan.Fetch
        assertEquals(DownloadKind.STL, next.target.kind)
        assertEquals("vanta_275.stl", next.target.fileName)
        // Escolha do usuário pelo rótulo.
        val all = CrealityDownload.targets(l)
        val chosen = all.first { it.fileName == "vanta_250.stl" }
        val pick = CrealityDownload.plan(l, emptySet(), app.qiwi.q2.android.catalog.feed.DownloadButtons.norm(chosen.label), true) as CrealityPlan.Fetch
        assertEquals(chosen.index, pick.target.index)
        assertEquals(all.size, all.map { it.label }.distinct().size)
    }

    @Test
    fun stepIsIgnoredWhenStlExistsAndFlaggedWhenAlone() {
        val l = listing("fileListPage-stl-and-step.json", null)
        val p = CrealityDownload.plan(l, emptySet(), null, allowAsk = true)
        assertTrue(p is CrealityPlan.Ask)
        assertTrue((p as CrealityPlan.Ask).targets.none { it.fileName.endsWith(".step") })
        val onlyStep = l.copy(files = l.files.filter { CrealityDownload.isStep(it.format) })
        val q = CrealityDownload.plan(onlyStep, emptySet(), null, allowAsk = true)
        assertTrue(q is CrealityPlan.OnlyStep)
    }

    @Test
    fun paidModelsAndFilesAreNeverOffered() {
        val paid = listing("fileListPage-stl-only.json", "3mfList.json", buildJsonObject { put("isPay", true); put("totalPrice", 199); put("isPurchased", false) })
        assertEquals(CrealityPlan.Paid, CrealityDownload.plan(paid, emptySet(), null, true))
        // isPay=true com preço 0 (ex.: "Commercial Models") não é compra: segue e a API decide.
        val free = listing("fileListPage-stl-only.json", null, buildJsonObject { put("isPay", true); put("totalPrice", 0) })
        assertTrue(CrealityDownload.plan(free, emptySet(), null, false) is CrealityPlan.Fetch)
    }

    @Test
    fun linkOutcomesFromRealCodes() {
        val noLogin = Json.parseToJsonElement(res("download-without-login.json")).jsonObject
        val code = (noLogin["code"] as JsonPrimitive).content.toInt()
        assertEquals(CrealityLinkOutcome.Login, CrealityDownload.linkOutcome(CrealityLink("done", 0, code, "Invalid Token", null)))
        assertTrue(CrealityDownload.linkOutcome(CrealityLink("done", 0, 1000005, "x", null)) is CrealityLinkOutcome.Refused)
        assertTrue(CrealityDownload.linkOutcome(CrealityLink("done", 0, 0, "ok", "http://file2-cdn.creality.com/a.stl")) is CrealityLinkOutcome.Failed)
        assertEquals(CrealityLinkOutcome.Url("https://file2-cdn.creality.com/a.stl?Expires=1"),
            CrealityDownload.linkOutcome(CrealityLink("done", 0, 0, "ok", "https://file2-cdn.creality.com/a.stl?Expires=1")))
    }

    @Test
    fun detailButtonIsADivNotAButton() {
        // Por que o download.js genérico não achava nada: o "Download 3MF" é <div class="operate-box">.
        val html = res("detail-download-area.html")
        assertTrue(Regex("<div[^>]*class=\"operate-box[^\"]*\"[^>]*>Download 3MF</div>").containsMatchIn(html))
        assertFalse(Regex("<(button|a)\\b[^>]*>[^<]*Download", RegexOption.IGNORE_CASE).containsMatchIn(html))
        assertTrue(html.contains("class=\"open-app\"") && html.contains("class=\"close\">Cancel"))
    }

    /** Página falsa que responde como o creality.js. */
    private inner class FakeCreality(val loggedIn: Boolean, val files: String?, val profiles: String?, val linkCode: Int = 0) : PageDriver {
        var linkAsked: Int? = null
        var polls = 0
        override val currentUrl = "https://www.crealitycloud.com/model-detail/vanta-vase"
        override suspend fun eval(script: String): String? {
            val action = Regex("__qiwiDlAction=\"([\\w-]+)\"").find(script)?.groupValues?.get(1)
            val idx = Regex("__qiwiDlIndex=(\\d+)").find(script)?.groupValues?.get(1)?.toInt()
            if (action == "cr-link") linkAsked = idx
            polls++
            val link = linkAsked?.let { k ->
                if (polls < 4) buildJsonObject { put("status", "pending"); put("k", k) }
                else buildJsonObject {
                    put("status", "done"); put("k", k); put("code", linkCode)
                    if (linkCode == 0) put("url", "https://file2-cdn.creality.com/model/abc.stl?auth_key=1-0-0-x")
                }
            }
            return state(files, profiles, loggedIn, link = link, modelId = "6839d106d9bc4f366d12f49c")
        }
        override fun pollCapture(): Capture? = null
        override suspend fun awaitCapture(timeoutMs: Long): Capture? = null
    }

    private fun steps(): DownloadSteps {
        var now = 0L
        return DownloadSteps("/*download.js*/", clock = { now += 50; now }, pollMs = 1, siteScript = { if (it == "creality") "/*creality.js*/" else null })
    }

    @Test
    fun loggedInGetsSignedLinkForChosenFile() = runBlocking<Unit> {
        val page = FakeCreality(loggedIn = true, files = "fileListPage-stl-only.json", profiles = null)
        val r = steps().run(page, "Creality Cloud", deadline = 100_000, allowAsk = false)
        assertTrue(r is StepResult.Got)
        val c = (r as StepResult.Got).capture as Capture.File
        assertTrue(c.url.startsWith("https://file2-cdn.creality.com/"))
        assertEquals("UA-teste", c.userAgent)
        assertTrue(c.contentDisposition!!.contains("vanta_275.stl"))
        assertEquals(0, page.linkAsked)
    }

    @Test
    fun loggedOutGoesToLoginWithoutAskingForLink() = runBlocking<Unit> {
        val page = FakeCreality(loggedIn = false, files = "fileListPage-stl-only.json", profiles = "3mfList.json")
        val r = steps().run(page, "Creality Cloud", deadline = 100_000, allowAsk = true)
        assertTrue(r is StepResult.Login)
        assertEquals(null, page.linkAsked)
    }

    @Test
    fun expiredSessionFromApiBecomesLogin() = runBlocking<Unit> {
        val page = FakeCreality(loggedIn = true, files = "fileListPage-stl-only.json", profiles = null, linkCode = 4)
        val r = steps().run(page, "Creality Cloud", deadline = 100_000, allowAsk = false)
        assertTrue(r is StepResult.Login)
    }

    @Test
    fun multipleFilesAskTheUser() = runBlocking<Unit> {
        val page = FakeCreality(loggedIn = true, files = "fileListPage-3mf-and-stl.json", profiles = "3mfList.json")
        val r = steps().run(page, "Creality Cloud", deadline = 100_000, allowAsk = true)
        assertTrue(r is StepResult.AskFile)
        val opts = (r as StepResult.AskFile).options
        assertNotNull(opts.firstOrNull())
        assertTrue(opts.all { it.kind == DownloadKind.THREE_MF })
    }
}
