package app.grocerylist.ui

import android.widget.Toast
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import app.grocerylist.R
import app.grocerylist.data.CreateAllResult
import app.grocerylist.data.DeleteResult
import app.grocerylist.data.EditResult
import app.grocerylist.data.ListNames
import app.grocerylist.data.Lists
import app.grocerylist.data.LocalList
import app.grocerylist.data.NameError
import app.grocerylist.data.exportList
import app.grocerylist.shared.ListState
import app.grocerylist.shared.Outcome
import app.grocerylist.shared.groups
import app.grocerylist.shared.renameList
import app.grocerylist.shared.tickAll
import app.grocerylist.shared.untickAll
import app.grocerylist.ui.components.ConfirmDialog
import app.grocerylist.ui.components.TextInputDialog
import kotlinx.coroutines.launch

/** The dialog a list's menu has open. */
internal enum class ListAsk { TICK, SKIP, UNTICK, RENAME, COPY, DELETE }

private val ListAsk?.ticksAll: Boolean get() = this == ListAsk.TICK || this == ListAsk.SKIP

private fun liveIds(s: ListState): List<String> = groups(s).flatMap { it.items }

/**
 * The entries of a list's menu, on the List page and on a long press on the Lists page. [s] is null while the list
 * loads; [onReorder] is null where there is nothing to reorder.
 */
@Composable
internal fun ListMenuEntries(
    listId: String,
    s: ListState?,
    writable: Boolean,
    lists: Lists,
    ask: MutableState<ListAsk?>,
    onClose: () -> Unit,
    onShare: () -> Unit,
    onReorder: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val writes = rememberWrites()
    val items = remember(s) { s?.let { st -> liveIds(st).map { st.items.getValue(it) } }.orEmpty() }
    @Composable
    fun entry(label: Int, onClick: () -> Unit) =
        DropdownMenuItem(text = { Text(stringResource(label)) }, onClick = { onClose(); onClick() })
    if (writable) {
        if (items.any { it.toBuy.value }) entry(R.string.list_tick_all) { ask.value = ListAsk.TICK }
        if (items.any { !it.toBuy.value }) entry(R.string.list_untick_all) { ask.value = ListAsk.UNTICK }
        if (onReorder != null) entry(R.string.list_reorder, onReorder)
        entry(R.string.list_share, onShare)
        entry(R.string.list_export) {
            writes.launch { if (!exportList(context, lists, listId)) Toast.makeText(context, R.string.export_failed, Toast.LENGTH_LONG).show() }
        }
    }
    entry(R.string.list_copy) { ask.value = ListAsk.COPY }
    if (writable) {
        entry(R.string.list_rename) { ask.value = ListAsk.RENAME }
        entry(R.string.list_delete) { ask.value = ListAsk.DELETE }
    }
}

/**
 * The dialogs of the menu entries. [onTickAll] runs just before every item is ticked; [onShared] when a delete finds
 * the list shared, to ask again about this list.
 */
