package app.grocerylist.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.Random

/** Pure JVM. Invented names only. */
class ListFileTest {
    private val item = ItemData(name = "Oat milk", unit = "1 l", toBuy = true, buyNumber = 2, stock = 0)
    private val sample = ListData(
        name = "Weekend",
        categories = listOf(
            CategoryData("Dairy", listOf(item, item.copy(name = "Cheese", unit = null, toBuy = false, buyNumber = null, stock = -3))),
            CategoryData("Empty shelf", emptyList()),
        ),
    )

    private fun read(text: String) = ListFile.read(text.toByteArray(Charsets.UTF_8))

    private fun refused(text: String): ListFile.Problem {
        val r = read(text)
        assertTrue("expected refusal: $text", r is ReadResult.Refused)
        return (r as ReadResult.Refused).problem
    }

    private fun ok(file: ListFile): ListFile {
        val r = read(ListFile.encode(file))
        assertTrue(r is ReadResult.Ok)
        return (r as ReadResult.Ok).file
    }

    // ---- round trips

    @Test
    fun listRoundTripKeepsTreeOrderAndNegativeStock() {
        assertEquals(ListFile.One(sample), ok(ListFile.One(sample)))
    }

    @Test
    fun templateRoundTripKeepsOrder() {
        val names = listOf("Dairy", "Cleaning", "Fruit")
        assertEquals(ListFile.Template(names), ok(ListFile.Template(names)))
    }

    @Test
    fun backupRoundTripKeepsAllListsAndTemplate() {
        val backup = ListFile.Backup(template = listOf("Dairy"), lists = listOf(sample, sample.copy(name = "Second")))
        assertEquals(backup, ok(backup))
    }

    @Test
    fun oddNamesSurviveTheRoundTrip() {
        val odd = "He said \"hi\" \\ \u2067rtl\u2069 \uD83E\uDDFA line\nbreak\tand\u0001control"
        val list = ListData(odd, listOf(CategoryData(odd, listOf(item.copy(name = odd, unit = "\u202Eu")))))
        assertEquals(ListFile.One(list), ok(ListFile.One(list)))
    }

    @Test
    fun theEncodedTextHasNoIdsKeysMembersOrRelays() {
        val text = ListFile.encode(ListFile.One(sample))
        listOf("\"id\"", "key", "member", "relay", "invitation", "stamp").forEach { assertTrue(text, !text.contains(it)) }
        assertTrue(text.startsWith("{\"format\":\"grocery-list\",\"version\":1,\"kind\":\"list\""))
    }

    // ---- refusals of the header

    @Test
    fun notJsonIsRefused() {
        assertEquals(ListFile.Problem.NOT_JSON, refused("not json"))
        assertEquals(ListFile.Problem.NOT_JSON, refused(""))
    }

    @Test
    fun anotherFormatIsRefused() {
        assertEquals(ListFile.Problem.NOT_THIS_FORMAT, refused("{\"format\":\"other\",\"version\":1,\"kind\":\"list\"}"))
        assertEquals(ListFile.Problem.NOT_THIS_FORMAT, refused("{\"version\":1,\"kind\":\"list\"}"))
    }

    @Test
    fun newerVersionGetsItsOwnMessage() {
        val text = ListFile.encode(ListFile.One(sample)).replace("\"version\":1", "\"version\":2")
        assertEquals(ListFile.Problem.NEWER_VERSION, refused(text))
    }

    @Test
    fun oldOrOddVersionsAreRefused() {
        val base = ListFile.encode(ListFile.One(sample))
        assertEquals(ListFile.Problem.BAD_VERSION, refused(base.replace("\"version\":1", "\"version\":0")))
        assertEquals(ListFile.Problem.BAD_VERSION, refused(base.replace("\"version\":1", "\"version\":1.0")))
        assertEquals(ListFile.Problem.BAD_VERSION, refused(base.replace("\"version\":1", "\"version\":\"1\"")))
    }

    @Test
    fun unknownKindIsRefused() {
        assertEquals(ListFile.Problem.UNKNOWN_KIND, refused("{\"format\":\"grocery-list\",\"version\":1,\"kind\":\"pantry\"}"))
    }

    // ---- strict JSON

    @Test
    fun duplicateKeyIsRefused() {
        val text = ListFile.encode(ListFile.One(sample)).replaceFirst("{", "{\"name\":\"x\",")
        assertEquals(ListFile.Problem.NOT_JSON, refused(text))
    }

