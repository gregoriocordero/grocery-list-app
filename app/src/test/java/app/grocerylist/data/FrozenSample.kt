package app.grocerylist.data

import app.grocerylist.crypto.Base64Text
import app.grocerylist.crypto.Derive
import app.grocerylist.crypto.Hex
import app.grocerylist.messages.Fixture
import app.grocerylist.messages.KeyData
import app.grocerylist.messages.ListKeys
import app.grocerylist.shared.CategoryRecord
import app.grocerylist.shared.CountRecord
import app.grocerylist.shared.Field
import app.grocerylist.shared.ItemRecord
import app.grocerylist.shared.ListState
import app.grocerylist.shared.Stamp
import app.grocerylist.shared.Tally

/**
 * The lists of the frozen files of storage format 1 (resources frozen/keys-v1.json and frozen/lists-v1.db).
 * Invented data, written out as literals: a later change of an edit rule must not change what the files must hold.
 * The files were made once by FrozenSamplesMaker with the release build. Never remake them for a new format:
 * make a new version number, a migration, and new files next to these.
 */
object FrozenSample {
    class One(val state: ListState, val local: LocalList, val keys: ListKeys)

    private const val UP = "Bläk \"Zorb\" ß ü 🥕"

    /** Stock of "Frob Mix" is 5 + (4 - 1) - (1 - 0) = 7; of "Quork" 1 - 3 = -2 (shown 0). */
    fun lists(): List<One> = listOf(pantry(), cellar(), small())

    fun keyData(): KeyData = KeyData(lists().associate { it.state.id to it.keys }, null, emptyMap())

    private fun tokenOf(n: Int): Pair<String, ByteArray> {
        val creator = Fixture.key(n)
        val nonce = Fixture.nonce(n)
        return Derive.listIdToken(Fixture.listId(creator, nonce)) to nonce
    }

    private fun one(n: Int, build: (empty: ListState, me: String) -> ListState): One {
        val (token, nonce) = tokenOf(n)
        val me = Hex.encode(Fixture.key(n).publicKey)
        val empty = ListState(
            id = token, hi = 0, name = Field(Stamp(0, me), ""), creatorName = Field(Stamp(0, me), null),
            categories = emptyMap(), items = emptyMap(), deletedItems = emptySet(), adds = emptySet(),
            invitations = emptyMap(), relays = emptySet(),
        )
        val keys = ListKeys(Fixture.key(n).secret.bytes(), n.toLong(), (0L..n.toLong()).associateWith { e -> ByteArray(32) { (n * 10 + e + it).toByte() } })
        return One(build(empty, me), LocalList(token, me, Base64Text.encodeUrl(nonce), me, n.toLong(), LocalState.NORMAL), keys)
    }

    private fun f(me: String, counter: Long) = Stamp(counter, me)

    /** Category order changed: Wibble was made first and is now last; "Frob Mix" moved to another category. */
    private fun pantry() = one(1) { s, me ->
        fun <T> fld(c: Long, v: T) = Field(f(me, c), v)
        fun item(c: Long, name: String, cat: String, pos: String, unit: String?, toBuy: Boolean, qty: Long?, t: Map<String, Tally>, k: CountRecord?) =
            ItemRecord(fld(c, name), fld(c + 1, unit), fld(c + 2, toBuy), fld(c + 3, qty), fld(c + 4, cat), fld(c + 5, pos), t, k)
        val cats = mapOf(
            "CATWIBBL" to CategoryRecord(fld(2, "Wibble shelf"), fld(2, "n"), fld(2, false)),
            "CATSNORF" to CategoryRecord(fld(3, "Snorf bin"), fld(9, "g"), fld(3, false)),
            "CATQUUXD" to CategoryRecord(fld(4, "Quux drawer"), fld(10, "d"), fld(4, false)),
        )
        val items = mapOf(
            "ITMFROBM" to item(20, "Frob Mix", "CATQUUXD", "h", "kg", false, 3L, mapOf(me to Tally(4, 1)),
                CountRecord(f(me, 30), 5, mapOf(me to Tally(1, 0)))),
            "ITMQUORK" to item(40, UP, "CATSNORF", "m", null, true, null, mapOf(me to Tally(1, 3)), null),
            "ITMZIPPY" to item(60, "Zippy", "CATSNORF", "t", "bottle", true, 12L, emptyMap(), CountRecord(f(me, 70), 0, emptyMap())),
        )
        s.copy(hi = 80, name = fld(1, "Zorblax Pantry"), creatorName = fld(5, "Plonk"), categories = cats, items = items, deletedItems = setOf("ITMGONE1", "ITMGONE2"))
    }

    /** A deleted category that a live item still points to; a list with a unit-less, quantity-less item. */
    private fun cellar() = one(2) { s, me ->
        fun <T> fld(c: Long, v: T) = Field(f(me, c), v)
        val cats = mapOf(
            "CATBLORP" to CategoryRecord(fld(2, "Blorp"), fld(2, "g"), fld(7, true)),
            "CATMUMBL" to CategoryRecord(fld(3, "Mumble"), fld(3, "p"), fld(3, false)),
        )
        val items = mapOf(
            "ITMGRAPE" to ItemRecord(fld(10, "Glorpfruit"), fld(11, null), fld(12, true), fld(13, null), fld(14, "CATBLORP"), fld(15, "m"), emptyMap(), null),
            "ITMNOODL" to ItemRecord(fld(20, "Noodle"), fld(21, "pack"), fld(22, false), fld(23, 2L), fld(24, "CATMUMBL"), fld(25, "m"),
                mapOf(me to Tally(9, 2)), null),
        )
        s.copy(hi = 30, name = fld(1, "Frumious Cellar"), categories = cats, items = items, deletedItems = setOf("ITMGONE3"))
    }

    /** No categories and no items; a name with quotes, a symbol and an emoji. */
    private fun small() = one(3) { s, me -> s.copy(hi = 2, name = Field(f(me, 1), "Small $UP"), creatorName = Field(f(me, 2), "")) }
}
