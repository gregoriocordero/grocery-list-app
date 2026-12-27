package app.grocerylist.ui

import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.grocerylist.R
import app.grocerylist.data.Access
import app.grocerylist.data.EditResult
import app.grocerylist.data.Lists
import app.grocerylist.data.SearchHit
import app.grocerylist.data.searchItems
import app.grocerylist.shared.ListState
import app.grocerylist.ui.components.ChevronRightIcon
import app.grocerylist.ui.components.CloseIcon
import app.grocerylist.ui.components.EmptyState
import app.grocerylist.ui.components.FormField
import app.grocerylist.ui.components.MessageDialog
import app.grocerylist.ui.components.TickCircle
import app.grocerylist.ui.components.sentenceCase
import app.grocerylist.ui.components.tapHaptics
import kotlinx.coroutines.launch

/**
 * The window gets the keyboard's size, so that imePadding() on the results works, while the search is open only:
 * other pages with a text field rely on the window panning.
 */
@Composable
@Suppress("DEPRECATION")
private fun ResizeForKeyboard() {
    val window = LocalActivity.current?.window
    DisposableEffect(window) {
        val before = window?.attributes?.softInputMode
        window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        // Android keeps the last mode when the new one is "unspecified": name pan, which it picks for these pages itself.
        onDispose {
            if (before != null) {
                val unset = before and WindowManager.LayoutParams.SOFT_INPUT_MASK_ADJUST == WindowManager.LayoutParams.SOFT_INPUT_ADJUST_UNSPECIFIED
                window.setSoftInputMode(if (unset) before or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN else before)
            }
        }
    }
}

/** The search field with its close button. It takes the focus when the search is opened, not after a return to the page. */
@Composable
internal fun SearchBar(query: String, onChange: (String) -> Unit, onClose: () -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (query.isEmpty()) focus.requestFocus() }
    ResizeForKeyboard()
    Row(Modifier.padding(start = 24.dp, end = 12.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        FormField(query, onChange, stringResource(R.string.search_hint), Modifier.weight(1f).focusRequester(focus))
        IconButton(onClick = onClose, modifier = Modifier.size(48.dp)) {
            Icon(CloseIcon, contentDescription = stringResource(R.string.search_close), tint = appColors().textPrimary)
        }
    }
}

/**
 * The items of [states] that match [query]. The tick circle does what it does on the List page. [onTicked] gets the
 * hit as it was before the tick.
 */
@Composable
internal fun SearchResults(
    states: List<ListState>,
    query: String,
    lists: Lists,
    inventoryOn: Boolean,
    showList: Boolean,
    ticks: SnapshotStateMap<String, String>,
    onOpen: (SearchHit) -> Unit,
    modifier: Modifier = Modifier,
    onTicked: (SearchHit) -> Unit = {},
) {
    val hits = remember(states, query) { searchItems(states, query) }
    val writes = rememberWrites()
    // "list/item" of the item whose bought number is asked (inventory on).
    var boughtFor by rememberSaveable { mutableStateOf<String?>(null) }
    var problem by rememberSaveable { mutableStateOf<Int?>(null) }

    // Lists whose circles have the long press: inventory on and the list can be changed.
    val writable by produceState(emptySet<String>(), states) {
        value = states.map { it.id }.filter { lists.access(it) == Access.WRITABLE }.toSet()
    }

    suspend fun write(hit: SearchHit, bought: Boolean, number: Long? = null) {
        onTicked(hit)
        when (val result = lists.tickByCircle(hit.listId, hit.itemId, bought, inventoryOn, ticks, number)) {
            is EditResult.Refused -> problem = result.reason.textRes()
            EditResult.ReadOnly, EditResult.SaveFailed -> problem = R.string.save_failed
            is EditResult.Done -> Unit
        }
    }

    // Words typed but nothing read yet: say nothing.
    val none = hits.isEmpty() && query.isNotBlank() && states.isNotEmpty()
    LazyColumn(modifier.fillMaxWidth()) {
        if (none) item { EmptyState(stringResource(R.string.search_no_results)) }
        items(hits, key = { "${it.listId}/${it.itemId}" }) { hit ->
            val category = hit.category?.let { sentenceCase(it) } ?: stringResource(R.string.list_other_items)
            Row(
                Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 8.dp, end = 24.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TickCircle(
                    checked = !hit.toBuy,
                    label = stringResource(R.string.list_tick_label, hit.name),
                    onChange = { bought ->
                        writes.launch {
                            // A read-only list: the circle does nothing, as on the List page.
                            if (lists.access(hit.listId) != Access.WRITABLE) return@launch
                            write(hit, bought)
                        }
                    },
                    onLongPress = if (inventoryOn && hit.toBuy && hit.listId in writable) ({ boughtFor = "${hit.listId}/${hit.itemId}" }) else null,
                )
                Row(
                    Modifier.weight(1f).heightIn(min = 56.dp).clickable(role = Role.Button) { onOpen(hit) }.tapHaptics(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
                        Text(
                            hit.name,
                            style = MaterialTheme.typography.bodyLarge,
                            color = if (hit.toBuy) appColors().textPrimary else appColors().textSecondary,
                        )
                        Text(
                            if (showList) "${hit.listName} · $category" else category,
                            style = MaterialTheme.typography.bodySmall,
                            color = appColors().textSecondary,
                        )
                    }
                    Icon(ChevronRightIcon, contentDescription = null, tint = appColors().textSecondary, modifier = Modifier.size(20.dp))
                }
            }
        }
    }

    val asked = boughtFor
    if (asked != null) {
        val hit = hits.firstOrNull { "${it.listId}/${it.itemId}" == asked }
        if (hit != null) {
            val number = states.firstOrNull { it.id == hit.listId }?.items?.get(hit.itemId)?.buyQty?.value
            BoughtDialog(
                initial = number ?: 1L,
                onSave = { n -> boughtFor = null; writes.launch { write(hit, true, n) } },
                onDismiss = { boughtFor = null },
            )
        }
    }
    problem?.let { MessageDialog(stringResource(it)) { problem = null } }
}
