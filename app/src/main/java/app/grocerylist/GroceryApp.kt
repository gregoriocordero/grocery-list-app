package app.grocerylist

import android.app.Application
import app.grocerylist.data.ListStore
import app.grocerylist.data.Lists
import app.grocerylist.data.PhoneSettings
import app.grocerylist.data.openAppDatabase
import app.grocerylist.messages.KeyFile

/** The one place that holds the database, the key file and the phone settings. Pages get them from here. */
class GroceryApp : Application() {
    private val db by lazy { openAppDatabase(this) }
    val lists: Lists by lazy { Lists(ListStore(db), KeyFile.inDirectory(noBackupFilesDir)) }
    val settings: PhoneSettings by lazy { PhoneSettings(this) }
}
