package app.qiwi.q2.android

import android.content.res.Configuration
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.core.view.WindowCompat
import app.qiwi.q2.android.data.settings.ThemeMode
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ThemeSystemBarsTest {
    @get:Rule val compose = freshMainActivityComposeRule()

    @Test fun systemBarContrastFollowsTheSelectedAppTheme() {
        // Test theme changes after the real app UI has mounted, rather than racing initial setup.
        compose.onNodeWithTag("nav_me").assertIsDisplayed()
        val activity = compose.activity
        val settings = (activity.application as QiwiApp).container.settings
        fun appearance(): Pair<Boolean, Boolean> = compose.runOnUiThread {
            val controller = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
            controller.isAppearanceLightStatusBars to controller.isAppearanceLightNavigationBars
        }
        val saved = runBlocking { settings.current().theme }
        try {
            for (mode in listOf(ThemeMode.DARK, ThemeMode.LIGHT, ThemeMode.SYSTEM)) {
                runBlocking { settings.setTheme(mode) }
                // Settle the theme composition before polling native Window state. This is a
                // functional assertion, not a wall-clock measurement of end-to-end theme latency.
                compose.waitForIdle()
                val light = when (mode) {
                    ThemeMode.LIGHT -> true
                    ThemeMode.DARK -> false
                    ThemeMode.SYSTEM -> compose.runOnUiThread {
                        activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK != Configuration.UI_MODE_NIGHT_YES
                    }
                }
                try {
                    compose.waitUntil(5_000) {
                        appearance() == (light to light)
                    }
                } catch (timeout: ComposeTimeoutException) {
                    val observed = appearance()
                    val lifecycle = compose.runOnUiThread { activity.lifecycle.currentState }
                    throw AssertionError("Theme=$mode expectedLight=$light status=${observed.first} navigation=${observed.second} lifecycle=$lifecycle", timeout)
                }
                compose.runOnIdle {
                    val controller = WindowCompat.getInsetsController(activity.window, activity.window.decorView)
                    assertEquals(mode.name, light, controller.isAppearanceLightStatusBars)
                    assertEquals(mode.name, light, controller.isAppearanceLightNavigationBars)
                }
            }
        } finally { runBlocking { settings.setTheme(saved) }; compose.waitForIdle() }
    }
}
