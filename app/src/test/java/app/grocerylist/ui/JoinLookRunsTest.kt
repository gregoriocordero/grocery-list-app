package app.grocerylist.ui

import app.grocerylist.crypto.NostrEvent
import app.grocerylist.relay.Filter
import app.grocerylist.relay.PublishResult
import app.grocerylist.relay.QueryResult
import app.grocerylist.sync.Cluster
import app.grocerylist.sync.Invitations
import app.grocerylist.sync.Join
import app.grocerylist.sync.JoinState
import app.grocerylist.sync.Phone
import app.grocerylist.sync.RelayPort
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Passes everything on; counts the queries and publishes; the first query waits for [gate] when it is set. */
private class Watched(private val inner: RelayPort) : RelayPort {
    var queries = 0
    var publishes = 0
    @Volatile var gate: CompletableDeferred<Unit>? = null
    override suspend fun publish(urls: List<String>, event: NostrEvent): Map<String, PublishResult> { publishes++; return inner.publish(urls, event) }
    override suspend fun query(urls: List<String>, filter: Filter): Map<String, QueryResult> {
        queries++
        gate?.let { gate = null; it.await() }
        return inner.query(urls, filter)
    }
}

/** The the Join page: the look when a text arrives, and the end state of an old request. */
@RunWith(RobolectricTestRunner::class)
class JoinLookRunsTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var world: ShareWorld
    private lateinit var watched: Watched
    private lateinit var phone: Phone
    private lateinit var runs: JoinRuns
    private val id get() = world.c.listId

    @Before
    fun setUp() {
        world = ShareWorld(tmp.root)
        watched = Watched(world.relays)
        val bytes = world.c.secretOf(70)
        phone = Phone(world.c.keyOf(bytes), bytes, tmp.newFolder("joiner"), Cluster.ctx(), watched, { world.clock[0] }, world.c.rnd)
        runs = runsOf(phone)
    }

    private fun runsOf(p: Phone) = JoinRuns(Join(p.store, p.keys, p.sync, { world.clock[0] }), world.scope, { world.c.hosts }, { world.clock[0] }, { 0L })
    /** Waits out the delay of the look and the work in the scope. */
    private fun settle() = runBlocking { delay(JoinRuns.LOOK_DELAY_MS + 250); while (runs.running.value.isNotEmpty()) delay(1) }
    private fun waitFor(what: () -> Boolean) = runBlocking { repeat(500) { if (!what()) delay(10) }; assertTrue(what()) }
    private fun closed(): String {
        val m = world.invite()
        runBlocking {
            val c = world.c.creatorPhone
            assertTrue(Invitations(c.store, c.keys, c.sync, { world.clock[0] }, world.c.rnd).close(id, m.id, world.c.hosts) is Invitations.Closed.Ok)
        }
        return m.link
    }

    @Test
    fun aClosedLinkSaysSoAtOnceAndSendsNothing() {
        val link = closed()
        runs.arrive(link)
        settle()
        assertEquals(JoinState.NoLongerValid, runs.results.value[id])
        assertEquals(0, watched.publishes)
    }

    @Test
    fun aTextTypedLetterByLetterStartsOneLookForTheCompleteLink() {
        val link = world.invite().link
        for (n in 1..link.length) runs.draft(link.take(n))
        settle()
        assertEquals(1, watched.queries)
        runs.draft(link)
        settle()
        assertEquals("the same text is not looked at twice", 1, watched.queries)
    }

    @Test
    fun theAnswerForAnOldTextDoesNotLandOnANewerOne() {
        val old = closed()
        val newer = world.invite().link
        watched.gate = CompletableDeferred()
        val gate = watched.gate!!
        runs.arrive(old)
        waitFor { watched.queries == 1 } // the look of the old text is out and waits
        runs.arrive(newer)
        waitFor { watched.queries == 2 }
        gate.complete(Unit)
        settle()
        assertNull(runs.results.value[id])
    }

    @Test
    fun aRequestThatWaitsOnThisPhoneOpensTheWaitingCardForANewLink() {
        val link = world.invite().link
        runs.draft(link)
        runs.start(link, "Dana")
        settle()
        assertTrue(runs.results.value[id] is JoinState.Waiting)
        val restarted = runsOf(phone)
        restarted.arrive(world.invite().link)
        waitFor { restarted.results.value[id] != null }
        assertTrue(restarted.results.value[id] is JoinState.Waiting)
    }

    @Test
    fun aNewInvitationClearsTheOldEndStateOfItsListAndTheSameTextKeepsIt() {
        val link = world.invite().link
        runs.draft(link)
        runs.start(link, "Dana")
        settle()
        runs.cancel(id)
        runBlocking { delay(100) }
        assertEquals(JoinState.Cancelled, runs.results.value[id])
        runs.arrive(link)
        settle()
        assertEquals("same text", JoinState.Cancelled, runs.results.value[id])
        runs.arrive(world.invite().link)
        settle()
        assertNull("new invitation", runs.results.value[id])
    }

    @Test
    fun aNewInvitationNeverClearsAWaitingRequest() {
        val link = world.invite().link
        runs.draft(link)
        runs.start(link, "Dana")
        settle()
        runs.arrive(world.invite().link)
        settle()
        assertTrue(runs.results.value[id] is JoinState.Waiting)
    }

    private fun closeIt(invitationId: String) = runBlocking {
        val c = world.c.creatorPhone
        assertTrue(Invitations(c.store, c.keys, c.sync, { world.clock[0] }, world.c.rnd).close(id, invitationId, world.c.hosts) is Invitations.Closed.Ok)
    }

    @Test
    fun theSameLinkArrivingAgainIsLookedAtAgain() {
        val m = world.invite()
        runs.arrive(m.link)
        settle()
        assertNull(runs.results.value[id])
        closeIt(m.id)
        runs.arrive(m.link)
        settle()
        assertEquals(JoinState.NoLongerValid, runs.results.value[id])
    }

    @Test
    fun aMemberWhoLeftIsNoLongerToldAlreadyMember() {
        val link = world.invite().link
        val member = world.c.phones[1]
        runs = runsOf(member)
        runs.arrive(link)
        settle()
        assertEquals(JoinState.AlreadyMember, runs.results.value[id])
        runBlocking { app.grocerylist.sync.Leave(member.store, member.keys).leave(id) }
        runs.arrive(link)
        settle()
        assertNull(runs.results.value[id])
    }

    @Test
    fun aLookThatEndsAfterTheRequestDoesNotCoverWaiting() {
        val m = world.invite()
        watched.gate = CompletableDeferred()
        val gate = watched.gate!!
        runs.arrive(m.link)
        waitFor { watched.queries == 1 } // the look waits
        runs.start(m.link, "Dana")
        settle()
        assertTrue(runs.results.value[id] is JoinState.Waiting)
        closeIt(m.id)
        gate.complete(Unit)
        settle()
        assertTrue(runs.results.value[id] is JoinState.Waiting)
    }

    @Test
    fun openingTheListKeepsAnInvitationThatWasNotUsed() {
        val link = world.invite().link
        runs.draft(link)
        settle()
        runs.forget(id)
        assertEquals(link, runs.incoming.value)
    }

    @Test
    fun openingTheListForgetsAnInvitationOfAMember() {
        runs = runsOf(world.c.phones[1])
        runs.arrive(world.invite().link)
        settle()
        runs.forget(id)
        assertNull(runs.incoming.value)
        assertNull(runs.results.value[id])
    }
}
