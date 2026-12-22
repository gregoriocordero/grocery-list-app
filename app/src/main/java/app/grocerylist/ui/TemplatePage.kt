package app.grocerylist.ui

import android.content.Context
import android.content.res.Configuration
import android.os.SystemClock
import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.Composable
import android.widget.Toast
import app.grocerylist.data.exportTemplate
import app.grocerylist.ui.components.MessageDialog
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.grocerylist.R
import app.grocerylist.data.ListNames
import app.grocerylist.data.NameError
import app.grocerylist.data.PhoneSettings
import app.grocerylist.ui.components.ChevronRightIcon
import app.grocerylist.ui.components.HelpButton
import app.grocerylist.ui.components.ConfirmDialog
import app.grocerylist.ui.components.DialogButton
import app.grocerylist.ui.components.EmptyState
import app.grocerylist.ui.components.FormField
import app.grocerylist.ui.components.PillButton
import app.grocerylist.ui.components.PillStyle
import app.grocerylist.ui.components.TextInputDialog
import app.grocerylist.ui.components.TopBarBack
import app.grocerylist.ui.components.sentenceCase
import app.grocerylist.ui.components.sentenceCase
import app.grocerylist.ui.components.tapHaptics
import app.grocerylist.ui.tour.TourOverlay
import app.grocerylist.ui.tour.TourStop
import app.grocerylist.ui.tour.rememberTour
import app.grocerylist.ui.tour.tourStop
import java.util.Locale

/**
 * The Template page (2.8): the categories every new list starts with. It changes only the phone's template;
 * existing lists are never touched. Export and Import (phase 5) go in the bottom area, with their own tour stops.
 */
