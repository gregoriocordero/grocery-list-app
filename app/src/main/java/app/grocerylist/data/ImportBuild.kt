package app.grocerylist.data

import app.grocerylist.shared.CountRecord
import app.grocerylist.shared.Field
import app.grocerylist.shared.Ids
import app.grocerylist.shared.ListState
import app.grocerylist.shared.Outcome
import app.grocerylist.shared.Stamp
import app.grocerylist.shared.addCategory
import app.grocerylist.shared.addItem
import app.grocerylist.shared.renameList
import app.grocerylist.shared.setBuyQty
import app.grocerylist.shared.setUnit
import app.grocerylist.shared.tick
import java.util.Random

/**
 * The state of a restored list, built with the same edits the editors use, so the limits and the order rules
 * are the same. [me] is the phone's member key; every change of the restore is by this phone. Stock is written as
 * one count record with no tallies, so the true total is exactly [ItemData.stock].
 */
internal fun importedState(id: String, me: String, data: ListData, random: Random): ListState {
    var s = ListState(
        id = id, hi = 0,
        name = Field(Stamp(0, me), ""), creatorName = Field(Stamp(0, me), null),
        categories = emptyMap(), items = emptyMap(), deletedItems = emptySet(),
        adds = emptySet(), invitations = emptyMap(), relays = emptySet(),
    )
    s = done(renameList(s, me, data.name))
    for (category in data.categories) {
        val categoryId = Ids.next(s.categories.keys + s.items.keys + s.deletedItems, random)
        s = done(addCategory(s, me, categoryId, category.name))
        for (item in category.items) {
            val itemId = Ids.next(s.categories.keys + s.items.keys + s.deletedItems, random)
            s = done(addItem(s, me, itemId, categoryId, item.name))
            item.unit?.let { s = done(setUnit(s, me, itemId, it)) }
            item.buyNumber?.let { s = done(setBuyQty(s, me, itemId, it)) }
            if (!item.toBuy) s = done(tick(s, me, itemId, inventoryOn = false, bought = 0))
            if (item.stock != 0L) s = withStock(s, itemId, me, item.stock)
        }
    }
    return s
}

private fun withStock(s: ListState, itemId: String, me: String, value: Long): ListState {
    val counter = Math.addExact(s.hi, 1L)
    val item = s.items.getValue(itemId)
    return s.copy(hi = counter, items = s.items + (itemId to item.copy(count = CountRecord(Stamp(counter, me), value, emptyMap()))))
}

private fun done(o: Outcome): ListState = when (o) {
    is Outcome.Done -> o.state
    is Outcome.Refused -> error("restore refused: ${o.reason}")
}
