package app.grocerylist.shared

import app.grocerylist.shared.Lists.withCategory
import app.grocerylist.shared.Lists.withItem
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/**
 * B9, not simulated before: "move the items, then delete the category", with concurrent adds, moves and deletes.
 * Random orders, three phones, one key each, so the stamps of one field never tie.
 */
class MoveThenDeleteTest {
    private class Write(val stamp: Stamp, val category: String)

    @Test
    fun moveThenDeleteCategoryKeepsEveryRuleOfB9() {
        var moves = 0
        var deletesMoving = 0
        for (seed in 1L..300L) {
            val rng = Random(seed)
            val keys = List(3) { RandomEdits.key(rng) }
            val phones = keys.map { RandomEdits.Phone(it, tallies = true, inventoryOn = true) }
            // one shared start: three categories and nine items
            var start = Lists.empty()
            val cats = listOf("CAT00001", "CAT00002", "CAT00003")
            for (c in cats) start = start.withCategory(keys[0], c, "Shelf $c")
            for (n in 1..9) start = start.withItem(keys[0], "APP0000$n", cats[n % 3], "Item $n")
            val states = MutableList(3) { start }
            val writes = HashMap<String, MutableList<Write>>()
            for (n in 1..9) writes.getOrPut("APP0000$n") { mutableListOf() } += Write(start.items.getValue("APP0000$n").categoryId.stamp, start.items.getValue("APP0000$n").categoryId.value)
            val pool = mutableListOf<ListState>()
            repeat(80 + rng.nextInt(80)) {
                val r = rng.nextInt(3)
                val before = states[r]
                val items = before.items.keys.sorted()
                val visible = visibleCategories(before)
                val op: Outcome = when (rng.nextInt(10)) {
                    0 -> { pool += before; Outcome.Done(before) }
                    1 -> { if (pool.isNotEmpty()) states[r] = merge(before, pool[rng.nextInt(pool.size)]); Outcome.Done(states[r]) }
                    2, 3 -> if (visible.isNotEmpty()) {
                        val source = visible[rng.nextInt(visible.size)]
                        val target = visible.filter { it != source }.let { if (it.isEmpty()) null else it[rng.nextInt(it.size)] }
                        if (target == null) Outcome.Done(before)
                        else deleteCategoryMovingItems(before, keys[r], source, target, itemsOf(before, source)).also { if (it is Outcome.Done) deletesMoving++ }
                    } else Outcome.Done(before)
                    4 -> if (rng.nextInt(4) == 0 && visible.isNotEmpty()) visible[rng.nextInt(visible.size)].let { deleteCategoryWithItems(before, keys[r], it, itemsOf(before, it)) }
                        else Outcome.Done(before)
                    5 -> if (items.isNotEmpty()) deleteItem(before, keys[r], items[rng.nextInt(items.size)]) else Outcome.Done(before)
                    6 -> if (items.isNotEmpty() && visible.isNotEmpty()) changeCategory(before, keys[r], items[rng.nextInt(items.size)], visible[rng.nextInt(visible.size)]) else Outcome.Done(before)
                    7 -> if (items.isNotEmpty()) moveItem(before, keys[r], items[rng.nextInt(items.size)], rng.nextInt(9)) else Outcome.Done(before)
                    else -> if (visible.isNotEmpty()) addItem(before, keys[r], Ids.next(before.items.keys + before.deletedItems + before.categories.keys, rng), visible[rng.nextInt(visible.size)], "New ${rng.nextInt(99)}") else Outcome.Done(before)
                }
                if (op !is Outcome.Done || op.state == before) return@repeat
                moves++
                val after = op.state
                states[r] = after
                for ((id, item) in after.items) {
                    val old = before.items[id]
                    if (old == null) {
                        writes.getOrPut(id) { mutableListOf() } += Write(item.categoryId.stamp, item.categoryId.value)
                        continue
                    }
                    if (old.categoryId != item.categoryId) {
                        writes.getOrPut(id) { mutableListOf() } += Write(item.categoryId.stamp, item.categoryId.value)
                        // B9: the move changes only the category and the position of the moved item
                        assertEquals("seed $seed: name kept", old.name, item.name)
                        assertEquals("seed $seed: to-buy kept", old.toBuy, item.toBuy)
                        assertEquals("seed $seed: buy number kept", old.buyQty, item.buyQty)
                        assertEquals("seed $seed: tallies kept", old.tallies, item.tallies)
                    }
                }
            }
            // final exchange: every phone gets every state, in its own order
            pool += states
            val finals = states.indices.map { r ->
                var s = states[r]
                for (snap in pool.shuffled(Random(seed + r))) s = merge(s, snap)
                s
            }
            val f = finals[0]
            for (other in finals) assertArrayEquals("seed $seed: identical bytes", ListCodec.encode(f), ListCodec.encode(other))
            // B9: the newest category write of every item wins; a moved item ends in its target unless a larger stamp moved it
            for ((id, item) in f.items) {
                val newest = writes.getValue(id).maxWithOrNull(compareBy({ it.stamp.counter }, { it.stamp.key }))!!
                assertEquals("seed $seed: $id in its newest category", newest.category, item.categoryId.value)
                assertTrue("seed $seed: $id points to a visible category", item.categoryId.value in visibleCategories(f))
            }
            // deleted items are not back; every live item is shown under its category
            for (id in writes.keys) if (id !in f.items) assertTrue("seed $seed: $id deleted", id in f.deletedItems)
            for (id in f.items.keys) assertTrue("seed $seed: $id is shown", groups(f).any { id in it.items })
        }
        println("MoveThenDeleteTest: seeds=300 edits=$moves moveAndDeleteDone=$deletesMoving")
    }
}
