package app.grocerylist.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import android.widget.Toast
import app.grocerylist.R
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.lifecycle.compose.LifecycleStartEffect
import app.grocerylist.GroceryApp
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.launch
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.snapshots.SnapshotStateList
import java.util.UUID
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Modifier
import app.grocerylist.data.Lists
import app.grocerylist.data.PhoneSettings
import app.grocerylist.data.exportBackup
import app.grocerylist.ui.JoinRuns
import app.grocerylist.update.UpdateChecker
import app.grocerylist.update.WhatsNew

/**
 * Every page of the app.
 */
sealed interface Page {
    data object Lists : Page
    /** [itemId] set: the page opens scrolled to that item (a search result). */
    data class List(val listId: String, val itemId: String? = null) : Page
    /** [itemId] null: a new item, which starts with the values of [copyOf] when that is set ("Duplicate"). */
    data class ItemEditor(val listId: String, val itemId: String?, val copyOf: String? = null) : Page
    /** [categoryId] null: a new category. */
    data class CategoryEditor(val listId: String, val categoryId: String?) : Page
    data object Template : Page
    data object Settings : Page
    data class Inventory(val listId: String) : Page
    data object Import : Page
    data class Share(val listId: String) : Page
    /** [listId] null: an invitation to be read from [JoinRuns]; set: the waiting card of that list. */
    data class Join(val listId: String?) : Page
    data object MoveOld : Page
    data object MoveNew : Page
}

/** Pages as text, so the back stack survives rotation and process death. Ids hold only base64url and capital letters. */
private fun Page.encode(): String = when (this) {
    Page.Lists -> "lists"
    is Page.List -> "list/$listId" + itemId?.let { "/$it" }.orEmpty()
    is Page.ItemEditor -> "item/$listId/${itemId ?: "-"}" + copyOf?.let { "/$it" }.orEmpty()
    is Page.CategoryEditor -> "category/$listId/${categoryId ?: "-"}"
    Page.Template -> "template"
    Page.Settings -> "settings"
    is Page.Inventory -> "inventory/$listId"
    Page.Import -> "import"
    is Page.Share -> "share/$listId"
    is Page.Join -> "join/${listId ?: "-"}"
    Page.MoveOld -> "move-old"
    Page.MoveNew -> "move-new"
}

private fun decode(text: String): Page {
    val p = text.split('/')
    return when (p[0]) {
        "list" -> Page.List(p[1], p.getOrNull(2))
        "item" -> Page.ItemEditor(p[1], p[2].takeIf { it != "-" }, p.getOrNull(3))
        "category" -> Page.CategoryEditor(p[1], p[2].takeIf { it != "-" })
        "template" -> Page.Template
        "settings" -> Page.Settings
        "inventory" -> Page.Inventory(p[1])
        "import" -> Page.Import
        "share" -> Page.Share(p[1])
        "join" -> Page.Join(p.getOrNull(1)?.takeIf { it != "-" })
        "move-old" -> Page.MoveOld
        "move-new" -> Page.MoveNew
        else -> Page.Lists
    }
}

/**
 * One page of the back stack. [key] names the page's saved state: every opening gets a new key, so the same
 * list opened twice has two states. A key leaves with its page.
 */
data class Entry(val key: String, val page: Page)

/** The back stack. [open] adds a page, [back] removes the top one; the first page never goes. */
class Navigator(private val stack: SnapshotStateList<Entry>) {
    val currentEntry: Entry get() = stack.last()
    val current: Page get() = stack.last().page
    val canGoBack: Boolean get() = stack.size > 1

    fun open(page: Page) {
        stack.add(Entry(UUID.randomUUID().toString(), page))
    }

    /** Removes the top page and returns it, so its saved state can be dropped. Null on the first page. */
    fun back(): Entry? = if (canGoBack) stack.removeAt(stack.lastIndex) else null
}

@Composable
fun rememberNavigator(): Navigator {
    val stack = rememberSaveable(
        saver = listSaver<SnapshotStateList<Entry>, String>(
            save = { entries -> entries.map { "${it.key}|${it.page.encode()}" } },
            restore = { texts ->
                texts.map { text ->
                    val cut = text.indexOf('|')
                    Entry(text.substring(0, cut), decode(text.substring(cut + 1)))
                }.toMutableStateList()
            },
        ),
    ) { mutableStateListOf(Entry(UUID.randomUUID().toString(), Page.Lists)) }
    return remember(stack) { Navigator(stack) }
}

/**
 * Shows the current page. Each entry has its own saved state (scroll, filter, typed text), kept while the
 * page is open and dropped when it leaves the stack. The system back gesture goes to [Navigator.back].
 */
