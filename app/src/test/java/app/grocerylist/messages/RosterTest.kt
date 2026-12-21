package app.grocerylist.messages

import app.grocerylist.crypto.Derive
import app.grocerylist.shared.AddRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Random

@RunWith(RobolectricTestRunner::class)
class RosterTest {
    private val alice = Fixture.key(1)
    private val listId = Fixture.listId(alice)
    private val creator = Fixture.hex(alice)

    private fun add(approver: app.grocerylist.crypto.KeyPair, member: app.grocerylist.crypto.KeyPair, name: String, inv: Int, epoch: Long = 0, lid: ByteArray = listId): AddRecord {
        val sig = Derive.addSignature(approver.secret, lid, epoch, member.publicKey, Fixture.inv(inv), name, Fixture.rnd(inv.toLong()))
        return AddRecord(Fixture.hex(member), name, Fixture.hex(approver), app.grocerylist.crypto.Hex.encode(sig), Fixture.inv(inv))
    }

    @Test
    fun creatorAloneAndSignedAdds() {
        val bob = Fixture.key(2)
        val carol = Fixture.key(3)
        val dan = Fixture.key(4)
        val r = Roster.compute(
            listId, 0, creator, "Ana", null,
            listOf(add(alice, bob, "Bob", 1), add(bob, carol, "Carol", 2), add(carol, dan, "Dan", 3)),
        )
        assertEquals(setOf(creator, Fixture.hex(bob), Fixture.hex(carol), Fixture.hex(dan)), r.members.keys)
        assertEquals(Fixture.hex(bob), r.members[Fixture.hex(carol)]!!.addedBy)
        assertEquals("Dan", r.members[Fixture.hex(dan)]!!.name)
        assertEquals(listOf(Fixture.hex(alice), Fixture.hex(bob), Fixture.hex(carol)), Roster.chainTo(r, Fixture.hex(dan))!!.map { it.approver })
        assertEquals(setOf(Fixture.hex(carol), Fixture.hex(dan)), Roster.addedBelow(r, Fixture.hex(bob)))
        assertTrue(r.pending.isEmpty())
    }

    @Test
    fun addWithAnUnknownApproverIsPendingThenAdmitted() {
        val bob = Fixture.key(2)
        val carol = Fixture.key(3)
        val early = add(carol, Fixture.key(4), "Dan", 1)
        val first = Roster.compute(listId, 0, creator, null, null, listOf(early))
        assertEquals(listOf(early), first.pending)
        assertFalse(first.members.containsKey(Fixture.hex(Fixture.key(4))))
        val later = Roster.compute(listId, 0, creator, null, null, listOf(early, add(alice, carol, "Carol", 2), add(alice, bob, "Bob", 3)))
        assertTrue(later.pending.isEmpty())
        assertTrue(later.members.containsKey(Fixture.hex(Fixture.key(4))))
    }

    @Test
    fun badSignatureOtherListOtherEpochAreIgnored() {
        val bob = Fixture.key(2)
        val good = add(alice, bob, "Bob", 1)
        val other = add(alice, Fixture.key(5), "X", 2, lid = Fixture.listId(Fixture.key(9)))
        val oldEpoch = add(alice, Fixture.key(6), "Y", 3, epoch = 1)
        val forged = good.copy(name = "Bobby")
        assertFalse(Roster.validAdd(other, listId, 0))
        assertFalse(Roster.validAdd(oldEpoch, listId, 0))
        assertFalse(Roster.validAdd(forged, listId, 0))
        val r = Roster.compute(listId, 0, creator, null, null, listOf(good, other, oldEpoch, forged))
        assertEquals(setOf(creator, Fixture.hex(bob)), r.members.keys)
        assertEquals("Bob", r.members[Fixture.hex(bob)]!!.name)
    }

    @Test
    fun aRemovedApproverCannotAdd() {
        val bob = Fixture.key(2)
        val base = listOf(Roster.Member(creator, "Ana", null))
        // Bob is not in the base at epoch 1, so his add is pending, not a member
        val r = Roster.compute(listId, 1, creator, null, base, listOf(add(bob, Fixture.key(3), "Carol", 1, epoch = 1)))
        assertEquals(setOf(creator), r.members.keys)
        assertEquals(1, r.pending.size)
    }

    @Test
    fun anAddWithABadNameDoesNotCount() {
        // signed correctly, but the name breaks the rule for people's names (B2.6): every phone ignores it alike
        val bob = Fixture.key(2)
        for (bad in listOf("a".repeat(41), " Bob", "Bob\u0007", "")) {
            val a = add(alice, bob, bad, 1)
            assertFalse(bad, Roster.validAdd(a, listId, 0))
            assertEquals(bad, setOf(creator), Roster.compute(listId, 0, creator, null, null, listOf(a)).members.keys)
        }
        assertTrue(Roster.validAdd(add(alice, bob, "a".repeat(40), 2), listId, 0))
    }

    @Test
    fun orderDoesNotMatter() {
        val people = (2..7).map { Fixture.key(it) }
        val adds = people.mapIndexed { i, p -> add(if (i == 0) alice else people[(i - 1) / 2], p, "p$i", i + 1) }
        val a = Roster.compute(listId, 0, creator, null, null, adds)
        val b = Roster.compute(listId, 0, creator, null, null, adds.shuffled(Random(4)))
        assertEquals(a.members, b.members)
        assertEquals(a.winners, b.winners)
    }

