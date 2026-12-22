package app.grocerylist.sync

import app.grocerylist.crypto.Base64Text
import app.grocerylist.crypto.Hex
import app.grocerylist.crypto.Schnorr
import app.grocerylist.messages.KeyFile
import app.grocerylist.shared.Outcome
import app.grocerylist.shared.renameList
import app.grocerylist.R
import app.grocerylist.data.Lists
import app.grocerylist.ui.Notice
import app.grocerylist.ui.ShareTools
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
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

/**
 * FullDiskTest for the sharing code: a database whose writes all fail with SQLITE_FULL. A sync round, an approve and a join must end
 * in a result or a quiet retry, never in an exception, and the key file and the rows must still fit together: after
 * the disk is free again the next call finishes the work. Invented data only.
 */
@RunWith(RobolectricTestRunner::class)
class SharingFullDiskTest {
    @get:Rule val tmp = TemporaryFolder()
    private val now = 1_800_000_000L

    private fun cluster(seed: Long): Cluster {
        val c = Cluster(tmp.newFolder("c$seed"), Cluster.ctx(), FakeRelays(Random(seed)).apply { healthy() }, seed) { now }
        c.setUp()
        return c
    }

    private val tables = listOf("lists", "categories", "items")

    /** A real SQLITE_FULL: the database may not grow, and every write first needs a megabyte. */
    private fun breakWrites(p: Phone) {
        val sql = p.db.openHelper.writableDatabase
        sql.execSQL("CREATE TABLE IF NOT EXISTS filler (b BLOB)")
        val pages = sql.query("PRAGMA page_count").use { it.moveToFirst(); it.getLong(0) }
        sql.query("PRAGMA max_page_count = $pages").use { it.moveToFirst() }
        for (t in tables) for (op in listOf("INSERT", "UPDATE", "DELETE")) {
            sql.execSQL("CREATE TRIGGER no_${op}_$t BEFORE $op ON $t BEGIN INSERT INTO filler VALUES (zeroblob(1000000)); END")
        }
    }

    private fun freeDisk(p: Phone) {
        val sql = p.db.openHelper.writableDatabase
        for (t in tables) for (op in listOf("INSERT", "UPDATE", "DELETE")) sql.execSQL("DROP TRIGGER no_${op}_$t")
        sql.query("PRAGMA max_page_count = 1000000").use { it.moveToFirst() }
    }

    @Test
    fun aSyncRoundOnAFullDiskStopsQuietlyAndTheNextRoundFinishes() = runBlocking {
        val c = cluster(201)
        val (creator, member) = c.phones[0] to c.phones[1]
        creator.store.update(c.listId) { s -> (renameList(s, creator.hex, "Zorblax") as Outcome.Done).state }
        assertTrue(creator.sync.round(c.listId, emptyList()) is Sync.Outcome.Done)

        breakWrites(member)
        val out = member.sync.round(c.listId, emptyList())
        assertTrue(out.toString(), out is Sync.Outcome.Stopped)
        assertFalse("nothing was merged", member.store.read(c.listId)!!.name.value == "Zorblax")

        freeDisk(member)
        assertTrue(member.sync.round(c.listId, emptyList()) is Sync.Outcome.Done)
        assertEquals("Zorblax", member.store.read(c.listId)!!.name.value)
    }

