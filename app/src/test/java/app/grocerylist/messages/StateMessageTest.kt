package app.grocerylist.messages

import app.grocerylist.crypto.Aead
import app.grocerylist.crypto.Base64Text
import app.grocerylist.crypto.Derive
import app.grocerylist.crypto.Nostr
import app.grocerylist.shared.Field
import app.grocerylist.shared.ListCodec
import app.grocerylist.shared.Stamp
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets.UTF_8
import java.util.zip.GZIPOutputStream

@RunWith(RobolectricTestRunner::class)
class StateMessageTest {
    private val alice = Fixture.key(1)
    private val bob = Fixture.key(2)
    private val carol = Fixture.key(3)
    private val listId = Fixture.listId(alice)
    private val epoch = 0L
    private val k0 = ByteArray(32) { (it + 9).toByte() }
    private val roster = setOf(Fixture.hex(alice), Fixture.hex(bob))
    private val state = Fixture.state(listId, alice)

    private fun sealed(movedAck: ByteArray? = null) =
        StateMessage.seal(alice, state, listId, epoch, k0, movedAck, Fixture.NOW, Fixture.rnd())

    @Test
    fun roundTripThroughJsonText() {
        val s = sealed()
        val opened = StateMessage.openJson(s.json, roster, listId, epoch, k0)
        assertTrue(opened is StateMessage.Opened.Ok)
        opened as StateMessage.Opened.Ok
        assertArrayEquals(ListCodec.encode(state), ListCodec.encode(opened.state))
        assertEquals(null, opened.movedAck)
    }

    @Test
    fun movedAckComesBack() {
        val ack = Move.ack(ByteArray(32) { 5 })
        val opened = StateMessage.open(sealed(ack).event, roster, listId, epoch, k0) as StateMessage.Opened.Ok
        assertArrayEquals(ack, opened.movedAck)
    }

    @Test
    fun sizeIsTheMeasuredJson() {
        val s = sealed()
        assertEquals(s.json.toByteArray(UTF_8).size, s.size)
        assertEquals(Nostr.toJson(s.event), s.json)
    }

    @Test
    fun gzipHasNoTimeStamp() {
        val gz = StateMessage.gzip("hello".toByteArray())
        // RFC 1952: bytes 4 to 7 are MTIME; zero means no time stamp
        assertArrayEquals(ByteArray(4), gz.copyOfRange(4, 8))
    }

    @Test
    fun tamperedContentFailsTheSignature() {
        val e = sealed().event
        val tampered = e.copy(content = Base64Text.encode(ByteArray(60) { 1 }))
        assertEquals(StateMessage.Reason.BadSignature, ignored(StateMessage.open(tampered, roster, listId, epoch, k0)))
    }

    @Test
    fun wrongKind() {
        val e = Fixture.signed(alice, Fixture.NOW, 2931, listOf(listOf("d", Derive.dState(k0))), "x")
        assertEquals(StateMessage.Reason.WrongKind, ignored(StateMessage.open(e, roster, listId, epoch, k0)))
    }

    @Test
    fun replayedOldEpochEventHasTheWrongDTag() {
        val old = sealed().event
        val k1 = ByteArray(32) { (it + 77).toByte() }
        assertEquals(StateMessage.Reason.WrongD, ignored(StateMessage.open(old, roster, listId, 1, k1)))
    }

    @Test
    fun twoDTagsAreRefused() {
        val s = sealed().event
        val twice = Fixture.signed(alice, s.createdAt, s.kind, listOf(listOf("d", Derive.dState(k0)), listOf("d", Derive.dState(k0))), s.content)
        assertEquals(StateMessage.Reason.WrongD, ignored(StateMessage.open(twice, roster, listId, epoch, k0)))
    }

    @Test
    fun authorNotInRoster() {
        val e = StateMessage.seal(carol, state, listId, epoch, k0, null, Fixture.NOW, Fixture.rnd()).event
        assertEquals(StateMessage.Reason.NotInRoster, ignored(StateMessage.open(e, roster, listId, epoch, k0)))
    }

