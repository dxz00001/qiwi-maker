package app.qiwi.q2.android

import app.qiwi.q2.android.catalog.feed.Capture
import app.qiwi.q2.android.catalog.feed.DownloadKind
import app.qiwi.q2.android.catalog.feed.DownloadSteps
import app.qiwi.q2.android.catalog.feed.PageDriver
import app.qiwi.q2.android.catalog.feed.StepResult
import app.qiwi.q2.android.catalog.feed.sites.MakerWorldDownload
import app.qiwi.q2.android.catalog.feed.sites.MwLink
import app.qiwi.q2.android.catalog.feed.sites.MwLinkOutcome
import app.qiwi.q2.android.catalog.feed.sites.MwListing
import app.qiwi.q2.android.catalog.feed.sites.MwPlan
import app.qiwi.q2.android.catalog.feed.sites.SiteDownloads
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * MakerWorld com dados SINTÉTICOS (test/resources/sites/makerworld): não há captura real — o site tem proteção
 * anti-robô e não é acessado por automação. Os state-*.json são a saída do makerworld.js na página sintética
 * (gerados por scripts/site-probe/makerworld-synthetic-check.mjs --write).
 */
class MakerWorldDownloadTest {
    private fun res(name: String): String =
        requireNotNull(requireNotNull(javaClass.classLoader).getResource("sites/makerworld/$name")) { "falta o recurso $name" }.readText()

    private fun listing(): MwListing = requireNotNull(MakerWorldDownload.parseState(res("state-list.synthetic.json"))?.listing)

    @Test fun chosenProfileSurvivesReorderingAndNeverSelectsPaidOrMissingOnes() {
        val original = listing()
        val id = original.instances.first { !it.paid }.id
        val reordered = original.copy(instances = original.instances.reversed())
        val selected = requireNotNull(MakerWorldDownload.selectedProfile(reordered, id))
        assertEquals(id, reordered.instances[selected.index].id)
        assertNull(MakerWorldDownload.selectedProfile(reordered, "missing"))
        assertNull(MakerWorldDownload.selectedProfile(original.copy(paid = true), id))
        assertNull(MakerWorldDownload.selectedProfile(original, original.instances.first { it.paid }.id))
    }

    @Test
    fun handlesOnlyModelPages() {
        assertTrue(MakerWorldDownload.handles("https://makerworld.com/pt/models/1554321-cubo#profileId-1600002"))
        assertTrue(MakerWorldDownload.handles("https://makerworld.com/models/1554321"))
        assertFalse(MakerWorldDownload.handles("https://makerworld.com/pt/search/models?keyword=cubo"))
        assertFalse(MakerWorldDownload.handles("https://evil.example/pt/models/1?x=makerworld.com"))
        assertEquals(MakerWorldDownload, SiteDownloads.forUrl("https://makerworld.com/en/models/42"))
    }

    @Test
    fun parsesSyntheticPageWithoutPersonalData() {
        val raw = res("state-list.synthetic.json")
        assertFalse(raw.contains("autor-ficticio") || raw.contains("@autor"))
        val l = listing()
        assertEquals("1554321", l.designId)
        assertEquals(4, l.instances.size)
        assertTrue(l.instances[0].byAuthor)
        assertTrue(l.instances[3].paid)
        assertEquals(listOf("A1", "P1S"), l.instances[0].printers)
        assertEquals(DownloadKind.STL, MakerWorldDownload.packageKind(l.files))
    }

    @Test
    fun recommendsQidiThenAuthorThenRating() {
        val ranked = MakerWorldDownload.rankedProfiles(listing()).map { it.value.title }
        assertEquals(listOf("Perfil QIDI Q2 0.2mm", "0.20mm PLA - A1", "X1C 0.16mm detalhado"), ranked) // pago fora
        val p = MakerWorldDownload.plan(listing(), emptySet(), null, allowAsk = true)
        assertTrue(p is MwPlan.AskProfile)
        assertEquals(1, (p as MwPlan.AskProfile).recommended)
        val opts = MakerWorldDownload.profileOptions(listing(), p.targets)
        assertEquals(3, opts.size)
        assertTrue(opts.first().text.contains("X1 Carbon"))
    }

    @Test
    fun fallsBackFrom3mfToStlPackageAndFlagsStepAndGcode() {
        val l = listing()
        val chosen = MakerWorldDownload.plan(l, emptySet(), 2, allowAsk = true) as MwPlan.Fetch
        assertEquals(2, chosen.target.index)
        val stl = MakerWorldDownload.plan(l, setOf(DownloadKind.THREE_MF), null, allowAsk = true) as MwPlan.Fetch
        assertEquals(DownloadKind.STL, stl.target.kind)
        assertEquals(4 /* = instances.size */, stl.target.index)
        // Só STEP (e .gcode.3mf, que não conta): precisa do PC.
        val onlyStep = l.copy(instances = emptyList(), files = l.files.filter { !it.name.endsWith(".stl") })
        assertTrue(MakerWorldDownload.plan(onlyStep, emptySet(), null, true) is MwPlan.OnlyStep)
        assertNull(MakerWorldDownload.packageKind(onlyStep.files))
        // Nada nos dados: deixa o fluxo genérico tentar.
        assertEquals(MwPlan.Unknown, MakerWorldDownload.plan(l.copy(instances = emptyList(), files = emptyList()), emptySet(), null, true))
        assertEquals(MwPlan.Paid, MakerWorldDownload.plan(l.copy(paid = true), emptySet(), null, true))
    }

