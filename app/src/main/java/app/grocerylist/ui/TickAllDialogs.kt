package app.grocerylist.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import app.grocerylist.R
import app.grocerylist.shared.ListState
import app.grocerylist.shared.MAX_COUNTER
import app.grocerylist.shared.groups
import app.grocerylist.ui.components.ButtonRow
import app.grocerylist.ui.components.DialogButton
import app.grocerylist.ui.components.MinusIcon
import app.grocerylist.ui.components.PlusIcon
import app.grocerylist.ui.components.tapHaptics
import kotlinx.coroutines.launch

/** One item still to buy, as the Tick all dialog shows it. [buy] is the saved buy number. */
internal class BuyRow(val id: String, val name: String, val buy: Long?)

/** The items still to buy, in page order, from the live state. */
internal fun toBuyRows(s: ListState): List<BuyRow> = groups(s).flatMap { it.items }
    .filter { s.items.getValue(it).toBuy.value }
    .map { id -> s.items.getValue(id).let { BuyRow(id, it.name.value, it.buyQty.value) } }

internal fun parseBought(text: String): Long? = text.toLongOrNull()?.takeIf { it in 0..MAX_COUNTER }

/** The typed buy numbers of the Tick all dialog, by item id; survives rotation. */
internal val TypedBoughtSaver = listSaver<SnapshotStateMap<String, String>, String>(
    save = { it.flatMap { (id, text) -> listOf(id, text) } },
    restore = { flat -> mutableStateMapOf<String, String>().apply { flat.chunked(2).forEach { (id, text) -> put(id, text) } } },
)

/** Minus, number field, plus, and the invalid message under them. Used by BoughtDialog and the Tick all dialog. */
@Composable
internal fun BoughtNumberRow(
    text: String,
    onText: (String) -> Unit,
    numberLabel: String,
    lessLabel: String,
    moreLabel: String,
    imeAction: ImeAction = ImeAction.Default,
    onNext: (() -> Unit)? = null,
    fieldModifier: Modifier = Modifier,
) {
    val value = parseBought(text)
    val invalid = stringResource(R.string.list_bought_invalid)
    var field by remember { mutableStateOf(TextFieldValue(text)) }
    var focused by remember { mutableStateOf(false) }
    fun selected(number: String) = TextFieldValue(number, TextRange(0, number.length))
    fun step(number: Long) = number.toString().let { field = selected(it); onText(it) }
    // After the focus change, not in it: a tap places the cursor once it has given the focus.
    LaunchedEffect(focused) { if (focused) field = selected(text) }
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(
                onClick = { step(((value ?: 0L) - 1).coerceAtLeast(0L)) },
                enabled = value != null && value > 0,
                modifier = Modifier.size(56.dp).tapHaptics(),
            ) { Icon(MinusIcon, contentDescription = lessLabel) }
            // No visible label: the title asks the question, and TalkBack reads the same text for the field.
            OutlinedTextField(
                value = field.copy(text = text),
                onValueChange = {
                    field = it
                    val digits = it.text.filter(Char::isDigit).take(16)
                    if (digits != text) onText(digits)
                },
                singleLine = true,
                isError = value == null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = imeAction),
                keyboardActions = KeyboardActions(onNext = onNext?.let { next -> { next() } }),
                modifier = fieldModifier.onFocusChanged { focused = it.isFocused }.weight(1f).widthIn(min = 96.dp).semantics {
                    contentDescription = numberLabel
                    if (value == null) error(invalid)
                },
            )
            IconButton(
                onClick = { step(((value ?: 0L) + 1).coerceAtMost(MAX_COUNTER)) },
                enabled = value == null || value < MAX_COUNTER,
                modifier = Modifier.size(56.dp).tapHaptics(),
            ) { Icon(PlusIcon, contentDescription = moreLabel) }
        }
        // Always there, only its text changes: a live region that appears together with its text may stay silent.
        Text(
            if (value == null) invalid else "",
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.fillMaxWidth().then(if (value == null) Modifier else Modifier.height(1.dp))
                .semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}

/**
 * Whether [height] is too little to keep three stacked buttons under something that scrolls. Then everything scrolls
 * together, so that neither the numbers nor the buttons are lost. Grows with the font, as the buttons do.
 */
@Composable
private fun tooShortForFixedButtons(height: Dp): Boolean = height < 120.dp * LocalDensity.current.fontScale

/** A dialog title inside the scrolling part, looking like the one in AlertDialog's own slot. */
@Composable
private fun ScrollingTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.headlineSmall,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.padding(bottom = 8.dp).semantics { heading() },
    )
}

/**
 * Tick all with inventory on: one number per item still to buy, prefilled with its buy number (or 1). [typed] holds
 * only the numbers the user changed. Save ticks all with the numbers shown; Skip asks what to do with the stock.
 */
