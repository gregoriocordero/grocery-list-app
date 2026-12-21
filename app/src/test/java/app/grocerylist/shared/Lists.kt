package app.grocerylist.shared

/** Invented test data: one list, member keys that read as numbers (so the tie-break order is known), helpers. */
object Lists {
    const val ID = "Ab3dE5fG7hJ9kLmN2pQrSA"
    val ZERO = key(0)
    val ALICE = key(0xa1)
    val BOB = key(0xb2)
    val CAROL = key(0xc3)
    val DAN = key(0xd4)

    fun key(n: Int): String = "%064x".format(n)

    fun empty(): ListState = ListState(
        id = ID,
        hi = 0,
        name = Field(Stamp(0, ZERO), "Shop"),
        creatorName = Field(Stamp(0, ZERO), null),
        categories = emptyMap(),
        items = emptyMap(),
        deletedItems = emptySet(),
        adds = emptySet(),
        invitations = emptyMap(),
        relays = emptySet(),
    )

    fun done(o: Outcome): ListState = (o as? Outcome.Done)?.state ?: error("refused: $o")

    /** Edits from one phone, in sequence. */
    fun ListState.withCategory(key: String, catId: String, name: String) = done(addCategory(this, key, catId, name))
    fun ListState.withItem(key: String, id: String, catId: String, name: String) = done(addItem(this, key, id, catId, name))
    fun ListState.withStock(key: String, id: String, times: Int): ListState {
        var s = this
        repeat(times) { s = done(plus(s, key, id)) }
        return s
    }

    /** Every state merged left to right, in the given order. */
    fun joinAll(states: List<ListState>): ListState = states.reduce { x, y -> merge(x, y) }

    /** All orders of [states]. */
    fun <T> orders(states: List<T>): List<List<T>> =
        if (states.size <= 1) listOf(states)
        else states.indices.flatMap { i ->
            val rest = states.filterIndexed { j, _ -> j != i }
            orders(rest).map { listOf(states[i]) + it }
        }
}
