package app.grocerylist.ui

import android.content.Context
import androidx.room.Room
import app.grocerylist.data.AppDatabase
import app.grocerylist.data.ListStore
import app.grocerylist.data.Lists
import app.grocerylist.messages.KeyFile

/** A [Lists] with an in-memory database and no key file: for pages that only need the list store, not any list. */
internal fun emptyLists(context: Context): Lists {
    val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
    return Lists(ListStore(db), KeyFile(read = { null }, write = {}))
}
