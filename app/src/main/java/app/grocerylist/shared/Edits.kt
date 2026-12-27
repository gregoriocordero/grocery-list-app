package app.grocerylist.shared

/** The largest counter or number a phone may write; the codec refuses anything above 2^53. */
const val MAX_COUNTER = 9007199254740992L
private const val MAX_RELAYS = 8

sealed interface Outcome {
    data class Done(val state: ListState) : Outcome
    /** The page shows the reason; nothing is written. */
    data class Refused(val reason: Refusal) : Outcome
}

/**
 * COUNTER_LIMIT: the next counter would pass 2^53. RELAY_LIMIT: 8 relays. ITEM_GONE, CATEGORY_GONE: the target
 * was deleted or never known here (another phone may have deleted it while the page was open).
 * NUMBER_LIMIT: a result would hold a number above 2^53 (tally, count value, buy number).
 * SIZE_LIMIT: a shared list at 80 % of the event limit takes no new item or category; Lists.edit decides it.
 */
enum class Refusal { COUNTER_LIMIT, RELAY_LIMIT, ITEM_GONE, CATEGORY_GONE, NUMBER_LIMIT, SIZE_LIMIT }

data class Stock(val total: Long, val shown: Long)

/** What a page shows for one category; [name] is null for an item whose category id is unknown. */
data class Group(val categoryId: String, val name: String?, val items: List<String>)

// ---- views shared by all pages

/**
 * Stock of a live item: [Stock.total] is the true sum (may be below 0), [Stock.shown] never is.
 * An id that is not live (deleted here, or never known) has no stock: Stock(0, 0), no exception.
 */
fun stock(s: ListState, itemId: String): Stock {
    val item = s.items[itemId] ?: return Stock(0, 0)
    val count = item.count
    val total = (count?.value ?: 0L) + net(item.tallies) - net(count?.seen.orEmpty())
    return Stock(total, maxOf(0L, total))
}

private fun net(tallies: Map<String, Tally>): Long = tallies.values.sumOf { it.added - it.used }

/** Visible categories in order (position, then id). A category is visible while not deleted or while a live item points to it. */
fun visibleCategories(s: ListState): List<String> {
    val pointedAt = s.items.filterKeys { it !in s.deletedItems }.values.map { it.categoryId.value }.toSet()
    return s.categories
        .filter { (id, c) -> !c.deleted.value || id in pointedAt }
        .keys
        .sortedWith(compareBy<String>({ s.categories.getValue(it).position.value }, { it }))
}

/** Live items of one category in order (position, then id). An unknown or deleted category has none: an empty list. */
fun itemsOf(s: ListState, categoryId: String): List<String> = s.items
    .filter { (id, item) -> id !in s.deletedItems && item.categoryId.value == categoryId }
    .keys
    .sortedWith(compareBy<String>({ s.items.getValue(it).position.value }, { it }))

/** The page's groups: visible categories in order, then one nameless group per unknown category id. */
fun groups(s: ListState): List<Group> {
    val known = visibleCategories(s).map { Group(it, s.categories.getValue(it).name.value, itemsOf(s, it)) }
    val unknown = s.items
        .filter { (id, item) -> id !in s.deletedItems && item.categoryId.value !in s.categories }
        .values.map { it.categoryId.value }.toSet().sorted()
    return known + unknown.map { Group(it, null, itemsOf(s, it)) }
}

// ---- edits: one phone (member key [key]) changes one thing; each returns a new state or a refusal

fun renameList(s: ListState, key: String, name: String): Outcome =
    edit(s, key) { x, st -> x.copy(name = x.name.setTo(safeText(name), st)) }

fun setCreatorName(s: ListState, key: String, name: String?): Outcome =
    edit(s, key) { x, st -> x.copy(creatorName = x.creatorName.setTo(name?.let(::safeText), st)) }

/** [id] must be new: check it against every known id, live and deleted, before calling. */
fun addCategory(s: ListState, key: String, id: String, name: String): Outcome = edit(s, key) { x, st ->
    require(id !in x.categories) { "category id in use" }
    val end = visibleCategories(x).size
    x.copy(categories = x.categories + (id to CategoryRecord(Field(st, safeText(name)), Field(st, ""), Field(st, false))))
        .placeCategory(id, end, st)
}

