package app.grocerylist.shared

/** Orders changes: higher counter first, then the member key (64 lowercase hex). */
data class Stamp(val counter: Long, val key: String) : Comparable<Stamp> {
    override fun compareTo(other: Stamp): Int =
        if (counter != other.counter) counter.compareTo(other.counter) else key.compareTo(other.key)
}

/** One field of a record; each field merges on its own. */
data class Field<T>(val stamp: Stamp, val value: T)

/** Growing counts of one member for one item. */
data class Tally(val added: Long, val used: Long)

/** Stock typed by a member: [value] plus the changes made since [seen] was written. */
data class CountRecord(val stamp: Stamp, val value: Long, val seen: Map<String, Tally>)

data class ItemRecord(
    val name: Field<String>,
    val unit: Field<String?>,
    val toBuy: Field<Boolean>,
    val buyQty: Field<Long?>,
    val categoryId: Field<String>,
    val position: Field<String>,
    val tallies: Map<String, Tally>,
    val count: CountRecord?,
)

data class CategoryRecord(val name: Field<String>, val position: Field<String>, val deleted: Field<Boolean>)

/** A member approved by [approver]; [signature] is 128 lowercase hex characters. */
data class AddRecord(
    val member: String,
    val name: String,
    val approver: String,
    val signature: String,
    val invitation: String,
) {
    /** The name of a person is not printed (sharing B1, point 6). */
    override fun toString(): String = "AddRecord(member=$member, approver=$approver, invitation=$invitation)"
}

/** [secret] is 22 base64url characters. [created] is seconds since 1970 (UTC). The map key is [id]. */
data class Invitation(val id: String, val secret: String, val created: Long, val closed: Boolean, val single: Boolean) {
    override fun toString(): String = "Invitation(id=$id, created=$created, closed=$closed, single=$single, secret=redacted)"
}

data class ListState(
    val id: String,
    val hi: Long,
    val name: Field<String>,
    /** The creator's name; null until the creator types one. The creator has no add record. */
    val creatorName: Field<String?>,
    val categories: Map<String, CategoryRecord>,
    val items: Map<String, ItemRecord>,
    val deletedItems: Set<String>,
    val adds: Set<AddRecord>,
    val invitations: Map<String, Invitation>,
    val relays: Set<String>,
) {
    /** Counts and the id only: no names, keys or secrets (point 6). */
    override fun toString(): String =
        "ListState(id=$id, hi=$hi, adds=${adds.size}, items=${items.size}, categories=${categories.size}, invitations=${invitations.size})"
}
