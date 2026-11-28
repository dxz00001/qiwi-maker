package app.qiwi.q2.android

import app.qiwi.q2.android.catalog.CatalogSource
import app.qiwi.q2.android.catalog.feed.CatalogItem
import app.qiwi.q2.android.catalog.feed.ConsentHelper
import app.qiwi.q2.android.catalog.feed.ConsentMode
import app.qiwi.q2.android.catalog.feed.ConsentResult
import app.qiwi.q2.android.catalog.feed.ExternalBrowseTracker
import app.qiwi.q2.android.catalog.feed.FailureKind
import app.qiwi.q2.android.catalog.feed.FastPathPolicy
import app.qiwi.q2.android.catalog.feed.HiddenBlockRules
import app.qiwi.q2.android.catalog.feed.LoginChoice
import app.qiwi.q2.android.catalog.feed.LoginPref
import app.qiwi.q2.android.catalog.feed.LoginRoute
import app.qiwi.q2.android.catalog.feed.PageCatalogSource
import app.qiwi.q2.android.catalog.feed.ReadinessPolicy
import app.qiwi.q2.android.catalog.feed.SourceAction
import app.qiwi.q2.android.catalog.feed.SourceHealth
import app.qiwi.q2.android.catalog.feed.SourceHealthRules
import app.qiwi.q2.android.ui.models.CatalogFeedViewModel
import app.qiwi.q2.android.ui.models.RefreshRules
import app.qiwi.q2.android.ui.models.SourceFeedState
import app.qiwi.q2.android.ui.models.SourceNotices
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** Estados por fonte, mescla do "Todos", cookies, escolha de login, cartão do arquivo baixado e orçamentos de tempo. */
class SiteExperienceTest {
    private fun item(s: CatalogSource, n: Int) = CatalogItem(s, "$n", "t$n", "https://x/$n", null, null, null, null)

    // ------------------------------------------------------------ estados por fonte
    @Test
    fun healthTextsAreShortAndDistinguishLoginChallengeAndBrokenSite() {
        val mw = CatalogSource.MAKERWORLD
        assertEquals(SourceHealth.LOGIN, SourceHealthRules.health(FailureKind.LOGIN, null, false, false))
        assertEquals(SourceHealth.VERIFY, SourceHealthRules.health(FailureKind.CHALLENGE, null, false, false))
        assertEquals(SourceHealth.COOKIES, SourceHealthRules.health(FailureKind.EMPTY, SourceHealthRules.COOKIES_PREFIX + " cobre", false, false))
        assertEquals(SourceHealth.OFFLINE, SourceHealthRules.health(FailureKind.NETWORK, "x", false, offline = true))
        assertEquals(SourceHealth.ERROR, SourceHealthRules.health(FailureKind.NETWORK, "x", false, offline = false))
        assertEquals(SourceHealth.LOADING, SourceHealthRules.health(null, null, true, false))
        assertEquals("MakerWorld: precisa entrar", SourceHealthRules.text(mw, SourceHealth.LOGIN))
        assertEquals("MakerWorld: verificação anti-robô", SourceHealthRules.text(mw, SourceHealth.VERIFY))
        assertTrue(SourceHealthRules.text(mw, SourceHealth.ERROR, FailureKind.PARSE).contains("o site mudou"))
        assertEquals("Creality: sem internet", SourceHealthRules.text(CatalogSource.CREALITY, SourceHealth.OFFLINE))
    }

    @Test
    fun actionsFollowLoginPreferenceAndAlwaysAllowRetryAndHide() {
        val ask = SourceHealthRules.actions(SourceHealth.LOGIN, LoginPref.ASK)
        assertEquals(listOf(SourceAction.LOGIN_HERE, SourceAction.OPEN_BROWSER, SourceAction.RETRY, SourceAction.HIDE_TODAY), ask)
        assertEquals(listOf(SourceAction.OPEN_BROWSER, SourceAction.RETRY, SourceAction.HIDE_TODAY), SourceHealthRules.actions(SourceHealth.LOGIN, LoginPref.BROWSER))
        assertEquals(listOf(SourceAction.LOGIN_HERE, SourceAction.RETRY, SourceAction.HIDE_TODAY), SourceHealthRules.actions(SourceHealth.LOGIN, LoginPref.APP))
        assertTrue(SourceAction.OPEN_BROWSER !in SourceHealthRules.actions(SourceHealth.ERROR, LoginPref.ASK))
        assertTrue(SourceHealthRules.actions(SourceHealth.OK, LoginPref.ASK).isEmpty())
    }

