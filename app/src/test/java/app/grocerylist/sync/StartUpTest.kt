package app.grocerylist.sync

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.random.Random

/** The app-start call: safe to call twice, schedules while a list is shared. Invented names only. */
@RunWith(RobolectricTestRunner::class)
class StartUpTest {
    @get:Rule val tmp = TemporaryFolder()
    private var now = 1_800_000_000L
    private val relays = FakeRelays(Random(21))

    @Test
    fun aSecondStartChangesNothingAndKeepsTheScheduleOn() {
        val c = Cluster(tmp.root, Cluster.ctx(), relays, 5) { now }
        c.setUp()
        val p = c.phones[1]
        val startUp = StartUp(
            startSteps(
                MoveOut(p.store, p.keys, p.sync, { now }, c.rnd) { p.hook(it) },
                MoveIn(p.store, p.keys, p.sync, c.rnd, { now }) { p.hook(it) },
                Join(p.store, p.keys, p.sync, { now }, c.rnd) { p.hook(it) },
            ),
        ) { sharedLists(p.store, p.keys).isNotEmpty() }
        val before = p.stateBytes(c.listId).toList()
        val calls = mutableListOf<Boolean>()
        runBlocking {
            startUp.run(emptyList()) { calls += it }
            startUp.run(emptyList()) { calls += it }
        }
        assertEquals(listOf(true, true), calls)
        assertEquals(before, p.stateBytes(c.listId).toList())
    }

    @Test
    fun stepsRunInOrderAndAFailingStepDoesNotStopTheRest() {
        val log = mutableListOf<String>()
        val steps = listOf(
            StartStep("a") { log += "a:${it.size}" },
            StartStep("b") { log += "b"; throw IllegalStateException("damaged key file") },
            StartStep("c") { log += "c" },
        )
        var scheduled: Boolean? = null
        val failed = runBlocking { StartUp(steps) { true }.run(listOf("relay-a.example")) { scheduled = it } }
        assertEquals(listOf("a:1", "b", "c"), log)
        assertEquals(listOf("b"), failed)
        assertEquals(true, scheduled)
    }

    @Test(expected = CancellationException::class)
    fun aCancelledStepIsNotSwallowed() {
        runBlocking { StartUp(listOf(StartStep("a") { throw CancellationException("stop") })) { false }.run(emptyList()) {} }
    }
}
