package app.qiwi.q2.android

import android.content.Context
import android.content.Intent
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.test.ext.junit.rules.ActivityScenarioRule
import androidx.test.core.app.ApplicationProvider

/** MainActivity is singleTask; each UI case needs its own Activity and composition owner. */
fun freshMainActivityComposeRule(): AndroidComposeTestRule<ActivityScenarioRule<MainActivity>, MainActivity> {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val intent = Intent(context, MainActivity::class.java)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
    return AndroidComposeTestRule(ActivityScenarioRule<MainActivity>(intent)) { rule ->
        var activity: MainActivity? = null
        rule.scenario.onActivity { activity = it }
        requireNotNull(activity)
    }
}
