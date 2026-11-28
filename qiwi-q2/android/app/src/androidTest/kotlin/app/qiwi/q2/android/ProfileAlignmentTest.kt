package app.qiwi.q2.android

import androidx.compose.ui.test.*
import org.junit.Rule
import org.junit.Test
import org.junit.Assert.assertEquals

class ProfileAlignmentTest {
    @get:Rule val compose = freshMainActivityComposeRule()
    @Test fun nicknameIsCenteredOnTheHeaderRatherThanOnTheEditButton() {
        compose.onNodeWithTag("nav_me").performClick()
        val row = compose.onNodeWithTag("profile_name_row").fetchSemanticsNode().boundsInRoot
        val name = compose.onNodeWithTag("profile_name").fetchSemanticsNode().boundsInRoot
        assertEquals(row.center.x, name.center.x, 1f)
        compose.onNodeWithTag("profile_name").assertIsDisplayed()
    }
}
