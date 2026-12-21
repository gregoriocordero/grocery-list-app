package app.grocerylist.crypto

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.random.Random

/** NIP-01 ids and signatures; the four public relay-test events are the vectors (their keys are not in the repo). */
@RunWith(RobolectricTestRunner::class)
class NostrEventTest {
    private val raw: List<String> by lazy {
        val arr = JSONObject(Vectors.text("nip01-events.json")).getJSONArray("events")
        (0 until arr.length()).map { arr.getJSONObject(it).toString() }
    }
    private val originals: List<NostrEvent> by lazy { raw.map { Nostr.fromJson(it)!! } }

    @Test fun publicRelayTestEventsVerify() {
        assertEquals(4, originals.size)
        assertEquals(listOf(2931, 33217, 33217, 33217), originals.map { it.kind })
        for (e in originals) assertTrue(e.id, Nostr.verify(e))
        assertEquals(GROCERY_KIND, 33217)
    }

    @Test fun tamperedEventsFail() {
        val e = originals[1]
        assertFalse(Nostr.verify(e.copy(content = e.content + "x")))
        assertFalse(Nostr.verify(e.copy(createdAt = e.createdAt + 1)))
        assertFalse(Nostr.verify(e.copy(kind = 33218)))
        assertFalse(Nostr.verify(e.copy(tags = listOf(listOf("d", "00")))))
        assertFalse(Nostr.verify(e.copy(id = e.id.uppercase())))
        assertFalse(Nostr.verify(e.copy(id = e.id.replaceRange(0, 1, if (e.id[0] == '0') "1" else "0"))))
        assertFalse(Nostr.verify(e.copy(sig = e.sig.replaceRange(127, 128, if (e.sig.last() == '0') "1" else "0"))))
        assertFalse(Nostr.verify(e.copy(pubkey = Hex.encode(Schnorr.publicKey(SecretKey.fromBytes(ByteArray(32) { 9 })!!)))))
        assertFalse(Nostr.verify(e.copy(sig = "")))
        assertFalse(Nostr.verify(e.copy(pubkey = "zz")))
    }

    @Test fun serializationEscapesAsNip01Lists() {
        val content = "a\"b\\c\nd\re\tf\b\u000C\u0001\u00e9\uD83D\uDE00"
        val s = Nostr.serialize("00".repeat(32), 1, 1, emptyList(), content)
        val expected = "[0,\"" + "00".repeat(32) + "\",1,1,[]," + "\"a\\\"b\\\\c\\nd\\re\\tf\\b\\f\\u0001\u00e9\uD83D\uDE00\"]"
        assertEquals(expected, s)
        // a control character other than the named ones is written as \u00xx, and a tag value is escaped the same way
        assertEquals("[0,\"" + "00".repeat(32) + "\",1,1,[[\"t\\u001f\"]],\"\"]",
            Nostr.serialize("00".repeat(32), 1, 1, listOf(listOf("t\u001f")), ""))
    }

    @Test fun signThenParseBack() {
        val secret = SecretKey.fromBytes(ByteArray(32) { 4 })!!
        val e = Nostr.sign(secret, 1_797_719_279L, GROCERY_KIND, listOf(listOf("d", "abc"), listOf("t", "x\"y")), "content ✓\n")
        assertTrue(Nostr.verify(e))
        val back = Nostr.fromJson(Nostr.toJson(e))
        assertEquals(e, back)
        assertTrue(Nostr.verify(back!!))
        assertFalse(e.toString().contains(Hex.encode(secret.bytes())))
    }

