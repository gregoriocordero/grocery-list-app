package app.grocerylist.ui

import java.text.BreakIterator
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import android.widget.Toast
import androidx.compose.material3.TextButton
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.toMutableStateList
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import app.grocerylist.R
import app.grocerylist.data.Access
import app.grocerylist.data.CreateAllResult
import app.grocerylist.data.EditResult
import app.grocerylist.data.Lists
import app.grocerylist.data.exportList
import app.grocerylist.data.ListNames
import app.grocerylist.data.NameError
import app.grocerylist.data.PhoneSettings
import app.grocerylist.shared.Group
import app.grocerylist.shared.ListState
import app.grocerylist.shared.MAX_COUNTER
import app.grocerylist.shared.Outcome
import app.grocerylist.shared.groups
import app.grocerylist.shared.itemsOf
import app.grocerylist.shared.moveCategory
import app.grocerylist.shared.moveItem
import app.grocerylist.shared.renameList
import app.grocerylist.shared.stock
import app.grocerylist.shared.tick
import app.grocerylist.shared.untick
import app.grocerylist.shared.visibleCategories
import app.grocerylist.ui.components.Segmented
import app.grocerylist.ui.components.TextInputDialog
import app.grocerylist.ui.components.ConfirmDialog
import app.grocerylist.ui.components.DialogButton
import app.grocerylist.ui.components.EmptyState
import app.grocerylist.ui.components.HelpIcon
import app.grocerylist.ui.components.MenuIcon
import app.grocerylist.ui.components.SyncIcon
import app.grocerylist.ui.components.SearchIcon
import app.grocerylist.ui.components.MessageDialog
import app.grocerylist.ui.components.MinusIcon
import app.grocerylist.ui.components.ButtonRow
import app.grocerylist.ui.components.PillButton
import app.grocerylist.ui.components.PillStyle
import app.grocerylist.ui.components.PlusIcon
import app.grocerylist.ui.components.TickCircle
import app.grocerylist.ui.components.TopBarBack
import app.grocerylist.ui.components.BasketIcon
import app.grocerylist.ui.components.ChevronRightIcon
import app.grocerylist.ui.components.sentenceCase
import app.grocerylist.ui.components.tapHaptics
import app.grocerylist.ui.tour.TourOverlay
import app.grocerylist.ui.tour.TourStop
import app.grocerylist.ui.tour.rememberTour
import app.grocerylist.ui.tour.tourStop
import kotlinx.coroutines.launch

/**
 * The List page. The sync icon and the List menu lead to the Share page.
 */
