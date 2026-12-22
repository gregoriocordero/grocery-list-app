package app.grocerylist.sync

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.random.Random

/** Point (c): StartUp.run when one step throws. */

@RunWith(RobolectricTestRunner::class)
class AttackStartUpTest {
    @get:Rule val tmp = TemporaryFolder()
    private val relays = FakeRelays(Random(51))
    private lateinit var c: Cluster

    @Before
    fun setUp() {
        c = Cluster(tmp.root, Cluster.ctx(), relays, 51) { ATTACK_NOW }
        c.setUp()
    }

    @Test
    fun aFailingStepDoesNotStopTheScheduleOrTheStartUp() = runBlocking {
        val p = c.phones[1]
        // A moved list: its resume round is the first step that touches a relay.
        p.store.changeLocal(c.listId) { it.copy(movedAck = "00".repeat(8)) }
        relays.beforeQuery = { throw IllegalStateException("relay client failed") }
        val moveOut = MoveOut(p.store, p.keys, p.sync, { ATTACK_NOW })
        val moveIn = MoveIn(p.store, p.keys, p.sync, clock = { ATTACK_NOW })
        val join = Join(p.store, p.keys, p.sync, { ATTACK_NOW })
        var scheduled: Boolean? = null
        val result = runCatching {
            StartUp(startSteps(moveOut, moveIn, join)) { sharedLists(p.store, p.keys).isNotEmpty() }.run(emptyList()) { scheduled = it }
        }
        assertTrue("run must not throw: ${result.exceptionOrNull()}", result.isSuccess)
        assertEquals("the schedule of a shared list must be set", true, scheduled)
    }
}
