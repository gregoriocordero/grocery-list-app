package app.grocerylist.shared

import app.grocerylist.shared.Fixture.K1
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Random

/** Robolectric: decoding uses Android's org.json, the one the app runs. */
@RunWith(RobolectricTestRunner::class)
class ListCodecDecodeTest {
    private val json = Fixture.json

    private fun decodeText(text: String): Decoded = ListCodec.decode(text.toByteArray(Charsets.UTF_8))

    /** Replaces [old] in the vector; [old] must occur exactly once. */
    private fun mutate(old: String, new: String): String {
        assertEquals("occurrences of $old", 1, json.split(old).size - 1)
        return json.replace(old, new)
    }

    private fun assertMalformed(text: String) {
        val r = decodeText(text)
        assertTrue("expected Malformed, got $r", r is Decoded.Malformed)
    }

    private fun assertImpossible(text: String) {
        assertEquals(Decoded.ImpossibleCounter, decodeText(text))
    }

    @Test
    fun vectorDecodesToFixture() {
        assertEquals(Decoded.Ok(Fixture.state()), decodeText(json))
    }

    @Test
    fun twoToTheFiftyThreeIsAcceptedAtEachIntegerPlace() {
        val max = "9007199254740992"
        val withMax = listOf(
            mutate("\"hi\":40,", "\"hi\":$max,"),
            mutate("\"name\":[3,", "\"name\":[$max,"),
            mutate("\"cn\":[21,", "\"cn\":[$max,"),
            mutate("\"d\":[4,", "\"d\":[$max,"),
            mutate("\"u\":[9,", "\"u\":[$max,"),
            mutate("\"k\":[14,", "\"k\":[$max,"),
            mutate(",2,[[", ",$max,[["),
            mutate(",0,0]", ",$max,0]"),
            mutate(",1,0]", ",$max,0]"),
            mutate(",2]", ",$max]"),
            mutate("\"t\":1798000000", "\"t\":$max"),
        )
        // hi is at least every counter (a decode rule), so each variant raises hi to the same limit
        for (text in withMax) assertTrue(decodeText(text.replace("\"hi\":40,", "\"hi\":$max,")) is Decoded.Ok)
    }

    @Test
    fun aboveTwoToTheFiftyThreeIsImpossibleAtEachIntegerPlace() {
        val places = listOf(
            "\"hi\":40," to "\"hi\":%s,",
            "\"name\":[3," to "\"name\":[%s,",
            "\"cn\":[21," to "\"cn\":[%s,",
            "\"d\":[4," to "\"d\":[%s,",
            "\"u\":[9," to "\"u\":[%s,",
            "\"k\":[14," to "\"k\":[%s,",
            ",2,[[" to ",%s,[[",
            ",0,0]" to ",%s,0]",
            ",1,0]" to ",%s,0]",
            ",2]" to ",%s]",
            "\"t\":1798000000" to "\"t\":%s",
            "\"v\":1," to "\"v\":%s,",
        )
        val tooBig = listOf("9007199254740993", "9223372036854775807", "9223372036854775808", "1e400")
        for ((old, pattern) in places) for (n in tooBig) {
            assertImpossible(mutate(old, pattern.format(n)))
        }
    }

    @Test
    fun negativeOrWrongNumbersAreMalformed() {
        assertMalformed(mutate("\"hi\":40,", "\"hi\":-1,"))
        assertMalformed(mutate(",0,0]", ",-1,0]"))
        assertEquals(Decoded.Malformed("forbidden number"), decodeText(mutate("\"hi\":40,", "\"hi\":-1e400,")))
        assertMalformed(mutate("\"hi\":40,", "\"hi\":\"40\","))
        assertMalformed(mutate("\"hi\":40,", "\"hi\":40.0,"))
        assertMalformed(mutate("\"hi\":40,", "\"hi\":null,"))
        assertMalformed(mutate("\"hi\":40,", "\"hi\":true,"))
    }