fun renameCategory(s: ListState, key: String, id: String, name: String): Outcome =
    edit(s, key, catRef(s, id)) { x, st -> x.updateCategory(id) { it.copy(name = it.name.setTo(safeText(name), st)) } }

/** [index] counts the visible categories, this one excluded. */
fun moveCategory(s: ListState, key: String, id: String, index: Int): Outcome =
    edit(s, key, catRef(s, id)) { x, st -> x.placeCategory(id, index, st) }

/**
 * A new item starts as "to buy", at the end of its category. [id] must be new, as for [addCategory].
 * A category that is flagged deleted comes back with this item (it is shown while a live item points to it).
 */
fun addItem(s: ListState, key: String, id: String, categoryId: String, name: String): Outcome =
    edit(s, key, catRef(s, categoryId)) { x, st ->
        require(id !in x.items && id !in x.deletedItems) { "item id in use" }
        val item = ItemRecord(
            name = Field(st, safeText(name)), unit = Field(st, null), toBuy = Field(st, true), buyQty = Field(st, null),
            categoryId = Field(st, categoryId), position = Field(st, ""), tallies = emptyMap(), count = null,
        )
        x.copy(items = x.items + (id to item)).placeItem(id, categoryId, itemsOf(x, categoryId).size, st)
    }

fun renameItem(s: ListState, key: String, id: String, name: String): Outcome =
    edit(s, key, itemRef(s, id)) { x, st -> x.updateItem(id) { it.copy(name = it.name.setTo(safeText(name), st)) } }

fun setUnit(s: ListState, key: String, id: String, unit: String?): Outcome =
    edit(s, key, itemRef(s, id)) { x, st -> x.updateItem(id) { it.copy(unit = it.unit.setTo(unit?.let(::safeText), st)) } }

fun setBuyQty(s: ListState, key: String, id: String, qty: Long?): Outcome {
    require(qty == null || qty >= 0) { "negative buy number" }
    return edit(s, key, itemRef(s, id) ?: numberRef(qty ?: 0L)) { x, st ->
        x.updateItem(id) { it.copy(buyQty = it.buyQty.setTo(qty, st)) }
    }
}

/** Inventory on: the answer [bought] is added to stock, and a negative true total is first written as 0. Off: only "to buy" changes. */
fun tick(s: ListState, key: String, id: String, inventoryOn: Boolean, bought: Long): Outcome {
    require(bought >= 0) { "negative bought" }
    return edit(s, key, itemRef(s, id) ?: numberRef(bought)) { x, st -> x.tickItem(id, key, inventoryOn, bought, st) }
}

/**
 * The items this phone showed ([bought]: item id to the number bought) that are still to buy in the fresh state get
 * the same change as [tick]; an item another phone added meanwhile is not in the map and stays to buy.
 */
fun tickAll(s: ListState, key: String, inventoryOn: Boolean, bought: Map<String, Long>): Outcome {
    require(bought.values.all { it >= 0 }) { "negative bought" }
    val refusal = bought.filterKeys { it in s.items }.values.firstNotNullOfOrNull(::numberRef)
    return edit(s, key, refusal) { x, st ->
        bought.keys.filter { it in x.items && x.items.getValue(it).toBuy.value }
            .fold(x) { y, id -> y.tickItem(id, key, inventoryOn, bought.getValue(id), st) }
    }
}

/** Stock is not changed. */
fun untick(s: ListState, key: String, id: String): Outcome =
    edit(s, key, itemRef(s, id)) { x, st -> x.updateItem(id) { it.copy(toBuy = it.toBuy.setTo(true, st)) } }

/**
 * Takes back a mistaken tick: the item is to buy again and [bought] comes off the stock, at most what is there, so a
 * true total never goes below 0 by this call. Already to buy means the tick was undone: nothing changes.
 * A typed count already holds the ticks it saw, so only the part it did not see is taken back.
 */
