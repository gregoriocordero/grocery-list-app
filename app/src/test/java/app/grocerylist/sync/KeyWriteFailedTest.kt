package app.grocerylist.sync

import app.grocerylist.crypto.Hex
import app.grocerylist.crypto.Schnorr
import app.grocerylist.crypto.SecretKey
import app.grocerylist.messages.KeyFile
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import kotlin.random.Random

/** A key file that cannot be written is not a damaged one, and each flow says so. Invented data only. */
@RunWith(RobolectricTestRunner::class)
class KeyWriteFailedTest {
    @get:Rule val tmp = TemporaryFolder()
    private var now = 1_800_000_000L
    private val relays = FakeRelays(Random(5)).apply { healthy() }
    private val hosts = listOf("relay-a.example", "relay-b.example")
    private lateinit var c: Cluster

    @Before
    fun setUp() {
        c = Cluster(tmp.newFolder("c"), Cluster.ctx(), relays, 9) { now }
        c.setUp()
    }

    /** A directory where AtomicFile wants its new file: every write of the key file fails, reads go on. */
    private fun Phone.breakKeyWrites() = check(File(dir, "keys.json.new/x").mkdirs())

    private fun newPhone(): Phone {
        val bytes = c.secretOf(70)
        return Phone(c.keyOf(bytes), bytes, tmp.newFolder("new"), Cluster.ctx(), relays, { now }, c.rnd)
    }

    private fun join(p: Phone, breakAt: String? = null) = Join(p.store, p.keys, p.sync, { now }, c.rnd) { if (it == breakAt) p.breakKeyWrites() }
    private fun outOf(p: Phone) = MoveOut(p.store, p.keys, p.sync, { now }, c.rnd) { p.hook(it) }
    private fun inOf(p: Phone) = MoveIn(p.store, p.keys, p.sync, c.rnd) { p.hook(it) }

    private suspend fun invite() = Invitations(c.phones[0].store, c.phones[0].keys, c.phones[0].sync, { now }, c.rnd)
        .make(c.listId, false, emptyList()) as Invitations.Made.Ok

    private suspend fun approve(p: Phone, inv: String) {
        val code = (join(p).state(c.listId) as JoinState.Waiting).code
        val member = (p.keys.load() as KeyFile.Load.Ok).data.joins.getValue(c.listId).member
        val pub = Hex.encode(Schnorr.publicKey(SecretKey.fromBytes(member)!!))
        Approve(c.phones[0].store, c.phones[0].keys, c.phones[0].sync, { now }, c.rnd).approve(c.listId, inv, pub, code, "Dana", emptyList())
    }

    @Test
    fun aRequestThatCannotBeSaved() = runBlocking {
        val p = newPhone()
        val link = invite().link
        p.breakKeyWrites()
        assertEquals(JoinState.NotSaved, join(p).start(link, "Dana", emptyList()))
    }

    @Test
    fun aCancelThatCannotBeSaved() = runBlocking {
        val p = newPhone()
        join(p).start(invite().link, "Dana", emptyList())
        p.breakKeyWrites()
        assertEquals(JoinState.NotSaved, join(p).cancel(c.listId))
    }

    @Test
    fun theKeysOfAWelcomeThatCannotBeSaved() = runBlocking {
        val p = newPhone()
        val made = invite()
        join(p).start(made.link, "Dana", emptyList())
        approve(p, made.id)
        p.breakKeyWrites()
        assertEquals(JoinState.NotSaved, join(p).check(c.listId, emptyList()))
    }

    @Test
    fun aListThatIsStoredIsJoinedEvenWhenThePendingJoinStays() = runBlocking {
        val p = newPhone()
        val made = invite()
        join(p).start(made.link, "Dana", emptyList())
        approve(p, made.id)
        assertEquals(JoinState.Joined(c.listId), join(p, breakAt = "rows").check(c.listId, emptyList()))
    }

    @Test
    fun aReceiveCodeThatCannotBeSaved() = runBlocking {
        val p = newPhone()
        p.breakKeyWrites()
        assertEquals(MoveIn.Receive.NotSaved, inOf(p).receive(hosts))
    }

    @Test
    fun aMoveThatCannotBeSaved() = runBlocking {
        val qr = (inOf(newPhone()).receive(hosts) as MoveIn.Receive.Ready).qr
        c.phones[1].breakKeyWrites()
        assertEquals(MoveOut.Started.Refused(MoveOut.Refusal.NotSaved), outOf(c.phones[1]).start(qr, emptyList()))
    }

    @Test
    fun aFinishedMoveThatCannotBeSaved() = runBlocking {
        val n = newPhone()
        val old = c.phones[1]
        val qr = (inOf(n).receive(hosts) as MoveIn.Receive.Ready).qr
        val code = (outOf(old).start(qr, emptyList()) as MoveOut.Started.Shown).code
        inOf(n).confirm(code, hosts, emptyList())
        old.breakKeyWrites()
        assertEquals(MoveOut.Check.NotSaved, outOf(old).checkAgain(emptyList()))
    }
}
