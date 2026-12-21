package app.grocerylist.data

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import app.grocerylist.shared.Stamp

/** The stamp of one field, stored as <prefix>counter and <prefix>memberKey beside the value. */
data class StampColumns(val counter: Long, val memberKey: String) {
    fun toStamp(): Stamp = Stamp(counter, memberKey)

    companion object {
        fun of(stamp: Stamp) = StampColumns(stamp.counter, stamp.key)
    }
}

/** The root row of a list. Every other table carries listId and cascades on delete with this row. */
@Entity(tableName = "lists")
data class ListRow(
    @PrimaryKey val listId: String,
    val hi: Long,
    val name: String,
    @Embedded(prefix = "name_") val nameStamp: StampColumns,
    val creatorName: String?,
    @Embedded(prefix = "creatorName_") val creatorNameStamp: StampColumns,
)

@Entity(
    tableName = "categories",
    primaryKeys = ["listId", "id"],
    foreignKeys = [ForeignKey(entity = ListRow::class, parentColumns = ["listId"], childColumns = ["listId"], onDelete = ForeignKey.CASCADE)],
)
data class CategoryRow(
    val listId: String,
    val id: String,
    val name: String,
    @Embedded(prefix = "name_") val nameStamp: StampColumns,
    val position: String,
    @Embedded(prefix = "position_") val positionStamp: StampColumns,
    val deleted: Boolean,
    @Embedded(prefix = "deleted_") val deletedStamp: StampColumns,
)

// No foreign key to categories: a snapshot may name a category it does not hold, and the store must keep it.
@Entity(
    tableName = "items",
    primaryKeys = ["listId", "id"],
    foreignKeys = [ForeignKey(entity = ListRow::class, parentColumns = ["listId"], childColumns = ["listId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index(value = ["listId", "toBuy"])],
)
data class ItemRow(
    val listId: String,
    val id: String,
    val name: String,
    @Embedded(prefix = "name_") val nameStamp: StampColumns,
    val unit: String?,
    @Embedded(prefix = "unit_") val unitStamp: StampColumns,
    val toBuy: Boolean,
    @Embedded(prefix = "toBuy_") val toBuyStamp: StampColumns,
    val buyQty: Long?,
    @Embedded(prefix = "buyQty_") val buyQtyStamp: StampColumns,
    val categoryId: String,
    @Embedded(prefix = "categoryId_") val categoryIdStamp: StampColumns,
    val position: String,
    @Embedded(prefix = "position_") val positionStamp: StampColumns,
)

/** Tallies of one member for one item. [seen] = true: the copy inside the item's count record. */
@Entity(
    tableName = "tallies",
    primaryKeys = ["listId", "itemId", "seen", "memberKey"],
    foreignKeys = [ForeignKey(entity = ItemRow::class, parentColumns = ["listId", "id"], childColumns = ["listId", "itemId"], onDelete = ForeignKey.CASCADE)],
)
data class TallyRow(
    val listId: String,
    val itemId: String,
    val seen: Boolean,
    val memberKey: String,
    val added: Long,
    val used: Long,
)

@Entity(
    tableName = "counts",
    primaryKeys = ["listId", "itemId"],
    foreignKeys = [ForeignKey(entity = ItemRow::class, parentColumns = ["listId", "id"], childColumns = ["listId", "itemId"], onDelete = ForeignKey.CASCADE)],
)
data class CountRow(
    val listId: String,
    val itemId: String,
    val value: Long,
    @Embedded(prefix = "stamp_") val stamp: StampColumns,
)

@Entity(
    tableName = "deleted_items",
    primaryKeys = ["listId", "itemId"],
    foreignKeys = [ForeignKey(entity = ListRow::class, parentColumns = ["listId"], childColumns = ["listId"], onDelete = ForeignKey.CASCADE)],
)
data class DeletedRow(val listId: String, val itemId: String)

@Entity(
    tableName = "adds",
    primaryKeys = ["listId", "memberKey", "name", "approverKey", "invitationId", "signature"],
    foreignKeys = [ForeignKey(entity = ListRow::class, parentColumns = ["listId"], childColumns = ["listId"], onDelete = ForeignKey.CASCADE)],
)
data class AddRow(
    val listId: String,
    val memberKey: String,
    val name: String,
    val approverKey: String,
    val invitationId: String,
    val signature: String,
)

@Entity(
    tableName = "invitations",
    primaryKeys = ["listId", "id"],
    foreignKeys = [ForeignKey(entity = ListRow::class, parentColumns = ["listId"], childColumns = ["listId"], onDelete = ForeignKey.CASCADE)],
)
data class InvitationRow(
    val listId: String,
    val id: String,
    val secret: String,
    val created: Long,
    val closed: Boolean,
)

@Entity(
    tableName = "relays",
    primaryKeys = ["listId", "host"],
    foreignKeys = [ForeignKey(entity = ListRow::class, parentColumns = ["listId"], childColumns = ["listId"], onDelete = ForeignKey.CASCADE)],
)
data class RelayRow(val listId: String, val host: String)

enum class LocalState {
    /** Normal use. */
    NORMAL,

    /** Read-only copy after leaving the list. */
    LEFT,

    /** Locked while the list moves to a new phone. */
    MOVING,
}

/**
 * The local record of a list. It is never merged, and never leaves the phone.
 * The list key K_e and the private member keys are NOT stored here: without its keys a database
 * must force a new join (sharing file, B1). They live in the key store (Phase 2c).
 */
@Entity(
    tableName = "local_lists",
    foreignKeys = [ForeignKey(entity = ListRow::class, parentColumns = ["listId"], childColumns = ["listId"], onDelete = ForeignKey.CASCADE)],
)
data class LocalList(
    @PrimaryKey val listId: String,
    /** 64 lowercase hex characters. */
    val creatorPub: String,
    /** 22 base64url characters without padding: 16 bytes, as the other 16-byte values (sharing file, B1a). */
    val nonce: String,
    /** 64 lowercase hex characters. */
    val ownMemberPub: String,
    val epoch: Long,
    val state: LocalState,
)
