package app.grocerylist.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.grocerylist.R
import app.grocerylist.data.Access
import app.grocerylist.data.EditResult
import app.grocerylist.data.Lists
import app.grocerylist.data.PhoneSettings
import app.grocerylist.shared.Ids
import app.grocerylist.shared.ListState
import app.grocerylist.shared.Outcome
import app.grocerylist.shared.Refusal
import app.grocerylist.shared.addCategory
import app.grocerylist.shared.deleteCategoryMovingItems
import app.grocerylist.shared.deleteCategoryWithItems
import app.grocerylist.shared.itemsOf
import app.grocerylist.shared.renameCategory
import app.grocerylist.shared.visibleCategories
import app.grocerylist.ui.components.ConfirmDialog
import app.grocerylist.ui.components.DialogButton
import app.grocerylist.ui.components.FormField
import app.grocerylist.ui.components.HelpIcon
import app.grocerylist.ui.components.ListRow
import app.grocerylist.ui.components.MessageDialog
import app.grocerylist.ui.components.PillButton
import app.grocerylist.ui.components.PillStyle
import app.grocerylist.ui.components.TopBarBack
import app.grocerylist.ui.components.sentenceCase
import app.grocerylist.ui.tour.TourOverlay
import app.grocerylist.ui.tour.TourStop
import app.grocerylist.ui.tour.rememberTour
import app.grocerylist.ui.tour.tourStop
import kotlinx.coroutines.launch

/**
 * The Category editor (2.5). [categoryId] null: a new category, at the end. Delete asks each time; see [categoryDeleteDialogs].
 * [settings] is passed for the same shape as the other pages; this page has no setting of its own.
 */