    @Test
    fun wrongShapesAreMalformed() {
        assertMalformed(mutate("\"v\":1,", "\"v\":\"1\","))
        assertMalformed(mutate("\"v\":1,", "\"v\":0,"))
        assertMalformed(mutate("\"v\":1,", ""))
        assertMalformed(mutate("\"relays\":[\"nos.lol\",\"relay.damus.io\"]", "\"relays\":[\"nos.lol\",5]"))
        assertMalformed(mutate(",\"relays\":[\"nos.lol\",\"relay.damus.io\"]", ""))
        assertMalformed(mutate("\"hi\":40,", "\"hi\":40,\"x\":1,"))
        assertMalformed(mutate("[10,\"$K1\",true]", "[10,\"$K1\",\"yes\"]"))
        assertMalformed(mutate("\"name\":[3,", "\"name\":[3,1,"))
        assertMalformed(mutate("\"APP00001\"", "\"app00001\""))
        assertMalformed(mutate("\"BAN00002\"", "\"BAN0I002\""))
        assertMalformed(mutate("\"DEAD0001\"", "\"DEAD001\""))
        assertMalformed(mutate("\"name\":[3,\"$K1\"", "\"name\":[3,\"${K1.uppercase()}\""))
        assertMalformed(mutate("\"name\":[3,\"$K1\"", "\"name\":[3,\"${K1.dropLast(1)}\""))
        assertMalformed(mutate("\"name\":[3,\"$K1\"", "\"name\":[3,\"${K1.dropLast(1)}g\""))
        assertMalformed(mutate("\"id\":\"Ab3dE5fG7hJ9kLmN2pQrSA\"", "\"id\":\"Ab3dE5fG7hJ9kLmN2pQrS+\""))
        assertMalformed(mutate("\"id\":\"Ab3dE5fG7hJ9kLmN2pQrSA\"", "\"id\":\"Ab3dE5fG7hJ9kLmN2pQrS\""))
        assertMalformed(mutate("\"s\":\"Zz9_-aB0cD1eF2gH3iJ4kA\"", "\"s\":\"Zz9_-aB0cD1eF2gH3iJ4k\""))
        assertMalformed(mutate("\"o\":false}", "\"o\":\"false\"}"))
        assertMalformed(mutate("[7,\"$K1\",true]", "[7,\"$K1\",1]"))
    }

    @Test
    fun tokensEndInAQgwBecauseFourBitsAreUnused() {
        assertTrue(decodeText(mutate("\"s\":\"Zz9_-aB0cD1eF2gH3iJ4kA\"", "\"s\":\"Zz9_-aB0cD1eF2gH3iJ4kw\"")) is Decoded.Ok)
        assertMalformed(mutate("\"s\":\"Zz9_-aB0cD1eF2gH3iJ4kA\"", "\"s\":\"Zz9_-aB0cD1eF2gH3iJ4kL\""))
        assertMalformed(mutate("\"s\":\"Zz9_-aB0cD1eF2gH3iJ4kA\"", "\"s\":\"Zz9_-aB0cD1eF2gH3iJ4k1\""))
        assertMalformed(mutate("\"id\":\"Ab3dE5fG7hJ9kLmN2pQrSA\"", "\"id\":\"Ab3dE5fG7hJ9kLmN2pQrSt\""))
    }

    @Test
    fun creatorNameMayBeNullUntilTyped() {
        assertTrue(decodeText(mutate("\"Ana\"]", "null]")) is Decoded.Ok)
        assertMalformed(mutate("\"cn\":[21,", ""))
    }

    @Test
    fun positionKeysOnlyAtoZNotEmptyNotEndingInA() {
        val K2 = Fixture.K2
        assertMalformed(mutate("$K2\",\"b\"]", "$K2\",\"ba\"]"))
        assertMalformed(mutate("$K2\",\"b\"]", "$K2\",\"B\"]"))
        assertMalformed(mutate("$K2\",\"b\"]", "$K2\",\"\"]"))
        assertMalformed(mutate("$K2\",\"b\"]", "$K2\",\"b1\"]"))
        assertMalformed(mutate("$K2\",\"b\"]", "$K2\",\"a\"]"))
        assertTrue(decodeText(mutate("$K2\",\"b\"]", "$K2\",\"bz\"]")) is Decoded.Ok)
    }

    @Test
    fun hostsAreDnsNames() {
        assertMalformed(mutate("\"nos.lol\"", "\"1.2.3.4\""))
        assertMalformed(mutate("\"nos.lol\"", "\"Nos.lol\""))
        assertMalformed(mutate("\"nos.lol\"", "\"nos.lol/x\""))
        assertMalformed(mutate("\"nos.lol\"", "\"wss://nos.lol\""))
        assertMalformed(mutate("\"nos.lol\"", "\"nos\""))
        assertMalformed(mutate("\"nos.lol\"", "\"-nos.lol\""))
        assertMalformed(mutate("\"nos.lol\"", "\"nos-.lol\""))
        assertMalformed(mutate("\"nos.lol\"", "\"nos.lol-\""))
        assertMalformed(mutate("\"nos.lol\"", "\"nos.lol.\""))
        assertMalformed(mutate("\"nos.lol\"", "\"nos.lol..x\""))
        assertTrue(decodeText(mutate("\"nos.lol\"", "\"nos.lo\"")) is Decoded.Ok)
        assertTrue(decodeText(mutate("\"nos.lol\"", "\"nos.xn--p1ai\"")) is Decoded.Ok)
    }

    @Test
    fun stringsMustBeWellFormedUnicode() {
        assertMalformed(mutate("\"Dana\\u000a\"", "\"\\ud800\""))
        assertMalformed(mutate("\"Fruit\"", "\"\\udc00\""))
        assertMalformed(mutate("\"Fruit\"", "\"Fr\u0001uit\""))
    }

    @Test
    fun onlyTheCanonicalBytesAreAccepted() {
        assertMalformed(mutate("[\"nos.lol\",\"relay.damus.io\"]", "[\"relay.damus.io\",\"nos.lol\"]"))
        assertMalformed(mutate("\"hi\":40", "\"hi\":040"))
        assertMalformed(json + "x")
        assertMalformed(json + "\n")
        assertMalformed(mutate("\"Weekly\"", "\"Week\\u006cy\""))
        assertMalformed(mutate("\"Weekly\"", "\"Weekly\"\u0020"))
    }

