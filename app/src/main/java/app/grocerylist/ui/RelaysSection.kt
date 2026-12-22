package app.grocerylist.ui

import androidx.compose.foundation.layout.Box
import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.grocerylist.R
import app.grocerylist.data.EditResult
import app.grocerylist.data.Lists
import app.grocerylist.data.PhoneSettings
import app.grocerylist.data.RelayChange
import app.grocerylist.relay.PublishStatus
import app.grocerylist.shared.addRelay
import app.grocerylist.sync.ListRelays
import app.grocerylist.sync.RelayLine
import app.grocerylist.sync.sharedLists
import app.grocerylist.ui.components.DialogButton
import app.grocerylist.ui.components.FormField
import app.grocerylist.ui.components.MessageDialog
import app.grocerylist.ui.components.SectionHeader
import app.grocerylist.ui.components.tapHaptics
import app.grocerylist.ui.tour.TourState
import app.grocerylist.ui.tour.tourStop
import kotlinx.coroutines.launch

/** One shared list and the relays it uses, as this phone last saw them. */
private class SharedRelays(val listId: String, val name: String, val relays: Set<String>, val lines: List<RelayLine>)

/** The Settings block of the phone's own relays. Shared lists are read here; changes go through [Lists]. */
@Composable
fun RelaysSection(lists: Lists, settings: PhoneSettings, tour: TourState) {
    val context = rememberAppContext()
    val writes = rememberWrites()
    var version by remember { mutableIntStateOf(0) }
    val shared by produceState(emptyList<SharedRelays>(), lists, version) {
        value = loadShared(lists)
        lists.store.observeLocals().collect { value = loadShared(lists) }
    }
    var input by rememberSaveable { mutableStateOf("") }
    var error by rememberSaveable { mutableStateOf<Int?>(null) }
    var pending by rememberSaveable { mutableStateOf<String?>(null) }
    var message by rememberSaveable { mutableStateOf<String?>(null) }
    val own = settings.relays()

    // The host is passed in: a second tap, or the dismiss after the answer, finds pending already cleared and does nothing.
    fun answer(host: String, useOnLists: Boolean) {
        if (pending != host) return
        pending = null
        version++
        if (!useOnLists) return
        writes.launch {
            val lines = mutableListOf<String>()
            val lists0 = loadShared(lists)
            for (s in lists0) {
                when (val r = lists.edit(s.listId) { st, k -> addRelay(st, k, host) }) {
                    is EditResult.Done -> Unit
                    is EditResult.Refused -> lines += context.getString(R.string.relays_shared_line, s.name, context.getString(r.reason.textRes()))
                    is EditResult.ReadOnly -> lines += context.getString(R.string.relays_not_added_readonly, s.name)
                    is EditResult.SaveFailed -> lines += context.getString(R.string.relays_shared_line, s.name, context.getString(R.string.save_failed))
                }
            }
            message = if (lines.isEmpty()) (if (lists0.isEmpty()) null else context.getString(R.string.relays_added_all)) else lines.joinToString("\n")
            version++
        }
    }

    SectionHeader(stringResource(R.string.relays_head))
    Text(stringResource(R.string.relays_intro), style = MaterialTheme.typography.bodyMedium, color = appColors().textSecondary,
        modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
    if (own.isEmpty()) {
        Text(stringResource(R.string.relays_none_left), style = MaterialTheme.typography.bodyMedium, color = appColors().textPrimary,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
    }
    Column(Modifier.fillMaxWidth().tourStop(tour, "relays")) {
        for (host in own) {
            val line = shared.firstNotNullOfOrNull { s -> s.lines.firstOrNull { it.host == host } }
            val used = shared.any { host in it.relays }
            Column(Modifier.padding(horizontal = 24.dp, vertical = 4.dp)) {
                Text(host, style = MaterialTheme.typography.bodyLarge, color = appColors().textPrimary)
                Text(relayStatus(context, used, line), style = MaterialTheme.typography.bodySmall, color = appColors().textSecondary)
                TextButton(
                    onClick = { writes.launch { if (!settings.removeRelay(host)) message = context.getString(R.string.save_failed_setting); version++ } },
                    modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = context.getString(R.string.relays_remove_description, host) }.tapHaptics(),
                ) { Text(stringResource(R.string.relays_remove)) }
            }
        }
        Text(stringResource(R.string.relays_remove_note), style = MaterialTheme.typography.bodySmall, color = appColors().textSecondary,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp))
        Box(Modifier.padding(horizontal = 24.dp)) {
            DialogButton(stringResource(R.string.relays_reset), onClick = { writes.launch { if (!settings.resetRelays()) message = context.getString(R.string.save_failed_setting); version++ } })
        }
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).tourStop(tour, "relayadd")) {
        FormField(
            value = input,
            onValueChange = { input = it; error = null },
            label = stringResource(R.string.relays_add_label),
            error = error?.let { stringResource(it) },
        )
        DialogButton(stringResource(R.string.relays_add), onClick = {
            val typed = input.trim()
            writes.launch {
                when (settings.addRelay(typed)) {
                    RelayChange.ADDED -> { pending = typed.lowercase(); input = ""; error = null; version++ }
                    RelayChange.NOT_A_RELAY -> error = R.string.relays_bad_address
                    RelayChange.ALREADY_THERE -> error = R.string.relays_already
                    RelayChange.FULL -> error = R.string.relays_full
                    RelayChange.SAVE_FAILED -> error = R.string.save_failed_setting
                }
            }
        })
    }
    Column(Modifier.fillMaxWidth().tourStop(tour, "relayshared")) {
        SectionHeader(stringResource(R.string.relays_shared_head))
        if (shared.isEmpty()) {
            Text(stringResource(R.string.relays_shared_none), style = MaterialTheme.typography.bodyMedium, color = appColors().textSecondary,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp))
        }
        for (s in shared) {
            Text(stringResource(R.string.relays_shared_line, s.name, s.relays.sorted().joinToString(", ")),
                style = MaterialTheme.typography.bodyMedium, color = appColors().textPrimary,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp))
        }
    }
    pending?.let { host ->
        AlertDialog(
            modifier = Modifier.tapHaptics(),
            onDismissRequest = { answer(host, false) },
            title = { Text(stringResource(R.string.relays_ask_title)) },
            text = { Text(stringResource(R.string.relays_ask_text)) },
            confirmButton = { DialogButton(stringResource(R.string.relays_yes), { answer(host, true) }) },
            dismissButton = { DialogButton(stringResource(R.string.relays_no), { answer(host, false) }) },
        )
    }
    message?.let { text -> MessageDialog(text) { message = null } }
}

