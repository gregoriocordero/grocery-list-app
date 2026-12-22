package app.grocerylist.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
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
import app.grocerylist.shared.addItem
import app.grocerylist.shared.changeCategory
import app.grocerylist.shared.deleteItem
import app.grocerylist.shared.renameItem
import app.grocerylist.shared.setBuyQty
import app.grocerylist.shared.setUnit
import app.grocerylist.shared.stock
import app.grocerylist.shared.tick
import app.grocerylist.shared.typeStock
import app.grocerylist.shared.untick
import app.grocerylist.shared.visibleCategories
import app.grocerylist.ui.components.CheckIcon
import app.grocerylist.ui.components.ConfirmDialog
import app.grocerylist.ui.components.CheckRow
import app.grocerylist.ui.components.DialogButton
import app.grocerylist.ui.components.FormField
import app.grocerylist.ui.components.HelpIcon
import app.grocerylist.ui.components.ListRow
import app.grocerylist.ui.components.MessageDialog
import app.grocerylist.ui.components.ButtonRow
import app.grocerylist.ui.components.PillButton
import app.grocerylist.ui.components.PillStyle
import app.grocerylist.ui.components.TopBarBack
import app.grocerylist.ui.components.sentenceCase
import app.grocerylist.ui.tour.TourOverlay
import app.grocerylist.ui.tour.TourStop
import app.grocerylist.ui.tour.rememberTour
import app.grocerylist.ui.tour.tourStop
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.launch

