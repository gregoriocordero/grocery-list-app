package app.grocerylist

import android.app.Application
import android.app.Activity
import android.content.res.Configuration as PhoneConfiguration
import android.content.res.Resources
import android.os.Bundle
import androidx.work.Configuration
import app.grocerylist.backup.AutoBackup
import app.grocerylist.data.AppDatabase
import app.grocerylist.data.DatabaseBackup
import app.grocerylist.data.ExportFiles
import app.grocerylist.data.ListStore
import app.grocerylist.data.Lists
import app.grocerylist.data.OpenResult
import app.grocerylist.data.PhoneSettings
import app.grocerylist.data.openAppDatabase
import app.grocerylist.data.openChecked
import app.grocerylist.messages.KeyFile
import app.grocerylist.relay.RelayClient
import app.grocerylist.sync.Join
import app.grocerylist.ui.JoinRuns
import app.grocerylist.ui.MoveTools
import app.grocerylist.sync.MoveIn
import app.grocerylist.sync.MoveOut
import app.grocerylist.sync.NetRelays
import app.grocerylist.sync.StartUp
import app.grocerylist.sync.Sync
import app.grocerylist.sync.SyncScheduler
import app.grocerylist.sync.Approve
import app.grocerylist.sync.Invitations
import app.grocerylist.sync.Leave
import app.grocerylist.sync.ListRelays
import app.grocerylist.sync.Remove
import app.grocerylist.sync.Requests
import app.grocerylist.sync.Share
import app.grocerylist.ui.ShareTools
import app.grocerylist.sync.SyncWork
import app.grocerylist.sync.sharedLists
import app.grocerylist.sync.quietDiskFailure
import app.grocerylist.sync.startSteps
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The one place that holds the database, the key file, the phone settings and the sync objects. Pages and workers get
 * them from here, so the app has one list store, one key file and one connection set.
 */
/** WorkManager takes its configuration from here too: unit tests run no content providers, so they start it from this. */
class GroceryApp : Application(), Configuration.Provider {
    override val workManagerConfiguration: Configuration = Configuration.Builder().build()

    private var localized: Pair<Language.Choice, Resources>? = null

    /** Texts asked of the app, not of a page (toasts, the template's names), follow the chosen language too. */
    override fun getResources(): Resources {
        val choice = Language.kept(baseContext)
        if (choice == null || choice == Language.Choice.PHONE) return super.getResources()
        localized?.let { if (it.first == choice) return it.second }
        return Language.wrap(baseContext).resources.also { localized = choice to it }
    }

    override fun onConfigurationChanged(newConfig: PhoneConfiguration) {
        super.onConfigurationChanged(newConfig)
        // Android puts the phone's language back as the default.
        Language.wrap(baseContext)
    }