fun undoTick(s: ListState, key: String, id: String, bought: Long): Outcome {
    require(bought >= 0) { "negative bought" }
    return edit(s, key, itemRef(s, id) ?: numberRef(bought)) { x, st ->
        val item = x.items.getValue(id)
        if (item.toBuy.value) x
        else {
            val unseen = ((item.tallies[key]?.added ?: 0L) - (item.count?.seen?.get(key)?.added ?: 0L)).coerceAtLeast(0)
            val take = minOf(bought, unseen, stock(x, id).total.coerceAtLeast(0))
            val taken = if (take > 0) x.tally(id, key) { it.copy(used = it.used + take) } else x
            taken.updateItem(id) { it.copy(toBuy = it.toBuy.setTo(true, st)) }
        }
    }
}

/** Stock is not changed. Gone items are skipped; an item that is already to buy keeps its stamp. */
fun untickAll(s: ListState, key: String, shown: Collection<String>): Outcome =
    edit(s, key) { x, st -> shown.fold(x) { y, id -> y.updateItem(id) { it.copy(toBuy = it.toBuy.setTo(true, st)) } } }

fun plus(s: ListState, key: String, id: String): Outcome =
    edit(s, key, itemRef(s, id)) { x, _ -> x.tally(id, key) { it.copy(added = it.added + 1) } }

/** Only while the shown stock is above 0. */
fun minus(s: ListState, key: String, id: String): Outcome = edit(s, key, itemRef(s, id)) { x, _ ->
    if (stock(x, id).shown > 0) x.tally(id, key) { it.copy(used = it.used + 1) } else x
}

/** A correction: a count record with [n] and every tally seen now. Nothing is written when the true total already is [n]. */
fun typeStock(s: ListState, key: String, id: String, n: Long): Outcome {
    require(n >= 0) { "negative stock" }
    return edit(s, key, itemRef(s, id) ?: numberRef(n)) { x, st ->
        if (stock(x, id).total == n) x else x.writeCount(id, n, st)
    }
}

/** [index] counts the live items of the item's category, this one excluded. */
fun moveItem(s: ListState, key: String, id: String, index: Int): Outcome =
    edit(s, key, itemRef(s, id)) { x, st ->
        x.placeItem(id, x.items.getValue(id).categoryId.value, index, st)
    }

fun changeCategory(s: ListState, key: String, id: String, categoryId: String): Outcome =
    edit(s, key, itemRef(s, id) ?: catRef(s, categoryId)) { x, st ->
        if (x.items.getValue(id).categoryId.value == categoryId) x
        else x.placeItem(id, categoryId, itemsOf(x, categoryId).size, st)
    }

/** Marks the item deleted for every member, whatever the others changed. */
fun deleteItem(s: ListState, key: String, id: String): Outcome =
    edit(s, key, itemRef(s, id)) { x, _ ->
        x.copy(items = x.items - id, deletedItems = x.deletedItems + id)
    }

/**
 * "Delete the items too": the items this phone showed ([shown]) are marked, those that still exist; an item another
 * phone added meanwhile stays. The category keeps its record with the deleted flag.
 */
fun deleteCategoryWithItems(s: ListState, key: String, id: String, shown: List<String>): Outcome =
    edit(s, key, catRef(s, id)) { x, st ->
        val gone = shown.filter { it in x.items }
        x.copy(items = x.items - gone, deletedItems = x.deletedItems + gone)
            .updateCategory(id) { it.copy(deleted = it.deleted.setTo(true, st)) }
    }

/**
 * "Move the items": each shown item that still exists and is still in this category goes to the end of [target],
 * in the shown order; then the category is flagged deleted.
 * A target that is not visible any more (deleted by another phone) is refused with CATEGORY_GONE.
 */
fun deleteCategoryMovingItems(s: ListState, key: String, id: String, target: String, shown: List<String>): Outcome {
    require(target != id) { "target is the category itself" }
    val targetGone = if (target in visibleCategories(s)) null else Refusal.CATEGORY_GONE
    return edit(s, key, catRef(s, id) ?: targetGone) { x, st ->
        val here = itemsOf(x, id).toSet()
        var y = x
        for (item in shown.filter { it in here }) y = y.placeItem(item, target, itemsOf(y, target).size, st)
        y.updateCategory(id) { it.copy(deleted = it.deleted.setTo(true, st)) }
    }
}

