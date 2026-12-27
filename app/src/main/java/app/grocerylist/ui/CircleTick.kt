package app.grocerylist.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshots.SnapshotStateMap
import app.grocerylist.data.EditResult
import app.grocerylist.data.Lists
import app.grocerylist.shared.Outcome
import app.grocerylist.shared.tick
import app.grocerylist.shared.undoTick
import app.grocerylist.shared.untick

/**
 * What the tick circles added to the stock during one visit, by "list/item": "number added/stamp of that tick".
 * The visit ends on the way to another page; the List page and its search are one visit. On the Lists page, whose
 * circles are in the search only, it also ends when the search closes. Rotation keeps it.
 */
@Composable
internal fun rememberTickMemory(): SnapshotStateMap<String, String> =
    rememberSaveable(saver = TypedBoughtSaver) { mutableStateMapOf() }

/**
 * The tick circle's edit, decided from the fresh state so that a second tap changes nothing. [number]: the number
 * bought, or null for the buy number (or 1). Untick takes the number back only while the item still has the very
 * tick that [memory] holds: not one from Tick all, another phone or an earlier visit.
 */
internal suspend fun Lists.tickByCircle(
    listId: String,
    itemId: String,
    bought: Boolean,
    inventoryOn: Boolean,
    memory: SnapshotStateMap<String, String>,
    number: Long? = null,
): EditResult {
    val name = "$listId/$itemId"
    val was = memory[name]
    // Holds the place: a visit that ends before the edit does takes it away, and then nothing is remembered.
    if (bought && inventoryOn && was == null) memory[name] = ""
    var added: Long? = null
    val result = edit(listId) { x, key ->
        added = null
        val item = x.items[itemId]
        when {
            item == null || item.toBuy.value != bought -> Outcome.Done(x)
            bought -> {
                val n = if (inventoryOn) number ?: item.buyQty.value ?: 1L else 0L
                if (inventoryOn) added = n
                tick(x, key, itemId, inventoryOn, n)
            }
            inventoryOn && !was.isNullOrEmpty() && was.substringAfter('/') == item.toBuy.stamp.toString() ->
                undoTick(x, key, itemId, was.substringBefore('/').toLong())
            else -> untick(x, key, itemId)
        }
    }
    if (result is EditResult.Done) {
        val n = added
        if (!bought) memory.remove(name)
        else if (n != null && name in memory) memory[name] = "$n/${result.state.items.getValue(itemId).toBuy.stamp}"
    }
    return result
}
