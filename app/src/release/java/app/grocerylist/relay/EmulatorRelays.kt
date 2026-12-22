package app.grocerylist.relay

/** The release twin of the debug object of the same name: no emulator host, no mapping. */
internal object EmulatorRelays {
    val cleartextHosts: Set<String> = emptySet()
    val defaultHosts: List<String> = emptyList()

    fun httpUrl(name: String): String? = null
}