    @Test
    fun lenientJsonIsRefused() {
        val good = ListFile.encode(ListFile.Template(listOf("Dairy")))
        listOf(
            good + " trailing",
            good.replace("\"", "'"),
            good.replace("\"names\"", "names"),
            good.replace(":", "=>"),
            good.replace("\"Dairy\"", "\"Dai\u0009ry\""),
            "\uFEFF$good",
            good.replace("[", "[,"),
        ).forEach { assertEquals(it, ListFile.Problem.NOT_JSON, refused(it)) }
    }

    @Test
    fun loneSurrogateEscapeIsRefused() {
        val text = "{\"format\":\"grocery-list\",\"version\":1,\"kind\":\"template\",\"names\":[\"\\uD83D\"]}"
        assertEquals(ListFile.Problem.NOT_JSON, refused(text))
    }

    @Test
    fun badUtf8IsRefused() {
        val bytes = byteArrayOf('{'.code.toByte(), 0xC3.toByte(), 0x28, '}'.code.toByte())
        assertEquals(ListFile.Problem.NOT_TEXT, (ListFile.read(bytes) as ReadResult.Refused).problem)
    }

    @Test
    fun tooDeepNestingIsRefused() {
        val deep = "[".repeat(200) + "]".repeat(200)
        assertEquals(ListFile.Problem.NOT_JSON, refused(deep))
    }

    @Test
    fun fileOverTenMegabytesIsRefusedBeforeReading() {
        val big = ByteArray(ListFile.MAX_BYTES + 1) { ' '.code.toByte() }
        assertEquals(ListFile.Problem.TOO_LARGE, (ListFile.read(big) as ReadResult.Refused).problem)
    }

    @Test
    fun theWriterCutsAndReplacesWhatTheReaderWouldRefuse() {
        val raw = ListData(
            name = "\u0001\n",
            categories = listOf(CategoryData("a".repeat(99) + "\uD83C\uDF50", listOf(
                ItemData("  ", " \t", true, 1_000_000_000_000_000L, -9_007_199_254_740_992L),
                ItemData("b".repeat(100) + "\u00e8", "u".repeat(20) + "\uD83C\uDF50", false, null, 9_007_199_254_740_992L),
            ))),
        )
        val file = ok(ListFile.One(raw)) as ListFile.One
        assertEquals("?", file.list.name)
        assertEquals("a".repeat(99), file.list.categories.single().name)
        val (blank, long) = file.list.categories.single().items
        assertEquals("?", blank.name)
        assertEquals(null, blank.unit)
        assertEquals(1_000_000_000_000L, blank.buyNumber)
        assertEquals(-1_000_000_000_000L, blank.stock)
        assertEquals("b".repeat(100), long.name)
        assertEquals("u".repeat(20), long.unit)
        assertEquals(1_000_000_000_000L, long.stock)
    }

    // ---- shape and limits

    private fun listText(name: String = "Weekend", categories: String = "[]") =
        "{\"format\":\"grocery-list\",\"version\":1,\"kind\":\"list\",\"name\":\"$name\",\"categories\":$categories}"

    private fun itemText(
        name: String = "Milk", unit: String = "null", toBuy: String = "true", buy: String = "null", stock: String = "0",
    ) = "{\"name\":\"$name\",\"unit\":$unit,\"toBuy\":$toBuy,\"buyNumber\":$buy,\"stock\":$stock}"

    private fun oneItem(item: String) = listText(categories = "[{\"name\":\"Dairy\",\"items\":[$item]}]")

    @Test
    fun validHandWrittenFileIsAccepted() {
        val r = read(oneItem(itemText(unit = "\"1 l\"", buy = "2", stock = "-4")))
        assertTrue(r is ReadResult.Ok)
    }

    @Test
    fun missingOrExtraKeysAreRefused() {
        assertEquals(ListFile.Problem.BAD_SHAPE, refused(listText().replace(",\"categories\":[]", "")))
        assertEquals(ListFile.Problem.BAD_SHAPE, refused(listText().replace("\"name\"", "\"id\"")))
        assertEquals(ListFile.Problem.BAD_SHAPE, refused(listText().dropLast(1) + ",\"relays\":[]}"))
        assertEquals(ListFile.Problem.BAD_SHAPE, refused(oneItem(itemText().replace("\"stock\"", "\"stock2\""))))
    }

