package app.qiwi.q2.android

import app.qiwi.q2.android.library.ShareIntakeParser
import app.qiwi.q2.android.library.TextIntake
import app.qiwi.q2.model.ModelSourceType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShareIntakeParserTest {

    @Test
    fun makerWorldShareBecomesLinkWithSlugTitle() {
        val r = ShareIntakeParser.parseText(
            "Olha este modelo https://makerworld.com/pt/models/123456-articulated-dragon?from=search#profileId-987",
            subject = "Dragão",
        )
        assertTrue(r is TextIntake.Link)
        val link = (r as TextIntake.Link).link
        assertEquals(ModelSourceType.MAKERWORLD, link.source)
        assertEquals("123456", link.externalId)
        assertEquals("987", link.profileId)
        assertEquals("Articulated Dragon", r.title)
    }

    @Test
    fun crealityLinkWithoutSlugUsesSubject() {
        val r = ShareIntakeParser.parseText("https://www.crealitycloud.com/model-detail/abc123def", subject = "Vaso geométrico")
        assertTrue(r is TextIntake.Link)
        assertEquals(ModelSourceType.CREALITY, (r as TextIntake.Link).link.source)
        assertEquals("Vaso geométrico", r.title)
    }

    @Test
    fun genericLinkGetsHostTitle() {
        val r = ShareIntakeParser.parseText("https://exemplo.com.br/coisa?utm_source=x")
        assertTrue(r is TextIntake.Link)
        assertEquals("Link de exemplo.com.br", (r as TextIntake.Link).title)
    }

    @Test
    fun textWithoutUrlIsRejected() {
        val r = ShareIntakeParser.parseText("só um texto qualquer")
        assertTrue(r is TextIntake.Rejected)
    }

    @Test
    fun blankIsRejected() {
        assertTrue(ShareIntakeParser.parseText(null) is TextIntake.Rejected)
        assertTrue(ShareIntakeParser.parseText("   ") is TextIntake.Rejected)
    }

    @Test
    fun credentialsInUrlAreRejected() {
        val r = ShareIntakeParser.parseText("https://user:pass@makerworld.com/en/models/1")
        assertTrue(r is TextIntake.Rejected)
    }

    @Test
    fun fileExtensions() {
        assertTrue(ShareIntakeParser.isSupportedFileName("Peça.STL"))
        assertTrue(ShareIntakeParser.isSupportedFileName("projeto.3mf"))
        assertTrue(ShareIntakeParser.isSupportedFileName("a.b.gcode"))
        assertFalse(ShareIntakeParser.isSupportedFileName("foto.jpg"))
        assertFalse(ShareIntakeParser.isSupportedFileName("semextensao"))
        assertEquals("Formato .jpg não suportado. Use STL, 3MF, OBJ ou G-code.", ShareIntakeParser.unsupportedMessage("foto.jpg"))
    }

    @Test
    fun titleFromFileName() {
        assertEquals("suporte celular v2", ShareIntakeParser.titleFromFileName("suporte_celular_v2.stl"))
        assertEquals("Modelo importado", ShareIntakeParser.titleFromFileName(".stl"))
    }
}