    @Test fun hostileJsonIsRefusedWithoutThrowing() {
        val valid = raw[1]
        val bad = listOf(
            "", "null", "[]", "{}", "{\"id\":1}", "\"x\"", "[".repeat(100_000), "{\"a\":".repeat(10_000),
            valid.replace("\"kind\":33217", "\"kind\":65536"),
            valid.replace("\"kind\":33217", "\"kind\":33217.0"),
            valid.replace("\"kind\":33217", "\"kind\":\"33217\""),
            valid.replace("\"created_at\":1797719279", "\"created_at\":-1"),
            valid.replace("\"created_at\":1797719279", "\"created_at\":1.5"),
            valid.replace("\"created_at\":1797719279", "\"created_at\":1e400"),
            valid.replace("\"tags\":[[", "\"tags\":[[1,"),
            valid.replace("\"content\":", "\"content\":null,\"x\":"),
            valid.dropLast(1),
            valid + "x",
            "{\"id\":\"" + "A".repeat(64) + "\"}",
            valid.replace(originals[1].id, originals[1].id.uppercase()),
            "{" + "\"x\":\"" + "a".repeat(300_000) + "\"}",
        )
        for (text in bad) {
            val result = try {
                Nostr.fromJson(text)
            } catch (t: Throwable) {
                throw AssertionError("fromJson threw on ${text.take(40)}", t)
            }
            if (result != null) assertFalse("accepted ${text.take(60)}", Nostr.verify(result))
        }
        assertNull(Nostr.fromJson("[".repeat(100_000)))
        assertNull(Nostr.fromJson(valid.replace("\"kind\":33217", "\"kind\":65536")))
        assertNull(Nostr.fromJson(valid.replace("\"created_at\":1797719279", "\"created_at\":1.5")))
    }

    @Test fun unknownKeysAreIgnoredAndTheSignatureStillDecides() {
        val valid = raw[1]
        val withExtra = valid.replace("\"sig\"", "\"extra\":{\"a\":[1]},\"sig\"")
        val e = Nostr.fromJson(withExtra)
        assertNotNull(e)
        assertEquals(Nostr.fromJson(valid), e)
        assertTrue(Nostr.verify(e!!))
        // a missing field is still refused
        assertNull(Nostr.fromJson(valid.replace("\"sig\":", "\"sigx\":")))
    }

    @Test fun fromJsonObjectMatchesFromJson() {
        val valid = raw[1]
        val frame = JSONArray().put("EVENT").put("sub1").put(JSONObject(valid))
        assertEquals(Nostr.fromJson(valid), Nostr.fromJsonObject(frame.getJSONObject(2)))
        assertNull(Nostr.fromJsonObject(JSONObject(valid).apply { remove("sig") }))
        assertFalse(Nostr.tooDeep(frame.toString(), 4))
        assertTrue(Nostr.tooDeep(frame.toString(), 3))
    }

    @Test fun loneSurrogateInContentFailsVerify() {
        val text = raw[1].replace("\"content\":\"", "\"content\":\"\\ud800")
        val e = Nostr.fromJson(text)
        assertNotNull(e)
        assertFalse(Nostr.verify(e!!))
    }

    private fun mutate(s: String, rnd: Random): String {
        val alphabet = "0123456789abcdefABCDEF\"\\[]{},:.-+e nulltruefalse"
        val sb = StringBuilder(s)
        repeat(1 + rnd.nextInt(3)) {
            val pos = rnd.nextInt(sb.length)
            when (rnd.nextInt(4)) {
                0 -> sb.setCharAt(pos, alphabet[rnd.nextInt(alphabet.length)])
                1 -> sb.deleteCharAt(pos)
                2 -> sb.insert(pos, alphabet[rnd.nextInt(alphabet.length)])
                else -> sb.setCharAt(pos, (sb[pos].code xor (1 shl rnd.nextInt(7))).toChar())
            }
        }
        return sb.toString()
    }

    @Test fun fuzzFiveThousandMutatedEvents() {
        val rnd = Random(0x1717)
        var accepted = 0
        var parsed = 0
        repeat(5000) { i ->
            val index = i % raw.size
            val text = mutate(raw[index], rnd)
            val e = try {
                Nostr.fromJson(text)
            } catch (t: Throwable) {
                throw AssertionError("fromJson threw on mutation $i", t)
            }
            if (e != null) {
                parsed++
                val ok = try {
                    Nostr.verify(e)
                } catch (t: Throwable) {
                    throw AssertionError("verify threw on mutation $i", t)
                }
                // a mutation that changes no field (whitespace, an escape spelled differently) may still verify; a changed event must not
                if (ok) {
                    accepted++
                    assertEquals("false accept on mutation $i", originals[index], e)
                }
            }
        }
        println("FUZZ events: 5000 mutations, %d parsed, %d verified (all equal to the original)".format(parsed, accepted))
    }

    @Test fun timingOfOneVerification() {
        val e = originals[1]
        repeat(10) { Nostr.verify(e) }
        val t = System.nanoTime()
        repeat(100) { assertTrue(Nostr.verify(e)) }
        println("TIMING JVM (not Android): event verify %.3f ms (JSON parse not included)".format((System.nanoTime() - t) / 1e8))
    }
}