    @Test
    fun wrongKeyFailsTheDTagBeforeDecryption() {
        val e = sealed().event
        val wrongKey = ByteArray(32) { 3 }
        assertEquals(StateMessage.Reason.WrongD, ignored(StateMessage.open(e, roster, listId, epoch, wrongKey)))
    }

    @Test
    fun wrongListIdInsideTheSnapshot() {
        // Same key and AAD as list A, but the state says list B: only the listId check catches it.
        val listB = Fixture.listId(bob)
        val plain = byteArrayOf(0) + ListCodec.encode(Fixture.state(listB, alice))
        val content = Base64Text.encode(Aead.seal(k0, Aead.aad(listId, epoch, "state"), StateMessage.gzip(plain)))
        val e = Fixture.signed(alice, Fixture.NOW, Fixture.GROCERY, listOf(listOf("d", Derive.dState(k0))), content)
        assertEquals(StateMessage.Reason.WrongList, ignored(StateMessage.open(e, roster, listId, epoch, k0)))
    }

    @Test
    fun gzipBombStopsAtTheLimit() {
        val bomb = ByteArrayOutputStream()
        GZIPOutputStream(bomb).use { out ->
            val chunk = ByteArray(1 shl 20)
            repeat(64) { out.write(chunk) }
        }
        val content = Base64Text.encode(Aead.seal(k0, Aead.aad(listId, epoch, "state"), bomb.toByteArray()))
        val e = Fixture.signed(alice, Fixture.NOW, Fixture.GROCERY, listOf(listOf("d", Derive.dState(k0))), content)
        assertEquals(StateMessage.Reason.TooLarge, ignored(StateMessage.open(e, roster, listId, epoch, k0)))
    }

    @Test
    fun impossibleCounterNamesTheAuthor() {
        val bad = state.copy(name = Field(Stamp(Limits.MAX_INTEGER + 1, Fixture.hex(alice)), "Weekly"))
        val e = StateMessage.seal(alice, bad, listId, epoch, k0, null, Fixture.NOW, Fixture.rnd()).event
        val r = StateMessage.open(e, roster, listId, epoch, k0)
        assertEquals(StateMessage.Opened.ImpossibleCounter(Fixture.hex(alice)), r)
    }

    @Test
    fun newerFormatVersionIsReported() {
        val plain = byteArrayOf(0) + """{"v":2}""".toByteArray(UTF_8)
        val content = Base64Text.encode(Aead.seal(k0, Aead.aad(listId, epoch, "state"), StateMessage.gzip(plain)))
        val e = Fixture.signed(alice, Fixture.NOW, Fixture.GROCERY, listOf(listOf("d", Derive.dState(k0))), content)
        assertEquals(StateMessage.Opened.NewerVersion(2), StateMessage.open(e, roster, listId, epoch, k0))
    }

    @Test
    fun garbageJsonIsMalformed() {
        assertEquals(StateMessage.Reason.Malformed, ignored(StateMessage.openJson("{not json", roster, listId, epoch, k0)))
        val e = Fixture.signed(alice, Fixture.NOW, Fixture.GROCERY, listOf(listOf("d", Derive.dState(k0))), "AAAA")
        assertEquals(StateMessage.Reason.Undecryptable, ignored(StateMessage.open(e, roster, listId, epoch, k0)))
    }

    @Test
    fun sealRequiresTheListIdOfTheState() {
        try {
            StateMessage.seal(alice, Fixture.state(Fixture.listId(bob), alice), listId, epoch, k0, null, Fixture.NOW)
            throw AssertionError("expected IllegalArgumentException")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message.orEmpty().contains("state id"))
        }
    }

    private fun ignored(r: StateMessage.Opened): StateMessage.Reason = (r as StateMessage.Opened.Ignored).reason
}
