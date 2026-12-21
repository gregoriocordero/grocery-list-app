package app.grocerylist.shared

import app.grocerylist.shared.Lists.withCategory
import app.grocerylist.shared.Lists.withItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

class PositionsTest {
    private fun ok(key: String) = key.isNotEmpty() && key.all { it in 'a'..'z' } && !key.endsWith("a")

    @Test
    fun firstKeyAndKeysAtTheEnds() {
        assertEquals("n", Positions.between(null, null))
        val before = Positions.between(null, "n")
        assertTrue(before < "n" && ok(before))
        val after = Positions.between("n", null)
        assertTrue(after > "n" && ok(after))
        assertEquals("an", Positions.between(null, "b"))  // the lowest key that is not "a"-ending
    }

    @Test
    fun randomPairsGiveKeysStrictlyBetweenAndNeverEndInA() {
        val rng = Random(3)
        var keys = listOf(Positions.between(null, null))
        repeat(20_000) {
            // a neighbour pair from the keys made so far, or an end
            val i = rng.nextInt(keys.size + 1)
            val lo = keys.getOrNull(i - 1)
            val hi = keys.getOrNull(i)
            val p = Positions.between(lo, hi)
            assertTrue("$lo < $p < $hi", (lo == null || lo < p) && (hi == null || p < hi) && ok(p))
            keys = keys.toMutableList().apply { add(i, p) }.takeLast(300)  // keep the test quick
        }
    }

    @Test
    fun spreadIsOrderedOfOneLengthAndNeverEndsInA() {
        for (n in listOf(0, 1, 2, 25, 26, 27, 100, 675, 2000)) {
            val keys = Positions.spread(n)
            assertEquals(n, keys.size)
            assertEquals(n, keys.toSet().size)
            assertEquals(keys.sorted(), keys)
            assertTrue(keys.all { ok(it) && it.length == keys.first().length })
        }
    }

    /** The live ids of [cat] in order, from the stored positions (not through groups()). */
    private fun inOrder(s: ListState, cat: String): List<String> = s.items
        .filter { (id, it) -> id !in s.deletedItems && it.categoryId.value == cat }
        .entries.sortedWith(compareBy({ it.value.position.value }, { it.key })).map { it.key }

    /** Ten lists of three hundred random inserts each (3,000 in all), three categories per list. */
    @Test
    fun threeThousandRandomInsertsKeepStrictOrderInEachCategory() {
        val rng = Random(11)
        var respreads = 0
        var longest = 0
        var inserts = 0
        repeat(10) { list ->
            val cats = listOf("CAT0000${list}1", "CAT0000${list}2", "CAT0000${list}3")
            var s = Lists.empty()
            for (c in cats) s = s.withCategory(Lists.ALICE, c, "Shelf $c")
            val orders = cats.associateWith { ArrayList<String>() }   // the ids in the order the page shows them
            repeat(300) { n ->
                val cat = cats[rng.nextInt(cats.size)]
                val id = "IT%03d%03d".format(list, n)
                val order = orders.getValue(cat)
                // half the inserts go to the top: repeated inserts at one place are what re-spread a category
                val at = if (rng.nextBoolean()) 0 else rng.nextInt(order.size + 1)
                val positionsBefore = inOrder(s, cat).map { s.items.getValue(it).position.value }
                s = s.withItem(Lists.ALICE, id, cat, "Item $n")
                s = Lists.done(moveItem(s, Lists.ALICE, id, at))
                order.add(at, id)
                val after = inOrder(s, cat).map { s.items.getValue(it).position.value }
                if (after.zip(positionsBefore).count { (a, b) -> a != b } > 1) respreads++
                longest = maxOf(longest, after.maxOf { it.length })
                inserts++
            }
            for (c in cats) {
                assertEquals(orders.getValue(c), inOrder(s, c))
                val positions = inOrder(s, c).map { s.items.getValue(it).position.value }
                assertTrue("strict order in $c", positions.zipWithNext().all { (a, b) -> a < b })
            }
        }
        assertEquals(3_000, inserts)
        assertTrue("re-spread happened", respreads > 0)
        assertTrue("keys stay at most ${Positions.MAX_LENGTH} long", longest <= Positions.MAX_LENGTH)
    }

    @Test
    fun repeatedInsertsAtTheSamePlaceRespreadAndKeepOrder() {
        var s = Lists.empty().withCategory(Lists.ALICE, "CAT00001", "Shelf")
        val ids = (1..300).map { "IT%06d".format(it) }
        ids.forEach { s = s.withItem(Lists.ALICE, it, "CAT00001", "x") }
        // each new item goes to the top: the key before the first keeps getting longer
        val inserted = (1..200).map { "TOP%05d".format(it) }
        var respreads = 0
        for (id in inserted) {
            s = s.withItem(Lists.ALICE, id, "CAT00001", "top")
            val before = s.items.mapValues { it.value.position.value }
            s = Lists.done(moveItem(s, Lists.ALICE, id, 0))
            if (s.items.count { (k, v) -> before[k] != null && before[k] != v.position.value } > 1) respreads++
        }
        assertTrue("re-spread at least once", respreads > 0)
        assertEquals(inserted.reversed() + ids, itemsOf(s, "CAT00001"))
        assertFalse(s.items.values.any { it.position.value.length > Positions.MAX_LENGTH })
    }

    /** Two neighbours with one key (two phones inserted at one place): the moved item still lands at the index. */
    @Test
    fun equalNeighboursRespreadSoTheMovedItemLandsAtTheIndex() {
        var s = Lists.empty().withCategory(Lists.ALICE, "CAT00001", "Shelf")
        for (id in listOf("IT000001", "IT000002", "IT000003")) s = s.withItem(Lists.ALICE, id, "CAT00001", id)
        val tied = Field(Stamp(900, Lists.ZERO), "n")
        s = s.copy(items = s.items + listOf("IT000001", "IT000002").associateWith { s.items.getValue(it).copy(position = tied) })
        s = Lists.done(moveItem(s, Lists.ALICE, "IT000003", 1))
        assertEquals(listOf("IT000001", "IT000003", "IT000002"), itemsOf(s, "CAT00001"))
    }

    @Test
    fun equalNeighbourCategoriesRespreadSoTheMovedCategoryLandsAtTheIndex() {
        var s = Lists.empty()
        for (c in listOf("CAT00001", "CAT00002", "CAT00003")) s = s.withCategory(Lists.ALICE, c, c)
        val tied = Field(Stamp(900, Lists.ZERO), "n")
        s = s.copy(categories = s.categories + listOf("CAT00001", "CAT00002").associateWith { s.categories.getValue(it).copy(position = tied) })
        s = Lists.done(moveCategory(s, Lists.ALICE, "CAT00003", 1))
        assertEquals(listOf("CAT00001", "CAT00003", "CAT00002"), visibleCategories(s))
    }

    private fun itemsOf(s: ListState, cat: String) = groups(s).first { it.categoryId == cat }.items
}
