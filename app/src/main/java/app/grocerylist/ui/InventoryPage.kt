package app.grocerylist.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.grocerylist.R
import app.grocerylist.data.Access
import app.grocerylist.data.EditResult
import app.grocerylist.data.Lists
import app.grocerylist.data.PhoneSettings
import app.grocerylist.shared.ListState
import app.grocerylist.shared.MAX_COUNTER
import app.grocerylist.shared.Outcome
import app.grocerylist.shared.groups
import app.grocerylist.shared.minus
import app.grocerylist.shared.plus
import app.grocerylist.shared.stock
import app.grocerylist.shared.typeStock
import app.grocerylist.shared.untick
import app.grocerylist.ui.components.DialogButton
import app.grocerylist.ui.components.EmptyState
import app.grocerylist.ui.components.HelpIcon
import app.grocerylist.ui.components.MessageDialog
import app.grocerylist.ui.components.MinusIcon
import app.grocerylist.ui.components.PillButton
import app.grocerylist.ui.components.PillStyle
import app.grocerylist.ui.components.PlusIcon
import app.grocerylist.ui.components.TopBarBack
import app.grocerylist.ui.components.sentenceCase
import app.grocerylist.ui.components.tapHaptics
import app.grocerylist.ui.tour.TourOverlay
import app.grocerylist.ui.tour.TourState
import app.grocerylist.ui.tour.TourStop
import app.grocerylist.ui.tour.rememberTour
import app.grocerylist.ui.tour.tourStop
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The Inventory page (spec 2.3): the stock of one list. Every change runs in turn, so quick taps all count.
 * Reached only with inventory on: [InventoryRoute] shows the List page otherwise.
 */
@Composable
fun InventoryPage(listId: String, lists: Lists, onBack: () -> Unit) {
    val state by produceState<ListState?>(null, listId) { lists.store.observe(listId).collect { value = it } }
    val access by produceState<Access?>(null, state) { value = lists.access(listId) }
    val s = state
    val writable = access == Access.WRITABLE
    val tour = rememberTour()
    val writes = rememberWrites()
    val haptic = LocalHapticFeedback.current
    val turns = remember { Mutex() }
    val problem = rememberSaveable { mutableStateOf<Int?>(null) }
    // The item whose stock is typed, and the item the question "Put it back on the list?" is about.
    var typing by rememberSaveable { mutableStateOf<String?>(null) }
    var askBack by rememberSaveable { mutableStateOf<String?>(null) }

    suspend fun write(edit: (ListState, String) -> Outcome): EditResult = turns.withLock { lists.edit(listId, edit) }

    fun report(r: EditResult) {
        when (r) {
            is EditResult.Refused -> problem.value = r.reason.textRes()
            EditResult.ReadOnly, EditResult.SaveFailed -> problem.value = R.string.save_failed
            is EditResult.Done -> Unit
        }
    }

    fun change(edit: (ListState, String) -> Outcome) {
        writes.launch { report(write(edit)) }
    }

    // The question comes only when this minus takes the stock from 1 to 0 and the item is not on the list yet.
    fun minusOne(id: String) {
        writes.launch {
            var reachedZero = false
            val r = write { x, key ->
                val onList = x.items[id]?.toBuy?.value == true
                val before = stock(x, id).shown
                minus(x, key, id).also { reachedZero = before == 1L && !onList }
            }
            report(r)
            if (r is EditResult.Done && reachedZero) askBack = id
        }
    }

    val lines = remember(s) { s?.let { stockLines(it) }.orEmpty() }
    val anyStock = lines.any { it is StockItem && it.shown > 0 }
    val firstHeading = lines.firstOrNull { it is StockHeading && it.name != null }?.key
    val firstItem = lines.firstOrNull { it is StockItem }?.key
    val firstUnit = lines.firstOrNull { it is StockItem && it.unit != null }?.key
    val firstOut = lines.firstOrNull { it is StockItem && it.shown == 0L }?.key
    val typingItem = typing?.let { s?.items?.get(it) }
    val typingGone = s != null && typing != null && typingItem == null
    LaunchedEffect(typingGone) { if (typingGone) typing = null }
    val askGone = s != null && askBack?.let { s.items[it] == null } == true
    LaunchedEffect(askGone) { if (askGone) askBack = null }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            TopBarBack(
                title = stringResource(R.string.inventory_title),
                onBack = onBack,
                trailing = {
                    IconButton(onClick = { tour.start() }, modifier = Modifier.size(48.dp).tourStop(tour, "help")) {
                        Icon(HelpIcon, contentDescription = stringResource(R.string.help_open), tint = appColors().textPrimary)
                    }
                },
            )
            s?.let {
                Text(
                    it.name.value,
                    style = MaterialTheme.typography.bodyMedium,
                    color = appColors().textSecondary,
                    modifier = Modifier.padding(start = 24.dp, end = 24.dp).tourStop(tour, "title"),
                )
            }
            access?.takeIf { it != Access.WRITABLE }?.readOnlyTextRes()?.let {
                Text(
                    stringResource(it),
                    style = MaterialTheme.typography.bodyMedium,
                    color = appColors().textSecondary,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                )
            }

            LazyColumn(Modifier.fillMaxWidth().weight(1f).navigationBarsPadding()) {
                if (s != null && !anyStock) {
                    item(key = "empty") { EmptyState(stringResource(R.string.inventory_empty)) }
                }
                items(lines, key = { it.key }) { line ->
                    when (line) {
                        is StockHeading -> StockHeadingRow(
                            line = line,
                            isFirst = line.key == firstHeading,
                            tour = tour,
                        )
                        is StockItem -> StockItemRow(
                            line = line,
                            writable = writable,
                            tour = tour,
                            isFirstItem = line.key == firstItem,
                            isFirstUnit = line.key == firstUnit,
                            isFirstOut = line.key == firstOut,
                            onType = { typing = line.id },
                            onMinus = { minusOne(line.id) },
                            onPlus = { change { x, key -> plus(x, key, line.id) } },
                        )
                    }
                }
            }

            PillButton(
                stringResource(R.string.inventory_back),
                onClick = onBack,
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 24.dp, vertical = 12.dp)
                    .tourStop(tour, "back"),
                style = PillStyle.TONAL,
            )
        }
        TourOverlay(stops = INVENTORY_TOUR, tour = tour)
    }

    if (typing != null && typingItem != null) {
        val id = typing!!
        StockDialog(
            name = typingItem.name.value,
            initial = stock(s!!, id).shown,
            onSave = { n ->
                typing = null
                change { x, key -> typeStock(x, key, id, n) }
            },
            onDismiss = { typing = null },
        )
    }

    askBack?.let { id ->
        AlertDialog(
            onDismissRequest = { askBack = null },
            title = { Text(stringResource(R.string.inventory_back_question)) },
            confirmButton = {
                TextButton(
                    onClick = { askBack = null; change { x, key -> untick(x, key, id) } },
                    modifier = Modifier.heightIn(min = 48.dp).tapHaptics(),
                ) { Text(stringResource(R.string.inventory_yes)) }
            },
            dismissButton = {
                TextButton(onClick = { askBack = null }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.inventory_no))
                }
            },
        )
    }

    problem.value?.let { MessageDialog(stringResource(it)) { problem.value = null } }
}