/** The values are checked with the codec's rules: a value the codec refuses would make every other phone ignore this one. */
fun addInvitation(s: ListState, key: String, invitation: Invitation): Outcome {
    require(Ids.isId(invitation.id)) { "invitation id" }
    require(isToken(invitation.secret)) { "invitation secret" }
    require(invitation.created in 0..MAX_COUNTER) { "invitation time" }
    return edit(s, key) { x, _ ->
        if (invitation.id in x.invitations) x else x.copy(invitations = x.invitations + (invitation.id to invitation))
    }
}

fun closeInvitation(s: ListState, key: String, id: String): Outcome = edit(s, key) { x, _ ->
    val invitation = x.invitations[id]
    if (invitation == null || invitation.closed) x
    else x.copy(invitations = x.invitations + (id to invitation.copy(closed = true)))
}

fun addRelay(s: ListState, key: String, host: String): Outcome {
    require(isRelayHost(host)) { "relay host" }
    val full = host !in s.relays && s.relays.size >= MAX_RELAYS
    return edit(s, key, if (full) Refusal.RELAY_LIMIT else null) { x, _ -> x.copy(relays = x.relays + host) }
}

/** A plain set union. Members are counted against the real roster when they are checked. */
fun addAdd(s: ListState, key: String, add: AddRecord): Outcome {
    require(isHex(add.member, 64) && isHex(add.approver, 64) && isHex(add.signature, 128)) { "add record keys" }
    require(Ids.isId(add.invitation)) { "add record invitation" }
    // refused, not replaced: the approver has signed this exact name
    require(safeText(add.name) == add.name) { "add record name" }
    return edit(s, key) { x, _ -> x.copy(adds = x.adds + add) }
}

// ---- helpers

/** Text from a person: each lone surrogate becomes U+FFFD (it cannot be encoded or stored). Nothing else changes. */
internal fun safeText(text: String): String {
    val out = StringBuilder(text.length)
    var i = 0
    while (i < text.length) {
        val c = text[i]
        if (c.isHighSurrogate() && i + 1 < text.length && text[i + 1].isLowSurrogate()) {
            out.append(c).append(text[i + 1])
            i += 2
        } else {
            out.append(if (c.isSurrogate()) '\uFFFD' else c)
            i++
        }
    }
    return out.toString()
}

/** Refusal for an item that is not live here, or null. */
private fun itemRef(s: ListState, id: String): Refusal? = if (id in s.items) null else Refusal.ITEM_GONE

/** Refusal for a category this state does not know, or null. A deleted category is known: adding an item revives it. */
private fun catRef(s: ListState, id: String): Refusal? = if (id in s.categories) null else Refusal.CATEGORY_GONE

/** Refusal for a number above 2^53 that an edit would write, or null. */
private fun numberRef(n: Long): Refusal? = if (n > MAX_COUNTER) Refusal.NUMBER_LIMIT else null

/**
 * Runs one change. Refused at the counter limit, when [refusal] is set, or when the result would hold a
 * number above 2^53. Otherwise the change gets the counter hi + 1 and the phone's key; a change that writes
 * nothing returns the same state.
 */
private fun edit(s: ListState, key: String, refusal: Refusal? = null, change: (ListState, Stamp) -> ListState): Outcome {
    require(key.length == 64 && key.all { it in '0'..'9' || it in 'a'..'f' }) { "member key" }
    if (s.hi >= MAX_COUNTER) return Outcome.Refused(Refusal.COUNTER_LIMIT)
    if (refusal != null) return Outcome.Refused(refusal)
    val counter = Math.addExact(s.hi, 1L)
    val next = change(s, Stamp(counter, key))
    if (next.numberAboveLimit()) return Outcome.Refused(Refusal.NUMBER_LIMIT)
    return Outcome.Done(if (next == s) s else next.copy(hi = counter))
}

