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
) {
    /** The name of a person is not printed (point 6). */
    override fun toString(): String = "AddRow(listId=$listId, invitationId=$invitationId, name=redacted)"
}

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
    val single: Boolean,
) {
    override fun toString(): String = "InvitationRow(listId=$listId, id=$id, created=$created, secret=redacted)"
}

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
    /** Sync record (sharing B6, B3): sha-256 of the last state this phone's relays accepted; null before the first upload. */
    val publishedHash: String? = null,
    /** The sealed state event waiting for an upload, and the hash of the state it holds. */
    val pendingEvent: String? = null,
    val pendingHash: String? = null,
    /** The last accepted state event, re-sent to relays that do not return it. */
    val lastEvent: String? = null,
    /** The bundle of [epoch] as published (null at epoch 0), and a creator's bundle still to upload. */
    val bundle: String? = null,
    val pendingBundle: String? = null,
    /** JSON object: joiner member key to the Welcome event this phone made for that person and no relay has accepted yet (B2.6). */
    val pendingWelcomes: String = "{}",
    /** JSON object: closed invitation id to the hosts that took its closed notice (B1a). */
    val noticesTaken: String = "{}",
    /** JSON array: member keys of join requests this phone's owner hid (B2.7). Hide is local; nothing is sent. */
    val hiddenRequests: String = "[]",
    /** created_at of the last accepted own event (L1). */
    val lastCreatedAt: Long = 0,
    /** JSON object: member key to the created_at of the newest valid snapshot heard from them. */
    val heard: String = "{}",
    /** Seconds since 1970 of the last round that reached a relay; 0 before the first. */
    val syncedAt: Long = 0,
    /** Relays that accepted the last upload. */
    val acceptedRelays: Int = 0,
    /** JSON object: relay URL to "STATUS message" of the last upload. */
    val relayReport: String = "{}",
    /** Bytes of the last event this phone sent (sharing B6 levels). */
    val lastSize: Int = 0,
    /** The newest bundle did not hold our key (L6). */
    val notInList: Boolean = false,
    /** JSON array: members of the current roster whose snapshot of this epoch was not read yet. */
    val unheard: String = "[]",
    /** JSON array: members whose snapshot was ignored because of an impossible counter (B5). */
    val impossibleFrom: String = "[]",
    /** JSON array: relay hosts this phone stopped using for this list (sharing B6). Never sent to anyone. */
    val stoppedRelays: String = "[]",
    /** 16 hex characters: the 8-byte move acknowledgement (B4.4). Every snapshot of this phone carries it once set. */
    val movedAck: String? = null,
    /** The 16-character move code of a list that is moving (B4.3); null until the code is made. */
    val moveCode: String? = null,
) {
    /** The move code is not printed (point 6). */
    override fun toString(): String = "LocalList(listId=$listId, epoch=$epoch, state=$state, moveCode=redacted)"
}

/** The bundle of the present epoch: while a removal waits to be sent, the bundle it wrote (B3, L12). */
fun LocalList.bundleOfEpoch(): String? = pendingBundle ?: bundle