    @Test
    fun linkOutcomesAreDefensive() {
        val s401 = requireNotNull(MakerWorldDownload.parseState(res("state-link-401.synthetic.json"))?.link)
        assertEquals(MwLinkOutcome.Login, MakerWorldDownload.linkOutcome(s401))
        val ok = requireNotNull(MakerWorldDownload.parseState(res("state-link-ok.synthetic.json"))?.link)
        val out = MakerWorldDownload.linkOutcome(ok)
        assertTrue(out is MwLinkOutcome.Url)
        assertEquals(MwLinkOutcome.Login, MakerWorldDownload.linkOutcome(MwLink("done", 0, 200, "1", "Please log in first", null, null)))
        assertTrue(MakerWorldDownload.linkOutcome(MwLink("done", 0, 200, "2", "Need to purchase with points", null, null)) is MwLinkOutcome.Refused)
        assertTrue(MakerWorldDownload.linkOutcome(MwLink("done", 0, 200, null, null, "https://cdn.x/plate.gcode.3mf?k=1", null)) is MwLinkOutcome.Failed)
        assertTrue(MakerWorldDownload.linkOutcome(MwLink("done", 0, 200, null, null, "http://cdn.x/a.3mf", null)) is MwLinkOutcome.Failed)
    }

    /** Página falsa que devolve as saídas reais do makerworld.js na página sintética. */
    private inner class FakePage(val linkFile: String, val menuWorks: Boolean = false) : PageDriver {
        val actions = ArrayList<String>()
        val pending = ArrayDeque<Capture>()
        override val currentUrl = "https://makerworld.com/pt/models/1554321-cubo-de-teste"
        override suspend fun eval(script: String): String? {
            val a = Regex("__qiwiDlAction=\"([\\w-]+)\"").find(script)?.groupValues?.get(1) ?: return null
            actions += a
            return when (a) {
                "mw-list" -> res("state-list.synthetic.json")
                "mw-link", "mw-poll" -> res(linkFile)
                "mw-open-menu" -> """{"site":"makerworld","url":"$currentUrl","list":{"status":"done"},"clicked":{"ok":$menuWorks}}"""
                "mw-pick-3mf" -> {
                    if (menuWorks) pending += Capture.File("https://cdn.example/menu.3mf", null, null, null, currentUrl)
                    """{"site":"makerworld","url":"$currentUrl","list":{"status":"done"},"clicked":{"ok":$menuWorks}}"""
                }
                else -> """{"url":"$currentUrl","buttons":[],"menus":[],"profiles":[],"markers":[],"loginVisible":true}"""
            }
        }
        override fun pollCapture(): Capture? = pending.removeFirstOrNull()
        override suspend fun awaitCapture(timeoutMs: Long): Capture? = pending.removeFirstOrNull()
    }

    private fun steps(): DownloadSteps {
        var now = 0L
        return DownloadSteps("/*download.js*/", clock = { now += 50; now }, pollMs = 1, siteScript = { if (it == "makerworld") "/*makerworld.js*/" else null })
    }

    @Test
    fun asksProfileThenFetchesChosenViaApi() = runBlocking<Unit> {
        val ask = steps().run(FakePage("state-link-ok.synthetic.json"), "MakerWorld", deadline = 100_000, allowAsk = true)
        assertTrue(ask is StepResult.AskProfile)
        assertEquals(1, (ask as StepResult.AskProfile).recommended)
        val page = FakePage("state-link-ok.synthetic.json")
        val got = steps().run(page, "MakerWorld", deadline = 100_000, chosenProfile = 1, allowAsk = true)
        assertTrue(got is StepResult.Got)
        val f = (got as StepResult.Got).capture as Capture.File
        assertTrue(f.url.startsWith("https://cdn.qiwi.test/"))
        assertTrue(f.contentDisposition!!.contains(".3mf"))
        assertFalse("mw-open-menu" in page.actions)
    }

    @Test
    fun unauthorizedApiMeansLogin() = runBlocking<Unit> {
        val r = steps().run(FakePage("state-link-401.synthetic.json"), "MakerWorld", deadline = 100_000, allowAsk = false)
        assertTrue(r is StepResult.Login)
    }

    @Test
    fun noLinkFallsBackToSplitMenu() = runBlocking<Unit> {
        // API sem url (formato mudou): abre a seta e escolhe "Baixar 3MF".
        val page = FakePage("state-list.synthetic.json", menuWorks = true)
        val r = steps().run(page, "MakerWorld", deadline = 100_000, allowAsk = false)
        assertTrue(r is StepResult.Got)
        assertNotNull(page.actions.indexOf("mw-open-menu").takeIf { it >= 0 })
        assertEquals("https://cdn.example/menu.3mf", ((r as StepResult.Got).capture as Capture.File).url)
    }
}
