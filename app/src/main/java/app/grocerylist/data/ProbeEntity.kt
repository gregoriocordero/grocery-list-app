package app.grocerylist.data

import androidx.room.Entity
import androidx.room.PrimaryKey

// Only proves that KSP generates Room code; Phase 2a replaces it.
@Entity(tableName = "probe")
data class ProbeEntity(
    @PrimaryKey val id: Long,
    val name: String,
)
