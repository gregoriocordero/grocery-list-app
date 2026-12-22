package app.grocerylist.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.grocerylist.R
import app.grocerylist.ui.components.DialogButton
import app.grocerylist.ui.components.tapHaptics
import app.grocerylist.update.Outcome
import app.grocerylist.update.Release
import app.grocerylist.update.UpdateChecker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** What the update check shows. It lives as long as the app, so a running check and its offer survive rotation. */
class Updates(private val context: Context, private val scope: CoroutineScope) {
    /** Tests replace it, so that they never reach the network. */
    var fetch: suspend () -> Release? = { UpdateChecker.fetchLatest() }
    var checking by mutableStateOf(false)
        private set
    var offered by mutableStateOf<Release?>(null)
    var reminder by mutableStateOf(false)

    private var autoRunning: Job? = null

    /**
     * Each time the app comes to the screen; [UpdateChecker] limits the check to once a day and the reminder to once
     * a week. A start with the tour ([tour]) stores nothing.
     */
    fun start(autoOn: Boolean, tour: Boolean) {
        if (!tour) reminder = UpdateChecker.remindDue(context, autoOn)
        if (autoOn && autoRunning?.isActive != true) {
            autoRunning = scope.launch { UpdateChecker.autoCheck(context, fetch)?.let { offered = it } }
        }
    }

    /** "Check for updates". A second call while one runs does nothing. */
    fun checkNow() {
        if (checking) return
        checking = true
        scope.launch {
            try {
                when (val outcome = UpdateChecker.check(context, fetch)) {
                    is Outcome.Newer -> offered = outcome.release
                    Outcome.UpToDate -> Toast.makeText(context, R.string.update_latest, Toast.LENGTH_SHORT).show()
                    Outcome.Failed -> Toast.makeText(context, R.string.update_failed, Toast.LENGTH_LONG).show()
                }
            } finally {
                checking = false
            }
        }
    }
}

/** Opens [link] in the browser; says so when the phone has none. */
fun openInBrowser(context: Context, link: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, link.toUri()))
    } catch (e: ActivityNotFoundException) {
        Toast.makeText(context, R.string.update_no_browser, Toast.LENGTH_LONG).show()
    }
}

/** The offer of a newer release and the weekly reminder. */
@Composable
fun UpdateDialogs(updates: Updates) {
    val context = LocalContext.current
    updates.offered?.let { release ->
        // "Later" (and Back) hides that version from the automatic check.
        val later = {
            UpdateChecker.skip(context, release.tag)
            updates.offered = null
        }
        AlertDialog(
            modifier = Modifier.tapHaptics(),
            onDismissRequest = later,
            title = { Text(stringResource(R.string.update_title)) },
            text = {
                Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                    Text(stringResource(R.string.update_text, release.tag.removePrefix("v"), UpdateChecker.currentVersion(context)))
                    Text(stringResource(R.string.update_data_note), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 12.dp))
                    if (release.notes.isNotBlank()) {
                        Text(release.notes, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 12.dp))
                    }
                }
            },
            confirmButton = {
                DialogButton(stringResource(R.string.update_download)) {
                    updates.offered = null
                    openInBrowser(context, release.link)
                }
            },
            dismissButton = { DialogButton(stringResource(R.string.update_later), later) },
        )
    }
    if (updates.reminder) {
        val answered = {
            UpdateChecker.recordReminder(context)
            updates.reminder = false
        }
        AlertDialog(
            modifier = Modifier.tapHaptics(),
            onDismissRequest = answered,
            title = { Text(stringResource(R.string.update_reminder_title)) },
            text = { Text(stringResource(R.string.update_reminder_text)) },
            confirmButton = {
                DialogButton(stringResource(R.string.update_reminder_check)) {
                    answered()
                    updates.checkNow()
                }
            },
            dismissButton = { DialogButton(stringResource(R.string.update_later), answered) },
        )
    }
}
