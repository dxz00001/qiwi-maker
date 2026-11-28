package app.qiwi.q2.domain

import app.qiwi.q2.domain.slicing.EngineLocation
import app.qiwi.q2.domain.slicing.RouteDecision
import app.qiwi.q2.domain.slicing.RouteMode
import app.qiwi.q2.domain.slicing.SliceCapabilities
import app.qiwi.q2.domain.slicing.SliceFeature
import app.qiwi.q2.domain.slicing.SliceRouter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class SliceRouterTest {
    private val single = setOf(SliceFeature.STL)
    private fun engine(id: String, loc: EngineLocation, features: Set<SliceFeature> = setOf(SliceFeature.STL, SliceFeature.THREE_MF),
                       validated: Set<String> = setOf("qidi-q2"), available: Boolean = true, mock: Boolean = false, consent: Boolean = false) =
        SliceCapabilities(id, "1", loc, features, validated, available, if (available) null else "off", consent, null, mock)

    @Test fun `no engines gives explanation and suggestions, never improvised gcode`() {
        val d = assertIs<RouteDecision.NoEngine>(SliceRouter.route(RouteMode.AUTO, "qidi-q2", single, emptyList()))
        assertTrue(d.reasons.any { it.contains("Nenhum motor") })
        assertTrue(d.suggestions.any { it.contains("QIDI Studio") })
    }

    @Test fun `auto prefers phone then server then cloud among validated`() {
        val engines = listOf(engine("cloud", EngineLocation.CLOUD), engine("srv", EngineLocation.HOME_SERVER), engine("phone", EngineLocation.PHONE))
        assertEquals("phone", (SliceRouter.route(RouteMode.AUTO, "qidi-q2", single, engines) as RouteDecision.Use).engine.engineId)
        val noPhone = engines.filter { it.location != EngineLocation.PHONE }
        assertEquals("srv", (SliceRouter.route(RouteMode.AUTO, "qidi-q2", single, noPhone) as RouteDecision.Use).engine.engineId)
    }

    @Test fun `unvalidated, mock, unavailable and feature-lacking engines are excluded with reasons`() {
        val engines = listOf(
            engine("phone", EngineLocation.PHONE, validated = emptySet()),
            engine("mock", EngineLocation.HOME_SERVER, mock = true),
            engine("cloud", EngineLocation.CLOUD, available = false),
        )
        val d = assertIs<RouteDecision.NoEngine>(SliceRouter.route(RouteMode.AUTO, "qidi-q2", single, engines))
        assertEquals(3, d.reasons.size)
        val multi = assertIs<RouteDecision.NoEngine>(SliceRouter.route(RouteMode.AUTO, "qidi-q2", setOf(SliceFeature.MULTI_COLOR), listOf(engine("srv", EngineLocation.HOME_SERVER))))
        assertTrue(multi.reasons.single().contains("Multicor"))
    }

    @Test fun `manual mode honours choice and cloud needs consent`() {
        val engines = listOf(engine("srv", EngineLocation.HOME_SERVER), engine("cloud", EngineLocation.CLOUD, consent = true))
        val noConsent = assertIs<RouteDecision.NoEngine>(SliceRouter.route(RouteMode.CLOUD, "qidi-q2", single, engines))
        assertTrue(noConsent.suggestions.first().contains("Meu servidor"))
        assertEquals("cloud", (SliceRouter.route(RouteMode.CLOUD, "qidi-q2", single, engines, cloudConsentGiven = true) as RouteDecision.Use).engine.engineId)
    }

    @Test fun `experimental mode accepts unvalidated engine but marks it`() {
        val srv = engine("srv", EngineLocation.HOME_SERVER, validated = emptySet())
        assertIs<RouteDecision.NoEngine>(SliceRouter.route(RouteMode.AUTO, "qidi-q2", single, listOf(srv)))
        val d = assertIs<RouteDecision.Use>(SliceRouter.route(RouteMode.AUTO, "qidi-q2", single, listOf(srv), allowUnvalidated = true))
        assertTrue(d.experimental)
        assertTrue(d.reason.contains("Experimental"))
    }

    @Test fun `validated engine wins over experimental in auto mode`() {
        val phoneExp = engine("phone", EngineLocation.PHONE, validated = emptySet())
        val srvOk = engine("srv", EngineLocation.HOME_SERVER)
        val d = assertIs<RouteDecision.Use>(SliceRouter.route(RouteMode.AUTO, "qidi-q2", single, listOf(phoneExp, srvOk), allowUnvalidated = true))
        assertEquals("srv", d.engine.engineId)
        assertTrue(!d.experimental)
    }

    @Test fun `mock engine is never accepted even in experimental mode`() {
        val mock = engine("mock", EngineLocation.HOME_SERVER, mock = true)
        assertIs<RouteDecision.NoEngine>(SliceRouter.route(RouteMode.AUTO, "qidi-q2", single, listOf(mock), allowUnvalidated = true))
    }
}
