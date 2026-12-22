package app.grocerylist.shared

import app.grocerylist.shared.ListCodec.compareCounts
import app.grocerylist.shared.ListCodec.compareFields
import app.grocerylist.shared.ListCodec.compareUnsigned
import java.nio.charset.StandardCharsets.UTF_8

/**
 * Joins two states of the same list. Commutative, associative, idempotent; never reads the clock.
 * Every field keeps the larger record ([compareFields]); deletion marks win over any edit.
 */
fun merge(a: ListState, b: ListState): ListState {
    require(a.id == b.id) { "different lists" }
    val deleted = a.deletedItems + b.deletedItems
    return ListState(
        id = a.id,
        hi = maxOf(a.hi, b.hi, counters(a), counters(b)),
        name = pick(a.name, b.name),
        creatorName = pick(a.creatorName, b.creatorName),
        categories = union(a.categories, b.categories, ::mergeCategory),
        items = union(a.items, b.items, ::mergeItem).filterKeys { it !in deleted },
        deletedItems = deleted,
        adds = a.adds + b.adds,
        invitations = union(a.invitations, b.invitations, ::mergeInvitation),
        relays = a.relays + b.relays,
    )
}

private fun <T> pick(a: Field<T>, b: Field<T>): Field<T> = if (compareFields(a, b) >= 0) a else b

private fun pickCount(a: CountRecord?, b: CountRecord?): CountRecord? = when {
    a == null -> b
    b == null -> a
    else -> if (compareCounts(a, b) >= 0) a else b
}

private fun <V> union(a: Map<String, V>, b: Map<String, V>, both: (V, V) -> V): Map<String, V> {
    val out = HashMap(a)
    for ((k, v) in b) out[k] = if (k in a) both(a.getValue(k), v) else v
    return out
}

private fun mergeCategory(a: CategoryRecord, b: CategoryRecord) =
    CategoryRecord(pick(a.name, b.name), pick(a.position, b.position), pick(a.deleted, b.deleted))

private fun mergeItem(a: ItemRecord, b: ItemRecord) = ItemRecord(
    name = pick(a.name, b.name),
    unit = pick(a.unit, b.unit),
    toBuy = pick(a.toBuy, b.toBuy),
    buyQty = pick(a.buyQty, b.buyQty),
    categoryId = pick(a.categoryId, b.categoryId),
    position = pick(a.position, b.position),
    tallies = union(a.tallies, b.tallies) { x, y -> Tally(maxOf(x.added, y.added), maxOf(x.used, y.used)) },
    count = pickCount(a.count, b.count),
)

/** Closed wins; otherwise the larger serialised form (same text as the codec writes) decides. */
private fun mergeInvitation(a: Invitation, b: Invitation): Invitation {
    val closed = a.closed || b.closed
    val single = a.single || b.single // the flag is set at creation and never changed; true wins if records ever differ
    val x = a.copy(closed = closed, single = single)
    val y = b.copy(closed = closed, single = single)
    return if (compareUnsigned(invitationJson(x).toByteArray(UTF_8), invitationJson(y).toByteArray(UTF_8)) >= 0) x else y
}

private fun invitationJson(i: Invitation) = "{\"s\":\"${i.secret}\",\"t\":${i.created},\"c\":${i.closed},\"o\":${i.single}}"

/**
 * Every counter in the state: field stamps and count record stamps of the live items and of the list fields.
 * A deleted item keeps no record (only its id), so its counters are not counted.
 */
internal fun counters(s: ListState): Long {
    val fields = listOf(s.name, s.creatorName) +
        s.categories.values.flatMap { listOf(it.name, it.position, it.deleted) } +
        s.items.values.flatMap { listOf(it.name, it.unit, it.toBuy, it.buyQty, it.categoryId, it.position) }
    val all = fields.map { it.stamp.counter } + s.items.values.mapNotNull { it.count?.stamp?.counter }
    return all.maxOrNull() ?: 0L
}
