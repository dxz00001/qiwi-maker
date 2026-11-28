package app.qiwi.q2.android.ui.me

import android.app.Activity
import android.content.ContextWrapper
import android.os.Build
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.qiwi.q2.android.R
import app.qiwi.q2.android.i18n.AppLanguage
import app.qiwi.q2.android.i18n.AppLanguages
import app.qiwi.q2.android.ui.components.ListGroupRow
import app.qiwi.q2.model.AppText

/** Same clearly actionable language row on the profile and at the top of Settings. */
@Composable
fun LanguagePreference() {
    val context = LocalContext.current
    var open by rememberSaveable { mutableStateOf(false) }
    val selected = AppLanguages.selected(context)
    val system = stringResource(R.string.language_system)
    val label = if (selected == AppLanguage.SYSTEM) "$system · ${AppText.locale().getDisplayName(AppText.locale())}" else selected.nativeName
    ListGroupRow(stringResource(R.string.language_title), Icons.Rounded.Language, { open = true },
        subtitle = label, modifier = Modifier.testTag("language_preference"))
    if (open) AlertDialog(
        onDismissRequest = { open = false },
        title = { Text(stringResource(R.string.language_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                AppLanguage.entries.forEach { language ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)
                            .testTag("language_option_${language.tag.ifEmpty { "system" }}")
                            .selectable(selected = selected == language, role = Role.RadioButton, onClick = {
                                open = false
                                if (selected != language) {
                                    AppLanguages.select(context, language)
                                    if (Build.VERSION.SDK_INT < 33) {
                                        generateSequence(context) { (it as? ContextWrapper)?.baseContext }
                                            .filterIsInstance<Activity>().firstOrNull()?.recreate()
                                    }
                                }
                            }),
                    ) {
                        RadioButton(selected = selected == language, onClick = null)
                        Text(if (language == AppLanguage.SYSTEM) system else language.nativeName,
                            modifier = Modifier.padding(start = 8.dp))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { open = false }) { Text(stringResource(R.string.action_cancel)) } },
    )
}