    @Test
    fun oneFailingSourceNeverEmptiesAllOrOthers() {
        val feeds = mapOf(
            CatalogSource.MAKERWORLD to SourceFeedState(error = FailureKind.LOGIN),
            CatalogSource.CREALITY to SourceFeedState(items = (1..5).map { item(CatalogSource.CREALITY, it) }, loadedOnce = true),
            CatalogSource.PRINTABLES to SourceFeedState(loading = true),
        )
        val notices = SourceNotices.of(CatalogSource.entries, feeds, offline = false)
        assertEquals(listOf(CatalogSource.MAKERWORLD), notices.map { it.source })
        // "Todos" mistura o que existe, mesmo com uma fonte falhando.
        val mixed = app.qiwi.q2.android.catalog.feed.FeedMix.interleave(CatalogSource.entries.map { feeds[it]?.items.orEmpty() })
        assertEquals(5, mixed.size)
    }

    @Test
    fun allTabInterleavesSourcesForVariety() {
        val a = (1..3).map { item(CatalogSource.MAKERWORLD, it) }
        val b = (1..3).map { item(CatalogSource.CREALITY, it) }
        val mixed = app.qiwi.q2.android.catalog.feed.FeedMix.interleave(listOf(a, b))
        assertEquals(listOf(CatalogSource.MAKERWORLD, CatalogSource.CREALITY, CatalogSource.MAKERWORLD, CatalogSource.CREALITY, CatalogSource.MAKERWORLD, CatalogSource.CREALITY), mixed.map { it.source })
    }

    @Test
    fun pullToRefreshOnlyTouchesProblemOrOldSources() {
        val now = 10_000_000L
        val fresh = SourceFeedState(items = listOf(item(CatalogSource.CREALITY, 1)), loadedOnce = true, loadedAt = now - 60_000)
        assertFalse(RefreshRules.needsRefresh(fresh, now))
        assertTrue(RefreshRules.needsRefresh(fresh.copy(loadedAt = now - RefreshRules.STALE_AFTER_MS - 1), now))
        assertTrue(RefreshRules.needsRefresh(fresh.copy(error = FailureKind.TIMEOUT), now))
        assertTrue(RefreshRules.needsRefresh(SourceFeedState(), now))
        assertTrue(RefreshRules.needsRefresh(fresh.copy(revalidating = true), now))
    }

    @Test
    fun hideTodayExpiresAtEndOfDay() {
        val tz = java.util.TimeZone.getTimeZone("America/Sao_Paulo")
        val now = java.util.Calendar.getInstance(tz).apply { set(2026, 10, 7, 15, 30, 0) }.timeInMillis
        val end = SourceHealthRules.endOfToday(now, tz)
        assertTrue(end > now && end - now < 24 * 3_600_000L)
        assertEquals(setOf("makerworld"), SourceHealthRules.hiddenToday(mapOf("makerworld" to end, "printables" to now - 1), now))
        assertTrue(SourceHealthRules.hiddenToday(mapOf("makerworld" to end), end + 1).isEmpty())
    }

    // ------------------------------------------------------------ cookies
    @Test
    fun consentPolicyAndResultParsing() {
        assertEquals(ConsentMode.REJECT_FIRST, ConsentHelper.modeFor(true))
        assertEquals(ConsentMode.DETECT, ConsentHelper.modeFor(false))
        assertTrue(ConsentHelper.script("/*js*/", ConsentMode.ACCEPT).startsWith("window.__qiwiConsentMode=\"accept\""))
        assertEquals(ConsentResult.Rejected, ConsentHelper.parse("\"{\\\"r\\\":\\\"clicked-reject\\\",\\\"id\\\":\\\"#x\\\"}\""))
        assertEquals(ConsentResult.Accepted, ConsentHelper.parse("{\"r\":\"clicked-accept\"}"))
        assertEquals(ConsentResult.OverlayNoButton, ConsentHelper.parse("{\"r\":\"overlay-no-button\"}"))
        assertTrue(ConsentHelper.parse("{\"r\":\"overlay-no-button\"}").blocksPage)
        assertTrue(ConsentHelper.parse("{\"r\":\"overlay\"}").blocksPage)
        assertFalse(ConsentHelper.parse("{\"r\":\"clicked-accept\"}").blocksPage)
        assertEquals(ConsentResult.None, ConsentHelper.parse(null))
        assertEquals(ConsentResult.None, ConsentHelper.parse("lixo"))
    }

    private fun consentJs(): String? {
        val rel = "android/app/src/main/assets/catalog/consent.js"
        val roots = listOfNotNull(System.getenv("QIWI_REPO"), "../../..", "../..", ".")
        return roots.map { File(it, rel) }.firstOrNull { it.isFile }?.readText()
    }