@Composable
fun AppNav(lists: Lists, settings: PhoneSettings, joins: JoinRuns, moves: MoveTools, shares: ShareTools? = null) {
    val nav = rememberNavigator()
    val holder = rememberSaveableStateHolder()
    val backupScope = rememberCoroutineScope()
    val backupContext = LocalContext.current
    // One backup for the Settings button and the Move page: every list on this phone.
    val backup: () -> Unit = {
        backupScope.launch { if (!exportBackup(backupContext, lists, settings)) Toast.makeText(backupContext, R.string.export_failed, Toast.LENGTH_LONG).show() }
    }
    // What the tick circles can take back lasts for one visit of a page: every way to another page forgets it.
    val ticks = rememberTickMemory()
    val back: () -> Unit = {
        ticks.clear()
        nav.back()?.let {
            holder.removeState(it.key)
            if (it.page == Page.MoveOld) moves.leftOld()
            if (it.page == Page.MoveNew) moves.leftNew()
        }
    }
    BackHandler(enabled = nav.canGoBack, onBack = back)
    val open: (Page) -> Unit = {
        // An invitation whose list is opened is used up: the Join page shows its paste field again.
        if (it is Page.List) joins.forget(it.listId)
        ticks.clear()
        nav.open(it)
    }
    // "Show the tour" in Settings: back to the Lists page, which starts its tour once.
    var tourOnLists by rememberSaveable { mutableStateOf(false) }
    val showTour: () -> Unit = {
        while (nav.canGoBack) back()
        tourOnLists = true
    }
    // A link from outside opens the Join page; a page already open takes it itself (JoinPage counts the arrivals).
    val arrived by joins.arrivalPending.collectAsState()
    LaunchedEffect(arrived) {
        if (arrived) {
            if (nav.current !is Page.Join) open(Page.Join(null))
            joins.arrivalShown()
        }
    }
    val updates = (backupContext.applicationContext as GroceryApp).updates
    LifecycleStartEffect(Unit) {
        updates.start(settings.autoUpdateOn, tour = !settings.firstStartDone)
        onStopOrDispose { }
    }
    // What's new after an update: only over the Lists page, so that it never covers a link that arrives. The update offer waits for it.
    var news by remember { mutableStateOf(WhatsNew.atStart(backupContext, settings.firstStartDone)) }
    val showNews = news.isNotEmpty() && nav.current == Page.Lists && !arrived
    if (showNews) {
        WhatsNewDialog(news, UpdateChecker.currentVersion(backupContext), onClose = {
            WhatsNew.markSeen(backupContext)
            news = emptyList()
        })
    } else {
        UpdateDialogs(updates)
    }
    Box(Modifier.fillMaxSize().background(appColors().background)) {
        val entry = nav.currentEntry
        holder.SaveableStateProvider(entry.key) {
            when (val page = entry.page) {
                Page.Lists -> ListsPage(lists, settings, onNavigate = open, tourRequested = tourOnLists, onTourStarted = { tourOnLists = false }, joins = joins, moveOpen = { moves.moveOpen() }, moveInOpen = { moves.moveInOpen() }, cleanupPending = { moves.cleanupPending() }, ticks = ticks, shares = shares)
                is Page.List -> ListPage(page.listId, lists, settings, onBack = back, onNavigate = open, shares = shares, itemId = page.itemId, ticks = ticks)
                is Page.ItemEditor -> ItemEditorPage(
                    page.listId, page.itemId, lists, settings, onBack = back, copyOf = page.copyOf,
                    // The copy takes the place of the editor, so that Save returns to the list.
                    onDuplicate = { back(); open(Page.ItemEditor(page.listId, null, it)) },
                )
                is Page.CategoryEditor -> CategoryEditorPage(page.listId, page.categoryId, lists, settings, onBack = back)
                is Page.Inventory -> InventoryRoute(page.listId, lists, settings, inventoryOn = settings.inventoryOn, onBack = back, onNavigate = open)
                Page.Template -> TemplatePage(settings, onBack = back, onNavigate = open)
                Page.Settings -> SettingsPage(
                    settings, lists, onBack = back, onNavigate = open, onShowTour = showTour,
                    onBackup = backup,
                )
                Page.Import -> ImportPage(lists, settings, onBack = back)
                is Page.Join -> JoinPage(page.listId, joins, onBack = back, onOpenList = { back(); open(Page.List(it)) })
                Page.MoveOld -> MoveOutPage(lists, settings, moves, onBack = back, onBackup = backup)
                Page.MoveNew -> MoveInPage(settings, moves, onBack = back)
                is Page.Share -> if (shares != null) SharePage(page.listId, shares, onBack = back, onDeleted = { while (nav.canGoBack) back() }) else ListsPage(lists, settings, onNavigate = open, ticks = ticks)
            }
        }
    }
}
