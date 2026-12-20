package app.grocerylist.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query

@Dao
interface ProbeDao {
    @Insert
    suspend fun insert(probe: ProbeEntity)

    @Query("SELECT * FROM probe ORDER BY id")
    suspend fun all(): List<ProbeEntity>
}