@Composable
fun ListPage(listId: String, lists: Lists, settings: PhoneSettings, onBack: () -> Unit, onNavigate: (Page) -> Unit, shares: ShareTools? = null, itemId: String? = null) {
    val state by produceState<ListState?>(null, listId) { lists.store.observe(listId).collect { value = it } }
    val access by produceState<Access?>(null, state) { value = lists.access(listId) }
    // Null until the access level is known: it decides the rows around the list, and a row added after a scroll to the
    // end covers that end.
    val s = state.takeIf { access != null }
    // The sync state of a shared list: the icon opens the Share page.
    val local by lists.store.observeLocal(listId).collectAsState(initial = null)
    val sharedList = s != null && s.relays.isNotEmpty()
    val writable = access == Access.WRITABLE
    val inventoryOn = settings.inventoryOn
    val tour = rememberTour()
    val writes = rememberWrites()
    val context = LocalContext.current
    val view = LocalView.current
    val positionFormat = stringResource(R.string.list_position)
    val positionCategoryFormat = stringResource(R.string.list_position_category)
    val otherItems = stringResource(R.string.list_other_items)
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current

    // Null until the list is read. Then decided once per opening: "All" without items, so that the categories are seen.
    var filter by rememberSaveable { mutableStateOf<Boolean?>(null) }
    if (filter == null && s != null) filter = s.items.isNotEmpty()
    val toBuyOnly = filter ?: true
    // The categories there were when "Add category" was tapped, and then the new one until it is scrolled to.
    var categoriesBefore by rememberSaveable { mutableStateOf<ArrayList<String>?>(null) }
    var added by rememberSaveable { mutableStateOf<String?>(null) }
    val kept = rememberSaveable(saver = KeptSaver) { mutableStateListOf<String>() }
    var reordering by rememberSaveable { mutableStateOf(false) }
    var menuOpen by rememberSaveable { mutableStateOf(false) }
    var renaming by rememberSaveable { mutableStateOf(false) }
    var copying by rememberSaveable { mutableStateOf(false) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    var boughtFor by rememberSaveable { mutableStateOf<String?>(null) }
    var leaving by remember { mutableStateOf(false) }
    // Null while the search is closed.
    var query by rememberSaveable { mutableStateOf<String?>(null) }
    // The item to scroll to: from a search result.
    var target by rememberSaveable { mutableStateOf(itemId) }
    fun closeSearch() { query = null }
    val problem = rememberSaveable { mutableStateOf<Int?>(null) }
    val reorderOn = reordering && writable
    BackHandler(enabled = reorderOn) { reordering = false }
    BackHandler(enabled = query != null) { closeSearch() }

    val listState = rememberLazyListState()
    val reorder = remember { ReorderController(listState, writes, haptic, edgePx = with(density) { 96.dp.toPx() }) }
    val keptNow = kept.toList()
    SideEffect {
        reorder.source = s?.let { ListReorderSource(ReorderEnv(it, toBuyOnly, keptNow.toSet()), lists, listId) { p -> problem.value = p } }
    }
    val preview = reorder.preview
    LaunchedEffect(s) { reorder.cancel(); reorder.restoreScroll() }
    LaunchedEffect(preview != null) {
        if (preview != null) while (reorder.dragging) {
            reorder.autoScroll()
            withFrameNanos { }
        }
    }

    val lines = remember(s, toBuyOnly, keptNow, preview) {
        s?.let { buildLines(it, toBuyOnly, keptNow.toSet(), preview) }.orEmpty()
    }
    val toBuy = s?.items?.values?.count { it.toBuy.value } ?: 0
    val emptyText = when {
        s == null -> null
        s.items.isEmpty() && visibleCategories(s).isNotEmpty() -> stringResource(R.string.list_no_items)
        s.items.isEmpty() -> stringResource(R.string.list_empty)
        lines.none { it is ItemLine } -> stringResource(R.string.list_nothing_to_buy)
        else -> null
    }

    // The empty text is one row with a fixed key. Switching To buy and All adds or removes the headings above it, and a
    // lazy list follows a key: without this the text would end up scrolled out of view.
    LaunchedEffect(toBuyOnly) { if (emptyText != null) listState.scrollToItem(0) }

    // Runs when the page is back from the Category editor. No new category: the filter stays.
    LaunchedEffect(s != null) {
        val before = categoriesBefore
        if (s == null || before == null) return@LaunchedEffect
        categoriesBefore = null
        val new = visibleCategories(s).lastOrNull { it !in before } ?: return@LaunchedEffect
        filter = false
        kept.clear()
        added = new
    }
    // After the scroll of the empty text above, which this one replaces.
    LaunchedEffect(added, lines) {
        val index = lines.indexOfFirst { it.key == "c:$added" }
        if (index >= 0) {
            listState.scrollToItem(index)
            added = null
        }
    }

    // A ticked item is kept, so that "To buy" shows it too.
    LaunchedEffect(target, query == null, lines) {
        val id = target ?: return@LaunchedEffect
        if (s == null || query != null) return@LaunchedEffect
        val item = s.items[id]
        if (item == null) target = null
        else if (toBuyOnly && !item.toBuy.value && id !in kept) kept.add(id)
        else {
            val index = lines.indexOfFirst { it.key == "i:$id" }
            if (index >= 0) listState.scrollToItem(index)
            target = null
        }
    }

    fun go(page: Page) {
        if (!leaving) {
            leaving = true
            onNavigate(page)
        }
    }

    fun change(edit: (ListState, String) -> Outcome) {
        writes.launch {
            when (val r = lists.edit(listId, edit)) {
                is EditResult.Refused -> problem.value = r.reason.textRes()
                EditResult.ReadOnly, EditResult.SaveFailed -> problem.value = R.string.save_failed
                is EditResult.Done -> Unit
            }
        }
    }

    // TalkBack moves: the same edit as a drop, then the new position is announced.
    fun moveItemBy(line: ItemLine, delta: Int) {
        val st = s ?: return
        val all = itemsOf(st, line.categoryId)
        val from = all.indexOf(line.id)
        val to = from + delta
        if (from < 0 || to !in all.indices) return
        val category = line.categoryName ?: otherItems
        writes.launch {
            when (val r = lists.edit(listId) { x, key -> moveItem(x, key, line.id, to) }) {
                is EditResult.Refused -> problem.value = r.reason.textRes()
                EditResult.ReadOnly, EditResult.SaveFailed -> problem.value = R.string.save_failed
                is EditResult.Done -> view.announceForAccessibility(String.format(positionFormat, to + 1, all.size, category))
            }
        }
    }

    fun moveCategoryTo(categoryId: String, target: (Int) -> Int) {
        val st = s ?: return
        val all = visibleCategories(st)
        val from = all.indexOf(categoryId)
        val to = target(from)
        if (from < 0 || to !in all.indices || from == to) return
        writes.launch {
            when (val r = lists.edit(listId) { x, key -> moveCategory(x, key, categoryId, to) }) {
                is EditResult.Refused -> problem.value = r.reason.textRes()
                EditResult.ReadOnly, EditResult.SaveFailed -> problem.value = R.string.save_failed
                is EditResult.Done -> view.announceForAccessibility(String.format(positionCategoryFormat, to + 1, all.size))
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            TopBarBack(
                title = s?.name?.value ?: stringResource(R.string.list_title_fallback),
                onBack = { if (query != null) closeSearch() else onBack() },
                trailing = {
                    if (reorderOn) {
                        PillButton(
                            stringResource(R.string.list_done),
                            onClick = { reordering = false },
                            modifier = Modifier.tourStop(tour, "done").padding(end = 16.dp),
                            style = PillStyle.TONAL,
                        )
                    } else {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(onClick = { tour.start() }, modifier = Modifier.size(48.dp).tourStop(tour, "help")) {
                                Icon(HelpIcon, contentDescription = stringResource(R.string.help_open), tint = appColors().textPrimary)
                            }
                            if (inventoryOn) {
                                IconButton(
                                    onClick = { go(Page.Inventory(listId)) },
                                    modifier = Modifier.size(48.dp).tourStop(tour, "inventory"),
                                ) {
                                    Icon(BasketIcon, contentDescription = stringResource(R.string.inventory_button), tint = appColors().textPrimary)
                                }
                            }
                            val l = local
                            if (sharedList && l != null && s != null) {
                                val amber = l.acceptedRelays < 2
                                IconButton(onClick = { go(Page.Share(listId)) }, modifier = Modifier.size(48.dp).tourStop(tour, "sync")) {
                                    Icon(
                                        SyncIcon,
                                        contentDescription = stringResource(if (amber) R.string.list_sync_amber else R.string.list_sync_icon, l.acceptedRelays, s.relays.size),
                                        tint = if (amber) appColors().amber else appColors().textPrimary,
                                    )
                                }
                            }
                            // A read-only list keeps the menu for "Copy list": the copy is editable.
                            if (access != null && access != Access.GONE) {
                                Box {
                                    IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(48.dp).then(if (writable) Modifier.tourStop(tour, "menu") else Modifier).tourStop(tour, "copy")) {
                                        Icon(MenuIcon, contentDescription = stringResource(R.string.list_menu), tint = appColors().textPrimary)
                                    }
                                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                                        if (writable) {
                                            DropdownMenuItem(
                                                text = { Text(stringResource(R.string.list_reorder)) },
                                                onClick = { menuOpen = false; reordering = true },
                                            )
                                            DropdownMenuItem(
                                                text = { Text(stringResource(R.string.list_share)) },
                                                onClick = { menuOpen = false; go(Page.Share(listId)) },
                                            )
                                            DropdownMenuItem(
                                                text = { Text(stringResource(R.string.list_export)) },
                                                onClick = {
                                                    menuOpen = false
                                                    writes.launch { if (!exportList(context, lists, listId)) Toast.makeText(context, R.string.export_failed, Toast.LENGTH_LONG).show() }
                                                },
                                            )
                                        }
                                        DropdownMenuItem(
                                            text = { Text(stringResource(R.string.list_copy)) },
                                            onClick = { menuOpen = false; copying = true },
                                        )
                                        if (writable) {
                                            DropdownMenuItem(
                                                text = { Text(stringResource(R.string.list_rename)) },
                                                onClick = { menuOpen = false; renaming = true },
                                            )
                                            DropdownMenuItem(
                                                text = { Text(stringResource(R.string.list_delete)) },
                                                onClick = { menuOpen = false; deleting = true },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                },
            )
            val typed = query
            if (typed != null) {
                SearchBar(typed, onChange = { query = it }, onClose = { closeSearch() })
                SearchResults(
                    states = listOfNotNull(s),
                    query = typed,
                    lists = lists,
                    inventoryOn = inventoryOn,
                    showList = false,
                    onOpen = { hit -> target = hit.itemId; closeSearch() },
                    onTicked = { hit -> if (!hit.toBuy) Unit else if (hit.itemId !in kept) kept.add(hit.itemId) },
                    modifier = Modifier.weight(1f).navigationBarsPadding().imePadding(),
                )
            } else {
                if (s != null) {
                    Text(
                        pluralStringResource(R.plurals.lists_to_buy, toBuy, toBuy),
                        style = MaterialTheme.typography.bodySmall,
                        color = appColors().textSecondary,
                        modifier = Modifier.padding(start = 60.dp, end = 24.dp),
                    )
                }
                // Search sits here and not in the top bar, which would leave too little room for the list's name.
                Row(Modifier.padding(start = 24.dp, end = 12.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        Segmented(
                            options = listOf(stringResource(R.string.list_filter_to_buy), stringResource(R.string.list_filter_all)),
                            selected = filter?.let { if (it) 0 else 1 } ?: -1,
                            onSelect = { index ->
                                filter = index == 0
                                kept.clear()
                            },
                            modifier = Modifier.tourStop(tour, "filter"),
                        )
                    }
                    if (!reorderOn) {
                        IconButton(onClick = { query = "" }, modifier = Modifier.size(48.dp).tourStop(tour, "search")) {
                            Icon(SearchIcon, contentDescription = stringResource(R.string.search_open), tint = appColors().textPrimary)
                        }
                    }
                }
                access?.takeIf { it != Access.WRITABLE }?.readOnlyTextRes()?.let {
                    Text(
                        stringResource(it),
                        style = MaterialTheme.typography.bodyMedium,
                        color = appColors().textSecondary,
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                    )
                }
                // Removed, or not in the new member list: the list stays editable here, its changes go nowhere. Tap opens the Share page.
                if (local?.notInList == true && access != Access.LEFT) {
                    Text(
                        stringResource(R.string.list_not_in_list),
                        style = MaterialTheme.typography.bodyMedium,
                        color = appColors().textSecondary,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { go(Page.Share(listId)) }
                            .padding(horizontal = 24.dp, vertical = 8.dp),
                    )
                }

                val firstHeading = lines.firstOrNull { it is HeadingLine && it.name != null }?.key
                val firstItem = lines.firstOrNull { it is ItemLine }?.key
                val firstBuy = lines.firstOrNull { it is ItemLine && (inventoryOn || it.buy != null) }?.key
                val firstGrip = lines.firstOrNull { it is ItemLine }?.key
                LazyColumn(Modifier.fillMaxWidth().weight(1f).navigationBarsPadding(), state = listState) {
                    items(lines, key = { it.key }) { line ->
                        when (line) {
                            is HeadingLine -> HeadingRow(
                                line = line,
                                isFirst = line.key == firstHeading,
                                tour = tour,
                                reorderOn = reorderOn,
                                reorder = reorder,
                                onOpen = { line.name?.let { go(Page.CategoryEditor(listId, line.categoryId)) } },
                                onMoveUp = { moveCategoryTo(line.categoryId) { it - 1 } },
                                onMoveDown = { moveCategoryTo(line.categoryId) { it + 1 } },
                                onMoveTop = { moveCategoryTo(line.categoryId) { 0 } },
                                modifier = Modifier.followingDrag(reorder, line.key, line.categoryId),
                            )
                            is ItemLine -> ItemRow(
                                line = line,
                                tour = tour,
                                isFirstItem = line.key == firstItem,
                                isFirstBuy = line.key == firstBuy,
                                inventoryOn = inventoryOn,
                                isFirstGrip = line.key == firstGrip,
                                reorderOn = reorderOn,
                                reorder = reorder,
                                onTick = { bought ->
                                    if (!writable) Unit
                                    else if (bought) {
                                        if (inventoryOn) {
                                            boughtFor = line.id
                                        } else {
                                            kept.add(line.id)
                                            change { x, key ->
                                                if (x.items[line.id]?.toBuy?.value == true) tick(x, key, line.id, false, 0)
                                                else Outcome.Done(x)
                                            }
                                        }
                                    } else {
                                        change { x, key ->
                                            if (x.items[line.id]?.toBuy?.value == false) untick(x, key, line.id)
                                            else Outcome.Done(x)
                                        }
                                    }
                                },
                                onOpen = { go(Page.ItemEditor(listId, line.id)) },
                                onMoveUp = { moveItemBy(line, -1) },
                                onMoveDown = { moveItemBy(line, 1) },
                                modifier = Modifier.followingDrag(reorder, line.key, line.categoryId),
                            )
                        }
                    }
                    if (emptyText != null) {
                        item(key = "empty") { EmptyState(emptyText) }
                    }
                }

                if (writable && !reorderOn && s != null) {
                    ButtonRow(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 24.dp, vertical = 12.dp)) {
                        PillButton(
                            stringResource(R.string.list_add_category),
                            onClick = {
                                categoriesBefore = ArrayList(visibleCategories(s))
                                go(Page.CategoryEditor(listId, null))
                            },
                            modifier = Modifier.tourStop(tour, "add_category"),
                            style = PillStyle.TONAL,
                        )
                        PillButton(
                            stringResource(R.string.list_add_item),
                            onClick = {
                                if (visibleCategories(s).isEmpty()) problem.value = R.string.list_add_item_first
                                else go(Page.ItemEditor(listId, null))
                            },
                            modifier = Modifier.tourStop(tour, "add_item"),
                        )
                    }
                }
            }
        }
        TourOverlay(stops = LIST_TOUR, tour = tour)
    }

    if (boughtFor != null) {
        val id = boughtFor!!
        val item = s?.items?.get(id)
        // Only when the list has loaded: before that, the item is unknown, not gone.
        LaunchedEffect(s != null && item == null) { if (s != null && item == null) boughtFor = null }
        if (item != null) {
            BoughtDialog(
                initial = item.buyQty.value ?: 1L,
                onSave = { n ->
                    boughtFor = null
                    kept.add(id)
                    change { x, key ->
                        if (x.items[id]?.toBuy?.value == true) tick(x, key, id, true, n) else Outcome.Done(x)
                    }
                },
                onDismiss = { boughtFor = null },
            )
        }
    }

    if (renaming && s != null) {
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
                renaming = false
                change { x, key -> renameList(x, key, name.trim()) }
            },
            onDismiss = { renaming = false },
            start = s.name.value,
        )
    }

    if (copying && s != null) {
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
                copying = false
                writes.launch {
                    when (val r = lists.copy(listId, name.trim())) {
                        is CreateAllResult.Created -> go(Page.List(r.listIds.single()))
                        CreateAllResult.KeyFileFailed, CreateAllResult.Failed -> problem.value = R.string.save_failed
                    }
                }
            },
            onDismiss = { copying = false },
            // Room for the longest suffix ("copia") within the name limit.
            start = stringResource(R.string.list_copy_name, cutWhole(s.name.value, ListNames.MAX - 6)),
        )
    }

    // A shared list is deleted only through ShareTools.deleteShared. Without it the question closes.
    LaunchedEffect(deleting, sharedList, shares) { if (deleting && sharedList && shares == null) deleting = false }
    if (deleting && s != null && sharedList && shares != null) {
        // A shared list: this phone's copy and keys go, the others keep theirs. The creator is warned first.
        val creator = local?.let { it.ownMemberPub == it.creatorPub } == true
        ConfirmDialog(
            title = stringResource(R.string.list_delete_shared_title, s.name.value),
            text = stringResource(R.string.list_delete_shared_text) + if (creator) "\n\n" + stringResource(R.string.list_delete_shared_creator) else "",
            confirm = stringResource(R.string.list_delete_confirm),
            onConfirm = {
                deleting = false
                writes.launch { shares.deleteShared(listId)?.let { problem.value = it } ?: onBack() }
            },
            onDismiss = { deleting = false },
        )
    } else if (deleting && s != null && !sharedList) {
        ConfirmDialog(
            title = stringResource(R.string.list_delete_title, s.name.value),
            text = stringResource(R.string.list_delete_text),
            confirm = stringResource(R.string.list_delete_confirm),
            onConfirm = {
                deleting = false
                writes.launch {
                    when (lists.delete(listId)) {
                        app.grocerylist.data.DeleteResult.Deleted -> onBack()
                        // The list became shared meanwhile: the page shows the shared question and nothing was deleted.
                        app.grocerylist.data.DeleteResult.Shared -> deleting = true
                        app.grocerylist.data.DeleteResult.Failed -> problem.value = R.string.save_failed
                    }
                }
            },
            onDismiss = { deleting = false },
        )
    }

    problem.value?.let { MessageDialog(stringResource(it)) { problem.value = null } }
}

/** Ticked items stay in place under "To buy" until the filter is tapped or the page is left. */
private val KeptSaver = listSaver<SnapshotStateList<String>, String>(
    save = { it.toList() },
    restore = { it.toMutableStateList() },
)

internal sealed interface ListLine {
    val key: String
}

internal class HeadingLine(val categoryId: String, val name: String?) : ListLine {
    override val key: String get() = "c:$categoryId"
}

internal class ItemLine(val id: String, val categoryId: String, val categoryName: String?, val name: String, val buy: Long?, val ticked: Boolean, val stock: Long) : ListLine {
    override val key: String get() = "i:$id"
}

/** The rows of the page, in order, with the filter and the drag preview applied. Pure: tested without a screen. */
internal fun buildLines(s: ListState, toBuyOnly: Boolean, kept: Set<String>, preview: DragPreview?): List<ListLine> {
    val env = ReorderEnv(s, toBuyOnly, kept)
    val all0 = groups(s)
    val known = all0.filter { it.name != null }
    val unknown = all0.filter { it.name == null }
    var all: List<Group> = known.map { g -> g.copy(items = g.items.filter { shownItem(env, it) }) }
        .filter { !toBuyOnly || it.items.isNotEmpty() } + unknown.map { g -> g.copy(items = g.items.filter { shownItem(env, it) }) }
        .filter { it.items.isNotEmpty() }
    if (preview != null && preview.isCategory) {
        val moved = all.firstOrNull { it.categoryId == preview.id && it.name != null }
        if (moved != null) {
            val rest = all.filter { it !== moved && it.name != null }
            val others = all.filter { it.name == null }
            all = rest.take(preview.k) + moved + rest.drop(preview.k) + others
        }
    } else if (preview != null) {
        all = all.map { g ->
            if (g.categoryId != preview.categoryId) g
            else {
                val rest = g.items.filter { it != preview.id }
                g.copy(items = rest.take(preview.k) + preview.id + rest.drop(preview.k))
            }
        }
    }
    val lines = ArrayList<ListLine>()
    for (g in all) {
        lines += HeadingLine(g.categoryId, g.name)
        for (id in g.items) {
            val item = s.items.getValue(id)
            lines += ItemLine(id, g.categoryId, g.name, item.name.value, item.buyQty.value, !item.toBuy.value, stock(s, id).shown)
        }
    }
    return lines
}

internal fun quantityText(buy: Long?, stock: Long): String = "${buy ?: "\u2013"}/$stock"

/** At most 112 dp: "100/100" stays on one line at 320 dp and font scale 2 and the name keeps 80 dp; a longer quantity wraps after the slash (the drawn text has a zero-width space there), a number wider than the line wraps inside, and no digit is cut off. */
@Composable
internal fun QuantityLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text.replace("/", "/\u200B"),
        style = MaterialTheme.typography.bodyMedium,
        color = appColors().textSecondary,
        textAlign = TextAlign.End,
        modifier = Modifier.widthIn(max = 112.dp).then(modifier),
    )
}