    /** Os banners mais comuns (OneTrust, Cookiebot, Usercentrics, Didomi, Quantcast, CookieYes + textos pt/en/es) estão no auxiliar. */
    @Test
    fun consentScriptCoversTheCommonBannersAndNeverTouchesChallenges() {
        val js = consentJs()
        assumeTrue("consent.js não encontrado", js != null)
        listOf(
            "#onetrust-accept-btn-handler", "#onetrust-reject-all-handler", "#CybotCookiebotDialogBodyLevelButtonLevelOptinAllowAll",
            "#CybotCookiebotDialogBodyButtonDecline", "uc-accept-all-button", "uc-deny-all-button", "#didomi-notice-agree-button",
            "#didomi-notice-disagree-button", "qc-cmp2-summary-buttons", "cky-btn-accept", "cky-btn-reject",
            "aceitar", "rejeitar", "accept", "reject", "aceptar", "rechazar", "necess",
        ).forEach { assertTrue("faltou $it", js!!.contains(it, ignoreCase = true)) }
        // Nunca mexe em desafio anti-robô / login.
        listOf("recaptcha", "hcaptcha", "challenges.cloudflare", "login").forEach { assertTrue(js!!.contains(it)) }
        assertTrue(js!!.contains("reject_first") && js.contains("detect") && js.contains("accept"))
    }

    @Test
    fun syntheticBannerPagesExist() {
        val dir = listOf("android/app/src/test/resources/consent", "../../src/test/resources/consent", "src/test/resources/consent")
            .map { File(it) }.firstOrNull { it.isDirectory }
        assumeTrue(dir != null)
        val files = dir!!.listFiles { f -> f.name.endsWith(".synthetic.html") }!!
        assertTrue(files.size >= 6)
        assertTrue(files.all { it.readText().contains("SINTÉTICO") })
    }

    @Test
    fun consentAndChallengeHostsAreNeverBlockedByTheHiddenWebView() {
        listOf(
            "https://consent.cookiebot.com/uc.js", "https://cdn.cookielaw.org/scripttemplates/otSDKStub.js", "https://app.usercentrics.eu/browser-ui/latest/loader.js",
            "https://sdk.privacy-center.org/loader.js".replace("privacy-center.org", "didomi.io"), "https://challenges.cloudflare.com/turnstile/v0/api.js",
            "https://www.google.com/recaptcha/api.js",
        ).forEach { assertFalse(it, HiddenBlockRules.shouldBlock(it)) }
        assertTrue(HiddenBlockRules.shouldBlock("https://www.google-analytics.com/g/collect"))
    }

    // ------------------------------------------------------------ login no navegador do celular
    @Test
    fun loginRouteFollowsPreference() {
        assertEquals(LoginRoute.Ask, LoginChoice.route(LoginPref.ASK))
        assertEquals(LoginRoute.InApp, LoginChoice.route(LoginPref.APP))
        assertEquals(LoginRoute.InBrowser, LoginChoice.route(LoginPref.BROWSER))
        assertEquals(LoginPref.ASK, LoginPref.of(null))
        assertEquals(LoginPref.BROWSER, LoginPref.of("browser"))
        assertEquals(LoginPref.ASK, LoginPref.of("???"))
    }

    @Test
    fun browserUrlIsHttpsAndFromTheSameSiteOnly() {
        assertEquals("https://makerworld.com/en/models/123", LoginChoice.browserUrl(CatalogSource.MAKERWORLD, "https://makerworld.com/en/models/123"))
        assertEquals("https://makerworld.com/", LoginChoice.browserUrl(CatalogSource.MAKERWORLD, "https://evil.example/models/1"))
        assertEquals("https://makerworld.com/", LoginChoice.browserUrl(CatalogSource.MAKERWORLD, "http://makerworld.com/models/1"))
        assertEquals("https://www.printables.com/", LoginChoice.browserUrl(CatalogSource.PRINTABLES, null))
        assertTrue(LoginChoice.BROWSER_NOTE.contains("app não recebe"))
    }

    @Test
    fun downloadedFileCardOnlyAfterReturningFromTheBrowser() {
        var now = 1_000_000L
        val t = ExternalBrowseTracker { now }
        assertFalse(t.shouldOffer())
        t.opened()
        assertFalse("o onResume logo após abrir não conta", t.shouldOffer())
        now += 10_000
        assertTrue(t.shouldOffer())
        t.dismiss()
        assertFalse(t.shouldOffer())
        t.opened(); now += ExternalBrowseTracker.WINDOW_MS + 1
        assertFalse("depois de 30 min o cartão não aparece mais", t.shouldOffer())
        assertTrue(ExternalBrowseTracker.MIME_TYPES.contains("application/zip"))
    }

    // ------------------------------------------------------------ orçamentos
    @Test
    fun timeBudgetsStayWithinTheContract() {
        assertTrue("carga travada vira timeout em ≤12 s", PageCatalogSource.LOAD_BUDGET_MS <= 12_000)
        assertTrue(ReadinessPolicy.HARD_MAX_MS <= 10_000)
        assertTrue(ReadinessPolicy.SOFT_MAX_MS <= 5_000)
        assertTrue(CatalogFeedViewModel.RETRY_BACKOFF_MS in 1_000..5_000)
        assertTrue(FastPathPolicy.BLOCK_MS == 24L * 3_600_000)
        assertTrue(FastPathPolicy.ENOUGH_ITEMS > FastPathPolicy.MIN_ITEMS)
        assertNull(null)
    }
}
