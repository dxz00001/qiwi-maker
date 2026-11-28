package app.qiwi.q2.android.i18n

import android.content.res.Configuration
import android.os.LocaleList
import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.qiwi.q2.android.R
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LanguageConfigurationTest {
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext

    @Test fun allBundledLanguagesContainEveryMessageAndPreserveSlots() {
        val source = context.assets.open("i18n/pt-BR.json").bufferedReader().use { JSONObject(it.readText()) }
        val keys = source.keys().asSequence().toSet()
        val slots = Regex("\\{\\d+\\}")
        assertTrue(keys.size >= 1500)
        for (language in AppLanguage.entries.filter { it != AppLanguage.SYSTEM }) {
            val messages = context.assets.open("i18n/${language.tag}.json").bufferedReader().use { JSONObject(it.readText()) }
            assertEquals(language.tag, keys, messages.keys().asSequence().toSet())
            keys.forEach { key ->
                val value = messages.getString(key)
                assertTrue("${language.tag}: $key", value.isNotBlank())
                assertEquals("${language.tag}: $key", slots.findAll(key).map { it.value }.sorted().toList(),
                    slots.findAll(value).map { it.value }.sorted().toList())
            }
            val config = Configuration(context.resources.configuration)
            config.setLocales(LocaleList.forLanguageTags(language.tag))
            val localized = context.createConfigurationContext(config)
            assertEquals(language.tag, localized.getString(R.string.nav_devices), MessageCatalog(localized).resolve("Impressora"))
        }
    }

    @Test fun localizedCountsUseTheNativePluralCategories() {
        fun catalog(tag: String): MessageCatalog {
            val config = Configuration(context.resources.configuration)
            config.setLocales(LocaleList.forLanguageTags(tag))
            return MessageCatalog(context.createConfigurationContext(config))
        }
        val russian = catalog("ru")
        assertEquals("1 катушка", russian.quantity(1, "rolo", "rolos"))
        assertEquals("2 катушки", russian.quantity(2, "rolo", "rolos"))
        assertEquals("5 катушек", russian.quantity(5, "rolo", "rolos"))
        assertEquals("21 катушка", russian.quantity(21, "rolo", "rolos"))
        val portuguese = catalog("pt-BR")
        assertEquals("0 rolos", portuguese.quantity(0, "rolo", "rolos"))
        assertEquals("1 rolo", portuguese.quantity(1, "rolo", "rolos"))
    }

    @Test fun projectMetadataCanBeReadOnLegacyAndroid() {
        val directory = java.io.File(context.cacheDir, "locale-metadata-${java.util.UUID.randomUUID()}")
        assertTrue(directory.mkdirs())
        try {
            val bambu = java.io.File(directory, "bambu.3mf")
            app.qiwi.q2.android.slicing.local.SyntheticProjects.bambuMultiPlate(bambu)
            val project = app.qiwi.q2.android.slicing.local.MeshInput.inspect(bambu, bambu.name)
            assertEquals(app.qiwi.q2.android.slicing.local.LocalMaterial.PETG, project.suggestion?.material)
            assertEquals("Bambu Lab X1 Carbon", project.suggestion?.sourcePrinter)
            val prusa = java.io.File(directory, "prusa.3mf")
            app.qiwi.q2.android.slicing.local.SyntheticProjects.prusaProject(prusa)
            val other = app.qiwi.q2.android.slicing.local.MeshInput.inspect(prusa, prusa.name)
            assertEquals(app.qiwi.q2.android.slicing.local.LocalMaterial.ASA, other.suggestion?.material)
            assertEquals("MK4S", other.suggestion?.sourcePrinter)
        } finally { directory.deleteRecursively() }
    }

    @Test fun manualLanguagePersistsAndSystemClearsTheOverride() {
        val saved = AppLanguages.selected(context)
        try {
            for (language in listOf(AppLanguage.ENGLISH, AppLanguage.BRAZILIAN_PORTUGUESE, AppLanguage.JAPANESE)) {
                instrumentation.runOnMainSync { AppLanguages.select(context, language) }
                instrumentation.waitForIdleSync()
                assertEquals(language, AppLanguages.selected(context))
                val reopened = context.createPackageContext(context.packageName, 0)
                assertEquals(language, AppLanguages.selected(reopened))
                assertEquals(language.tag, awaitResourceLanguage(language))
            }
            instrumentation.runOnMainSync { AppLanguages.select(context, AppLanguage.SYSTEM) }
            instrumentation.waitForIdleSync()
            assertEquals(AppLanguage.SYSTEM, AppLanguages.selected(context))
        } finally {
            instrumentation.runOnMainSync { AppLanguages.select(context, saved) }
            instrumentation.waitForIdleSync()
            if (saved != AppLanguage.SYSTEM) assertEquals(saved.tag, awaitResourceLanguage(saved))
        }
    }

    /** LocaleManager persists synchronously, but the framework delivers resource updates later. */
    private fun awaitResourceLanguage(language: AppLanguage): String {
        val deadline = SystemClock.uptimeMillis() + 10_000
        var observed = ""
        do {
            instrumentation.waitForIdleSync()
            val reopened = context.createPackageContext(context.packageName, 0)
            observed = AppLanguages.wrap(reopened).resources.configuration.locales[0].toLanguageTag()
            if (observed == language.tag) return observed
            SystemClock.sleep(50)
        } while (SystemClock.uptimeMillis() < deadline)
        return observed // Keep the final assertion descriptive if Android never applies the choice.
    }

}
