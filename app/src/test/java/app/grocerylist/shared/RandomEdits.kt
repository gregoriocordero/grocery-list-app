package app.grocerylist.shared

import java.util.Random

/** Random edits of every kind, for the property tests. Invented data only. */
object RandomEdits {
    /** One phone: its member key, whether it may change tallies (not when another phone shares its key), and inventory on. */
    class Phone(val key: String, val tallies: Boolean, val inventoryOn: Boolean)

    private val names = listOf("Zorbel", "Pemmix", "Qualdor", "Vintrel", "Ombrax", "Kellufa", "Trisnoq", "Varzeck", "Ulmoop", "Dwebbin \"x\"")
    private val hosts = listOf("relay.one.example", "relay.two.example", "relay.three.example", "relay.four.example",
        "relay.five.example", "relay.six.example", "relay.seven.example", "relay.eight.example", "relay.nine.example",
        "relay.ten.example")

    fun key(rng: Random): String = (1..64).map { "0123456789abcdef"[rng.nextInt(16)] }.joinToString("")

    private fun <T> any(rng: Random, list: List<T>): T = list[rng.nextInt(list.size)]

    /** One random edit by [phone] on [s]. Returns the outcome; a choice with no target gives Done(s). */
    fun step(rng: Random, s: ListState, phone: Phone): Outcome {
        val k = phone.key
        val cats = visibleCategories(s)
        val items = s.items.keys.sorted()
        val item = items.takeIf { it.isNotEmpty() }?.let { any(rng, it) }
        val cat = cats.takeIf { it.isNotEmpty() }?.let { any(rng, it) }
        val known = s.categories.keys + s.items.keys + s.deletedItems
        val tallyOk = phone.tallies
        val none = Outcome.Done(s)
        val op = if (cats.size < 2 && rng.nextBoolean()) 2 else rng.nextInt(40)
        return when (op) {
            0 -> renameList(s, k, any(rng, names))
            1 -> setCreatorName(s, k, if (rng.nextInt(4) == 0) null else any(rng, names))
            2 -> addCategory(s, k, Ids.next(known, rng), any(rng, names))
            3 -> cat?.let { renameCategory(s, k, it, any(rng, names)) } ?: none
            4 -> cat?.let { moveCategory(s, k, it, rng.nextInt(cats.size)) } ?: none
            5, in 24..33 -> cat?.let { addItem(s, k, Ids.next(known, rng), it, any(rng, names)) } ?: none
            6 -> item?.let { renameItem(s, k, it, any(rng, names)) } ?: none
            7 -> item?.let { setUnit(s, k, it, if (rng.nextInt(3) == 0) null else any(rng, names)) } ?: none
            8 -> item?.let { setBuyQty(s, k, it, if (rng.nextInt(4) == 0) null else rng.nextInt(5).toLong()) } ?: none
            9 -> item?.let { tick(s, k, it, phone.inventoryOn && tallyOk, rng.nextInt(4).toLong()) } ?: none
            10 -> item?.let { untick(s, k, it) } ?: none
            11 -> item?.takeIf { tallyOk }?.let { plus(s, k, it) } ?: none
            12 -> item?.takeIf { tallyOk }?.let { minus(s, k, it) } ?: none
            13 -> item?.let { typeStock(s, k, it, rng.nextInt(10).toLong()) } ?: none
            14 -> item?.let { moveItem(s, k, it, rng.nextInt(itemsOf(s, s.items.getValue(it).categoryId.value).size + 1)) } ?: none
            15 -> if (item != null && cat != null) changeCategory(s, k, item, cat) else none
            16 -> item?.let { deleteItem(s, k, it) } ?: none
            17 -> cat?.let { deleteCategoryWithItems(s, k, it, itemsOf(s, it)) } ?: none
            18 -> if (cat != null && cats.size > 1) {
                val target = any(rng, cats.filter { it != cat })
                deleteCategoryMovingItems(s, k, cat, target, itemsOf(s, cat))
            } else none
            19 -> addInvitation(s, k, Invitation(Ids.next(known, rng), "Zz9_-aB0cD1eF2gH3iJ4kA", rng.nextInt(1_000_000).toLong(), false, false))
            20 -> s.invitations.keys.takeIf { it.isNotEmpty() }?.let { closeInvitation(s, k, any(rng, it.toList())) } ?: none
            21 -> addRelay(s, k, any(rng, hosts))
            22 -> addAdd(s, k, AddRecord(key(rng), any(rng, names), key(rng), key(rng) + key(rng), Ids.next(known, rng)))
            in 34..39 -> item?.let { plus(s, k, it) }?.takeIf { tallyOk } ?: item?.let { typeStock(s, k, it, rng.nextInt(10).toLong()) } ?: none
            else -> item?.let { renameItem(s, k, it, any(rng, names)) } ?: none
        }
    }
}
