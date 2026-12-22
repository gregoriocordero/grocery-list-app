package app.grocerylist.sync

import app.grocerylist.data.LocalState
import app.grocerylist.messages.KeyFile
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import kotlin.random.Random

/** A key change in the middle of a move to a new phone. Invented data only. */
@RunWith(RobolectricTestRunner::class)
class MoveKeyChangeTest {
    @get:Rule val tmp = TemporaryFolder()
    private var now = 1_800_000_000L
    private val relays = FakeRelays(Random(8))
    private val hosts = listOf("relay-a.example", "relay-b.example")

    /**
     * The creator removes a third person after the old phone started the move and before the new phone sends its
     * acknowledgement. The new phone switches to the new key and acknowledges there; the old phone only looks under the
     * old key, so "Cancel move" ends the move without the second question and both phones write as one member.
     */
    @Test
    fun aKeyChangeDuringAMoveMustNotHideTheAcknowledgementFromCancel() {
        val c = Cluster(tmp.root, Cluster.ctx(), relays, 8) { now }.also { it.setUp() }
        val old = c.phones[1]
        val bytes = c.secretOf(88)
        val n = Phone(c.keyOf(bytes), bytes, File(tmp.root, "new").apply { mkdirs() }, Cluster.ctx(), relays, { now }, c.rnd)
        val inn = MoveIn(n.store, n.keys, n.sync, c.rnd, { now }) { }
        val out = MoveOut(old.store, old.keys, old.sync, { now }, c.rnd) { }
        val qr = (runBlocking { inn.receive(hosts) } as MoveIn.Receive.Ready).qr
        val code = (runBlocking { out.start(qr, emptyList()) } as MoveOut.Started.Shown).code
        now += 60
        c.rotate(members = listOf(0, 1))
        runBlocking { c.creatorPhone.sync.round(c.listId, emptyList()) }
        now += 60
        val confirmed = runBlocking { inn.confirm(code, hosts, emptyList()) }
        assertEquals(MoveIn.Confirmed.Moved(1, acknowledged = true), confirmed)
        now += 60
        val result = runBlocking { out.cancelResult() }
        val bothWrite = runBlocking { old.store.local(c.listId)?.state == LocalState.NORMAL && n.store.local(c.listId)?.state == LocalState.NORMAL }
        assertFalse("cancel said $result and both phones hold member ${old.hex.take(8)}", bothWrite)
        assertNotEquals(MoveOut.Cancelled.Final, result)
    }

    private inner class Moving(oldIndex: Int) {
        val c = Cluster(tmp.root, Cluster.ctx(), relays, 8) { now }.also { it.setUp() }
        val old = c.phones[oldIndex]
        private val bytes = c.secretOf(88)
        val n = Phone(c.keyOf(bytes), bytes, File(tmp.root, "new").apply { mkdirs() }, Cluster.ctx(), relays, { now }, c.rnd)
        val inn = MoveIn(n.store, n.keys, n.sync, c.rnd, { now }) { }
        val out = MoveOut(old.store, old.keys, old.sync, { now }, c.rnd) { }
        private val qr = (runBlocking { inn.receive(hosts) } as MoveIn.Receive.Ready).qr
        val code = (runBlocking { out.start(qr, emptyList()) } as MoveOut.Started.Shown).code

        fun confirm(acknowledged: Boolean) {
            now += 60
            assertEquals(MoveIn.Confirmed.Moved(1, acknowledged), runBlocking { inn.confirm(code, hosts, emptyList()) })
            now += 60
        }

        /** The creator's next key on the creator's own phone, published. */
        fun newKey(epoch: Long, members: List<Int>) {
            now += 60
            c.rotate(epoch, members)
            runBlocking { c.creatorPhone.sync.round(c.listId, emptyList()) }
        }

        fun checkAgain() = runBlocking { out.checkAgain(emptyList()) }
        fun cancel(anyway: Boolean = false) = runBlocking { out.cancelResult(anyway = anyway) }

        /** While locked the old phone stores nothing of a newer key. */
        fun assertOldUntouched() {
            val lk = (old.keys.load() as KeyFile.Load.Ok).data.lists.getValue(c.listId)
            assertEquals(setOf(0L), lk.keys.keys)
            assertEquals(0L, runBlocking { old.store.local(c.listId) }!!.epoch)
        }
    }

    @Test
    fun checkAgainFindsTheAcknowledgementUnderTheNewKey() {
        val m = Moving(1)
        m.newKey(1, listOf(0, 1))
        m.confirm(acknowledged = true)
        assertEquals(MoveOut.Check.Done, m.checkAgain())
    }

    /** The mover is the creator and removes somebody on the new phone right after the move. */
    @Test
    fun aMovedCreatorWhoRemovesSomebodyAtOnceIsStillConfirmed() {
        val m = Moving(0)
        m.confirm(acknowledged = true)
        val remove = Remove(m.n.store, m.n.keys, m.n.sync, { now })
        val removed = runBlocking { remove.remove(m.c.listId, m.c.phones[2].hex, emptySet(), emptySet(), emptyList()) }
        assertTrue(removed.toString(), removed is Remove.Made.Ok)
        assertEquals(MoveOut.Check.Done, m.checkAgain())
    }

    /** The creator removes the mover during the move: the old phone cannot know, and only "Cancel anyway" ends it. */
    @Test
    fun aRemovedMoverIsUnknownUntilCancelAnyway() {
        val m = Moving(1)
        m.newKey(1, listOf(0, 2))
        m.confirm(acknowledged = false)
        assertEquals(MoveOut.Check.Waiting(0, 1), m.checkAgain())
        assertEquals(MoveOut.Cancelled.Unknown, m.cancel())
        m.assertOldUntouched()
        assertEquals(MoveOut.Cancelled.Final, m.cancel(anyway = true))
        assertEquals(Sync.Outcome.NotInList, runBlocking { m.old.sync.round(m.c.listId, emptyList()) })
    }

    /** Two key changes: the acknowledgement under the key in between cannot be read, until the new phone syncs again. */
    @Test
    fun afterTwoKeyChangesTheAnswerIsUnknownUntilTheNewPhoneSyncs() {
        val m = Moving(1)
        m.newKey(1, listOf(0, 1, 2))
        m.confirm(acknowledged = true)
        m.newKey(2, listOf(0, 1))
        assertEquals(MoveOut.Cancelled.Unknown, m.cancel())
        assertEquals(MoveOut.Check.Waiting(0, 1), m.checkAgain())
        m.assertOldUntouched()
        now += 60
        runBlocking { m.n.sync.round(m.c.listId, emptyList()) }
        assertEquals(MoveOut.Cancelled.NewPhoneFinished, m.cancel())
    }

}
