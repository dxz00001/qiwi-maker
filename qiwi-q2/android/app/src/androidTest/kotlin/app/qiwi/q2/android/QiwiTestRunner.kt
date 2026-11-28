package app.qiwi.q2.android

import android.app.LocaleManager
import android.os.Build
import android.os.Bundle
import android.os.LocaleList
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.AndroidJUnitRunner
import org.junit.runner.Description
import org.junit.runner.notification.RunListener

/** Keep test locale setup out of Android's bindApplication startup deadline. */
class QiwiTestRunner : AndroidJUnitRunner() {
    override fun onCreate(arguments: Bundle?) {
        val configured = Bundle(arguments ?: Bundle())
        val localeListener = QiwiTestLocaleListener::class.java.name
        val listeners = configured.getString("listener").orEmpty().split(',')
            .map { it.trim() }.filter { it.isNotEmpty() }
        configured.putString("listener", (listOf(localeListener) + listeners).distinct().joinToString(","))
        super.onCreate(configured)
    }
}

/** Runs after Application.onCreate and before any test case or ActivityScenario. */
class QiwiTestLocaleListener : RunListener() {
    override fun testRunStarted(description: Description) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val tag = InstrumentationRegistry.getArguments().getString("testLocale") ?: "pt-BR"
        instrumentation.runOnMainSync {
            if (Build.VERSION.SDK_INT >= 33) {
                val manager = context.getSystemService(LocaleManager::class.java)
                val requested = LocaleList.forLanguageTags(tag)
                // Avoid a configuration change on repeated test groups with the same locale.
                if (manager.applicationLocales != requested) manager.applicationLocales = requested
            } else {
                check(context.getSharedPreferences("app_language", android.content.Context.MODE_PRIVATE)
                    .edit().putString("tag", tag).commit()) { "Could not persist the test language" }
                app.qiwi.q2.android.i18n.AppLanguages.refreshLegacyResources(context)
            }
        }
        instrumentation.waitForIdleSync()
        if (tag.isEmpty()) return
        val expected = LocaleList.forLanguageTags(tag)[0].toLanguageTag()
        val deadline = SystemClock.uptimeMillis() + 10_000L
        do {
            val reopened = context.createPackageContext(context.packageName, 0)
            val observed = app.qiwi.q2.android.i18n.AppLanguages.wrap(reopened)
                .resources.configuration.locales[0].toLanguageTag()
            if (observed == expected) return
            SystemClock.sleep(50)
            instrumentation.waitForIdleSync()
        } while (SystemClock.uptimeMillis() < deadline)
        error("Android did not apply test locale $expected before the test run")
    }
}