/**
 * Shows the Inventory page when [inventoryOn] is true, and the List page of the same list when it is false (spec 4).
 * The value is a parameter, so a change of the switch always recomposes this route.
 */
@Composable
fun InventoryRoute(listId: String, lists: Lists, settings: PhoneSettings, inventoryOn: Boolean, onBack: () -> Unit, onNavigate: (Page) -> Unit) {
    if (inventoryOn) InventoryPage(listId, lists, onBack)
    else ListPage(listId, lists, settings, onBack = onBack, onNavigate = onNavigate)
}

/** One row of the page: a category heading, or an item. */
internal sealed interface StockRowLine {
    val key: String
}

internal class StockHeading(val categoryId: String, val name: String?) : StockRowLine {
    override val key: String get() = "c:$categoryId"
}

internal class StockItem(val id: String, val name: String, val unit: String?, val shown: Long) : StockRowLine {
    override val key: String get() = "i:$id"
}

/** The rows of the page in order. Categories without items are left out. Pure: tested without a screen. */
internal fun stockLines(s: ListState): List<StockRowLine> = buildList {
    for (group in groups(s)) {
        if (group.items.isEmpty()) continue
        add(StockHeading(group.categoryId, group.name))
        for (id in group.items) {
            val item = s.items.getValue(id)
            add(StockItem(id, item.name.value, item.unit.value, stock(s, id).shown))
        }
    }
}

@Composable
private fun StockHeadingRow(line: StockHeading, isFirst: Boolean, tour: TourState) {
    val label = line.name?.let { sentenceCase(it) } ?: stringResource(R.string.list_other_items)
    Text(
        label,
        style = MaterialTheme.typography.labelMedium,
        color = appColors().textSecondary,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 24.dp, end = 24.dp, top = 20.dp)
            .then(if (isFirst) Modifier.tourStop(tour, "category") else Modifier)
            .semantics { heading() },
    )
}

