package app.qiwi.q2.model

import kotlin.test.assertEquals
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test

class AppTextTest {
    @AfterEach fun reset() { AppText.resolve = { it }; AppText.original = { it } }

    @Test fun portugueseFallbackPreservesExistingJvmBehavior() {
        assertEquals("Arquivo peça.gcode não encontrado.", AppText.get("Arquivo {0} não encontrado.", "peça.gcode"))
    }

    @Test fun translationsMayReorderAndRepeatValues() {
        AppText.resolve = { "{1} → {0}; {1}" }
        assertEquals("B → A; B", AppText.get("{0} → {1}", "A", "B"))
    }

    @Test fun userValuesAreNotTranslatedOrInterpretedAsTemplates() {
        AppText.resolve = { if (it == "Arquivo: {0}") "File: {0}" else error("User data reached translator") }
        assertEquals("File: {1} $ 100% 日本語", AppText.get("Arquivo: {0}", "{1} $ 100% 日本語"))
    }

    @Test fun missingArgumentsStayVisibleRatherThanCrashing() {
        assertEquals("A / {3}", AppText.get("{0} / {3}", "A"))
    }
}