@Composable
internal fun ListDialogs(
    listId: String,
    s: ListState?,
    lists: Lists,
    inventoryOn: Boolean,
    local: LocalList?,
    shares: ShareTools?,
    ask: MutableState<ListAsk?>,
    onTickAll: () -> Unit,
    onCopied: (String) -> Unit,
    onDeleted: () -> Unit,
    onShared: () -> Unit,
    onProblem: (Int) -> Unit,
) {
    val writes = rememberWrites()
    val typedBought = rememberSaveable(saver = TypedBoughtSaver) { mutableStateMapOf<String, String>() }
    val allIds = remember(s) { s?.let { liveIds(it) }.orEmpty() }
    val stillToBuy = remember(s) { s?.let { toBuyRows(it) }.orEmpty() }
    val tickedCount = allIds.size - stillToBuy.size
    val sharedList = s != null && s.relays.isNotEmpty()
    val deleting = ask.value == ListAsk.DELETE

    fun change(edit: (ListState, String) -> Outcome) {
        writes.launch {
            when (val r = lists.edit(listId, edit)) {
                is EditResult.Refused -> onProblem(r.reason.textRes())
                EditResult.ReadOnly, EditResult.SaveFailed -> onProblem(R.string.save_failed)
                is EditResult.Done -> Unit
            }
        }
    }

    // Every way out of Tick all, so that no typed number is left for the next opening.
    fun closeTickAll() {
        ask.value = null
        typedBought.clear()
    }
    fun tickEvery(inventory: Boolean, bought: Map<String, Long>) {
        closeTickAll()
        onTickAll()
        change { x, key -> tickAll(x, key, inventory, bought) }
    }
    // Not while the list loads.
    val noneToBuy = s != null && stillToBuy.isEmpty()
    LaunchedEffect(noneToBuy) { if (noneToBuy && ask.value.ticksAll) closeTickAll() }
    val noneTicked = s != null && tickedCount == 0
    LaunchedEffect(noneTicked) { if (noneTicked && ask.value == ListAsk.UNTICK) ask.value = null }
    if (ask.value.ticksAll && s != null) {
        if (!inventoryOn) {
            ConfirmDialog(
                title = stringResource(R.string.list_tick_all_title),
                text = pluralStringResource(R.plurals.list_tick_all_text, stillToBuy.size, stillToBuy.size),
                confirm = stringResource(R.string.list_tick_all),
                onConfirm = { tickEvery(false, stillToBuy.associate { it.id to 0L }) },
                onDismiss = { closeTickAll() },
            )
        } else if (ask.value == ListAsk.SKIP) {
            TickAllSkipDialog(
                onAdd = { tickEvery(true, stillToBuy.associate { it.id to (it.buy ?: 1L) }) },
                onNone = { tickEvery(false, stillToBuy.associate { it.id to 0L }) },
                onCancel = { ask.value = ListAsk.TICK },
            )
        } else {
            TickAllNumbersDialog(
                rows = stillToBuy,
                typed = typedBought,
                onSave = { tickEvery(true, it) },
                onSkip = { ask.value = ListAsk.SKIP },
                onDismiss = { closeTickAll() },
            )
        }
    }

    if (ask.value == ListAsk.UNTICK && s != null) {
        ConfirmDialog(
            title = stringResource(R.string.list_untick_all_title),
            text = pluralStringResource(R.plurals.list_untick_all_text, tickedCount, tickedCount),
            confirm = stringResource(R.string.list_untick_all),
            onConfirm = {
                ask.value = null
                change { x, key -> untickAll(x, key, allIds) }
            },
            onDismiss = { ask.value = null },
        )
    }

    if (ask.value == ListAsk.RENAME && s != null) {
        val emptyMsg = stringResource(R.string.name_empty)
        val longMsg = stringResource(R.string.name_too_long)
        TextInputDialog(
            title = stringResource(R.string.list_rename_title),
            label = stringResource(R.string.new_list_name),
            confirm = stringResource(R.string.save),
            validate = { text ->
                when (ListNames.error(text)) {
                    NameError.EMPTY -> emptyMsg
                    NameError.TOO_LONG -> longMsg
                    null -> null
                }
            },
            onConfirm = { name ->
                ask.value = null
                change { x, key -> renameList(x, key, name.trim()) }
            },
            onDismiss = { ask.value = null },
            start = s.name.value,
        )
    }

    if (ask.value == ListAsk.COPY && s != null) {
        val emptyMsg = stringResource(R.string.name_empty)
        val longMsg = stringResource(R.string.name_too_long)
        TextInputDialog(
            title = stringResource(R.string.list_copy),
            label = stringResource(R.string.new_list_name),
            confirm = stringResource(R.string.new_list_create),
            validate = { text ->
                when (ListNames.error(text)) {
                    NameError.EMPTY -> emptyMsg
                    NameError.TOO_LONG -> longMsg
                    null -> null
                }
            },
            onConfirm = { name ->
                ask.value = null
                writes.launch {
                    when (val r = lists.copy(listId, name.trim())) {
                        is CreateAllResult.Created -> onCopied(r.listIds.single())
                        CreateAllResult.KeyFileFailed, CreateAllResult.Failed -> onProblem(R.string.save_failed)
                    }
                }
            },
            onDismiss = { ask.value = null },
            // Room for the longest suffix ("copia") within the name limit.
            start = stringResource(R.string.list_copy_name, cutWhole(s.name.value, ListNames.MAX - 6)),
        )
    }

    // A shared list is deleted only through ShareTools.deleteShared. Without it the question closes.
    LaunchedEffect(deleting, sharedList, shares) { if (deleting && sharedList && shares == null) ask.value = null }
    if (deleting && s != null && sharedList && shares != null) {
        // A shared list: this phone's copy and keys go, the others keep theirs. The creator is warned first.
        val creator = local?.let { it.ownMemberPub == it.creatorPub } == true
        ConfirmDialog(
            title = stringResource(R.string.list_delete_shared_title, s.name.value),
            text = stringResource(R.string.list_delete_shared_text) + if (creator) "\n\n" + stringResource(R.string.list_delete_shared_creator) else "",
            confirm = stringResource(R.string.list_delete_confirm),
            onConfirm = {
                ask.value = null
                writes.launch { shares.deleteShared(listId)?.let { onProblem(it) } ?: onDeleted() }
            },
            onDismiss = { ask.value = null },
        )
    } else if (deleting && s != null && !sharedList) {
        ConfirmDialog(
            title = stringResource(R.string.list_delete_title, s.name.value),
            text = stringResource(R.string.list_delete_text),
            confirm = stringResource(R.string.list_delete_confirm),
            onConfirm = {
                ask.value = null
                writes.launch {
                    when (lists.delete(listId)) {
                        DeleteResult.Deleted -> onDeleted()
                        // The list became shared meanwhile: the page shows the shared question and nothing was deleted.
                        DeleteResult.Shared -> onShared()
                        DeleteResult.Failed -> onProblem(R.string.save_failed)
                    }
                }
            },
            onDismiss = { ask.value = null },
        )
    }
}