@Composable
private fun StockItemRow(
    line: StockItem,
    writable: Boolean,
    tour: TourState,
    isFirstItem: Boolean,
    isFirstUnit: Boolean,
    isFirstOut: Boolean,
    onType: () -> Unit,
    onMinus: () -> Unit,
    onPlus: () -> Unit,
) {
    val t = appColors()
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp)) {
        Text(line.name, style = MaterialTheme.typography.bodyLarge, color = t.textPrimary, modifier = Modifier.fillMaxWidth())
        // Minus, number and plus stand together at the right edge (design section 10).
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
        ) {
            IconButton(
                onClick = onMinus,
                enabled = writable && line.shown > 0,
                modifier = Modifier.size(56.dp).tapHaptics().then(if (isFirstItem) Modifier.tourStop(tour, "minus") else Modifier),
            ) { Icon(MinusIcon, contentDescription = stringResource(R.string.inventory_minus, line.name)) }
            Row(
                Modifier
                    .sizeIn(minWidth = 72.dp, minHeight = 48.dp)
                    .then(if (writable) Modifier.clickable(role = Role.Button, onClick = onType).tapHaptics() else Modifier)
                    .then(if (isFirstItem) Modifier.tourStop(tour, "stock") else Modifier),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (line.shown == 0L) {
                    Text(
                        stringResource(R.string.inventory_out),
                        style = MaterialTheme.typography.bodyLarge,
                        color = t.textSecondary,
                        modifier = Modifier.then(if (isFirstOut) Modifier.tourStop(tour, "out") else Modifier),
                    )
                } else {
                    Text(
                        line.shown.toString(),
                        style = MaterialTheme.typography.headlineSmall,
                        color = t.textPrimary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.widthIn(min = 48.dp),
                    )
                    line.unit?.let {
                        Text(
                            it,
                            style = MaterialTheme.typography.bodyMedium,
                            color = t.textSecondary,
                            maxLines = 2,
                            modifier = Modifier.padding(start = 8.dp).then(if (isFirstUnit) Modifier.tourStop(tour, "unit") else Modifier),
                        )
                    }
                }
            }
            IconButton(
                onClick = onPlus,
                enabled = writable,
                modifier = Modifier.size(56.dp).tapHaptics().then(if (isFirstItem) Modifier.tourStop(tour, "plus") else Modifier),
            ) { Icon(PlusIcon, contentDescription = stringResource(R.string.inventory_plus, line.name)) }
        }
    }
}

/** Types the stock of one item. The value is what is written (a count record), so it replaces the shown number. */
@Composable
private fun StockDialog(name: String, initial: Long, onSave: (Long) -> Unit, onDismiss: () -> Unit) {
    var text by rememberSaveable { mutableStateOf(initial.toString()) }
    val value = text.toLongOrNull()?.takeIf { it in 0..MAX_COUNTER }
    val label = stringResource(R.string.inventory_type_label)
    AlertDialog(
        modifier = Modifier.tapHaptics(),
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.inventory_type_title)) },
        text = {
            Column {
                Text(name, style = MaterialTheme.typography.bodyLarge)
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.filter(Char::isDigit).take(16) },
                    label = { Text(label) },
                    singleLine = true,
                    isError = value == null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (value == null) {
                    Text(stringResource(R.string.inventory_type_invalid), color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { value?.let(onSave) },
                enabled = value != null,
                modifier = Modifier.heightIn(min = 48.dp).tapHaptics(),
            ) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { DialogButton(stringResource(R.string.cancel), onDismiss) },
    )
}

/** The Inventory tour (spec 2.3). Stops for parts that are not on screen are skipped, such as Out or a unit. */
private val INVENTORY_TOUR = listOf(
    TourStop("help", R.string.tour_inventory_help_title, R.string.tour_inventory_help),
    TourStop("title", R.string.tour_inventory_title_title, R.string.tour_inventory_title),
    TourStop("category", R.string.tour_inventory_category_title, R.string.tour_inventory_category),
    TourStop("stock", R.string.tour_inventory_stock_title, R.string.tour_inventory_stock),
    TourStop("unit", R.string.tour_inventory_unit_title, R.string.tour_inventory_unit),
    TourStop("minus", R.string.tour_inventory_minus_title, R.string.tour_inventory_minus),
    TourStop("plus", R.string.tour_inventory_plus_title, R.string.tour_inventory_plus),
    TourStop("out", R.string.tour_inventory_out_title, R.string.tour_inventory_out),
    TourStop("back", R.string.tour_inventory_back_title, R.string.tour_inventory_back),
)
