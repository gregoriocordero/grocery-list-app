package app.grocerylist.shared

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.Base64
import java.util.Random
import java.util.zip.Deflater
import java.util.zip.GZIPOutputStream

/**
 * Regression for the refusal at the size limit: the event of a worst and a realistic list at the table's
 * item counts must stay within 48,000 bytes. Invented data. Event = JSON template + base64(gzip(canonical)
 * + 28 bytes), the same arithmetic as the size table with its roster extras, list meta and 2000 marks.
 */
class SizeReportTest {
    private val words = listOf("Milk", "Bread", "Apple", "Rice", "Tuna", "Soap", "Tea", "Pear", "Oat", "Salt")
    private val units = listOf("pz", "kg", "g", "l")

    private fun key(seed: Int, k: Int): String =
        MessageDigest.getInstance("SHA-256").digest("$seed:$k".toByteArray()).joinToString("") { "%02x".format(it) }

    private fun position(i: Int): String {
        var n = i + 1
        val sb = StringBuilder()
        while (n > 0) { sb.append('a' + n % 26); n /= 26 }
        return sb.reverse().toString() + "b"
    }

    private fun synthetic(members: Int, live: Int, marks: Int, worst: Boolean, seed: Long = 1): ListState {
        val rng = Random(seed)
        val keys = (0 until members).map { key(seed.toInt(), it) }
        var counter = 0L
        fun stamp() = Stamp(++counter, keys[rng.nextInt(members)])
        val known = mutableSetOf<String>()
        val cats = (0 until 12).associate {
            Ids.next(known, rng) to CategoryRecord(
                Field(stamp(), "Cat ${words[it % words.size]}"), Field(stamp(), position(it)), Field(stamp(), false),
            )
        }
        val items = (0 until live).associate { i ->
            val id = Ids.next(known, rng)
            val changers = if (worst) keys else listOf(keys[rng.nextInt(members)], keys[rng.nextInt(members)])
            val tallies = changers.associateWith { val a = 1 + rng.nextInt(9); Tally(a.toLong(), rng.nextInt(a + 1).toLong()) }
            val withCount = worst || rng.nextDouble() < 0.1
            id to ItemRecord(
                name = Field(stamp(), words[i % words.size]),
                unit = Field(stamp(), units[i % units.size]),
                toBuy = Field(stamp(), rng.nextBoolean()),
                buyQty = Field<Long?>(stamp(), null),
                categoryId = Field(stamp(), cats.keys.elementAt(rng.nextInt(cats.size))),
                position = Field(stamp(), position(i)),
                tallies = tallies,
                count = if (withCount) CountRecord(stamp(), rng.nextInt(10).toLong(), tallies) else null,
            )
        }
        val dead = (0 until marks).map { Ids.next(known, rng) }.toSet()
        return ListState(
            id = "Ab3dE5fG7hJ9kLmN2pQrSA",
            hi = counter,
            name = Field(stamp(), "Weekly shopping list"),
            creatorName = Field(stamp(), "Ana"),
            categories = cats,
            items = items,
            deletedItems = dead,
            adds = (0 until members).map { AddRecord(keys[it], "Name$it", keys[0], "d".repeat(128), Ids.next(known, rng)) }.toSet(),
            invitations = (0 until 3).associate {
                val k = Ids.next(known, rng)
                k to Invitation(k, "A".repeat(21) + "A", 1798000000L + it, false, false)
            },
            relays = setOf("relay.damus.io", "nos.lol", "relay.primal.net", "nostr.bitcoiner.social"),
        )
    }

    private fun gzip(data: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        object : GZIPOutputStream(out) {
            init { def.setLevel(Deflater.BEST_COMPRESSION) }
        }.use { it.write(data) }
        return out.toByteArray()
    }

    private fun eventBytes(state: ListState): Int {
        val content = Base64.getEncoder().encodeToString(gzip(ListCodec.encode(state)) + ByteArray(28))
        val template = "{\"id\":\"${"a".repeat(64)}\",\"pubkey\":\"${"b".repeat(64)}\",\"created_at\":1798000000," +
            "\"kind\":30078,\"tags\":[[\"d\",\"${"c".repeat(64)}\"]],\"content\":\"\",\"sig\":\"${"d".repeat(128)}\"}"
        return template.length + content.length
    }

    @Test
    fun worstAndRealisticListsStayWithinFortyEightThousandBytes() {
        val worst = eventBytes(synthetic(members = 8, live = 229, marks = 2000, worst = true))
        val realistic = eventBytes(synthetic(members = 2, live = 433, marks = 2000, worst = false))
        assertTrue("worst event $worst bytes", worst <= 48_000)
        assertTrue("realistic event $realistic bytes", realistic <= 48_000)
    }
}
