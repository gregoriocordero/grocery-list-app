package app.grocerylist.ui

import app.grocerylist.ui.components.SearchIcon
import app.grocerylist.ui.components.SettingsIcon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Icon
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Text
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import kotlinx.coroutines.flow.map
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import app.grocerylist.R
import androidx.compose.material3.MaterialTheme
import app.grocerylist.data.CreateResult
import app.grocerylist.data.Access
import app.grocerylist.data.LocalState
import app.grocerylist.data.Lists
import app.grocerylist.data.NameError
import app.grocerylist.data.ListNames
import app.grocerylist.data.PhoneSettings
import app.grocerylist.shared.ListState
import app.grocerylist.ui.components.DialogButton
import app.grocerylist.ui.components.EmptyState
import app.grocerylist.ui.components.ListRow
import app.grocerylist.ui.components.MessageDialog
import app.grocerylist.ui.components.PillButton
import app.grocerylist.ui.components.PillStyle
import app.grocerylist.ui.components.ScreenTitle
import app.grocerylist.ui.components.Segmented
import app.grocerylist.ui.components.TextInputDialog
import app.grocerylist.sync.JoinState
import app.grocerylist.ui.tour.TourOverlay
import app.grocerylist.ui.tour.TourStop
import app.grocerylist.ui.tour.rememberTour
import app.grocerylist.ui.tour.tourStop
import kotlinx.coroutines.launch