@Composable
private fun HeadingRow(
    line: HeadingLine,
    isFirst: Boolean,
    tour: app.grocerylist.ui.tour.TourState,
    reorderOn: Boolean,
    reorder: ReorderController,
    onOpen: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onMoveTop: () -> Unit,
    modifier: Modifier,
) {
    val label = line.name?.let { sentenceCase(it) } ?: stringResource(R.string.list_other_items)
    val known = line.name != null
    val actions = if (reorderOn && known) listOf(
        CustomAccessibilityAction(stringResource(R.string.list_move_up)) { onMoveUp(); true },
        CustomAccessibilityAction(stringResource(R.string.list_move_down)) { onMoveDown(); true },
        CustomAccessibilityAction(stringResource(R.string.list_move_top)) { onMoveTop(); true },
    ) else emptyList()
    Row(
        modifier
            .fillMaxWidth()
            .padding(top = 20.dp)
            .heightIn(min = 48.dp)
            .then(if (!reorderOn && known) Modifier.clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onOpen).tapHaptics() else Modifier)
            .semantics { customActions = actions }
            .padding(start = 24.dp, end = if (reorderOn) 8.dp else 24.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = appColors().textSecondary,
            modifier = Modifier.weight(1f).then(if (isFirst) Modifier.tourStop(tour, "category") else Modifier).semantics { heading() },
        )
        if (reorderOn && known) {
            GripHandle(reorder, line.key, isCategory = true, id = line.categoryId, categoryId = line.categoryId)
        }
    }
}