/** The Item editor. [itemId] null: a new item. Save writes only the fields the person changed, in one edit. */
@Composable
fun ItemEditorPage(
    listId: String,
    itemId: String?,
    lists: Lists,
    settings: PhoneSettings,
    onBack: () -> Unit,
    copyOf: String? = null,
    onDuplicate: (String) -> Unit = {},
) {
    val watched by watchList(lists, listId)
    val access by produceState<Access?>(null, listId) { value = lists.access(listId) }
    val state = (watched as? Watch.Here)?.state
    val listGone = watched == Watch.Gone
    val itemGone = state != null && itemId != null && itemId !in state.items
    val writable = access == Access.WRITABLE
    val inventoryOn = settings.inventoryOn
    val tour = rememberTour()
    val scope = rememberCoroutineScope()
    var initialized by rememberSaveable { mutableStateOf(false) }
    var draft by rememberSaveable(stateSaver = DraftSaver) { mutableStateOf(EMPTY_DRAFT) }
    var base by rememberSaveable(stateSaver = DraftSaver) { mutableStateOf(EMPTY_DRAFT) }
    var askDiscard by rememberSaveable { mutableStateOf(false) }
    var askDelete by rememberSaveable { mutableStateOf(false) }
    var askDuplicate by rememberSaveable { mutableStateOf(false) }
    var pickCategory by rememberSaveable { mutableStateOf(false) }
    var tried by rememberSaveable { mutableStateOf(false) }
    var problem by rememberSaveable { mutableStateOf<Int?>(null) }
    var busy by remember { mutableStateOf(false) }

    LaunchedEffect(state, itemId) {
        if (!initialized && state != null && !itemGone) {
            val start = initialDraft(state, listId, itemId, copyOf)
            draft = start
            base = start
            initialized = true
        }
    }

    val dirty = initialized && draft != base
    fun leave() {
        if (dirty) askDiscard = true else onBack()
    }
    BackHandler(enabled = dirty) { askDiscard = true }

    fun commit(change: (ListState, String) -> Outcome, onDone: () -> Unit) {
        if (busy) return
        busy = true
        scope.launch {
            when (val result = lists.edit(listId, change)) {
                is EditResult.Done -> onDone()
                is EditResult.Refused -> {
                    busy = false
                    // An item that is gone is shown by the gone dialog below.
                    if (result.reason != Refusal.ITEM_GONE) problem = result.reason.textRes()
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
        if (busy || !initialized || !writable || nameProblem(draft.name) != null || unitTooLong(draft.unit)) return
        if (itemId != null && draft == base) {
            onBack()
            return
        }
        commit({ s, key -> itemSave(s, key, itemId, draft, base, inventoryOn) }) {
            if (itemId == null) LastCategory.set(listId, draft.category)
            onBack()
        }
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            TopBarBack(
                title = stringResource(if (itemId == null) R.string.item_new_title else R.string.item_editor_title),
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
                    val categoryName = state.categories[draft.category]?.name?.value?.let { sentenceCase(it) }.orEmpty()
                    val categoryText = if (draft.category.isEmpty()) stringResource(R.string.editor_no_category) else categoryName
                    val nameError = if (tried) nameProblem(draft.name)?.let { stringResource(it) } else null
                    val unitError = if (tried && unitTooLong(draft.unit)) stringResource(R.string.editor_unit_too_long) else null
                    val pad = Modifier.padding(horizontal = 24.dp, vertical = 8.dp)
                    if (writable) {
                        FormField(
                            value = draft.name,
                            onValueChange = { draft = draft.copy(name = it) },
                            label = stringResource(R.string.editor_field_name),
                            modifier = pad.tourStop(tour, "name"),
                            error = nameError,
                        )
                        ListRow(
                            label = stringResource(R.string.editor_field_category),
                            supporting = categoryText,
                            chevron = true,
                            onClick = { pickCategory = true },
                            modifier = Modifier.tourStop(tour, "category"),
                        )
                        FormField(
                            value = draft.unit,
                            onValueChange = { draft = draft.copy(unit = it) },
                            label = stringResource(R.string.editor_field_unit),
                            modifier = pad.tourStop(tour, "unit"),
                            error = unitError,
                        )
                        CheckRow(
                            label = stringResource(R.string.editor_field_to_buy),
                            checked = draft.toBuy,
                            onChange = { draft = draft.copy(toBuy = it) },
                            modifier = Modifier.tourStop(tour, "tobuy"),
                        )
                        FormField(
                            value = draft.buy,
                            onValueChange = { draft = draft.copy(buy = it.digits()) },
                            label = stringResource(R.string.editor_field_buy),
                            modifier = pad.tourStop(tour, "buy"),
                            keyboardOptions = NumberKeys,
                        )
                        if (inventoryOn) {
                            FormField(
                                value = draft.stock,
                                onValueChange = { draft = draft.copy(stock = it.digits()) },
                                label = stringResource(R.string.editor_field_stock),
                                modifier = pad.tourStop(tour, "stock"),
                                keyboardOptions = NumberKeys,
                            )
                        }
                    } else {
                        ReadOnlyRow(stringResource(R.string.editor_field_name), draft.name)
                        ReadOnlyRow(stringResource(R.string.editor_field_category), categoryText)
                        ReadOnlyRow(stringResource(R.string.editor_field_unit), draft.unit)
                        ReadOnlyRow(
                            stringResource(R.string.editor_field_to_buy),
                            stringResource(if (draft.toBuy) R.string.editor_yes else R.string.editor_no),
                        )
                        ReadOnlyRow(stringResource(R.string.editor_field_buy), draft.buy)
                        if (inventoryOn) ReadOnlyRow(stringResource(R.string.editor_field_stock), draft.stock)
                    }
                }
            }
            if (writable && state != null && initialized) {
                ButtonRow(
                    Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(horizontal = 24.dp, vertical = 12.dp),
                    equal = false,
                ) {
                    if (itemId != null) {
                        PillButton(
                            stringResource(R.string.editor_delete),
                            onClick = { askDelete = true },
                            style = PillStyle.TEXT,
                            modifier = Modifier.defaultMinSize(minWidth = 48.dp).tourStop(tour, "delete"),
                        )
                    }
                    if (itemId != null) {
                        PillButton(
                            stringResource(R.string.editor_duplicate),
                            // The copy starts from the stored item: unsaved changes are asked about first.
                            onClick = { if (dirty) askDuplicate = true else onDuplicate(itemId) },
                            style = PillStyle.TEXT,
                            modifier = Modifier.defaultMinSize(minWidth = 48.dp).tourStop(tour, "duplicate"),
                        )
                    }
                    PillButton(stringResource(R.string.save), onClick = { save() }, modifier = Modifier.tourStop(tour, "save"))
                }
            }
        }
        TourOverlay(stops = ITEM_TOUR, tour = tour)
    }

    when {
        listGone -> MessageDialog(stringResource(R.string.editor_list_gone)) { onBack() }
        itemGone -> MessageDialog(stringResource(R.string.refusal_item_gone)) { onBack() }
        else -> {
            if (askDelete && state != null) {
                ConfirmDialog(
                    title = stringResource(R.string.editor_item_delete_title),
                    text = stringResource(
                        if (state.relays.isEmpty()) R.string.editor_item_delete_text else R.string.editor_item_delete_shared,
                    ),
                    confirm = stringResource(R.string.editor_delete),
                    onConfirm = {
                        askDelete = false
                        commit({ s, key -> itemId?.let { deleteItem(s, key, it) } ?: Outcome.Refused(Refusal.ITEM_GONE) }, onBack)
                    },
                    onDismiss = { askDelete = false },
                )
            }
            if (askDuplicate && itemId != null) {
                ConfirmDialog(
                    title = stringResource(R.string.editor_discard_title),
                    text = stringResource(R.string.editor_discard_text),
                    confirm = stringResource(R.string.editor_discard),
                    onConfirm = { askDuplicate = false; onDuplicate(itemId) },
                    onDismiss = { askDuplicate = false },
                )
            }
            if (askDiscard) {
                ConfirmDialog(
                    title = stringResource(R.string.editor_discard_title),
                    text = stringResource(R.string.editor_discard_text),
                    confirm = stringResource(R.string.editor_discard),
                    onConfirm = { askDiscard = false; onBack() },
                    onDismiss = { askDiscard = false },
                )
            }
            if (pickCategory && state != null) {
                CategoryPicker(
                    state = state,
                    selected = draft.category,
                    onPick = { draft = draft.copy(category = it); pickCategory = false },
                    onClose = { pickCategory = false },
                )
            }
            problem?.let { text -> MessageDialog(stringResource(text)) { problem = null } }
        }
    }
}

/** Reads a list for an editor. The flow ends when the list is deleted: [Watch.Gone]. */
@Composable
internal fun watchList(lists: Lists, listId: String): State<Watch> = produceState<Watch>(Watch.Loading, listId) {
    lists.store.observe(listId).collect { value = Watch.Here(it) }
    value = Watch.Gone
}

/** What an editor sees of its list: not read yet, here, or gone. */
internal sealed interface Watch {
    data object Loading : Watch
    data class Here(val state: ListState) : Watch
    data object Gone : Watch
}

/** The values of the item form. [toBuy] is shown as a checkbox; [buy] and [stock] are typed digits, empty for none. */
internal data class Draft(
    val name: String,
    val category: String,
    val unit: String,
    val toBuy: Boolean,
    val buy: String,
    val stock: String,
)

internal val EMPTY_DRAFT = Draft("", "", "", true, "", "")

internal val DraftSaver = listSaver<Draft, String>(
    save = { listOf(it.name, it.category, it.unit, it.toBuy.toString(), it.buy, it.stock) },
    restore = { Draft(it[0], it[1], it[2], it[3].toBoolean(), it[4], it[5]) },
)

/** Name after trimming: 1 to 100 characters. Returns the message id, or null when it is fine. */
internal fun nameProblem(name: String): Int? = when {
    name.trim().isEmpty() -> R.string.editor_name_empty
    name.trim().length > 100 -> R.string.editor_name_too_long
    else -> null
}

internal fun unitTooLong(unit: String): Boolean = unit.trim().length > 20

/**
 * The form as it starts: the item's values, or for a new item the first visible category (or the one last saved here).
 * A new item with [copyOf] takes that item's values without its stock.
 */
internal fun initialDraft(s: ListState, listId: String, itemId: String?, copyOf: String? = null): Draft {
    if (itemId == null && copyOf != null && copyOf in s.items) return initialDraft(s, listId, copyOf).copy(stock = "")
    if (itemId != null) {
        val item = s.items.getValue(itemId)
        return Draft(
            name = item.name.value,
            category = item.categoryId.value,
            unit = item.unit.value.orEmpty(),
            toBuy = item.toBuy.value,
            buy = item.buyQty.value?.toString().orEmpty(),
            stock = stock(s, itemId).shown.toString(),
        )
    }
    val visible = visibleCategories(s)
    val last = LastCategory.get(listId)?.takeIf { it in visible }
    return Draft("", last ?: visible.firstOrNull().orEmpty(), "", true, "", "")
}

/**
 * The one edit of Save. A new item gets every field; an existing item gets only the fields that differ
 * from [base] (what the form started with), so a value another phone changed meanwhile stays. The first
 * refused step stops the chain, and then nothing is written.
 */
internal fun itemSave(s: ListState, key: String, itemId: String?, draft: Draft, base: Draft, inventoryOn: Boolean): Outcome {
    val categoryOk = draft.category in visibleCategories(s)
    val unit = draft.unit.trim().ifEmpty { null }
    val buy = draft.buy.toBuyQty()
    if (itemId == null) {
        val id = Ids.next(s.categories.keys + s.items.keys + s.deletedItems)
        return chain(
            s,
            listOf<(ListState) -> Outcome>(
                { x -> if (categoryOk) addItem(x, key, id, draft.category, draft.name.trim()) else Outcome.Refused(Refusal.CATEGORY_GONE) },
                { x -> setUnit(x, key, id, unit) },
                { x -> setBuyQty(x, key, id, buy) },
                { x -> if (draft.toBuy) Outcome.Done(x) else tick(x, key, id, false, 0) },
                { x -> if (inventoryOn && draft.stock.isNotEmpty()) typeStock(x, key, id, draft.stock.toLong()) else Outcome.Done(x) },
            ),
        )
    }
    val steps = buildList<(ListState) -> Outcome> {
        if (draft.name.trim() != base.name.trim()) add { x -> renameItem(x, key, itemId, draft.name.trim()) }
        if (draft.category != base.category) {
            add { x -> if (categoryOk) changeCategory(x, key, itemId, draft.category) else Outcome.Refused(Refusal.CATEGORY_GONE) }
        }
        if (unit != base.unit.trim().ifEmpty { null }) add { x -> setUnit(x, key, itemId, unit) }
        if (draft.toBuy != base.toBuy) {
            add { x -> if (draft.toBuy) untick(x, key, itemId) else tick(x, key, itemId, false, 0) }
        }
        if (draft.buy != base.buy) add { x -> setBuyQty(x, key, itemId, buy) }
        if (inventoryOn && draft.stock.isNotEmpty() && draft.stock != base.stock) {
            add { x -> typeStock(x, key, itemId, draft.stock.toLong()) }
        }
    }
    return chain(s, steps)
}

/** Runs the steps in order, each on the state the last one gave; stops at the first refusal. */
internal fun chain(start: ListState, steps: List<(ListState) -> Outcome>): Outcome {
    var out: Outcome = Outcome.Done(start)
    for (step in steps) {
        val done = out as? Outcome.Done ?: break
        out = step(done.state)
    }
    return out
}

private fun String.toBuyQty(): Long? = if (isEmpty()) null else toLong()

/** The category a new item was last saved in, per list. Kept while the app runs; it is not a stored phone setting. */
internal object LastCategory {
    private val byList = ConcurrentHashMap<String, String>()
    fun get(listId: String): String? = byList[listId]
    fun set(listId: String, categoryId: String) {
        byList[listId] = categoryId
    }
}

/** A value that cannot be changed here, shown as a row without a target. */
@Composable
internal fun ReadOnlyRow(label: String, value: String) {
    ListRow(label = label, supporting = value.ifEmpty { "-" })
}

/** The visible categories, one per row; the chosen one has a tick (not only its colour). */
@Composable
private fun CategoryPicker(state: ListState, selected: String, onPick: (String) -> Unit, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.editor_field_category)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                visibleCategories(state).forEach { id ->
                    ListRow(
                        label = sentenceCase(state.categories.getValue(id).name.value),
                        leading = {
                            if (id == selected) {
                                Icon(CheckIcon, contentDescription = null, tint = appColors().textPrimary, modifier = Modifier.size(24.dp))
                            } else {
                                Spacer(Modifier.size(24.dp))
                            }
                        },
                        onClick = { onPick(id) },
                    )
                }
            }
        },
        confirmButton = { DialogButton(stringResource(R.string.cancel), onClose) },
    )
}

/** The Item editor tour. Stops for parts that are not on screen (stock, Save and Delete for a new item) are skipped. */
private val ITEM_TOUR = listOf(
    TourStop("help", R.string.item_tour_help_title, R.string.item_tour_help),
    TourStop("name", R.string.item_tour_name_title, R.string.item_tour_name),
    TourStop("category", R.string.item_tour_category_title, R.string.item_tour_category),
    TourStop("unit", R.string.item_tour_unit_title, R.string.item_tour_unit),
    TourStop("tobuy", R.string.item_tour_tobuy_title, R.string.item_tour_tobuy),
    TourStop("buy", R.string.item_tour_buy_title, R.string.item_tour_buy),
    TourStop("stock", R.string.item_tour_stock_title, R.string.item_tour_stock),
    TourStop("save", R.string.item_tour_save_title, R.string.item_tour_save),
    TourStop("duplicate", R.string.editor_duplicate, R.string.item_tour_duplicate),
    TourStop("delete", R.string.item_tour_delete_title, R.string.item_tour_delete),
)

private val NumberKeys = KeyboardOptions(keyboardType = KeyboardType.Number)

/** Digits only, at most nine. */
private fun String.digits(): String = filter { it in '0'..'9' }.take(9)
