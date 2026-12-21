package app.grocerylist.crypto

import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.random.Random

/**
 * NIP-44 v2 on our own vector file, nip44-own-vectors.json: same groups and layout as the official file,
 * made by tools/nip44_reference.py (independent Python) after that script passed all lines of the official file.
 * Group sizes: 35 get_conversation_key, 32 get_message_keys, 24 calc_padded_len, 10 encrypt_decrypt,
 * 3 encrypt_decrypt_long_msg (104 valid rows); 4 encrypt_msg_lengths, 5 get_conversation_key, 12 decrypt (21 invalid rows).
 * The official file is run by OfficialNip44FileTest, only when its path is given.
 */
@RunWith(RobolectricTestRunner::class)
class Nip44Test {
    private val v2 by lazy { JSONObject(Vectors.text("nip44-own-vectors.json")).getJSONObject("v2") }

    private fun hex(s: String): ByteArray = Hex.decode(s)!!

    @Test fun everyLineOfOwnFile() {
        val counts = Nip44Vectors.check(v2)
        assertEquals(104, counts.valid)
        assertEquals(21, counts.invalid)
    }

    /** Random edits to [s] that always change it. */
    private fun mutate(s: String, rnd: Random): String {
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/=#!"
        while (true) {
            val sb = StringBuilder(s)
            when (rnd.nextInt(5)) {
                0 -> sb.setCharAt(rnd.nextInt(sb.length), alphabet[rnd.nextInt(alphabet.length)])
                1 -> sb.deleteCharAt(rnd.nextInt(sb.length))
                2 -> sb.insert(rnd.nextInt(sb.length + 1), alphabet[rnd.nextInt(alphabet.length)])
                3 -> sb.setLength(rnd.nextInt(sb.length))
                else -> { sb.append(alphabet[rnd.nextInt(alphabet.length)]); if (rnd.nextBoolean()) sb.setCharAt(0, 'A') }
            }
            if (sb.toString() != s) return sb.toString()
        }
    }

    @Test fun fuzzFiveThousandMutatedPayloads() {
        val rows = v2.getJSONObject("valid").getJSONArray("encrypt_decrypt")
        val cases = (0 until rows.length()).map { rows.getJSONObject(it) }.map {
            it.getString("payload") to hex(it.getString("conversation_key"))
        }
        val rnd = Random(0x4444)
        var accepted = 0
        repeat(5000) { i ->
            val (payload, ck) = cases[i % cases.size]
            val mutated = mutate(payload, rnd)
            val out = try {
                Nip44.decrypt(mutated, ck)
            } catch (t: Throwable) {
                throw AssertionError("decrypt threw on mutation $i", t)
            }
            if (out != null) accepted++
        }
        assertEquals("false accepts", 0, accepted)
    }

    @Test fun fuzzThousandMutatedKeysAndRandomPayloads() {
        val rows = v2.getJSONObject("valid").getJSONArray("encrypt_decrypt")
        val c = rows.getJSONObject(0)
        val payload = c.getString("payload")
        val ck = hex(c.getString("conversation_key"))
        val rnd = Random(0x5555)
        var accepted = 0
        repeat(1000) {
            val badKey = ck.copyOf().also { it[rnd.nextInt(32)] = (it[rnd.nextInt(32)].toInt() + 1 + rnd.nextInt(255)).toByte() }
            if (!badKey.contentEquals(ck) && Nip44.decrypt(payload, badKey) != null) accepted++
            val junk = String(CharArray(rnd.nextInt(132, 400)) { "ABCDEFGHabcdefgh0123456789+/".random(rnd) }) + "=="
            if (Nip44.decrypt(junk, ck) != null) accepted++
        }
        assertEquals("false accepts", 0, accepted)
    }
}
