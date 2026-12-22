package app.grocerylist.sync

import app.grocerylist.crypto.Derive
import app.grocerylist.crypto.Hex
import app.grocerylist.crypto.SecretKey
import app.grocerylist.data.LocalList
import app.grocerylist.messages.KeyFile
import app.grocerylist.shared.AddRecord
import app.grocerylist.shared.Outcome
import app.grocerylist.shared.addAdd
import app.grocerylist.shared.addCategory
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.random.Random

/** Removal by the creator: three phones in memory; one of them is the creator, two are members. */
@RunWith(RobolectricTestRunner::class)
class RemoveTest {
    @get:Rule val tmp = TemporaryFolder()
    private var now = 1_800_000_000L
    private var relays = FakeRelays(Random(11))
    private lateinit var c: Cluster

    private val creator get() = c.creatorPhone
    private val m1 get() = c.phones[1]
    private val m2 get() = c.phones[2]

    private fun fresh(): Cluster {
        relays = FakeRelays(Random(11))
        c = Cluster(tmp.newFolder(), Cluster.ctx(), relays, 5) { now }
        c.setUp()
        return c
    }

    private fun round(p: Phone): Sync.Outcome = runBlocking { p.sync.round(c.listId, emptyList()) }

    private fun quiet() = repeat(2) { c.phones.forEach { round(it) } }

    private fun remover(p: Phone): Remove = Remove(p.store, p.keys, p.sync, { now }, c.rnd) { p.hook(it) }

    private fun remove(member: Phone, keep: Set<String> = emptySet(), shown: Set<String>): Remove.Made = removeKey(member.hex, keep, shown)

    private fun removeKey(memberHex: String, keep: Set<String> = emptySet(), shown: Set<String>): Remove.Made = runBlocking {
        remover(creator).remove(c.listId, memberHex, keep, shown, emptyList())
    }

    private fun plan(member: Phone): RemovalPlan? = runBlocking { remover(creator).removalPlan(c.listId, member.hex) }

    /** [by] approves a person without a phone, as Welcome.approve would: the add goes into [by]'s own state. */
    private fun addBy(by: Phone, name: String, inv: String, epoch: Long = 0L): String {
        val person = c.keyOf(c.secretOf(7)).publicKey.let { Hex.encode(it) }
        return runBlocking {
            val sig = Hex.encode(Derive.addSignature(SecretKey.fromBytes(by.secret)!!, c.listId16, epoch, Hex.decode(person)!!, inv, name, c.rnd))
            val rec = AddRecord(person, name, by.hex, sig, inv)
            by.store.update(c.listId) { s -> (addAdd(s, by.hex, rec) as Outcome.Done).state }
            person
        }
    }

    private fun localOf(p: Phone): LocalList = runBlocking { p.store.local(c.listId)!! }

    private fun memberKeys(p: Phone): Set<String> = runBlocking { remover(p).members(c.listId)!!.rows.map { it.key }.toSet() }

    @Test
    fun `the members section lists everyone with added by and the limit`() {
        fresh(); quiet()
        val members = runBlocking { remover(creator).members(c.listId)!! }
        assertEquals(3, members.rows.size)
        assertEquals(8, members.limit)
        assertTrue(members.rows.first().creator)
        assertEquals(creator.hex, members.rows.first { it.key == m1.hex }.addedBy)
        assertTrue(members.rows.all { it.heardAt != null && !it.notSwitched })
    }

    @Test
    fun `a person approved in the current epoch who has not published is not counted as not switched`() {
        fresh()
        val dana = addBy(m1, "Dana", "DNA00001"); quiet()
        // The creator's round reads the roster of the state it had before the round, so Dana is in it from the next round on.
        round(creator); round(creator)
        val row = runBlocking { remover(creator).members(c.listId)!! }.rows.first { it.key == dana }
        assertNull(row.heardAt)
        assertFalse("a person who came in this epoch holds its key", row.notSwitched)
    }

    @Test
    fun `after a removal a remaining member who has not published is not switched, even when never heard from`() {
        fresh()
        assertTrue(remove(m1, shown = emptySet()) is Remove.Made.Ok)
        round(creator); round(creator)
        val row = runBlocking { remover(creator).members(c.listId)!! }.rows.first { it.key == m2.hex }
        assertTrue("m2 has not opened the app after the key change", row.notSwitched)
    }