@Suppress("UNUSED_PARAMETER")
@Composable
fun CategoryEditorPage(listId: String, categoryId: String?, lists: Lists, settings: PhoneSettings, onBack: () -> Unit) {
    val watched by watchList(lists, listId)
    val access by produceState<Access?>(null, listId) { value = lists.access(listId) }
    val state = (watched as? Watch.Here)?.state
    val listGone = watched == Watch.Gone
    val categoryGone = state != null && categoryId != null && categoryId !in visibleCategories(state)
    val writable = access == Access.WRITABLE
    val tour = rememberTour()
    val scope = rememberCoroutineScope()
    var initialized by rememberSaveable { mutableStateOf(false) }
    var name by rememberSaveable { mutableStateOf("") }
    var baseName by rememberSaveable { mutableStateOf("") }
    var askDiscard by rememberSaveable { mutableStateOf(false) }
    var askDelete by rememberSaveable { mutableStateOf(false) }
    var askMove by rememberSaveable { mutableStateOf(false) }
    var askDeleteChoice by rememberSaveable { mutableStateOf(false) }
    var moveAgainAfterMessage by rememberSaveable { mutableStateOf(false) }
    // The targets offered when the picker opened: a target deleted meanwhile is refused on tap, with its reason.
    var moveOptions by rememberSaveable(stateSaver = ListSaver) { mutableStateOf(emptyList<String>()) }
    // The items the Delete dialog showed when it opened: only these are deleted or moved, not the ones added meanwhile.
    var shownItems by rememberSaveable(stateSaver = ListSaver) { mutableStateOf(emptyList<String>()) }
    var tried by rememberSaveable { mutableStateOf(false) }
    var problem by rememberSaveable { mutableStateOf<Int?>(null) }
    var busy by remember { mutableStateOf(false) }

    LaunchedEffect(state, categoryId) {
        if (!initialized && state != null && !categoryGone) {
            val start = categoryId?.let { state.categories.getValue(it).name.value }.orEmpty()
            name = start
            baseName = start
            initialized = true
        }
    }

    val dirty = initialized && name != baseName
    fun leave() {
        if (dirty) askDiscard = true else onBack()
    }
    BackHandler(enabled = dirty) { askDiscard = true }

    fun commit(change: (ListState, String) -> Outcome, onDone: () -> Unit, onRefused: (Refusal) -> Unit = {}) {
        if (busy) return
        busy = true
        scope.launch {
            when (val result = lists.edit(listId, change)) {
                is EditResult.Done -> onDone()
                is EditResult.Refused -> {
                    busy = false
                    onRefused(result.reason)
                }
                EditResult.SaveFailed -> {
                    busy = false
                    problem = R.string.save_failed
                }
                EditResult.ReadOnly -> {
                    busy = false
                    problem = access?.readOnlyTextRes() ?: R.string.readonly_no_keys
                }
            }
        }
    }

    fun save() {
        tried = true
        if (busy || !initialized || !writable || nameProblem(name) != null) return
        if (categoryId != null && name == baseName) {
            onBack()
            return
        }
        commit({ s, key -> categorySave(s, key, categoryId, name) }, onBack) { problem = it.textRes() }
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            TopBarBack(
                title = stringResource(if (categoryId == null) R.string.category_new_title else R.string.category_editor_title),
                onBack = { leave() },
                trailing = {
                    IconButton(onClick = { tour.start() }, modifier = Modifier.tourStop(tour, "help").size(48.dp)) {
                        Icon(HelpIcon, contentDescription = stringResource(R.string.help_open), tint = appColors().textPrimary)
                    }
                },
            )
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                access?.readOnlyTextRes()?.let { text ->
                    Text(
                        stringResource(text),
                        style = MaterialTheme.typography.bodyMedium,
                        color = appColors().textSecondary,
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                    )
                }
                if (state != null && initialized) {
                    if (writable) {
                        val nameError = if (tried) nameProblem(name)?.let { stringResource(it) } else null
                        FormField(
                            value = name,
                            onValueChange = { name = it },
                            label = stringResource(R.string.editor_field_name),
                            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp).tourStop(tour, "name"),
                            error = nameError,
                        )
                    } else {
                        ListRow(label = stringResource(R.string.editor_field_name), supporting = name.ifEmpty { "-" })
                    }
                }
            }
            if (writable && state != null && initialized) {
                Row(
                    Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(horizontal = 24.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (categoryId != null) {
                        PillButton(
                            stringResource(R.string.editor_delete),
                            onClick = {
                                val live = itemsOf(state, categoryId)
                                shownItems = live
                                if (live.isEmpty()) askDelete = true else askDeleteChoice = true
                            },
                            style = PillStyle.TEXT,
                            modifier = Modifier.defaultMinSize(minWidth = 48.dp).tourStop(tour, "delete"),
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    PillButton(stringResource(R.string.save), onClick = { save() }, modifier = Modifier.tourStop(tour, "save"))
                }
            }
        }
        TourOverlay(stops = CATEGORY_TOUR, tour = tour)
    }

    when {
        listGone -> MessageDialog(stringResource(R.string.editor_list_gone)) { onBack() }
        categoryGone -> MessageDialog(stringResource(R.string.refusal_category_gone)) { onBack() }
        else -> {
            if (askDiscard) {
                ConfirmDialog(
                    title = stringResource(R.string.editor_discard_title),
                    text = stringResource(R.string.editor_discard_text),
                    confirm = stringResource(R.string.editor_discard),
                    onConfirm = { askDiscard = false; onBack() },
                    onDismiss = { askDiscard = false },
                )
            }
            if (state != null && categoryId != null) {
                val category = sentenceCase(state.categories.getValue(categoryId).name.value)
                val others = visibleCategories(state).filter { it != categoryId }
                val count = shownItems.size
                if (askDelete) {
                    ConfirmDialog(
                        title = stringResource(R.string.editor_category_delete_title, category),
                        text = stringResource(R.string.editor_category_delete_empty),
                        confirm = stringResource(R.string.editor_delete),
                        onConfirm = {
                            askDelete = false
                            // The dialog for an empty category: nothing to delete, an item added meanwhile stays.
                            commit({ s, key -> deleteCategoryWithItems(s, key, categoryId, emptyList()) }, onBack) { problem = it.textRes() }
                        },
                        onDismiss = { askDelete = false },
                    )
                }
                if (askDeleteChoice) {
                    AlertDialog(
                        onDismissRequest = { askDeleteChoice = false },
                        title = {
                            Text(pluralStringResource(R.plurals.editor_category_delete_items, count, category, count))
                        },
                        confirmButton = {
                            Column(horizontalAlignment = Alignment.End) {
                                if (others.isNotEmpty()) {
                                    DialogButton(stringResource(R.string.editor_category_move)) {
                                        askDeleteChoice = false
                                        moveOptions = others.map { "$it\n" + sentenceCase(state.categories.getValue(it).name.value) }
                                        askMove = true
                                    }
                                }
                                DialogButton(stringResource(R.string.editor_category_delete_items_too)) {
                                    askDeleteChoice = false
                                    val shown = shownItems
                                    commit({ s, key -> deleteCategoryWithItems(s, key, categoryId, shown) }, onBack) { problem = it.textRes() }
                                }
                                DialogButton(stringResource(R.string.cancel)) { askDeleteChoice = false }
                            }
                        },
                    )
                }
                if (askMove) {
                    AlertDialog(
                        onDismissRequest = { askMove = false },
                        title = { Text(stringResource(R.string.editor_category_move_to)) },
                        text = {
                            Column(Modifier.verticalScroll(rememberScrollState())) {
                                moveOptions.forEach { option ->
                                    val (target, label) = option.split('\n', limit = 2).let { it[0] to it.getOrElse(1) { "" } }
                                    ListRow(
                                        label = label,
                                        onClick = {
                                            askMove = false
                                            val shown = shownItems
                                            commit(
                                                { s, key -> deleteCategoryMovingItems(s, key, categoryId, target, shown) },
                                                onBack,
                                            ) { reason ->
                                                // The target was deleted meanwhile: show why, then let the person choose again.
                                                problem = reason.textRes()
                                                moveAgainAfterMessage = true
                                            }
                                        },
                                    )
                                }
                            }
                        },
                        confirmButton = { DialogButton(stringResource(R.string.cancel)) { askMove = false } },
                    )
                }
            }
            problem?.let { text ->
                MessageDialog(stringResource(text)) {
                    problem = null
                    if (moveAgainAfterMessage) {
                        moveAgainAfterMessage = false
                        if (state != null && categoryId != null) {
                            moveOptions = visibleCategories(state).filter { it != categoryId }.map { "$it\n" + sentenceCase(state.categories.getValue(it).name.value) }
                        }
                        askMove = true
                    }
                }
            }
        }
    }
}

/**
 * The write of Save. A new category goes at the end; a rename is refused when the category is no longer visible,
 * so a deleted category never comes back by saving.
 */
internal fun categorySave(s: ListState, key: String, categoryId: String?, name: String): Outcome = when {
    categoryId == null -> addCategory(s, key, Ids.next(s.categories.keys + s.items.keys + s.deletedItems), name)
    categoryId in visibleCategories(s) -> renameCategory(s, key, categoryId, name)
    else -> Outcome.Refused(Refusal.CATEGORY_GONE)
}

private val ListSaver = listSaver<List<String>, String>(save = { it }, restore = { it })

/** The Category editor tour (2.5). The Delete stop is skipped for a new category. */
private val CATEGORY_TOUR = listOf(
    TourStop("help", R.string.category_tour_help_title, R.string.category_tour_help),
    TourStop("name", R.string.category_tour_name_title, R.string.category_tour_name),
    TourStop("save", R.string.category_tour_save_title, R.string.category_tour_save),
    TourStop("delete", R.string.category_tour_delete_title, R.string.category_tour_delete),
)
