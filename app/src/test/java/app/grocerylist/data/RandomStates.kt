package app.grocerylist.data

import app.grocerylist.shared.AddRecord
import app.grocerylist.shared.CategoryRecord
import app.grocerylist.shared.CountRecord
import app.grocerylist.shared.Field
import app.grocerylist.shared.Invitation
import app.grocerylist.shared.ItemRecord
import app.grocerylist.shared.ListState
import app.grocerylist.shared.Stamp
import app.grocerylist.shared.Tally
import app.grocerylist.shared.Ids
import java.util.Random

/** Invented states from a seed: hard strings, null values, empty maps, the border numbers 0 and 2^53. */
object RandomStates {
    private const val MAX = 9007199254740992L
    private const val HEX = "0123456789abcdef"
    private const val BASE64URL = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
    private val FIXED = listOf(
        "", " ", "\"", "\\", "\u0000", "a\u0000b", "\n\t\r", "\u0001\u001f\u007f", "é", "日本語", "😀",
        "\"\\\"\\", "null", "true", "0", "\u2028\u00a0", "x".repeat(400),
    )

    /** [full]: every collection holds at least one entry, every item has a count record. */
    fun make(seed: Long, full: Boolean = false): ListState = Gen(seed, full).state()

    private class Gen(seed: Long, private val full: Boolean) {
        private val r = Random(seed)
        private val used = HashSet<String>()

        fun state(): ListState {
            val invitations = (0 until count(2)).associate { val id = id(); id to Invitation(id, token(), number(), flag(), flag()) }
            val categories = (0 until count(5)).associate { id() to CategoryRecord(field { text() }, field { position() }, field { flag() }) }
            val categoryIds = categories.keys.toList()
            val items = (0 until count(12)).associate { id() to item(categoryIds) }
            return ListState(
                id = token(),
                hi = number(),
                name = field { text() },
                creatorName = field { if (full || r.nextBoolean()) text() else null },
                categories = categories,
                items = items,
                deletedItems = (0 until count(5)).map { id() }.toSet(),
                adds = (0 until count(4)).map {
                    AddRecord(hex(64), text(), hex(64), hex(128), if (invitations.isEmpty()) id() else invitations.keys.toList().let { it[r.nextInt(it.size)] })
                }.toSet(),
                invitations = invitations,
                relays = (0 until count(3)).map { text() }.toSet(),
            )
        }

        private fun item(categoryIds: List<String>) = ItemRecord(
            name = field { text() },
            unit = field { if (r.nextBoolean()) text() else null },
            toBuy = field { flag() },
            buyQty = field { if (r.nextBoolean()) number() else null },
            categoryId = field { if (categoryIds.isEmpty()) id() else categoryIds[r.nextInt(categoryIds.size)] },
            position = field { position() },
            tallies = tallies(count(4)),
            count = if (full || r.nextBoolean()) CountRecord(Stamp(number(), hex(64)), number(), tallies(count(3))) else null,
        )

        private fun tallies(n: Int): Map<String, Tally> = (0 until n).associate { hex(64) to Tally(number(), number()) }

        private fun <T> field(value: () -> T) = Field(Stamp(number(), hex(64)), value())

        private fun count(max: Int) = if (full) 1 + r.nextInt(max) else r.nextInt(max + 1)

        private fun number(): Long = when (r.nextInt(4)) {
            0 -> 0L
            1 -> MAX
            else -> r.nextLong() ushr 11
        }

        private fun flag() = r.nextBoolean()

        private fun id(): String = Ids.next(used, r).also { used += it }

        private fun token(): String = String(CharArray(22) { BASE64URL[r.nextInt(64)] }).dropLast(1) + "A"

        private fun hex(n: Int): String = String(CharArray(n) { HEX[r.nextInt(16)] })

        private fun position(): String = String(CharArray(1 + r.nextInt(6)) { 'a' + 1 + r.nextInt(25) }) + "z"

        private fun text(): String = if (r.nextInt(3) == 0) FIXED[r.nextInt(FIXED.size)] else buildString {
            repeat(r.nextInt(14)) { appendCodePoint(codePoint()) }
        }

        private fun codePoint(): Int = when (r.nextInt(7)) {
            0 -> 0x20 + r.nextInt(95)
            1 -> r.nextInt(0x20)
            2 -> listOf('"'.code, '\\'.code, 0x7f)[r.nextInt(3)]
            3 -> 0x80 + r.nextInt(0x800 - 0x80)
            4 -> 0x800 + r.nextInt(0xD800 - 0x800)
            5 -> 0xE000 + r.nextInt(0x10000 - 0xE000)
            else -> 0x10000 + r.nextInt(0x110000 - 0x10000)
        }
    }
}