@Composable
internal fun TickAllNumbersDialog(
    rows: List<BuyRow>,
    typed: SnapshotStateMap<String, String>,
    onSave: (Map<String, Long>) -> Unit,
    onSkip: () -> Unit,
    onDismiss: () -> Unit,
) {
    val texts = rows.associate { it.id to (typed[it.id] ?: (it.buy ?: 1L).toString()) }
    val numbers = texts.mapValues { parseBought(it.value) }
    AlertDialog(
        // A dialog's window only pans for the keyboard, which covers its buttons: take the insets and make room instead.
        properties = DialogProperties(decorFitsSystemWindows = false),
        modifier = Modifier.safeDrawingPadding().tapHaptics(),
        onDismissRequest = onDismiss,
        text = {
            BoxWithConstraints {
                val together = tooShortForFixedButtons(maxHeight)
                val list = rememberLazyListState()
                val scope = rememberCoroutineScope()
                // The row that Next asked for: a row below the screen exists only after the list has scrolled to it.
                var focusNext by remember { mutableStateOf<String?>(null) }
                // The title is the list's first item: row n is item n + 1.
                fun goTo(index: Int, scroll: Boolean) {
                    scope.launch {
                        if (scroll) list.scrollToItem(index + 1)
                        focusNext = rows[index].id
                    }
                }
                val buttons: @Composable () -> Unit = {
                    ButtonRow(Modifier.padding(top = 8.dp)) {
                        DialogButton(stringResource(R.string.cancel), onDismiss)
                        DialogButton(stringResource(R.string.list_bought_skip), onSkip)
                        // Never disabled: the number which is not valid may be far off screen, so Save goes to it.
                        TextButton(
                            onClick = {
                                val invalid = rows.indexOfFirst { numbers.getValue(it.id) == null }
                                if (invalid < 0) onSave(numbers.mapValues { it.value ?: 0L }) else goTo(invalid, scroll = true)
                            },
                            modifier = Modifier.heightIn(min = 48.dp).tapHaptics(),
                        ) { Text(stringResource(R.string.save)) }
                    }
                }
                Column {
                    // The list takes what the buttons leave, so that they stay on screen with a large font and the keyboard open.
                    LazyColumn(Modifier.weight(1f, fill = false), state = list) {
                        // The title scrolls with the rows: fixed above them it left them no room on a short screen.
                        item { ScrollingTitle(stringResource(R.string.list_bought_title)) }
                        itemsIndexed(rows, key = { _, row -> row.id }) { index, row ->
                            val focus = remember { FocusRequester() }
                            LaunchedEffect(focusNext) {
                                if (focusNext == row.id) {
                                    focus.requestFocus()
                                    focusNext = null
                                }
                            }
                            Column {
                                Text(row.name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 8.dp))
                                BoughtNumberRow(
                                    text = texts.getValue(row.id),
                                    onText = { typed[row.id] = it },
                                    numberLabel = stringResource(R.string.list_bought_number_of, row.name),
                                    lessLabel = stringResource(R.string.list_bought_less_of, row.name),
                                    moreLabel = stringResource(R.string.list_bought_more_of, row.name),
                                    imeAction = if (index == rows.lastIndex) ImeAction.Done else ImeAction.Next,
                                    onNext = {
                                        val next = rows.getOrNull(index + 1)
                                        if (next != null) goTo(index + 1, scroll = list.layoutInfo.visibleItemsInfo.none { it.key == next.id })
                                    },
                                    fieldModifier = Modifier.focusRequester(focus),
                                )
                            }
                        }
                        if (together) item { buttons() }
                    }
                    if (!together) buttons()
                }
            }
        },
        confirmButton = {},
    )
}

/** Tick all with inventory on, Skip: add the buy numbers to the stock, or add nothing. Cancel goes back to the numbers. */
@Composable
internal fun TickAllSkipDialog(onAdd: () -> Unit, onNone: () -> Unit, onCancel: () -> Unit) {
    AlertDialog(
        modifier = Modifier.tapHaptics(),
        onDismissRequest = onCancel,
        text = {
            BoxWithConstraints {
                val together = tooShortForFixedButtons(maxHeight)
                Column(if (together) Modifier.verticalScroll(rememberScrollState()) else Modifier) {
                    Column(if (together) Modifier else Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                        ScrollingTitle(stringResource(R.string.list_bought_skip_title))
                        Text(stringResource(R.string.list_bought_skip_text))
                    }
                    ButtonRow(Modifier.padding(top = 8.dp)) {
                        DialogButton(stringResource(R.string.cancel), onCancel)
                        DialogButton(stringResource(R.string.list_bought_skip_none), onNone)
                        DialogButton(stringResource(R.string.list_bought_skip_add), onAdd)
                    }
                }
            }
        },
        confirmButton = {},
    )
}