@Composable
fun TemplatePage(settings: PhoneSettings, onBack: () -> Unit, onNavigate: (Page) -> Unit = {}) {
    val context = LocalContext.current
    val tour = rememberTour()
    val once = remember { Once() }
    var stored by remember { mutableStateOf(settings.template()) }
    val names = stored
    var reordering by rememberSaveable { mutableStateOf(false) }
    var editing by rememberSaveable { mutableIntStateOf(-1) }
    // The name typed in the rename dialog. It lives here, not in the dialog, so Delete and then Cancel keep it.
    var renameText by rememberSaveable { mutableStateOf("") }
    var deleting by rememberSaveable { mutableStateOf(false) }
    var adding by rememberSaveable { mutableStateOf(false) }
    var resetting by rememberSaveable { mutableStateOf(false) }
    val emptyMessage = stringResource(R.string.name_empty)
    val longMessage = stringResource(R.string.name_too_long)
    val messageFor: (String) -> String? = { raw ->
        when (ListNames.error(raw)) {
            NameError.EMPTY -> emptyMessage
            NameError.TOO_LONG -> longMessage
            null -> null
        }
    }
    // Two equal names are allowed, so each row gets its own key: the name and how many times it came before.
    val keys = remember(names) { rowKeys(names) }
    val view = LocalView.current
    val writes = rememberWrites()
    val pickTemplate = rememberImportPicker { onNavigate(Page.Import) }
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val listState = rememberLazyListState()
    val reorder = remember { ReorderController(listState, writes, haptic, edgePx = with(density) { 96.dp.toPx() }) }
    val positionFormat = stringResource(R.string.list_position_category)

    // The page shows the new names at once, so a second quick move counts. Writes run one after the other, off the main
    // thread; a write that fails puts the stored names back on the page and says so.
    val turns = remember { Mutex() }
    var problem by rememberSaveable { mutableStateOf<Int?>(null) }
    fun commit(new: List<String>) {
        stored = new
        writes.launch {
            turns.withLock {
                if (!settings.setTemplate(new)) {
                    stored = settings.template()
                    problem = R.string.save_failed_setting
                }
            }
        }
    }

    // Moves the row with [rowKey] to the place [target] gives for where it is now, so a second quick move counts.
    // Returns the new place, or null when nothing moved.
    fun moveRow(rowKey: String, target: (Int) -> Int): Int? {
        val list = stored
        val from = rowKeys(list).indexOf(rowKey)
        if (from < 0) return null
        val to = target(from)
        if (to !in list.indices || to == from) return null
        val moved = list.toMutableList()
        moved.add(to, moved.removeAt(from))
        commit(moved)
        return to
    }

    // The TalkBack moves: the new position is read out.
    fun talkBackMove(rowKey: String, target: (Int) -> Int) {
        val to = moveRow(rowKey, target) ?: return
        view.announceForAccessibility(String.format(positionFormat, to + 1, stored.size))
    }

    SideEffect {
        reorder.source = object : ReorderSource {
            override fun all(isCategory: Boolean, categoryId: String?): List<String> = keys
            override fun shown(isCategory: Boolean, categoryId: String?): List<String> = keys
            override fun rowKey(isCategory: Boolean, id: String): String = id
            override suspend fun move(isCategory: Boolean, categoryId: String?, id: String, to: Int) {
                // The lazy list follows the first visible row by key; a row moved above it would shift the view by one row.
                val index = listState.firstVisibleItemIndex
                val offset = listState.firstVisibleItemScrollOffset
                moveRow(id) { to }
                listState.requestScrollToItem(index, offset)
            }
        }
    }
    val preview = reorder.preview
    LaunchedEffect(names) { reorder.cancel() }
    LaunchedEffect(preview != null) {
        if (preview != null) while (reorder.dragging) {
            reorder.autoScroll()
            withFrameNanos { }
        }
    }
    BackHandler(enabled = reordering) { reordering = false }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            TopBarBack(
                title = stringResource(R.string.template_title),
                onBack = onBack,
                trailing = { HelpButton(onClick = { tour.start() }, modifier = Modifier.tourStop(tour, "help")) },
            )
            Text(
                stringResource(R.string.template_note),
                style = MaterialTheme.typography.bodySmall,
                color = appColors().textSecondary,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
            )
            if (names.isEmpty()) {
                Box(Modifier.weight(1f)) { EmptyState(stringResource(R.string.template_empty)) }
            } else {
                LazyColumn(Modifier.fillMaxWidth().weight(1f), state = listState) {
                    itemsIndexed(names, key = { index, _ -> keys[index] }) { index, name ->
                        CategoryRow(
                            name = name,
                            position = index,
                            count = names.size,
                            reordering = reordering,
                            reorder = reorder,
                            rowKey = keys[index],
                            onOpen = {
                                editing = index
                                renameText = name
                            },
                            onUp = { talkBackMove(keys[index]) { it - 1 } },
                            onDown = { talkBackMove(keys[index]) { it + 1 } },
                            onTop = { talkBackMove(keys[index]) { 0 } },
                            modifier = if (index == 0) Modifier.tourStop(tour, "row") else Modifier,
                        )
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 24.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PillButton(
                    stringResource(R.string.template_add),
                    onClick = { adding = true },
                    modifier = Modifier.weight(1f).tourStop(tour, "add"),
                )
                PillButton(
                    stringResource(if (reordering) R.string.template_done else R.string.template_reorder),
                    onClick = { reordering = !reordering },
                    modifier = Modifier.tourStop(tour, "reorder"),
                    style = PillStyle.TONAL,
                )
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                PillButton(
                    stringResource(R.string.template_export),
                    onClick = { writes.launch { if (!exportTemplate(context, names)) Toast.makeText(context, R.string.export_failed, Toast.LENGTH_LONG).show() } },
                    modifier = Modifier.weight(1f).tourStop(tour, "export"),
                    style = PillStyle.TONAL,
                )
                PillButton(
                    stringResource(R.string.template_import),
                    onClick = { pickTemplate() },
                    modifier = Modifier.weight(1f).tourStop(tour, "import"),
                    style = PillStyle.TONAL,
                )
            }
            PillButton(
                stringResource(R.string.template_reset),
                onClick = { resetting = true },
                modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 4.dp).tourStop(tour, "reset"),
                style = PillStyle.TEXT,
            )
        }
        TourOverlay(stops = TEMPLATE_TOUR, tour = tour)
    }

    if (adding) {
        TextInputDialog(
            title = stringResource(R.string.template_add_title),
            label = stringResource(R.string.template_name_label),
            confirm = stringResource(R.string.save),
            validate = messageFor,
            onConfirm = { raw -> once.run("add") { adding = false; commit(names + raw.trim()) } },
            onDismiss = { adding = false },
        )
    }

    // The row being renamed or deleted, by position. The list can change under an open dialog, so it is checked.
    val row = names.getOrNull(editing)
    if (row != null && !deleting) {
        RenameDialog(
            text = renameText,
            onTextChange = { renameText = it },
            validate = messageFor,
            onSave = { raw ->
                once.run("save") {
                    val list = names.toMutableList()
                    if (editing in list.indices) list[editing] = raw.trim()
                    editing = -1
                    commit(list)
                }
            },
            onDelete = { deleting = true },
            onDismiss = { editing = -1 },
        )
    }
    if (deleting && row != null) {
        ConfirmDialog(
            title = stringResource(R.string.template_delete_title),
            text = stringResource(R.string.template_delete_text, row),
            confirm = stringResource(R.string.template_delete_confirm),
            onConfirm = {
                once.run("delete") {
                    val list = names.toMutableList()
                    if (editing in list.indices) list.removeAt(editing)
                    deleting = false
                    editing = -1
                    commit(list)
                }
            },
            onDismiss = { deleting = false },
        )
    }
    problem?.let { MessageDialog(stringResource(it)) { problem = null } }
    if (resetting) {
        ResetDialog(
            onKeepOwn = {
                once.run("reset") {
                    resetting = false
                    val own = names.filter { it !in originalNames(context) }
                    commit(settings.defaultTemplate() + own)
                }
            },
            onRemoveOwn = {
                once.run("reset") {
                    resetting = false
                    writes.launch {
                        turns.withLock {
                            if (settings.setTemplate(null)) stored = settings.template() else problem = R.string.save_failed_setting
                        }
                    }
                }
            },
            onDismiss = { resetting = false },
        )
    }
}

