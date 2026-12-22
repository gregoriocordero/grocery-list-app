package app.grocerylist.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import android.widget.Toast
import app.grocerylist.R
import androidx.compose.runtime.Composable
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

/**
 * Every page of the app. Entries for later phases exist here, with no file and no button yet:
 * Import (phase 5), Share, Join, MoveOld, MoveNew (phase 7).
 */
sealed interface Page {
    data object Lists : Page
    data class List(val listId: String) : Page
    /** [itemId] null: a new item. */
    data class ItemEditor(val listId: String, val itemId: String?) : Page
    /** [categoryId] null: a new category. */
    data class CategoryEditor(val listId: String, val categoryId: String?) : Page
    data object Template : Page
    data object Settings : Page
    data class Inventory(val listId: String) : Page
    data object Import : Page
    data class Share(val listId: String) : Page
    data object Join : Page
    data object MoveOld : Page
    data object MoveNew : Page
}

/** Pages as text, so the back stack survives rotation and process death. Ids hold only base64url and capital letters. */
private fun Page.encode(): String = when (this) {
    Page.Lists -> "lists"
    is Page.List -> "list/$listId"
    is Page.ItemEditor -> "item/$listId/${itemId ?: "-"}"
    is Page.CategoryEditor -> "category/$listId/${categoryId ?: "-"}"
    Page.Template -> "template"
    Page.Settings -> "settings"
    is Page.Inventory -> "inventory/$listId"
    Page.Import -> "import"
    is Page.Share -> "share/$listId"
    Page.Join -> "join"
    Page.MoveOld -> "move-old"
    Page.MoveNew -> "move-new"
}

private fun decode(text: String): Page {
    val p = text.split('/')
    return when (p[0]) {
        "list" -> Page.List(p[1])
        "item" -> Page.ItemEditor(p[1], p[2].takeIf { it != "-" })
        "category" -> Page.CategoryEditor(p[1], p[2].takeIf { it != "-" })
        "template" -> Page.Template
        "settings" -> Page.Settings
        "inventory" -> Page.Inventory(p[1])
        "import" -> Page.Import
        "share" -> Page.Share(p[1])
        "join" -> Page.Join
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
fun AppNav(lists: Lists, settings: PhoneSettings) {
    val nav = rememberNavigator()
    val holder = rememberSaveableStateHolder()
    val backupScope = rememberCoroutineScope()
    val backupContext = LocalContext.current
    val back: () -> Unit = { nav.back()?.let { holder.removeState(it.key) } }
    BackHandler(enabled = nav.canGoBack, onBack = back)
    val open: (Page) -> Unit = { nav.open(it) }
    // "Show the tour" in Settings: back to the Lists page, which starts its tour once.
    var tourOnLists by rememberSaveable { mutableStateOf(false) }
    val showTour: () -> Unit = {
        while (nav.canGoBack) back()
        tourOnLists = true
    }
    val updates = (backupContext.applicationContext as GroceryApp).updates
    LifecycleStartEffect(Unit) {
        updates.start(settings.autoUpdateOn, tour = !settings.firstStartDone)
        onStopOrDispose { }
    }
    UpdateDialogs(updates)
    Box(Modifier.fillMaxSize().background(appColors().background)) {
        val entry = nav.currentEntry
        holder.SaveableStateProvider(entry.key) {
            when (val page = entry.page) {
                Page.Lists -> ListsPage(lists, settings, onNavigate = open, tourRequested = tourOnLists, onTourStarted = { tourOnLists = false })
                is Page.List -> ListPage(page.listId, lists, settings, onBack = back, onNavigate = open)
                is Page.ItemEditor -> ItemEditorPage(page.listId, page.itemId, lists, settings, onBack = back)
                is Page.CategoryEditor -> CategoryEditorPage(page.listId, page.categoryId, lists, settings, onBack = back)
                is Page.Inventory -> InventoryRoute(page.listId, lists, settings, inventoryOn = settings.inventoryOn, onBack = back, onNavigate = open)
                Page.Template -> TemplatePage(settings, onBack = back, onNavigate = open)
                Page.Settings -> SettingsPage(
                    settings, onBack = back, onNavigate = open, onShowTour = showTour,
                    onBackup = {
                        backupScope.launch { if (!exportBackup(backupContext, lists, settings)) Toast.makeText(backupContext, R.string.export_failed, Toast.LENGTH_LONG).show() }
                    },
                )
                Page.Import -> ImportPage(lists, settings, onBack = back)
                // Later phases: no file yet, no button opens them.
                else -> ListsPage(lists, settings, onNavigate = open)
            }
        }
    }
}