    @Test
    fun anApproveOnAFullDiskShowsTheSaveMessageAndTheSecondTryWorks() = runBlocking {
        val c = cluster(202)
        val creator = c.phones[0]
        val id = (Invitations(creator.store, creator.keys, creator.sync, { now }, c.rnd).make(c.listId, false, emptyList()) as Invitations.Made.Ok).id
        val joinKey = Base64Text.decodeUrl(creator.store.read(c.listId)!!.invitations[id]!!.secret)!!
        val kp = Schnorr.generate(c.rnd)
        c.relays.publish(c.urls, app.grocerylist.messages.JoinRequest.make(kp, "Bob", c.listId16, joinKey, now, c.rnd))
        val bob = Hex.encode(kp.publicKey)
        val code = app.grocerylist.crypto.Derive.checkCode(c.listId16, kp.publicKey)
        val invitations = Invitations(creator.store, creator.keys, creator.sync, { now }, c.rnd)
        val approve = Approve(creator.store, creator.keys, creator.sync, { now }, c.rnd)
        val keysBefore = (creator.keys.load() as KeyFile.Load.Ok).data

        breakWrites(creator)
        val tools = ShareTools(
            Share(creator.store, creator.keys, creator.sync), invitations, Requests(creator.store, creator.keys, creator.sync, { now }), approve,
            Remove(creator.store, creator.keys, creator.sync, { now }), Leave(creator.store, creator.keys), ListRelays(creator.store),
            creator.store, Lists(creator.store, creator.keys), { emptyList() }, { block -> runBlocking { block() } }, {}, { now },
        )
        val work = tools.work(c.listId)
        work.typedCode.value = code
        assertTrue(tools.approve(c.listId, id, bob, "Bob"))
        assertEquals(Notice(R.string.save_failed), work.notice.value)
        assertFalse(work.busy.value)
        assertEquals(keysBefore.lists.keys, (creator.keys.load() as KeyFile.Load.Ok).data.lists.keys)
        assertFalse(creator.store.read(c.listId)!!.adds.any { it.member == bob })

        freeDisk(creator)
        assertTrue(tools.approve(c.listId, id, bob, "Bob"))
        assertTrue(creator.store.read(c.listId)!!.adds.any { it.member == bob })
    }

    @Test
    fun aJoinOnAFullDiskKeepsThePendingJoinAndTheNextCheckFinishes() = runBlocking {
        val c = cluster(203)
        val creator = c.phones[0]
        val kp = Schnorr.generate(c.rnd)
        val joiner = Phone(kp, kp.secret.bytes(), tmp.newFolder("j203"), Cluster.ctx(), c.relays, { now }, c.rnd)
        val invs = Invitations(creator.store, creator.keys, creator.sync, { now }, c.rnd)
        val made = invs.make(c.listId, false, emptyList()) as Invitations.Made.Ok
        val join = Join(joiner.store, joiner.keys, joiner.sync, { now }, c.rnd)
        val waiting = join.start(made.link, "Bob", emptyList()) as JoinState.Waiting
        val pendingKey = (joiner.keys.load() as KeyFile.Load.Ok).data.joins.getValue(c.listId).member
        val bob = Hex.encode(Schnorr.publicKey(app.grocerylist.crypto.SecretKey.fromBytes(pendingKey)!!))
        val ok = Approve(creator.store, creator.keys, creator.sync, { now }, c.rnd).approve(c.listId, made.id, bob, waiting.code, "Bob", emptyList())
        assertTrue(ok.toString(), ok is Approve.Made.Ok)

        breakWrites(joiner)
        // As JoinRuns runs it: in the app's scope, which ends a disk failure quietly.
        val crashes = java.util.concurrent.CopyOnWriteArrayList<Throwable>()
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, e -> crashes += e }
        try {
            CoroutineScope(SupervisorJob() + quietDiskFailure).launch { join.check(c.listId, emptyList()) }.join()
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(before)
        }
        assertEquals(emptyList<Throwable>(), crashes)
        assertNotNull("the pending join stays", (joiner.keys.load() as KeyFile.Load.Ok).data.joins[c.listId])
        assertNull("no row without the disk", joiner.store.read(c.listId))

        freeDisk(joiner)
        assertEquals(JoinState.Joined(c.listId), join.check(c.listId, emptyList()))
        assertNotNull(joiner.store.read(c.listId))
        assertTrue((joiner.keys.load() as KeyFile.Load.Ok).data.joins.isEmpty())
    }
}
