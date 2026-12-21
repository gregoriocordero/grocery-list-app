package app.grocerylist.messages

/** Limits of sharing file B6, B2, B1a and B4. Sizes are bytes of the event JSON. */
object Limits {
    /** Share and List pages warn from here (65 % of the relay limit). */
    const val WARN_BYTES = 39_000
    /** New items and categories are refused from here (80 %). */
    const val REFUSE_BYTES = 48_000
    /** The whole event, with base64 content (strfry maxEventSize 65,536 minus margin). */
    const val RELAY_BYTES = 60_000
    /** Every integer in a snapshot, counter or time must not exceed this (B5 rule, M1). */
    const val MAX_INTEGER = 9_007_199_254_740_992L
    const val MAX_MEMBERS = 8
    const val MAX_RELAYS = 8
    /** Unpacked snapshot, after gzip (B1a). */
    const val MAX_UNPACKED = 4 * 1024 * 1024
    /** A request or an event is refused when created_at is further ahead of the clock (B2.5, relays). */
    const val MAX_AHEAD_SECONDS = 900L
    const val INVITATION_SECONDS = 24 * 3600L
    /** More requests than this for one invitation: flood notice (B2.5). */
    const val FLOOD_ABOVE = 10
    /** A move with more lists is sent as two events (B4.2). */
    const val MOVE_LISTS_PER_EVENT = 180
    const val MAX_NAME_CODE_POINTS = 40
}

/** created_at for a new event: the clock, but never equal to or below the last one (relays keep the newest). */
fun nextCreatedAt(now: Long, last: Long?): Long = if (last == null || now > last) now else last + 1
