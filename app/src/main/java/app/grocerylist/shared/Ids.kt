package app.grocerylist.shared

import java.security.SecureRandom
import java.util.Random

/** Item and category ids: 8 upper-case Crockford base32 characters, from 40 random bits. */
object Ids {
    const val ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"

    fun isId(s: String): Boolean = s.length == 8 && s.all { it in ALPHABET }

    /** A new id not in [known] (live and deleted ids). [random] is injected by tests. */
    fun next(known: Set<String>, random: Random = SecureRandom()): String {
        while (true) {
            val bits = random.nextLong()
            val id = String(CharArray(8) { ALPHABET[((bits shr (35 - 5 * it)) and 31L).toInt()] })
            if (id !in known) return id
        }
    }
}
