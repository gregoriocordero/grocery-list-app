package app.grocerylist.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

// Version 1 stays until the first release: nothing is installed outside development yet.
@Database(
    entities = [
        ListRow::class,
        CategoryRow::class,
        ItemRow::class,
        TallyRow::class,
        CountRow::class,
        DeletedRow::class,
        AddRow::class,
        InvitationRow::class,
        RelayRow::class,
        LocalList::class,
    ],
    version = 1,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun listDao(): ListDao
}

/** The one place that opens a database file. Pass any context; the application context is used. */
fun openAppDatabase(context: Context, name: String = "lists.db"): AppDatabase =
    Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, name).build()