    @Test
    fun rightTypesAreRequired() {
        assertEquals(ListFile.Problem.BAD_SHAPE, refused(oneItem(itemText(toBuy = "\"yes\""))))
        assertEquals(ListFile.Problem.BAD_SHAPE, refused(listText(name = "")
            .replace("\"name\":\"\"", "\"name\":1")))
        assertEquals(ListFile.Problem.BAD_SHAPE, refused(listText(categories = "{}")))
        assertEquals(ListFile.Problem.BAD_SHAPE, refused(oneItem(itemText(stock = "\"3\""))))
    }

    @Test
    fun namesFollowTheEditorLimits() {
        assertEquals(ListFile.Problem.BAD_TEXT, refused(listText(name = "   ")))
        assertEquals(ListFile.Problem.BAD_TEXT, refused(listText(name = "a".repeat(101))))
        assertTrue(read(listText(name = "a".repeat(100))) is ReadResult.Ok)
        assertEquals(ListFile.Problem.BAD_TEXT, refused(oneItem(itemText(name = "b".repeat(101)))))
        assertEquals(ListFile.Problem.BAD_TEXT, refused(oneItem(itemText(name = ""))))
        assertEquals(ListFile.Problem.BAD_TEXT, refused(oneItem(itemText(unit = "\"${"u".repeat(21)}\""))))
        assertEquals(ListFile.Problem.BAD_TEXT, refused(listText(name = "\\u0001\\u001f")))
        assertEquals(ListFile.Problem.BAD_TEXT, refused(oneItem(itemText(name = "\\n\\t"))))
    }

    @Test
    fun aBlankUnitIsNullAndAUnitOfControlCharactersIsNullToo() {
        assertEquals(null, (ok(ListFile.One(sample.copy(categories = listOf(CategoryData("A", listOf(item.copy(unit = " \u00a0 ")))))))
            as ListFile.One).list.categories.single().items.single().unit)
        assertTrue(read(oneItem(itemText(unit = "\"\\u0001\""))) is ReadResult.Ok)
    }

    @Test
    fun numbersFollowTheEditorLimits() {
        val limit = ListFile.MAX_NUMBER
        assertEquals(1_000_000_000_000L, limit)
        assertTrue(read(oneItem(itemText(buy = "$limit", stock = "-$limit"))) is ReadResult.Ok)
        // a stock can pass 999,999,999 (a sum of counts): such a file must be readable
        assertTrue(read(oneItem(itemText(stock = "1000000000"))) is ReadResult.Ok)
        assertEquals(ListFile.Problem.BAD_NUMBER, refused(oneItem(itemText(buy = "${limit + 1}"))))
        assertEquals(ListFile.Problem.BAD_NUMBER, refused(oneItem(itemText(buy = "-1"))))
        assertEquals(ListFile.Problem.BAD_NUMBER, refused(oneItem(itemText(stock = "${limit + 1}"))))
        assertEquals(ListFile.Problem.BAD_NUMBER, refused(oneItem(itemText(stock = "-${limit + 1}"))))
        assertEquals(ListFile.Problem.BAD_NUMBER, refused(oneItem(itemText(stock = "1.5"))))
        assertEquals(ListFile.Problem.BAD_NUMBER, refused(oneItem(itemText(stock = "1e2"))))
        assertEquals(ListFile.Problem.BAD_NUMBER, refused(oneItem(itemText(stock = "99999999999999999999999"))))
    }

    @Test
    fun templateNamesAndBackupFollowTheSameRules() {
        assertEquals(
            ListFile.Problem.BAD_TEXT,
            refused("{\"format\":\"grocery-list\",\"version\":1,\"kind\":\"template\",\"names\":[\"\"]}"),
        )
        assertEquals(
            ListFile.Problem.BAD_SHAPE,
            refused("{\"format\":\"grocery-list\",\"version\":1,\"kind\":\"backup\",\"template\":[],\"lists\":[{}]}"),
        )
    }

    // ---- a damaged file never crashes the reader

    @Test
    fun fiveThousandSingleCharacterChangesNeverCrash() {
        val base = ListFile.encode(ListFile.Backup(listOf("Dairy", "Fruit"), listOf(sample))).toByteArray(Charsets.UTF_8)
        val random = Random(5)
        val alphabet = "{}[]\":,\\-.0123456789eEtfnul \u0000\u00ff\uD800\uD83E"
        repeat(5_000) {
            val bytes = base.copyOf()
            val at = random.nextInt(bytes.size)
            bytes[at] = random.nextInt(256).toByte()
            if (random.nextBoolean()) bytes[at] = alphabet[random.nextInt(alphabet.length)].code.toByte()
            try {
                ListFile.read(bytes)
            } catch (e: Throwable) {
                fail("reader threw ${e::class.simpleName} for change at $at")
            }
        }
    }
}