private fun ListState.numberAboveLimit(): Boolean = items.values.any { item ->
    (item.buyQty.value ?: 0L) > MAX_COUNTER ||
        (item.count?.value ?: 0L) > MAX_COUNTER ||
        item.tallies.values.any { it.added > MAX_COUNTER || it.used > MAX_COUNTER }
}

private fun <T> Field<T>.setTo(value: T, stamp: Stamp): Field<T> = if (this.value == value) this else Field(stamp, value)

private fun ListState.updateItem(id: String, change: (ItemRecord) -> ItemRecord): ListState {
    val item = items[id] ?: return this
    val next = change(item)
    return if (next == item) this else copy(items = items + (id to next))
}

private fun ListState.updateCategory(id: String, change: (CategoryRecord) -> CategoryRecord): ListState {
    val category = categories[id] ?: return this
    val next = change(category)
    return if (next == category) this else copy(categories = categories + (id to next))
}

private fun ListState.tally(id: String, member: String, change: (Tally) -> Tally): ListState =
    updateItem(id) { it.copy(tallies = it.tallies + (member to change(it.tallies[member] ?: Tally(0, 0)))) }

/** One item ticked by [key] under [stamp]: with inventory on, [bought] is added first writing a negative total as 0. */
private fun ListState.tickItem(id: String, key: String, inventoryOn: Boolean, bought: Long, stamp: Stamp): ListState {
    if (!inventoryOn) return updateItem(id) { it.copy(toBuy = it.toBuy.setTo(false, stamp)) }
    var y = this
    if (stock(this, id).total < 0) y = y.writeCount(id, 0, stamp)
    return y.tally(id, key) { it.copy(added = it.added + bought) }
        .updateItem(id) { it.copy(toBuy = it.toBuy.setTo(false, stamp)) }
}

/** A count record with [value] and every tally seen now. */
private fun ListState.writeCount(id: String, value: Long, stamp: Stamp): ListState =
    updateItem(id) { it.copy(count = CountRecord(stamp, value, it.tallies)) }

/** One key between two neighbours, or null when the group must be re-spread: equal neighbours (two phones inserted at once), or a key too long. */
private fun tightKey(lo: String?, hi: String?): String? =
    if (lo != null && lo == hi) null else Positions.between(lo, hi).takeIf { it.length <= Positions.MAX_LENGTH }

/** Puts the item at [index] among the live items of [categoryId] (itself excluded). Re-spreads the category when the key gets too long. */
private fun ListState.placeItem(id: String, categoryId: String, index: Int, stamp: Stamp): ListState {
    val others = itemsOf(this, categoryId).filter { it != id }
    val at = index.coerceIn(0, others.size)
    val p = tightKey(
        others.getOrNull(at - 1)?.let { items.getValue(it).position.value },
        others.getOrNull(at)?.let { items.getValue(it).position.value },
    )
    val order = if (p != null) listOf(id) else others.take(at) + id + others.drop(at)
    val keys = if (p != null) listOf(p) else Positions.spread(order.size)
    var out = this
    order.forEachIndexed { i, itemId ->
        out = out.updateItem(itemId) {
            it.copy(categoryId = it.categoryId.setTo(categoryId, stamp), position = it.position.setTo(keys[i], stamp))
        }
    }
    return out
}

/** Same as [placeItem], for the visible categories. */
private fun ListState.placeCategory(id: String, index: Int, stamp: Stamp): ListState {
    val others = visibleCategories(this).filter { it != id }
    val at = index.coerceIn(0, others.size)
    val p = tightKey(
        others.getOrNull(at - 1)?.let { categories.getValue(it).position.value },
        others.getOrNull(at)?.let { categories.getValue(it).position.value },
    )
    val order = if (p != null) listOf(id) else others.take(at) + id + others.drop(at)
    val keys = if (p != null) listOf(p) else Positions.spread(order.size)
    var out = this
    order.forEachIndexed { i, categoryId ->
        out = out.updateCategory(categoryId) { it.copy(position = it.position.setTo(keys[i], stamp)) }
    }
    return out
}