/** The application context for texts read in callbacks and coroutines; lint wants resources read outside LocalContext. */
@Composable
private fun rememberAppContext(): Context = LocalContext.current.applicationContext

private suspend fun loadShared(lists: Lists): List<SharedRelays> {
    val store = lists.store
    val rules = ListRelays(store)
    return sharedLists(store, lists.keys).mapNotNull { sl ->
        val state = store.read(sl.listId) ?: return@mapNotNull null
        SharedRelays(sl.listId, state.name.value, state.relays, rules.relays(sl.listId).orEmpty())
    }
}

/** The line under an own relay: what the last upload of a shared list that uses it said. */
private fun relayStatus(context: Context, used: Boolean, line: RelayLine?): String = when {
    !used || line == null -> context.getString(R.string.relays_status_none)
    line.status == null -> context.getString(R.string.relays_status_not_tried)
    line.status == PublishStatus.ACCEPTED -> context.getString(R.string.relays_status_accepted)
    line.status == PublishStatus.DUPLICATE -> context.getString(R.string.relays_status_duplicate)
    line.status == PublishStatus.REFUSED -> context.getString(R.string.relays_status_refused, line.message)
    line.status == PublishStatus.NO_ANSWER -> context.getString(R.string.relays_status_no_answer)
    line.status == PublishStatus.UNREACHABLE -> context.getString(R.string.relays_status_unreachable)
    else -> context.getString(R.string.relays_status_dropped)
}
