package app.grocerylist.sync

import app.grocerylist.data.LocalState
import app.grocerylist.messages.KeyFile
import app.grocerylist.shared.Outcome
import app.grocerylist.shared.addCategory
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.random.Random

/** Leave and delete of a shared list on one phone. Three phones in memory. */
@RunWith(RobolectricTestRunner::class)
class LeaveTest {
    @get:Rule val tmp = TemporaryFolder()
    private var now = 1_800_000_000L
    private var relays = FakeRelays(Random(13))
    private lateinit var c: Cluster

    private val creator get() = c.creatorPhone
    private val m1 get() = c.phones[1]
    private val m2 get() = c.phones[2]

    private fun fresh(): Cluster {
        relays = FakeRelays(Random(13))
        c = Cluster(tmp.newFolder(), Cluster.ctx(), relays, 6) { now }
        c.setUp()
        return c
    }

    private fun round(p: Phone): Sync.Outcome = runBlocking { p.sync.round(c.listId, emptyList()) }

    private fun quiet() = repeat(2) { c.phones.forEach { round(it) } }

    private fun leaver(p: Phone) = Leave(p.store, p.keys) { p.hook(it) }

    /** Events signed by [p] that the relays hold, summed over the relays of the list. */
    private fun eventsBy(p: Phone): Int = c.urls.sumOf { relays.relay(it).countBy(p.hex) }

    private fun keyOf(p: Phone): ByteArray? = (p.keys.load() as? KeyFile.Load.Ok)?.data?.lists?.get(c.listId)?.member

    @Test
    fun `a member leaves to a read-only copy with no keys, nothing sent, the others go on`() {
        fresh(); quiet()
        assertEquals(LeaveResult.LEFT, runBlocking { leaver(m2).leave(c.listId) })
        assertEquals(LocalState.LEFT, localOf(m2).state)
        assertNull(keyOf(m2))
        assertTrue(runBlocking { m2.store.read(c.listId) } != null)
        val before = eventsBy(m2)
        runBlocking { m2.store.update(c.listId) { s -> (addCategory(s, m2.hex, "CAT00009", "Gone") as Outcome.Done).state } }
        assertEquals(Sync.Outcome.Stopped("left the list"), round(m2))
        assertEquals(before, eventsBy(m2))
        // The creator is not affected.
        assertEquals(LeaveResult.CREATOR, runBlocking { leaver(creator).leave(c.listId) })
        assertTrue(keyOf(creator) != null)
    }

    @Test
    fun `a stop in leave is finished by a repeated call`() {
        for (label in listOf("left", "keys")) {
            fresh(); quiet()
            var armed = true
            m2.hook = { if (armed && it == label) { armed = false; throw Crash(it) } }
            runCatching { runBlocking { leaver(m2).leave(c.listId) } }
            assertFalse("stop at $label was not reached", armed)
            // Between the writes: no keys without the LEFT state (the list could not be opened as read-only).
            if (keyOf(m2) == null) assertEquals("stop at $label", LocalState.LEFT, localOf(m2).state)
            m2.hook = {}
            assertEquals("stop at $label", LeaveResult.LEFT, runBlocking { leaver(m2).leave(c.listId) })
            assertEquals("stop at $label", LocalState.LEFT, localOf(m2).state)
            assertNull("stop at $label", keyOf(m2))
        }
    }

    @Test
    fun `delete keeps the others copies and tells the creator`() {
        fresh(); quiet()
        assertEquals(DeleteResult.DELETED_MEMBER, runBlocking { leaver(m1).deleteShared(c.listId) })
        assertNull(runBlocking { m1.store.read(c.listId) })
        assertNull(keyOf(m1))
        assertTrue(runBlocking { m2.store.read(c.listId) } != null)
        assertEquals(DeleteResult.DELETED_CREATOR, runBlocking { leaver(creator).deleteShared(c.listId) })
        assertNull(runBlocking { creator.store.read(c.listId) })
        assertTrue(runBlocking { m2.store.read(c.listId) } != null)
    }

    @Test
    fun `a stop in delete is finished by a repeated call`() {
        for (label in listOf("left", "keys", "deleted")) {
            fresh(); quiet()
            var armed = true
            m1.hook = { if (armed && it == label) { armed = false; throw Crash(it) } }
            runCatching { runBlocking { leaver(m1).deleteShared(c.listId) } }
            assertFalse("stop at $label was not reached", armed)
            val stateNow = runBlocking { m1.store.local(c.listId)?.state }
            if (keyOf(m1) == null && stateNow != null) assertEquals("stop at $label", LocalState.LEFT, stateNow)
            if (runBlocking { m1.store.read(c.listId) } == null) assertNull("stop at $label: key without a list", keyOf(m1))
            m1.hook = {}
            // After the last write the list is gone: the repeated call says so.
            val again = runBlocking { leaver(m1).deleteShared(c.listId) }
            assertTrue("stop at $label: $again", again == DeleteResult.DELETED_MEMBER || again == DeleteResult.NO_LIST)
            assertNull("stop at $label", runBlocking { m1.store.read(c.listId) })
            assertNull("stop at $label", keyOf(m1))
        }
    }

    private fun localOf(p: Phone) = runBlocking { p.store.local(c.listId)!! }

    @Test
    fun `a leave during a round writes nothing back and the round sends nothing after it`() {
        fresh(); quiet()
        runBlocking { m1.store.update(c.listId) { s -> (addCategory(s, m1.hex, "CAT00011", "Left during") as Outcome.Done).state } }
        val sentBefore = eventsBy(m1)
        var afterLeave: Pair<Any?, Any?>? = null
        m1.hook = {
            if (it == "sealed") {
                runBlocking { leaver(m1).leave(c.listId) }
                afterLeave = runBlocking { m1.store.read(c.listId) to m1.store.local(c.listId) }
            }
        }
        val out = round(m1)
        m1.hook = {}
        assertEquals(Sync.Outcome.Stopped("left the list"), out)
        assertEquals(afterLeave, runBlocking { m1.store.read(c.listId) to m1.store.local(c.listId) })
        assertEquals(sentBefore, eventsBy(m1))
    }

    @Test
    fun `a delete during a round leaves no row and no key, and the round does not crash`() {
        fresh(); quiet()
        val sentBefore = eventsBy(m1)
        m1.hook = { if (it == "sealed") runBlocking { leaver(m1).deleteShared(c.listId) } }
        val out = round(m1)
        m1.hook = {}
        assertTrue(out is Sync.Outcome.Stopped)
        assertNull(runBlocking { m1.store.local(c.listId) })
        assertNull(runBlocking { m1.store.read(c.listId) })
        assertNull(keyOf(m1))
        assertEquals(sentBefore, eventsBy(m1))
    }
}
