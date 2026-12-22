package app.grocerylist.sync

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SyncSchedulerTest {
    private fun scheduler(
        scope: kotlinx.coroutines.test.TestScope,
        lists: MutableList<SharedList>,
        runs: MutableList<Pair<Long, String>>,
    ) = SyncScheduler(
        scope = scope,
        nowMs = { scope.testScheduler.currentTime },
        shared = { lists.toList() },
        round = { id, _ -> runs += scope.testScheduler.currentTime to id },
    )

    @Test
    fun editWaitsFiveSecondsAndCoalesces() = runTest {
        val lists = mutableListOf(SharedList("L1", emptyList()))
        val runs = mutableListOf<Pair<Long, String>>()
        val s = scheduler(this, lists, runs)
        s.edited("L1"); s.edited("L1")
        testScheduler.advanceTimeBy(4_999); assertEquals(0, runs.size)
        testScheduler.advanceTimeBy(2); assertEquals(listOf(5_000L to "L1"), runs)
    }

    @Test
    fun atMostEveryTenSecondsPerList() = runTest {
        val lists = mutableListOf(SharedList("L1", emptyList()))
        val runs = mutableListOf<Pair<Long, String>>()
        val s = scheduler(this, lists, runs)
        s.edited("L1")
        testScheduler.advanceTimeBy(5_000)
        testScheduler.advanceTimeBy(1_000)
        s.edited("L1")
        testScheduler.advanceTimeBy(30_000)
        assertEquals(listOf(5_000L, 15_000L), runs.map { it.first })
    }

    @Test
    fun nothingRunsWhileNoListIsShared() = runTest {
        val lists = mutableListOf<SharedList>()
        val runs = mutableListOf<Pair<Long, String>>()
        val s = scheduler(this, lists, runs)
        s.edited("L1")
        s.foreground()
        s.background(listOf("L1"))
        s.startPeriodic()
        testScheduler.advanceTimeBy(60 * 60 * 1000L)
        assertTrue(runs.isEmpty())
    }

    @Test
    fun foregroundAndPeriodicRunEveryListOnce() = runTest {
        val lists = mutableListOf(SharedList("L1", emptyList()), SharedList("L2", emptyList()))
        val runs = mutableListOf<Pair<Long, String>>()
        val s = scheduler(this, lists, runs)
        s.foreground()
        testScheduler.advanceTimeBy(1)
        assertEquals(setOf("L1", "L2"), runs.map { it.second }.toSet())
        s.startPeriodic()
        testScheduler.advanceTimeBy(SyncScheduler.PERIOD_MS + 1)
        assertEquals(4, runs.size)
        lists.clear()
        testScheduler.advanceTimeBy(SyncScheduler.PERIOD_MS * 2)
        assertEquals(4, runs.size)
    }

    /** An edit during a running round gets one more round after it, 10 s after the last start; more edits add nothing. */
    @Test
    fun editDuringRunningRoundGetsOneMoreRound() = runTest {
        val runs = mutableListOf<Pair<Long, String>>()
        val s = SyncScheduler(
            scope = this,
            nowMs = { testScheduler.currentTime },
            shared = { listOf(SharedList("L1", emptyList())) },
            round = { id, _ -> runs += testScheduler.currentTime to id; kotlinx.coroutines.delay(20_000) },
        )
        s.edited("L1")                       // round at 5 s, running until 25 s
        testScheduler.advanceTimeBy(6_000)
        s.edited("L1"); s.edited("L1")       // at 6 s, while it runs
        testScheduler.advanceTimeBy(60_000)
        assertEquals(listOf(5_000L to "L1", 25_000L to "L1"), runs)
    }
}
