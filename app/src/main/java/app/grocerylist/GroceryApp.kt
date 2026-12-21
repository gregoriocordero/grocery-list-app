package app.grocerylist

import android.app.Application
import app.grocerylist.data.ListStore
import app.grocerylist.data.Lists
import app.grocerylist.data.PhoneSettings
import app.grocerylist.data.openAppDatabase
import app.grocerylist.messages.KeyFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** The one place that holds the database, the key file and the phone settings. Pages get them from here. */
class GroceryApp : Application() {
    private val db by lazy { openAppDatabase(this) }
    val lists: Lists by lazy { Lists(ListStore(db), KeyFile.inDirectory(noBackupFilesDir)) }
    val settings: PhoneSettings by lazy { PhoneSettings(this) }
    /** Saves run here, not in a page's scope: a save started before the page closes still finishes. */
    val writes = CoroutineScope(SupervisorJob() + Dispatchers.Main)
}
