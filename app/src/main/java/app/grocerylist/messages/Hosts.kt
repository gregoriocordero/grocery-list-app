package app.grocerylist.messages

/** Host rules. A relay host is judged by ListCodec's rule, so there is one rule. */
object Hosts {
    /** join.html's rule (its own RE and HOST lines): letters, digits, hyphens; a letter-only or xn-- top label. */
    private val LINK = Regex("(?:[A-Za-z0-9-]+\\.)+(?:[A-Za-z]{2,}|xn--[A-Za-z0-9-]+)")

    /** A relay host, by ListCodec's rule. Fully qualified: this member has the same name. */
    fun isRelayHost(s: String): Boolean = app.grocerylist.shared.isRelayHost(s)

    /** A host in an invitation link: join.html's rule. The caller lower-cases it. */
    fun isLinkHost(s: String): Boolean = s.length <= 253 && LINK.matches(s)
}
