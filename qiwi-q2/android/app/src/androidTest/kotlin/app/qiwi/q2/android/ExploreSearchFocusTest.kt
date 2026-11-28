package app.qiwi.q2.android

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.junit.Rule
import org.junit.Test

class ExploreSearchFocusTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun discoveryDoesNotFocusSearchUntilTheUserTouchesIt() {
        compose.waitUntil(10_000) { compose.activity.hasWindowFocus() }
        compose.onNodeWithTag("nav_models").assertIsSelected()
        compose.onNodeWithTag("search_field").assertIsNotFocused()
        compose.onNodeWithTag("search_field").performClick().assertIsFocused()
        compose.onNodeWithTag("search_field").performTextInput("fixture")
        compose.onNodeWithTag("search_field").assertTextEquals("fixture")
        compose.onNodeWithTag("search_field").performTextClearance()
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
            .sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
    }
}