/** A category row. In Reorder mode it has a grip at the right, and TalkBack has Move up, Move down and Move to top. */
@Composable
private fun CategoryRow(
    name: String,
    position: Int,
    count: Int,
    reordering: Boolean,
    reorder: ReorderController,
    rowKey: String,
    onOpen: () -> Unit,
    onUp: () -> Unit,
    onDown: () -> Unit,
    onTop: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val t = appColors()
    val upText = stringResource(R.string.list_move_up)
    val downText = stringResource(R.string.list_move_down)
    val topText = stringResource(R.string.list_move_top)
    val actions = if (!reordering) emptyList() else buildList {
        if (position > 0) add(CustomAccessibilityAction(upText) { onUp(); true })
        if (position < count - 1) add(CustomAccessibilityAction(downText) { onDown(); true })
        if (position > 0) add(CustomAccessibilityAction(topText) { onTop(); true })
    }
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .then(if (reordering) Modifier else Modifier.clickable(role = Role.Button, onClick = onOpen).tapHaptics())
            .semantics { customActions = actions }
            .followingDrag(reorder, rowKey, categoryId = rowKey)
            .padding(start = 24.dp, end = if (reordering) 8.dp else 24.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(sentenceCase(name), style = MaterialTheme.typography.bodyLarge, color = t.textPrimary, modifier = Modifier.weight(1f))
        if (reordering) {
            GripHandle(reorder, rowKey, isCategory = true, id = rowKey, categoryId = rowKey)
        } else {
            Icon(ChevronRightIcon, contentDescription = null, tint = t.textSecondary, modifier = Modifier.padding(start = 4.dp).size(20.dp))
        }
    }
}

/** Rename one category. Delete leads to its confirmation, in [TemplatePage]. */
@Composable
private fun RenameDialog(
    text: String,
    onTextChange: (String) -> Unit,
    validate: (String) -> String?,
    onSave: (String) -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    var tried by rememberSaveable { mutableStateOf(false) }
    val error = if (tried) validate(text) else null
    AlertDialog(
        modifier = Modifier.tapHaptics(),
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.template_rename_title)) },
        text = {
            FormField(value = text, onValueChange = onTextChange, label = stringResource(R.string.template_name_label), error = error)
        },
        confirmButton = {
            DialogButton(stringResource(R.string.save)) {
                tried = true
                if (validate(text) == null) onSave(text)
            }
        },
        dismissButton = {
            Row {
                DialogButton(stringResource(R.string.template_delete), onDelete)
                DialogButton(stringResource(R.string.cancel), onDismiss)
            }
        },
    )
}

/** Reset: keep the phone's own categories or remove them. Cancel changes nothing. */
@Composable
private fun ResetDialog(onKeepOwn: () -> Unit, onRemoveOwn: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        modifier = Modifier.tapHaptics(),
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.template_reset_title)) },
        text = { Text(stringResource(R.string.template_reset_text)) },
        confirmButton = {
            Column(horizontalAlignment = Alignment.End) {
                DialogButton(stringResource(R.string.template_reset_keep), onKeepOwn)
                DialogButton(stringResource(R.string.template_reset_drop), onRemoveOwn)
            }
        },
        dismissButton = { DialogButton(stringResource(R.string.cancel), onDismiss) },
    )
}

/** The twelve original names in English and in Italian, whatever the phone's language is now. */
private fun originalNames(context: Context): Set<String> = buildSet {
    for (tag in listOf("en", "it")) {
        val config = Configuration(context.resources.configuration).apply { setLocale(Locale.forLanguageTag(tag)) }
        addAll(context.createConfigurationContext(config).resources.getStringArray(R.array.template_names))
    }
}

/** One key per row: the name and how many times it came before, so two equal names are two rows. */
private fun rowKeys(names: List<String>): List<String> {
    val seen = HashMap<String, Int>()
    return names.map { name -> "$name#${seen.merge(name, 1, Int::plus)}" }
}

/** Drops an action that comes within half a second of the same action, so a double tap does not act twice. */
private class Once {
    private val last = HashMap<String, Long>()

    fun run(key: String, block: () -> Unit) {
        val now = SystemClock.uptimeMillis()
        last[key]?.let { if (now - it < 500) return }
        last[key] = now
        block()
    }
}

/** The Template tour (2.8). A stop whose part is not on screen (no categories, for example) is skipped. */
private val TEMPLATE_TOUR = listOf(
    TourStop("help", R.string.tour_template_help_title, R.string.tour_template_help),
    TourStop("row", R.string.tour_template_row_title, R.string.tour_template_row),
    TourStop("add", R.string.tour_template_add_title, R.string.tour_template_add),
    TourStop("reorder", R.string.tour_template_reorder_title, R.string.tour_template_reorder),
    TourStop("reset", R.string.tour_template_reset_title, R.string.tour_template_reset),
    TourStop("export", R.string.tour_template_export_title, R.string.tour_template_export),
    TourStop("import", R.string.tour_template_import_title, R.string.tour_template_import),
)
