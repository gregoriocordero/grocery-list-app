package app.grocerylist.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.grocerylist.R
import app.grocerylist.ui.components.DialogButton
import app.grocerylist.ui.components.tapHaptics
import app.grocerylist.update.WhatsNew

/** The store notes of the versions since the last start, one heading per version when there are several. */
@Composable
fun WhatsNewDialog(notes: List<WhatsNew.Note>, currentVersion: String, onClose: () -> Unit) {
    AlertDialog(
        modifier = Modifier.tapHaptics(),
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.whats_new_title, currentVersion)) },
        text = {
            Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                notes.forEachIndexed { i, note ->
                    if (notes.size > 1) {
                        Text(
                            WhatsNew.versionName(note.code),
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.padding(top = if (i == 0) 0.dp else 12.dp),
                        )
                    }
                    Text(note.text, style = MaterialTheme.typography.bodyMedium)
                }
            }
        },
        confirmButton = { DialogButton(stringResource(R.string.whats_new_ok), onClose) },
    )
}