    @Test
    fun cyclesEnd() {
        // creator -> b; b -> x; x -> b (a second add for b, from a deeper person): b keeps the creator's add
        val r = Roster.resolve(
            "c", null, null,
            listOf(fake("c", "b", 1), fake("b", "x", 2), fake("x", "b", 3)),
        )
        assertEquals(setOf("c", "b", "x"), r.members.keys)
        assertEquals("c", r.winners["b"]!!.approver)
        assertEquals("b", r.winners["x"]!!.approver)
    }

    @Test
    fun twoAddsForOnePersonHaveOneWinner() {
        // Two candidates at the same depth: the smaller approver key wins, whatever the order.
        val x = fake("a1", "m", 1)
        val y = fake("b1", "m", 2, name = "Other")
        val base = listOf(
            Roster.Member("c", null, null), Roster.Member("a1", "A", "c"), Roster.Member("b1", "B", "c"),
        )
        val r1 = Roster.resolve("c", null, base, listOf(x, y))
        val r2 = Roster.resolve("c", null, base, listOf(y, x))
        assertEquals(r1.winners, r2.winners)
        assertEquals("a1", r1.winners["m"]!!.approver)
        assertEquals(setOf("c", "a1", "b1", "m"), r1.members.keys)
    }

    @Test
    fun removalWithAndWithoutKeeping() {
        // creator -> Bob -> Carol -> Dan ; creator -> Eve
        val adds = listOf(fake("c", "b", 1), fake("b", "k", 2), fake("k", "d", 3), fake("c", "e", 4))
        val r = Roster.resolve("c", null, null, adds)
        assertEquals(setOf("c", "b", "k", "d", "e"), r.members.keys)
        assertEquals(setOf("k", "d"), Roster.addedBelow(r, "b"))
        assertEquals(setOf("c", "e"), Roster.afterRemoval(r, "b", keepAddedBy = false)!!.map { it.key }.toSet())
        assertEquals(setOf("c", "e", "k", "d"), Roster.afterRemoval(r, "b", keepAddedBy = true)!!.map { it.key }.toSet())
        assertNull(Roster.afterRemoval(r, "c", keepAddedBy = true))
        assertNull(Roster.afterRemoval(r, "zz", keepAddedBy = true))
    }

    /** A signature-free add, for the graph rule only. */
    private fun fake(approver: String, member: String, n: Int, name: String = "n$member"): AddRecord =
        AddRecord(member, name, approver, "sig$n", Fixture.inv(n))

    @Test
    fun randomGraphsMatchASecondImplementation() {
        val rnd = Random(2026)
        repeat(500) { run ->
            val pool = (0 until 3 + rnd.nextInt(9)).map { "p%02d".format(it) }
            val creatorId = "c00"
            val adds = (0 until 1 + rnd.nextInt(14)).map {
                val m = pool[rnd.nextInt(pool.size)]
                val a = if (rnd.nextInt(10) == 0) "x99" else if (rnd.nextInt(6) == 0) creatorId else pool[rnd.nextInt(pool.size)]
                AddRecord(m.padEnd(64, '0'), "n$it", a.padEnd(64, '0'), "s$it".padEnd(128, '0'), Fixture.inv(it % 8 + 1))
            }
            val shuffled = adds.shuffled(Random(run.toLong()))
            val r = Roster.resolve(creatorId.padEnd(64, '0'), null, null, shuffled)
            val expected = reference(creatorId.padEnd(64, '0'), adds)
            val got = r.members.values.associate { it.key to Pair(it.addedBy, it.name) }
            assertEquals("run $run", expected.members, got)
            assertEquals("run $run", expected.pending, r.pending.map { it.member + "|" + it.approver + "|" + it.invitation + "|" + it.name }.toSet())
        }
    }

    private class Ref(val members: Map<String, Pair<String?, String?>>, val pending: Set<String>)

    /** Second implementation: depth by relaxation, winner by the same key among approvers one depth up. */
    private fun reference(creator: String, adds: List<AddRecord>): Ref {
        val depth = HashMap<String, Int>().apply { put(creator, 0) }
        val winner = HashMap<String, AddRecord>()
        var changed = true
        while (changed) {
            changed = false
            for (a in adds) {
                val da = depth[a.approver] ?: continue
                if (depth.containsKey(a.member)) continue
                val w = winner[a.member]
                if (w == null || (depth[w.approver]!! == da && key(a) < key(w))) winner[a.member] = a
            }
            // set depths for members found by this round
            for ((m, w) in winner) {
                val d = (depth[w.approver] ?: continue) + 1
                if (!depth.containsKey(m)) { depth[m] = d; changed = true }
            }
        }
        val members = HashMap<String, Pair<String?, String?>>()
        members[creator] = Pair(null, null)
        for ((m, w) in winner) if (depth.containsKey(m)) members[m] = Pair(w.approver, w.name)
        val pending = adds.filter { !members.containsKey(it.member) && !members.containsKey(it.approver) }
            .map { it.member + "|" + it.approver + "|" + it.invitation + "|" + it.name }.toSet()
        return Ref(members, pending)
    }

    private fun key(a: AddRecord) = listOf(a.approver, a.invitation, a.signature).joinToString("|")
}
