package app.grocerylist.ui

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.grocerylist.Language
import app.grocerylist.R
import app.grocerylist.ui.components.DialogButton
import app.grocerylist.ui.components.ListRow
import app.grocerylist.ui.components.tapHaptics
import kotlinx.coroutines.launch

private fun label(choice: Language.Choice) = when (choice) {
    Language.Choice.PHONE -> R.string.language_phone
    Language.Choice.ENGLISH -> R.string.language_english
    Language.Choice.ITALIAN -> R.string.language_italian
}

/** The language row of Settings and its three choices. */
@Composable
internal fun LanguageRow(modifier: Modifier, onFailed: () -> Unit) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val writes = rememberWrites()
    var asking by rememberSaveable { mutableStateOf(false) }
    val present = Language.get(context)

    ListRow(label = stringResource(R.string.settings_language), supporting = stringResource(label(present)), onClick = { asking = true }, modifier = modifier)
    if (asking) {
        AlertDialog(
            modifier = Modifier.tapHaptics(),
            onDismissRequest = { asking = false },
            title = { Text(stringResource(R.string.settings_language)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Language.Choice.entries.forEach { option ->
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(selected = option == present, role = Role.RadioButton) {
                                asking = false
                                if (option != present) writes.launch {
                                    // Where the app keeps the choice itself, the page is built again to show it.
                                    if (!Language.set(context, option)) onFailed() else if (Language.kept(context) != null) activity?.recreate()
                                }
                            },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = option == present, onClick = null)
                            Text(stringResource(label(option)), Modifier.padding(start = 12.dp))
                        }
                    }
                }
            },
            confirmButton = { DialogButton(stringResource(R.string.cancel)) { asking = false } },
        )
    }
}