    val keys: KeyFile by lazy { KeyFile.inDirectory(noBackupFilesDir) }
    @Volatile private var opened: Lists? = null
    /** Only after [open] gave [OpenResult.Opened] (or in tests): the first use opens the database unchecked. */
    val store: ListStore get() = lists.store
    val settings: PhoneSettings by lazy { PhoneSettings(this) }
    /** Sync rounds, joins, moves and the start-up steps run here, off the main thread: closing a page does not stop them. */
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default + quietDiskFailure)
    private val clock = { System.currentTimeMillis() / 1000 }
    private val sync by lazy { Sync(store, keys, NetRelays(RelayClient()), clock) }
    val moveOut: MoveOut by lazy { MoveOut(store, keys, sync, clock) }
    val moveIn: MoveIn by lazy { MoveIn(store, keys, sync, clock = clock) }
    val join: Join by lazy { Join(store, keys, sync, clock) }
    /** Joins and checks for the Join page and the Lists page: they run in [appScope], so closing a page does not stop them. */
    val joinRuns: JoinRuns by lazy { JoinRuns(join, appScope, { settings.relays() }, clock) }
    val share: Share by lazy { Share(store, keys, sync) }
    /** The Share page's objects. Their work runs in [appScope] through [inApp], so closing the page does not stop it. */
    val shareTools: ShareTools by lazy {
        ShareTools(
            share, Invitations(store, keys, sync, clock), Requests(store, keys, sync, clock), Approve(store, keys, sync, clock),
            Remove(store, keys, sync, clock), Leave(store, keys), ListRelays(store), store, lists,
            { settings.relays() }, ::inApp, ::sharingChanged, clock,
        )
    }
    /** The two Move pages' objects: one per process, so a rebuilt activity finds the code, the typed text and the messages again. */
    val moveTools: MoveTools get() = moveToolsLazy.value
    private val moveToolsLazy = lazy { MoveTools(moveOut, moveIn, keys, ::inApp) }
    /** A new start of the screen: what was typed or said on the Move pages goes. Builds nothing: the database may not be open yet. */
    fun forgetMovePages() {
        if (!moveToolsLazy.isInitialized()) return
        moveTools.leftOld()
        moveTools.leftNew()
    }
    private val scheduler by lazy {
        SyncScheduler(appScope, { System.currentTimeMillis() }, { sharedLists(store, keys, settings.relays()) }) { id, relays ->
            // An open move confirmation goes on first; one key file read when nothing is open.
            moveIn.resume(relays)
            sync.round(id, relays)
        }
    }
    private val startedUp = AtomicBoolean(false)
    private val startUp by lazy { StartUp(startSteps(moveOut, moveIn, join)) { sharedLists(store, keys).isNotEmpty() } }

    /** Saves run here, not in a page's scope: a save started before the page closes still finishes. */
    val writes = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    private var waitingLink: String? = null
    /** Keeps a link from outside until the database is open. Memory only: a rebuilt activity still finds it here. */
    fun waitForLink(text: String) { waitingLink = text }
    /** Hands the waiting link out once; the next call gets null. */
    fun takeWaitingLink(): String? = waitingLink.also { waitingLink = null }

    /** The lists, once [open] has given [OpenResult.Opened]. Without it, the database opens here, unchecked (tests). */
    val lists: Lists
        get() = opened ?: synchronized(this) {
            opened ?: newLists(openAppDatabase(this)).also { opened = it }
        }

    private fun newLists(db: AppDatabase) =
        Lists(ListStore(db, beforeListDelete = { DatabaseBackup.deleteCopies(this) }), keys, onEdited = { scheduler.edited(it) })

    val updates by lazy { app.grocerylist.ui.Updates(this, writes) }

    override fun onCreate() {
        super.onCreate()
        Language.handOver(this)
        // The background work has no page that would set it.
        Language.wrap(baseContext)
        registerActivityLifecycleCallbacks(Visibility())
        // Export files older than a day are of no use any more: nothing should stay in the cache.
        writes.launch(Dispatchers.IO) { runCatching { ExportFiles(this@GroceryApp).deleteOld() } }
        writes.launch(Dispatchers.IO) { runCatching { AutoBackup.ensureScheduled(this@GroceryApp) } }
    }

    /**
     * The start of the app: opens the lists and says what is wrong when that cannot be done. Safe to call again. No sync, worker,
     * join or move starts before this has given [OpenResult.Opened]; the start-up steps run once, on the first success.
     */
    suspend fun open(): OpenResult {
        val result = withContext(Dispatchers.IO) {
            synchronized(this@GroceryApp) {
                opened?.let { return@synchronized OpenResult.Opened(it.store.database()) }
                val r = openChecked(this@GroceryApp)
                if (r is OpenResult.Opened) opened = newLists(r.db)
                r
            }
        }
        if (result is OpenResult.Opened && startedUp.compareAndSet(false, true)) {
            appScope.launch { startUp.run(settings.relays()) { shared -> schedule(shared) } }
        }
        return result
    }

    private suspend fun isOpen() = open() is OpenResult.Opened

    /** One round per shared list, now. The 15-minute work calls this in the app's own process. */
    suspend fun syncShared() {
        if (!isOpen()) return
        moveOut.finishCleanup()
        moveIn.resume(settings.relays())
        sharedLists(store, keys, settings.relays()).forEach { sync.round(it.listId, it.ownRelays) }
    }

    /** Runs [block] in the app's scope: a move or a round goes on when the page that started it is closed. */
    fun inApp(block: suspend () -> Unit) {
        appScope.launch { if (isOpen()) block() }
    }

    /** Call after a list was shared, joined, received, left or deleted: starts or stops the regular rounds. */
    suspend fun sharingChanged() {
        if (isOpen()) schedule(sharedLists(store, keys).isNotEmpty())
    }

    /** The 15-minute work and the in-app loop run only while a list is shared. */
    private fun schedule(shared: Boolean) {
        SyncWork.setSharing(this, shared)
        if (shared) scheduler.startPeriodic()
    }

    /** Counts started activities: the first start is the app coming to the foreground, the last stop the background. */
    private inner class Visibility : Application.ActivityLifecycleCallbacks {
        private var started = 0

        override fun onActivityStarted(activity: Activity) {
            if (started++ == 0) appScope.launch {
                if (!isOpen()) return@launch
                moveOut.finishCleanup()
                sharingChanged()
                scheduler.foreground()
            }
        }

        override fun onActivityStopped(activity: Activity) {
            if (--started == 0) appScope.launch {
                if (!isOpen()) return@launch
                sharingChanged()
                scheduler.background(scheduler.unsent())
            }
        }

        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
        override fun onActivityResumed(activity: Activity) = Unit
        override fun onActivityPaused(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
        override fun onActivityDestroyed(activity: Activity) = Unit
    }
}
