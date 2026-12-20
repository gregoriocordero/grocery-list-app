package app.grocerylist.data

import androidx.room.Database
import androidx.room.RoomDatabase

@Database(entities = [ProbeEntity::class], version = 1, exportSchema = true)
abstract class AppDatabase : RoomDatabase() {
    abstract fun probeDao(): ProbeDao
}
