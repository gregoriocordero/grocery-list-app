package app.grocerylist.sync

import app.grocerylist.crypto.Schnorr
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.random.Random

/** No code path contacts a relay for an unshared list, even with Settings relays present. */
@RunWith(RobolectricTestRunner::class)
class AttackUnsharedTest {
    @get:Rule val tmp = TemporaryFolder()
    private val relays = FakeRelays(Random(71))
    private lateinit var c: Cluster

    @Before
    fun setUp() {
        c = Cluster(tmp.root, Cluster.ctx(), relays, 71) { ATTACK_NOW }
        c.setUp()
    }

    @Test
    fun noEntryPointTouchesARelayForAnUnsharedList() = runBlocking {
        // A phone that holds only the unshared list: the Cluster list of the other tests is shared and would query.
        val p = c.freshPhone(tmp.root, relays, 79)
        val own = listOf("wss://own.example/")
        val token = p.createLocalList("Private", c.rnd)
        val clock = { ATTACK_NOW }

        p.sync.round(token, own)
        Invitations(p.store, p.keys, p.sync, clock).make(token, false, own)
        Requests(p.store, p.keys, p.sync, clock).requests(token, own)
        val moveOut = MoveOut(p.store, p.keys, p.sync, clock)
        moveOut.start(MoveQr.make(Schnorr.generate(c.rnd).publicKey, listOf("relay-d.example", "relay-e.example")), own)
        moveOut.checkAgain(own)
        moveOut.cancel()
        StartUp(startSteps(moveOut, MoveIn(p.store, p.keys, p.sync, clock = clock), Join(p.store, p.keys, p.sync, clock))) { sharedLists(p.store, p.keys).isNotEmpty() }.run(own) {}
        Leave(p.store, p.keys).leave(token)

        assertTrue("no query for an unshared list: ${relays.asked.map { it.toJson().toString() }}", relays.asked.isEmpty())
        assertTrue("no relay was touched: ${relays.relays.keys}", relays.relays.isEmpty())
    }
}
