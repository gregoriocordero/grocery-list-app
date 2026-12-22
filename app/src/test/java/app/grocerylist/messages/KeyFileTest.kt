package app.grocerylist.messages

import android.util.AtomicFile
import androidx.test.core.app.ApplicationProvider
import app.grocerylist.crypto.Base64Text
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Robolectric runs the real android.util.AtomicFile on the computer's disk. */
@RunWith(RobolectricTestRunner::class)
class KeyFileTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private val member = Fixture.key(1).secret.bytes()
    private val token = Base64Text.encodeUrl(ByteArray(16) { 3 })
    private fun sample(): KeyData = KeyData(
        mapOf(token to ListKeys(member, 1, mapOf(0L to ByteArray(32) { 4 }, 1L to ByteArray(32) { 5 }))),
        MoveSlot.Ack(ByteArray(8) { 6 }),
        emptyMap(),
    )

    private fun file(): File = File(tmp.root, KeyFile.FILE_NAME)

    private fun keys(): KeyFile = KeyFile.inDirectory(tmp.root)

    @Test
    fun missingFileIsReportedAsMissing() {
        assertEquals(KeyFile.Load.Missing, keys().load())
    }

    @Test
    fun writeThenLoadRoundTrips() {
        val k = keys()
        val written = k.update { sample() } as KeyFile.Outcome.Written
        val loaded = (k.load() as KeyFile.Load.Ok).data
        assertArrayEquals(KeyFile.encode(written.data), KeyFile.encode(loaded))
        assertArrayEquals(KeyFile.encode(sample()), file().readBytes())
    }

    @Test
    fun ephemeralSlotRoundTrips() {
        val k = keys()
        k.update { d -> d.copy(move = MoveSlot.Ephemeral(ByteArray(32) { 8 })) }
        val move = (k.load() as KeyFile.Load.Ok).data.move as MoveSlot.Ephemeral
        assertArrayEquals(ByteArray(32) { 8 }, move.secret)
    }

    @Test
    fun wrongJsonIsDamagedAndNeverReplaced() {
        file().writeText("{\"v\":1,\"lists\":")
        val k = keys()
        assertTrue(k.load() is KeyFile.Load.Damaged)
        val before = file().readBytes()
        assertTrue(k.update { KeyData.EMPTY } is KeyFile.Outcome.Damaged)
        assertArrayEquals(before, file().readBytes())
    }

    @Test
    fun unknownVersionIsRefused() {
        val text = String(KeyFile.encode(sample()), Charsets.UTF_8).replaceFirst("\"v\":1", "\"v\":2")
        file().writeText(text)
        assertTrue(keys().load() is KeyFile.Load.Damaged)
    }

    @Test
    fun nonCanonicalTextIsRefused() {
        val text = String(KeyFile.encode(sample()), Charsets.UTF_8).replace(",", ", ")
        file().writeText(text)
        assertTrue(keys().load() is KeyFile.Load.Damaged)
    }

    @Test
    fun currentEpochMustHaveAKey() {
        val text = String(KeyFile.encode(sample()), Charsets.UTF_8).replace("\"current\":1", "\"current\":7")
        file().writeText(text)
        assertTrue(keys().load() is KeyFile.Load.Damaged)
    }

    @Test
    fun killedInTheMiddleOfAWriteKeepsTheOldFile() {
        val k = keys()
        k.update { sample() }
        // A write that never finishes: the new file is half written, the old one is in the backup
        val atomic = AtomicFile(file())
        val out = atomic.startWrite()
        out.write(KeyFile.encode(KeyData.EMPTY).copyOf(5))
        out.flush()
        // "kill": no finishWrite, no failWrite
        val loaded = (keys().load() as KeyFile.Load.Ok).data
        assertArrayEquals(KeyFile.encode(sample()), KeyFile.encode(loaded))
    }

    @Test
    fun parallelUpdatesAllLand() {
        val k = keys()
        val pool = Executors.newFixedThreadPool(8)
        for (t in 0 until 8) {
            pool.execute {
                for (i in 0 until 25) {
                    val tok = Base64Text.encodeUrl(ByteArray(16) { b -> (t * 25 + i + b).toByte() })
                    k.update { old -> old.copy(lists = old.lists + (tok to ListKeys(member, 0, mapOf(0L to ByteArray(32))))) }
                }
            }
        }
        pool.shutdown()
        assertTrue(pool.awaitTermination(50, TimeUnit.SECONDS))
        assertEquals(200, (k.load() as KeyFile.Load.Ok).data.lists.size)
    }

    @Test
    fun aPendingJoinSurvivesTheFileAndACopyKeepsIt() {
        val join = PendingJoin(ByteArray(16) { 7 }, 1_800_086_400L, listOf("relay-a.example", "relay-b.example"), member, "Bob \"B\" Ü", 1_800_000_000L, "{\"id\":\"x/y\"}")
        val k = keys()
        k.update { it.copy(joins = mapOf(token to join)) }
        k.update { it.copy(lists = it.lists + (token to ListKeys(member, 0, mapOf(0L to ByteArray(32))))) }
        val back = (keys().load() as KeyFile.Load.Ok).data.joins.getValue(token)
        assertEquals("Bob \"B\" Ü", back.name)
        assertEquals("{\"id\":\"x/y\"}", back.request)
        assertEquals(listOf("relay-a.example", "relay-b.example"), back.hosts)
        assertEquals(1_800_086_400L, back.expiry)
        assertTrue(back.joinKey.contentEquals(join.joinKey) && back.member.contentEquals(member))
        assertEquals("PendingJoin(redacted)", back.toString())
    }

    private fun received(n: Int, stored: Boolean) = Received(
        Move.Entry(ByteArray(16) { n.toByte() }, Fixture.key(n).secret, ByteArray(32) { (n + 1).toByte() }, n.toLong(), ByteArray(32) { (n + 2).toByte() }, ByteArray(16) { (n + 3).toByte() }),
        stored,
    )

    private fun open(): KeyData = sample().copy(
        move = MoveSlot.Ack(ByteArray(8) { 6 }, listOf("relay-a.example", "relay-b.example"),
            mapOf(Base64Text.encodeUrl(ByteArray(16) { 1 }) to received(1, true), Base64Text.encodeUrl(ByteArray(16) { 2 }) to received(2, false))),
    )

    @Test
    fun anOpenConfirmationWithItsListsRoundTripsAndStaysRedacted() {
        val k = keys()
        k.update { open() }
        val back = (keys().load() as KeyFile.Load.Ok).data
        assertArrayEquals(KeyFile.encode(open()), KeyFile.encode(back))
        val slot = back.move as MoveSlot.Ack
        assertEquals(listOf("relay-a.example", "relay-b.example"), slot.relays)
        val r = slot.lists.getValue(Base64Text.encodeUrl(ByteArray(16) { 2 }))
        assertEquals(false, r.stored)
        assertEquals(2L, r.entry.epoch)
        assertArrayEquals(ByteArray(32) { 4 }, r.entry.creatorPub)
        assertArrayEquals(ByteArray(16) { 5 }, r.entry.nonce16)
        assertArrayEquals(ByteArray(16) { 2 }, r.entry.listId16)
        assertEquals("Ack(redacted)", slot.toString())
        assertEquals("Received(redacted)", r.toString())
    }

    @Test
    fun anOpenConfirmationWithABadFieldIsRefused() {
        val good = String(KeyFile.encode(open()), Charsets.UTF_8)
        for (bad in listOf(
            good.replaceFirst("\"stored\":true", "\"stored\":1"),
            good.replaceFirst("\"nonce\":\"04", "\"nonce\":\"4"),
            good.replaceFirst("\"epoch\":1", "\"epoch\":-1"),
            good.replaceFirst("\"relays\":[\"relay-a.example\",\"relay-b.example\"]", "\"relays\":[1]"),
            good.replaceFirst(",\"stored\":true", ""),
        )) {
            file().writeText(bad)
            assertTrue(bad, keys().load() is KeyFile.Load.Damaged)
        }
    }
}