    @Test
    fun bytesAndSyntax() {
        assertMalformed("")
        assertMalformed("[]")
        assertMalformed("{")
        assertMalformed(json.substring(0, json.length / 2))
        val bytes = json.toByteArray(Charsets.UTF_8)
        val bad = bytes.copyOf().also { it[bytes.indexOf('W'.code.toByte())] = 0xff.toByte() }
        assertTrue(ListCodec.decode(bad) is Decoded.Malformed)
        assertTrue(ListCodec.decode(byteArrayOf(0xc0.toByte(), 0x80.toByte())) is Decoded.Malformed)
        val bom = byteArrayOf(0xef.toByte(), 0xbb.toByte(), 0xbf.toByte()) + bytes
        assertTrue(ListCodec.decode(bom) is Decoded.Malformed)
    }

    @Test
    fun nestingDeeperThanEightIsRejectedBeforeParsing() {
        val deep = "{\"v\":1,\"x\":" + "[".repeat(100_000) + "]".repeat(100_000) + "}"
        assertMalformed(deep)
        assertMalformed("{\"v\":1,\"x\":\"[[[[[[[[[[[[[[[[[[[[[[[[[[[\"}")
    }

    @Test
    fun versionAboveOneIsNewerVersionOnly() {
        assertEquals(Decoded.NewerVersion(2), decodeText(mutate("\"v\":1,", "\"v\":2,")))
        assertEquals(Decoded.NewerVersion(7), decodeText(mutate("\"v\":1,", "\"v\":7,\"future\":{\"x\":[1,2]},")))
        assertEquals(Decoded.NewerVersion(9007199254740992L), decodeText(mutate("\"v\":1,", "\"v\":9007199254740992,")))
        assertImpossible(mutate("\"v\":1,", "\"v\":9007199254740993,"))
    }

    @Test
    fun randomStatesRoundTrip1000() {
        val random = Random(20261220L)
        val pieces = arrayOf("", "a", "\"", "\\", "\n", "\u0001", "é", "€", "😀", "/", "\u2028", "x y", "\u007f")
        fun text() = (0 until random.nextInt(5)).joinToString("") { pieces[random.nextInt(pieces.size)] }
        fun hex(n: Int) = (0 until n).joinToString("") { "0123456789abcdef"[random.nextInt(16)].toString() }
        fun position(): String {
            val s = (0 until 1 + random.nextInt(6)).map { 'a' + random.nextInt(26) }.joinToString("")
            return if (s.endsWith("a")) s.dropLast(1) + "b" else s
        }
        fun long() = random.nextLong() and ((1L shl 53) - 1)
        fun stamp() = Stamp(long(), hex(64))
        fun <T> field(v: T) = Field(stamp(), v)
        fun id(known: MutableSet<String>) = Ids.next(known, random).also { known.add(it) }
        fun b64(n: Int) = (0 until n).joinToString("") { "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"[random.nextInt(64)].toString() }
        fun token() = b64(21) + "AQgw"[random.nextInt(4)]
        fun tallies() = (0 until random.nextInt(4)).associate { hex(64) to Tally(long(), long()) }

        repeat(1000) {
            val known = mutableSetOf<String>()
            val items = (0 until random.nextInt(5)).associate { _ ->
                id(known) to ItemRecord(
                    name = field(text()),
                    unit = field(if (random.nextBoolean()) null else text()),
                    toBuy = field(random.nextBoolean()),
                    buyQty = field(if (random.nextBoolean()) null else long()),
                    categoryId = field(id(known)),
                    position = field(position()),
                    tallies = tallies(),
                    count = if (random.nextBoolean()) null else CountRecord(stamp(), long(), tallies()),
                )
            }
            val categories = (0 until random.nextInt(3)).associate {
                id(known) to CategoryRecord(field(text()), field(position()), field(random.nextBoolean()))
            }
            val state = ListState(
                id = token(),
                hi = (1L shl 53) - 1,
                name = field(text()),
                creatorName = field(if (random.nextBoolean()) null else text()),
                categories = categories,
                items = items,
                deletedItems = (0 until random.nextInt(3)).map { id(known) }.toSet(),
                adds = (0 until random.nextInt(3)).map {
                    AddRecord(hex(64), text(), hex(64), hex(128), id(known))
                }.toSet(),
                invitations = (0 until random.nextInt(3)).associate {
                    val k = id(known)
                    k to Invitation(k, token(), long(), random.nextBoolean(), random.nextBoolean())
                },
                relays = (0 until random.nextInt(4)).map { "h${random.nextInt(1000)}.example.org" }.toSet(),
            )
            val bytes = ListCodec.encode(state)
            val decoded = ListCodec.decode(bytes)
            assertEquals(Decoded.Ok(state), decoded)
            assertTrue(ListCodec.encode((decoded as Decoded.Ok).state).contentEquals(bytes))
        }
    }
}
