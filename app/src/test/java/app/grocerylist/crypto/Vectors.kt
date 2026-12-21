package app.grocerylist.crypto

/** Reads a file from app/src/test/resources/crypto/. */
internal object Vectors {
    fun text(name: String): String =
        Vectors::class.java.getResourceAsStream("/crypto/$name")!!.bufferedReader().use { it.readText() }
}
