package app.grocerylist.ui

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.grocerylist.GroceryApp
import app.grocerylist.R
import app.grocerylist.backup.AutoBackup
import app.grocerylist.backup.BackupEvery
import app.grocerylist.data.Lists
import app.grocerylist.ui.components.DialogButton
import app.grocerylist.ui.components.ListRow
import app.grocerylist.ui.components.tapHaptics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

private fun label(every: BackupEvery) = when (every) {
    BackupEvery.OFF -> R.string.auto_off
    BackupEvery.DAILY -> R.string.auto_daily
    BackupEvery.WEEKLY -> R.string.auto_weekly
    BackupEvery.MONTHLY -> R.string.auto_monthly
}

// No fallback to the address: its last part is a document number, not a name.
private fun fileName(context: Context, uri: Uri): String? = runCatching {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
        ?.use { if (it.moveToFirst()) it.getString(0) else null }
}.getOrNull()

/** The automatic backup part of Settings: the frequency, the file, the last success and the last failure. */
@Composable
internal fun AutoBackupRows(lists: Lists, modifier: Modifier, onNoAccess: () -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext as GroceryApp
    // A run in the background changes the prefs while the page is open.
    var changes by remember { mutableIntStateOf(0) }
    DisposableEffect(Unit) {
        val prefs = context.getSharedPreferences(AutoBackup.PREFS, Context.MODE_PRIVATE)
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> changes++ }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    changes // read, so that a change draws the rows again
    val every = AutoBackup.frequency(context)
    val uri = AutoBackup.uri(context)
    var asking by rememberSaveable { mutableStateOf(false) }
    var wanted by rememberSaveable { mutableStateOf(BackupEvery.OFF) }
    // The picked file, until it is accepted or given up. Nothing about it is stored before; [held] counts its lists.
    var pending by rememberSaveable { mutableStateOf<String?>(null) }
    var held by remember { mutableIntStateOf(0) }
    // Null until read: neither line about an empty phone is shown on a guess.
    val overview by remember(lists) { lists.observeOverview() }.collectAsState(null)
    val noLists = overview?.isEmpty() == true
    fun accept(picked: Uri) {
        pending = null
        try {
            AutoBackup.enable(context, wanted, picked)
            // The first backup at once, in the app's scope: leaving the page does not stop it.
            app.writes.launch { AutoBackup.run(app) }
        } catch (e: SecurityException) {
            onNoAccess()
        }
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { picked: Uri? ->
        if (picked != null && wanted != BackupEvery.OFF) pending = picked.toString()
    }
    LaunchedEffect(pending) {
        held = 0
        val picked = pending?.let(Uri::parse) ?: return@LaunchedEffect
        // A file that cannot be read could hold a backup, and the run could not read it back either: the pick is dropped.
        val lists = withContext(Dispatchers.IO) { runCatching { AutoBackup.listsIn(context, picked) }.getOrNull() }
        if (lists == null) {
            onNoAccess()
            pending = null
            return@LaunchedEffect
        }
        // A newer version's file (NEWER) has no count to ask with; an app without lists still leaves it alone.
        if (lists <= 0) accept(picked) else held = lists
    }
    val name by produceState<String?>(null, uri, changes) { value = uri?.let { withContext(Dispatchers.IO) { fileName(context, it) } } }
    fun date(millis: Long) = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(millis))
    fun choose(frequency: BackupEvery) {
        wanted = frequency
        pick.launch("grocery-lists-backup.json")
    }

    Column(modifier) {
        ListRow(label = stringResource(R.string.auto_title), supporting = stringResource(label(every)), onClick = { asking = true })
        Note(stringResource(R.string.auto_note))
        if (every != BackupEvery.OFF) {
            name?.let { Note(stringResource(R.string.auto_file, it)) }
            val success = AutoBackup.lastSuccess(context)
            Note(if (success == null) stringResource(R.string.auto_none) else stringResource(R.string.auto_last, date(success)))
            if (noLists && AutoBackup.kept(context) != null) Note(stringResource(R.string.auto_kept))
            AutoBackup.lastFailure(context)?.let {
                // A later success, or a file that was read and kept, makes the advice about the file out of date.
                val current = it > (success ?: 0L) && AutoBackup.kept(context) == null
                Note(stringResource(if (current) R.string.auto_failed else R.string.auto_failed_past, date(it)), error = current)
            }
            ListRow(label = stringResource(R.string.auto_change), onClick = { choose(every) })
        }
    }
    val replacing = pending
    if (replacing != null && held > 0) {
        AlertDialog(
            modifier = Modifier.tapHaptics(),
            onDismissRequest = { pending = null },
            title = { Text(stringResource(R.string.auto_replace_title)) },
            text = {
                val lost = pluralStringResource(R.plurals.auto_replace_text, held, held)
                Text(if (noLists) lost + " " + stringResource(R.string.auto_replace_empty) else lost)
            },
            confirmButton = { DialogButton(stringResource(R.string.auto_replace)) { accept(Uri.parse(replacing)) } },
            dismissButton = {
                DialogButton(stringResource(R.string.auto_other_file)) {
                    pending = null
                    choose(wanted)
                }
            },
        )
    }
    if (asking) {
        AlertDialog(
            modifier = Modifier.tapHaptics(),
            onDismissRequest = { asking = false },
            title = { Text(stringResource(R.string.auto_title)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    BackupEvery.entries.forEach { option ->
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(selected = option == every, role = Role.RadioButton) {
                                asking = false
                                if (option == BackupEvery.OFF || uri != null) AutoBackup.setFrequency(context, option) else choose(option)
                            },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = option == every, onClick = null)
                            Text(stringResource(label(option)), Modifier.padding(start = 12.dp))
                        }
                    }
                }
            },
            confirmButton = { DialogButton(stringResource(R.string.cancel)) { asking = false } },
        )
    }
}

@Composable
private fun Note(text: String, error: Boolean = false) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = if (error) MaterialTheme.colorScheme.error else appColors().textSecondary,
        modifier = Modifier.padding(horizontal = 24.dp, vertical = 2.dp),
    )
}