    @Test
    fun `after a removal a person approved in the new epoch who has not published is not counted as not switched`() {
        fresh()
        assertTrue(remove(m1, shown = emptySet()) is Remove.Made.Ok)
        round(creator); round(creator)
        val eve = addBy(creator, "Eve", "EVE00001", epoch = 1L)
        round(creator); round(creator)
        val row = runBlocking { remover(creator).members(c.listId)!! }.rows.first { it.key == eve }
        assertFalse("Eve came in with the new key", row.notSwitched)
    }

    @Test
    fun `the plan lists the people a member added, and removing the member takes them along`() {
        fresh()
        val dana = addBy(m1, "Dana", "DNA00001"); quiet()
        assertEquals(listOf(dana), plan(m1)!!.addedBelow)
        assertTrue(plan(m2)!!.addedBelow.isEmpty())
        assertNull(plan(creator))
        assertTrue(remove(m1, shown = setOf(dana)) is Remove.Made.Ok)
        quiet()
        assertEquals(setOf(creator.hex, m2.hex), memberKeys(creator))
    }

    @Test
    fun `keep leaves the added person in the list`() {
        fresh()
        val dana = addBy(m1, "Dana", "DNA00001"); quiet()
        remove(m1, keep = setOf(dana), shown = setOf(dana))
        quiet()
        assertEquals(setOf(creator.hex, m2.hex, dana), memberKeys(creator))
    }

    @Test
    fun `the removed phone gets not in the list, cannot read the new epoch, and its edits reach nobody`() {
        fresh()
        val dana = addBy(m1, "Dana", "DNA00001"); quiet()
        remove(m1, shown = setOf(dana))
        quiet()
        assertEquals(1L, localOf(creator).epoch)
        assertEquals(1L, localOf(m2).epoch)
        assertEquals(Sync.Outcome.NotInList, round(m1))
        assertTrue(localOf(m1).notInList)
        assertEquals(0L, localOf(m1).epoch)
        assertNotNull(runBlocking { m1.store.read(c.listId) })

        // The creator's change reaches the phone that switched; the removed phone's change reaches nobody.
        runBlocking { creator.store.update(c.listId) { s -> (addCategory(s, creator.hex, "CAT00002", "Fresh") as Outcome.Done).state } }
        quiet()
        val afterCreator = creator.stateBytes(c.listId)
        assertTrue(afterCreator.contentEquals(m2.stateBytes(c.listId)))
        runBlocking { m1.store.update(c.listId) { s -> (addCategory(s, m1.hex, "CAT00009", "Removed") as Outcome.Done).state } }
        quiet()
        assertTrue(afterCreator.contentEquals(creator.stateBytes(c.listId)))
        assertTrue(afterCreator.contentEquals(m2.stateBytes(c.listId)))
    }

    @Test
    fun `an add by a member who stays is kept, an add by the removed member after the plan is refused until the plan is shown again`() {
        fresh()
        val eve = addBy(m1, "Eve", "EVE00001"); quiet()
        val shownBefore = plan(m2)!!.addedBelow.toSet()
        // Eve is added by m1, who stays: the plan of m2 does not change, Eve stays.
        assertTrue(remove(m2, shown = shownBefore) is Remove.Made.Ok)
        quiet()
        assertTrue(eve in memberKeys(creator))
        assertFalse(m2.hex in memberKeys(creator))
    }

    @Test
    fun `an add by the removed member made after the plan is shown is not removed silently`() {
        fresh()
        val shown = plan(m2)!!.addedBelow.toSet()
        // The removed member adds Frank after the plan was shown; the creator's phone sees it in the first round.
        val frank = runBlocking {
            val sig = Hex.encode(Derive.addSignature(SecretKey.fromBytes(m2.secret)!!, c.listId16, 0, c.keyOf(c.secretOf(8)).publicKey, "FRA00001", "Frank", c.rnd))
            val rec = AddRecord(Hex.encode(c.keyOf(c.secretOf(8)).publicKey), "Frank", m2.hex, sig, "FRA00001")
            m2.store.update(c.listId) { s -> (addAdd(s, m2.hex, rec) as Outcome.Done).state }
            rec.member
        }
        quiet()
        val refused = remove(m2, shown = shown) as Remove.Made.Refused
        assertEquals(RemoveRefusal.PLAN_CHANGED, refused.reason)
        assertTrue(m2.hex in memberKeys(creator))
        assertTrue(remove(m2, shown = setOf(frank)) is Remove.Made.Ok)
        quiet()
        assertEquals(setOf(creator.hex, m1.hex), memberKeys(creator))
    }