@Composable
private fun ItemRow(
    line: ItemLine,
    tour: app.grocerylist.ui.tour.TourState,
    isFirstItem: Boolean,
    isFirstBuy: Boolean,
    isFirstGrip: Boolean,
    inventoryOn: Boolean,
    reorderOn: Boolean,
    reorder: ReorderController,
    onTick: (Boolean) -> Unit,
    onOpen: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    modifier: Modifier,
) {
    val t = appColors()
    val actions = if (reorderOn) listOf(
        CustomAccessibilityAction(stringResource(R.string.list_move_up)) { onMoveUp(); true },
        CustomAccessibilityAction(stringResource(R.string.list_move_down)) { onMoveDown(); true },
    ) else emptyList()
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .semantics { customActions = actions }
            .padding(start = if (reorderOn) 24.dp else 8.dp, end = if (reorderOn) 8.dp else 24.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (!reorderOn) {
            TickCircle(
                checked = line.ticked,
                label = stringResource(R.string.list_tick_label, line.name),
                onChange = onTick,
                modifier = if (isFirstItem) Modifier.tourStop(tour, "tick") else Modifier,
            )
        }
        Row(
            Modifier
                .weight(1f)
                .heightIn(min = 56.dp)
                .then(
                    if (!reorderOn) Modifier.clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onOpen).tapHaptics()
                    else Modifier,
                )
                .then(if (isFirstItem) Modifier.tourStop(tour, "row") else Modifier),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                line.name,
                style = MaterialTheme.typography.bodyLarge,
                color = if (line.ticked) t.textSecondary else t.textPrimary,
                modifier = Modifier.weight(1f),
            )
            if (inventoryOn) {
                val buy = line.buy
                val spoken = if (buy == null) stringResource(R.string.list_quantity_spoken_none, line.stock)
                else stringResource(R.string.list_quantity_spoken, buy, line.stock)
                QuantityLabel(
                    quantityText(buy, line.stock),
                    Modifier.padding(start = 8.dp).clearAndSetSemantics { contentDescription = spoken }
                        .then(if (isFirstBuy) Modifier.tourStop(tour, "quantity") else Modifier),
                )
            } else {
                line.buy?.let {
                    Text(
                        stringResource(R.string.list_buy_number, it),
                        style = MaterialTheme.typography.bodyMedium,
                        color = t.textSecondary,
                        modifier = Modifier.padding(start = 8.dp).then(if (isFirstBuy) Modifier.tourStop(tour, "buy") else Modifier),
                    )
                }
            }
            if (!reorderOn) {
                Icon(ChevronRightIcon, contentDescription = null, tint = t.textSecondary, modifier = Modifier.padding(start = 4.dp).size(20.dp))
            }
        }
        if (reorderOn) {
            GripHandle(
                reorder, line.key, isCategory = false, id = line.id, categoryId = line.categoryId,
                modifier = if (isFirstGrip) Modifier.tourStop(tour, "grip") else Modifier,
            )
        }
    }
}

