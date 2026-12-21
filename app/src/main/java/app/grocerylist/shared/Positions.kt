package app.grocerylist.shared

/**
 * Order keys: lowercase text in base 26 ("a" is 0), never ending in "a", so that a key sorts
 * between its neighbours as plain text. Two phones that insert at the same place may get the same key;
 * the id then decides the order.
 */
object Positions {
    /** A new key longer than this makes the caller re-spread the whole group. */
    const val MAX_LENGTH = 24

    /** A key strictly between [lo] and [hi]; null means no neighbour on that side. Equal neighbours are the caller's re-spread. */
    fun between(lo: String?, hi: String?): String {
        require(listOfNotNull(lo, hi).none { it.endsWith('a') }) { "key ends in a" }
        require(lo == null || hi == null || lo < hi) { "neighbours out of order" }
        val a = lo.orEmpty()
        var b: String? = hi
        val out = StringBuilder()
        var i = 0
        while (true) {
            val da = if (i < a.length) a[i] - 'a' else 0
            val db = b?.let { if (i < it.length) it[i] - 'a' else 0 } ?: BASE
            if (db - da > 1) return out.append('a' + (da + db) / 2).toString()
            out.append('a' + da)
            i++
            if (db - da == 1) b = null
        }
    }

    /** [n] keys, evenly spread, in order, all of one length, none ending in "a". */
    fun spread(n: Int): List<String> {
        var digits = 1
        var space = BASE.toLong()
        while (space < n + 1L) {
            digits++
            space *= BASE
        }
        return (1..n).map { i -> key(i * space / (n + 1) * BASE + BASE / 2, digits + 1) }
    }

    private const val BASE = 26

    private fun key(value: Long, length: Int): String {
        val chars = CharArray(length)
        var v = value
        for (i in length - 1 downTo 0) {
            chars[i] = 'a' + (v % BASE).toInt()
            v /= BASE
        }
        return String(chars)
    }
}
