package app.grocerylist

import android.app.Application
import app.grocerylist.data.ExportFiles
import app.grocerylist.data.ListStore
import app.grocerylist.data.Lists
import app.grocerylist.data.OpenResult
import app.grocerylist.data.PhoneSettings
import app.grocerylist.data.openChecked
import app.grocerylist.messages.KeyFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The one place that holds the database, the key file and the phone settings. Pages get them from here. */
class GroceryApp : Application() {
    private val keyFile by lazy { KeyFile.inDirectory(noBackupFilesDir) }
    @Volatile private var opened: Lists? = null

    /** Saves run here, not in a page's scope: a save started before the page closes still finishes. */
    val writes = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    /** The lists, once [open] has given [OpenResult.Opened]. Without it, the database opens here, unchecked (tests). */
    val lists: Lists
        get() = opened ?: synchronized(this) {
            opened ?: Lists(ListStore(app.grocerylist.data.openAppDatabase(this)), keyFile).also { opened = it }
        }
    val settings: PhoneSettings by lazy { PhoneSettings(this) }

    val updates by lazy { app.grocerylist.ui.Updates(this, writes) }

    override fun onCreate() {
        super.onCreate()
        // Export files older than a day are of no use any more: nothing should stay in the cache.
        writes.launch(Dispatchers.IO) { runCatching { ExportFiles(this@GroceryApp).deleteOld() } }
    }

    /** The start of the app: opens the lists and says what is wrong when that cannot be done. Safe to call again. */
    suspend fun open(): OpenResult = withContext(Dispatchers.IO) {
        synchronized(this@GroceryApp) {
            opened?.let { return@synchronized OpenResult.Opened(it.store.database()) }
            val result = openChecked(this@GroceryApp)
            if (result is OpenResult.Opened) opened = Lists(ListStore(result.db), keyFile)
            result
        }
    }
}