/** The List page as a reorder source: the rows shown under the filter, and one edit per move. */
private class ListReorderSource(
    private val env: ReorderEnv,
    private val lists: Lists,
    private val listId: String,
    private val onProblem: (Int) -> Unit,
) : ReorderSource {
    override fun all(isCategory: Boolean, categoryId: String?): List<String> =
        if (isCategory) visibleCategories(env.state) else itemsOf(env.state, categoryId ?: return emptyList())

    override fun shown(isCategory: Boolean, categoryId: String?): List<String> =
        if (isCategory) shownCategories(env) else shownItems(env, categoryId ?: return emptyList())

    override fun rowKey(isCategory: Boolean, id: String): String = if (isCategory) "c:$id" else "i:$id"

    override suspend fun move(isCategory: Boolean, categoryId: String?, id: String, to: Int) {
        val r = if (isCategory) lists.edit(listId) { x, key -> moveCategory(x, key, id, to) }
        else lists.edit(listId) { x, key -> moveItem(x, key, id, to) }
        when (r) {
            is EditResult.Refused -> onProblem(r.reason.textRes())
            EditResult.ReadOnly, EditResult.SaveFailed -> onProblem(R.string.save_failed)
            is EditResult.Done -> Unit
        }
    }
}

@Composable
internal fun BoughtDialog(initial: Long, onSave: (Long) -> Unit, onDismiss: () -> Unit) {
    var text by rememberSaveable { mutableStateOf(initial.toString()) }
    val value = text.toLongOrNull()?.takeIf { it in 0..MAX_COUNTER }
    val numberLabel = stringResource(R.string.list_bought_number)
    AlertDialog(
        modifier = Modifier.tapHaptics(),
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.list_bought_title)) },
        text = {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = { text = ((value ?: 0L) - 1).coerceAtLeast(0L).toString() },
                        enabled = value != null && value > 0,
                        modifier = Modifier.size(56.dp).tapHaptics(),
                    ) { Icon(MinusIcon, contentDescription = stringResource(R.string.list_bought_less)) }
                    // No visible label: the title asks the question, and TalkBack reads the same text for the field.
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it.filter(Char::isDigit).take(16) },
                        singleLine = true,
                        isError = value == null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f).widthIn(min = 96.dp).semantics { contentDescription = numberLabel },
                    )
                    IconButton(
                        onClick = { text = ((value ?: 0L) + 1).coerceAtMost(MAX_COUNTER).toString() },
                        enabled = value == null || value < MAX_COUNTER,
                        modifier = Modifier.size(56.dp).tapHaptics(),
                    ) { Icon(PlusIcon, contentDescription = stringResource(R.string.list_bought_more)) }
                }
                if (value == null) {
                    Text(stringResource(R.string.list_bought_invalid), color = MaterialTheme.colorScheme.error)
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

/** The List tour. Stops for parts that are not on screen are skipped: grips and Done only in Reorder mode. */
private val LIST_TOUR = listOf(
    TourStop("help", R.string.tour_list_help_title, R.string.tour_list_help),
    TourStop("filter", R.string.tour_list_filter_title, R.string.tour_list_filter),
    TourStop("search", R.string.tour_search_title, R.string.tour_list_search),
    TourStop("category", R.string.tour_list_category_title, R.string.tour_list_category),
    TourStop("tick", R.string.tour_list_tick_title, R.string.tour_list_tick),
    TourStop("row", R.string.tour_list_row_title, R.string.tour_list_row),
    TourStop("buy", R.string.tour_list_buy_title, R.string.tour_list_buy),
    TourStop("quantity", R.string.tour_list_quantity_title, R.string.tour_list_quantity),
    TourStop("inventory", R.string.tour_list_inventory_title, R.string.tour_list_inventory),
    TourStop("add_item", R.string.tour_list_add_item_title, R.string.tour_list_add_item),
    TourStop("add_category", R.string.tour_list_add_category_title, R.string.tour_list_add_category),
    TourStop("sync", R.string.tour_share_sync_title, R.string.tour_share_sync),
    TourStop("menu", R.string.tour_list_menu_title, R.string.tour_list_menu),
    TourStop("copy", R.string.list_copy, R.string.tour_list_copy),
    TourStop("grip", R.string.tour_list_grip_title, R.string.tour_list_grip),
    TourStop("done", R.string.tour_list_done_title, R.string.tour_list_done),
)

/** At most [max] chars of [text], cut between characters as a person sees them: an emoji stays whole or goes. */
internal fun cutWhole(text: String, max: Int): String {
    if (text.length <= max) return text
    val marks = BreakIterator.getCharacterInstance().apply { setText(text) }
    return text.substring(0, if (marks.isBoundary(max)) max else marks.preceding(max))
}