    @Test
    fun `a member offline during two removals switches straight to the newest epoch`() {
        fresh()
        val dana = addBy(m1, "Dana", "DNA00001"); quiet()
        // The first phone has published its add and then runs no more rounds until the end.
        assertTrue(remove(m2, shown = emptySet()) is Remove.Made.Ok)
        assertTrue(removeKey(dana, shown = emptySet()) is Remove.Made.Ok)
        assertEquals(2L, localOf(creator).epoch)
        quiet()
        assertEquals(Sync.Outcome.NotInList, round(m2))
        round(m1)
        assertEquals(2L, localOf(m1).epoch)
        assertEquals(setOf(creator.hex, m1.hex), memberKeys(creator))
    }

    @Test
    fun `a stop at each write, then the same call finishes the same removal with the same key`() {
        for (label in listOf("keys", "database", "bundle", "sealed", "published")) {
            fresh(); quiet()
            var armed = true
            creator.hook = { if (armed && it == label) { armed = false; throw Crash(it) } }
            runCatching { remove(m2, shown = emptySet()) }
            assertFalse("stop at $label was not reached", armed)
            val keyAfterStop = (creator.keys.load() as? KeyFile.Load.Ok)?.data?.lists?.get(c.listId)?.keys?.get(1L)
            creator.hook = {}
            val again = remove(m2, shown = emptySet())
            assertTrue("stop at $label: $again", again is Remove.Made.Ok)
            quiet()
            assertEquals("stop at $label", 1L, localOf(creator).epoch)
            assertEquals("stop at $label", setOf(creator.hex, m1.hex), memberKeys(creator))
            assertEquals("stop at $label", Sync.Outcome.NotInList, round(m2))
            assertEquals("stop at $label", 1L, localOf(m1).epoch)
            assertTrue("stop at $label", round(creator) is Sync.Outcome.Done)
            val keyNow = (creator.keys.load() as? KeyFile.Load.Ok)?.data?.lists?.get(c.listId)?.keys?.get(1L)
            if (keyAfterStop != null) assertTrue("stop at $label", keyAfterStop.contentEquals(keyNow))
        }
    }

    @Test
    fun `a list that is moving to a new phone cannot have people removed`() {
        fresh(); quiet()
        runBlocking { creator.store.changeLocal(c.listId) { it.copy(state = app.grocerylist.data.LocalState.MOVING) } }
        assertEquals(RemoveRefusal.LOCKED, (remove(m2, shown = emptySet()) as Remove.Made.Refused).reason)
        assertEquals(0L, localOf(creator).epoch)
    }

    @Test
    fun `no relay answering completely refuses the removal and writes nothing`() {
        fresh(); quiet()
        c.urls.forEach { relays.relay(it).silent = true }
        assertEquals(RemoveRefusal.NO_ANSWER, (remove(m2, shown = emptySet()) as Remove.Made.Refused).reason)
        assertEquals(0L, localOf(creator).epoch)
        assertNull((creator.keys.load() as KeyFile.Load.Ok).data.lists[c.listId]!!.keys[1L])
    }

    @Test
    fun `a removal closes the open invitations and leaves the bundle to the closed notice`() {
        fresh(); quiet()
        val inv = Invitations(creator.store, creator.keys, creator.sync, { now }, c.rnd)
        val id = (runBlocking { inv.make(c.listId, false, emptyList()) } as Invitations.Made.Ok).id
        remove(m2, shown = emptySet())
        quiet()
        val cur = localOf(creator)
        assertTrue(runBlocking { creator.store.read(c.listId)!! }.invitations[id]!!.closed)
    }

    @Test
    fun `while the bundle of a removal is not sent the roster is read from the pending bundle`() {
        fresh(); quiet()
        val before = localOf(creator).epoch
        // stop after the database write: the new epoch and the bundle are written, the bundle is not sent yet
        val stopped = Remove(creator.store, creator.keys, creator.sync, { now }, c.rnd) { if (it == "database") throw Crash(it) }
        runCatching { runBlocking { stopped.remove(c.listId, m2.hex, emptySet(), emptySet(), emptyList()) } }
        val l = localOf(creator)
        assertEquals(before + 1, l.epoch)
        assertTrue(l.pendingBundle != null)
        assertTrue("the removed person is gone from the roster", m2.hex !in memberKeys(creator))
        assertTrue("the roster of the new epoch is read", plan(m1) != null)
    }
}