/** The Lists page, the home page. Join and Import: their buttons go in the bottom row. */
@Composable
fun ListsPage(
    lists: Lists,
    settings: PhoneSettings,
    onNavigate: (Page) -> Unit,
    tourRequested: Boolean = false,
    onTourStarted: () -> Unit = {},
    joins: JoinRuns? = null,
    moveOpen: suspend () -> Boolean = { false },
    moveInOpen: suspend () -> Boolean = { false },
    cleanupPending: suspend () -> Boolean = { false },
    ticks: SnapshotStateMap<String, String> = rememberTickMemory(),
    shares: ShareTools? = null,
) {
    val rows by lists.observeOverview().collectAsState(initial = emptyList())
    // Joins that wait for approval: they have no row in the database until the Welcome comes.
    val waiting by produceState<List<Pair<String, JoinState>>>(emptyList(), joins, rows) { value = joins?.waiting().orEmpty() }
    // Null while the key file is read. Damaged: every list is read-only here, and the page says why.
    val keys by produceState<KeyCheck?>(null, rows) {
        value = lists.readableTokens()?.let { KeyCheck(damaged = false, tokens = it) } ?: KeyCheck(damaged = true, tokens = emptySet())
    }
    // Shared lists show their sync state: how many relays the list has and how many took the last upload.
    val relayCounts by produceState<Map<String, Int>>(emptyMap(), rows) {
        value = rows.mapNotNull { r -> lists.store.read(r.id)?.relays?.size?.takeIf { it > 0 }?.let { r.id to it } }.toMap()
    }
    val acceptedFlow = remember(lists) { lists.store.observeLocals().map { l -> l.associate { it.listId to it.acceptedRelays } } }
    val accepted by acceptedFlow.collectAsState(initial = emptyMap())
    val removedFlow = remember(lists) { lists.store.observeLocals().map { l -> l.filter { it.notInList }.map { it.listId }.toSet() } }
    val removed by removedFlow.collectAsState(initial = emptySet())
    val movePending by produceState(false, rows) { value = moveOpen() }
    val moveInPending by produceState(false, rows) { value = moveInOpen() }
    val cleanupOpen by rememberCleanupPending(rows, cleanupPending)
    val tour = rememberTour()
    LaunchedEffect(tourRequested) {
        if (tourRequested) {
            tour.start()
            onTourStarted()
        }
    }
    var firstStart by rememberSaveable { mutableStateOf(!settings.firstStartDone) }
    val writes = rememberWrites()
    // Off the main thread. When the write fails, the welcome shows again at the next start: nothing is lost.
    fun markStarted() { writes.launch { settings.setFirstStartDone(true) } }
    var newOpen by rememberSaveable { mutableStateOf(false) }
    var problem by rememberSaveable { mutableStateOf<Int?>(null) }
    val scope = rememberCoroutineScope()
    // Null while the search is closed.
    var query by rememberSaveable { mutableStateOf<String?>(null) }
    fun closeSearch() {
        query = null
        ticks.clear()
    }
    BackHandler(enabled = query != null) { closeSearch() }
    val pickFile = rememberImportPicker { onNavigate(Page.Import) }
    // The list a long press is on, by id: its menu, then the dialog chosen there. Only this list is read in full.
    var pressed by rememberSaveable { mutableStateOf<String?>(null) }
    // Not saved: a rotation closes the menu, a dialog opened from it stays.
    var pressedMenu by remember { mutableStateOf(false) }
    val ask = rememberSaveable { mutableStateOf<ListAsk?>(null) }
    // The list is held only while its menu or a dialog is there.
    LaunchedEffect(pressedMenu, ask.value) { if (!pressedMenu && ask.value == null) pressed = null }
    // A menu goes with its row: out of view it closes, and does not come back with the row. Asked of what is visible,
    // because the open menu keeps its row composed.
    val listState = rememberLazyListState()
    val rowGone by remember { derivedStateOf { listState.layoutInfo.visibleItemsInfo.none { it.key == pressed } } }
    LaunchedEffect(rowGone) { if (rowGone) pressedMenu = false }
    val pressedState by produceState<ListState?>(null, pressed) {
        value = null
        val id = pressed ?: return@produceState
        lists.store.observe(id).collect { value = it }
        // The flow ends when the list is gone: the menu and its dialogs close.
        pressed = null
        pressedMenu = false
        ask.value = null
    }
    val pressedAccess by produceState<Pair<String, Access>?>(null, pressedState) {
        value = pressedState?.let { it.id to lists.access(it.id) }
    }
    // Both null until the list and what may be done with it are known.
    val access = pressedAccess?.takeIf { it.first == pressed }?.second
    val target = pressedState?.takeIf { it.id == pressed && access != null }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            ScreenTitle(
                text = stringResource(R.string.lists_title),
                onHelp = { tour.start() },
                helpModifier = Modifier.tourStop(tour, "help"),
                trailing = {
                    if (query == null) {
                        IconButton(onClick = { query = "" }, modifier = Modifier.size(48.dp).tourStop(tour, "search")) {
                            Icon(SearchIcon, contentDescription = stringResource(R.string.search_open), tint = appColors().textPrimary)
                        }
                    }
                },
                afterHelp = {
                    if (query == null) {
                        IconButton(onClick = { onNavigate(Page.Settings) }, modifier = Modifier.size(48.dp).tourStop(tour, "settings")) {
                            Icon(SettingsIcon, contentDescription = stringResource(R.string.lists_settings), tint = appColors().textPrimary)
                        }
                    }
                },
            )
            val typed = query
            if (typed != null) {
                SearchBar(typed, onChange = { query = it }, onClose = { closeSearch() })
                // Read only while the search is open.
                val states by remember(lists) { lists.store.observeAll() }.collectAsState(initial = emptyList())
                SearchResults(
                    states = states,
                    query = typed,
                    lists = lists,
                    inventoryOn = settings.inventoryOn,
                    showList = true,
                    ticks = ticks,
                    onOpen = { onNavigate(Page.List(it.listId, it.itemId)) },
                    modifier = Modifier.weight(1f).navigationBarsPadding().imePadding(),
                )
            } else {
                if (keys?.damaged == true) {
                    Text(
                        stringResource(R.string.lists_keys_damaged),
                        style = MaterialTheme.typography.bodySmall,
                        color = appColors().textSecondary,
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                    )
                }
                if (movePending) {
                    Text(
                        stringResource(R.string.lists_move_open),
                        style = MaterialTheme.typography.bodySmall,
                        color = appColors().textSecondary,
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                    )
                }
                if (moveInPending) {
                    Text(
                        stringResource(R.string.lists_move_in_open),
                        style = MaterialTheme.typography.bodySmall,
                        color = appColors().textSecondary,
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                    )
                }
                if (cleanupOpen) CleanupNoticeText(Modifier.padding(horizontal = 24.dp))
                if (rows.isEmpty() && waiting.isEmpty()) {
                    Box(Modifier.weight(1f)) { EmptyState(stringResource(R.string.lists_empty)) }
                } else {
                    LazyColumn(Modifier.fillMaxWidth().weight(1f).padding(top = 8.dp), state = listState) {
                        items(waiting, key = { it.first }) { (listId, state) ->
                            ListRow(
                                label = stringResource(R.string.join_invitation),
                                supporting = stringResource(if (state is JoinState.Expired) R.string.lists_invitation_expired else R.string.lists_waiting),
                                chevron = true,
                                onClick = { onNavigate(Page.Join(listId)) },
                            )
                        }
                        itemsIndexed(rows, key = { _, row -> row.id }) { index, row ->
                            val readOnly = row.state != LocalState.NORMAL || keys?.let { it.damaged || row.id !in it.tokens } == true
                            Box {
                            Column {
                            ListRow(
                                label = row.name,
                                supporting = if (readOnly) stringResource(R.string.lists_read_only)
                                else pluralStringResource(R.plurals.lists_to_buy, row.toBuy, row.toBuy),
                                chevron = true,
                                onClick = { onNavigate(Page.List(row.id)) },
                                modifier = if (index == 0) Modifier.tourStop(tour, "row") else Modifier,
                                onLongClick = {
                                    ask.value = null
                                    pressed = row.id
                                    pressedMenu = true
                                },
                                longClickLabel = stringResource(R.string.lists_row_menu),
                            )
                            if (row.id in removed) {
                                Text(
                                    stringResource(R.string.lists_not_in_list),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = appColors().amber,
                                    modifier = Modifier.padding(start = 24.dp, end = 24.dp, bottom = 8.dp),
                                )
                            } else relayCounts[row.id]?.let { total ->
                                val taken = accepted[row.id] ?: 0
                                Text(
                                    if (taken < 2) stringResource(R.string.lists_shared_amber, taken, total) else stringResource(R.string.lists_shared),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (taken < 2) appColors().amber else appColors().textSecondary,
                                    modifier = Modifier.padding(start = 24.dp, end = 24.dp, bottom = 8.dp),
                                )
                            }
                            }
                            if (row.id == pressed) {
                                val open = pressedMenu && target != null && access != Access.GONE
                                // Lines up with the name, which the row pads.
                                DropdownMenu(expanded = open, onDismissRequest = { pressedMenu = false }, offset = DpOffset(24.dp, 0.dp)) {
                                    ListMenuEntries(
                                        row.id, target, access == Access.WRITABLE, lists, ask,
                                        onClose = { pressedMenu = false },
                                        onShare = { onNavigate(Page.Share(row.id)) },
                                    )
                                }
                            }
                            }
                        }
                    }
                }
                // New list has a row of its own. The other two go two per row while both labels fit on one line, else one per row.
                BoxWithConstraints(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 24.dp, vertical = 12.dp)) {
                    val measurer = rememberTextMeasurer()
                    val density = LocalDensity.current
                    val textStyle = MaterialTheme.typography.titleMedium
                    val gap = 8.dp
                    // A half-width button has 24 dp padding on each side (PillButton).
                    val roomPx = with(density) { ((maxWidth - gap) / 2 - 48.dp).roundToPx() }
                    fun fits(label: String) = measurer.measure(label, textStyle, softWrap = false, maxLines = 1).size.width <= roomPx
                    val others = listOf(
                        Triple(stringResource(R.string.lists_join), "join") { onNavigate(Page.Join(null)) },
                        Triple(stringResource(R.string.lists_import), "import") { pickFile() },
                    )
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(gap)) {
                        PillButton(
                            stringResource(R.string.lists_new),
                            onClick = { newOpen = true },
                            modifier = Modifier.fillMaxWidth().tourStop(tour, "new"),
                        )
                        var i = 0
                        while (i < others.size) {
                            val first = others[i]
                            val second = others.getOrNull(i + 1)
                            if (second != null && fits(first.first) && fits(second.first)) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                                    for ((label, stop, click) in listOf(first, second)) {
                                        PillButton(label, onClick = click, modifier = Modifier.weight(1f).tourStop(tour, stop), style = PillStyle.TONAL)
                                    }
                                }
                                i += 2
                            } else {
                                PillButton(first.first, onClick = first.third, modifier = Modifier.fillMaxWidth().tourStop(tour, first.second), style = PillStyle.TONAL)
                                i += 1
                            }
                        }
                    }
                }
            }
        }
        TourOverlay(stops = LISTS_TOUR, tour = tour)
    }

    if (firstStart) {
        AlertDialog(
            onDismissRequest = { firstStart = false; markStarted() },
            title = { Text(stringResource(R.string.welcome_title)) },
            text = { Text(stringResource(R.string.welcome_text)) },
            confirmButton = {
                DialogButton(stringResource(R.string.welcome_start)) { firstStart = false; markStarted() }
            },
            dismissButton = {
                DialogButton(stringResource(R.string.welcome_tour)) {
                    firstStart = false
                    markStarted()
                    tour.start()
                }
            },
        )
    }

    if (newOpen) {
        var fromTemplate by rememberSaveable { mutableStateOf(true) }
        val emptyMessage = stringResource(R.string.name_empty)
        val longMessage = stringResource(R.string.name_too_long)
        TextInputDialog(
            title = stringResource(R.string.new_list_title),
            label = stringResource(R.string.new_list_name),
            confirm = stringResource(R.string.new_list_create),
            validate = { raw ->
                when (ListNames.error(raw)) {
                    NameError.EMPTY -> emptyMessage
                    NameError.TOO_LONG -> longMessage
                    null -> null
                }
            },
            onConfirm = { raw ->
                newOpen = false
                val name = raw.trim()
                val names = if (fromTemplate) settings.template() else emptyList()
                scope.launch {
                    when (val result = lists.create(name, names)) {
                        is CreateResult.Created -> onNavigate(Page.List(result.listId))
                        CreateResult.KeyFileFailed, CreateResult.Failed -> problem = R.string.save_failed
                    }
                }
            },
            onDismiss = { newOpen = false },
            extra = {
                Column {
                    Text(stringResource(R.string.new_list_start))
                    Spacer(Modifier.size(8.dp))
                    Segmented(
                        options = listOf(stringResource(R.string.new_list_template), stringResource(R.string.new_list_empty)),
                        selected = if (fromTemplate) 0 else 1,
                        onSelect = { fromTemplate = it == 0 },
                    )
                }
            },
        )
    }

    pressed?.let { id ->
        key(id) {
            val local by lists.store.observeLocal(id).collectAsState(initial = null)
            ListDialogs(
                id, target, lists, settings.inventoryOn, local, shares, ask,
                onTickAll = {},
                onCopied = { onNavigate(Page.List(it)) },
                onDeleted = {},
                onShared = {
                    pressed = id
                    pressedMenu = false
                    ask.value = ListAsk.DELETE
                },
                onProblem = { problem = it },
            )
        }
    }

    problem?.let { MessageDialog(stringResource(it)) { problem = null } }
}

/** Which lists this phone can change: [damaged] when the key file cannot be read; [tokens] are the lists with keys. */
private class KeyCheck(val damaged: Boolean, val tokens: Set<String>)

/** The Lists tour. A stop whose part is not on screen (no rows, for example) is skipped. */
private val LISTS_TOUR = listOf(
    TourStop("help", R.string.tour_lists_help_title, R.string.tour_lists_help),
    TourStop("search", R.string.tour_search_title, R.string.tour_lists_search),
    TourStop("settings", R.string.tour_lists_settings_title, R.string.tour_lists_settings),
    TourStop("row", R.string.tour_lists_row_title, R.string.tour_lists_row),
    TourStop("new", R.string.tour_lists_new_title, R.string.tour_lists_new),
    TourStop("join", R.string.tour_lists_join_title, R.string.tour_lists_join),
    TourStop("import", R.string.tour_lists_import_title, R.string.tour_lists_import),
)
