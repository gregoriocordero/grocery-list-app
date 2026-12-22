package app.grocerylist.sync

import app.grocerylist.crypto.Nostr
import app.grocerylist.messages.StateMessage
import app.grocerylist.shared.Field
import app.grocerylist.shared.Stamp
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import kotlin.random.Random

/**
 * A state written by someone who is not a member of the list, with the list key, must not change
 * the list the new phone receives. Invented names and keys only.
 */
@RunWith(RobolectricTestRunner::class)
class MoveVerifyTest {
    @get:Rule val tmp = TemporaryFolder()
    private var now = 1_800_000_000L
    private val relays = FakeRelays(Random(37))
    private lateinit var c: Cluster

    @Test
    fun statesOfNonMembersDoNotEnterTheMovedList() {
        c = Cluster(tmp.root, Cluster.ctx(), relays, 10) { now }
        c.setUp()
        val old = c.phones[1]
        val bytes = c.secretOf(72)
        val n = Phone(c.keyOf(bytes), bytes, File(tmp.root, "new").apply { mkdirs() }, Cluster.ctx(), relays, { now }, c.rnd)

        // A stranger with the list key writes a newer state that renames the list.
        val stranger = c.keyOf(c.secretOf(90))
        val real = runBlocking { old.store.read(c.listId)!! }
        val forged = real.copy(hi = real.hi + 1000, name = Field(Stamp(real.hi + 1000, app.grocerylist.crypto.Hex.encode(stranger.publicKey)), "Forged"))
        val sealed = StateMessage.seal(stranger, forged, c.listId16, 0, c.k0, null, now, c.rnd)
        val event = Nostr.fromJson(sealed.json)!!
        c.urls.forEach { relays.relay(it).publish(event) }

        val qr = (runBlocking { MoveIn(n.store, n.keys, n.sync, c.rnd).receive(c.hosts.take(2)) } as MoveIn.Receive.Ready).qr
        val code = (runBlocking { MoveOut(old.store, old.keys, old.sync, { now }, c.rnd).start(qr, emptyList()) } as MoveOut.Started.Shown).code
        val confirmed = runBlocking { MoveIn(n.store, n.keys, n.sync, c.rnd).confirm(code, c.hosts.take(2), emptyList()) }
        assertEquals(MoveIn.Confirmed.Moved(1, acknowledged = true), confirmed)
        assertEquals(real.name.value, runBlocking { n.store.read(c.listId)!!.name.value })
    }
}
