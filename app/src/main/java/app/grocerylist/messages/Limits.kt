package app.grocerylist.messages

/** Size and count limits of the shared-list messages. Sizes are bytes of the event JSON. */
object Limits {
    /** Share and List pages warn from here (65 % of the relay limit). */
    const val WARN_BYTES = 39_000
    /** New items and categories are refused from here (80 %). */
    const val REFUSE_BYTES = 48_000
    /** The whole event, with base64 content (strfry maxEventSize 65,536 minus margin). */
    const val RELAY_BYTES = 60_000
    /** Every integer in a snapshot, counter or time must not exceed this. */
    const val MAX_INTEGER = 9_007_199_254_740_992L
    const val MAX_MEMBERS = 8
    const val MAX_RELAYS = 8
    /** Unpacked snapshot, after gzip. */
    const val MAX_UNPACKED = 4 * 1024 * 1024
    /** A request or an event is refused when created_at is further ahead of the clock. */
    const val MAX_AHEAD_SECONDS = 900L
    const val INVITATION_SECONDS = 24 * 3600L
    /** More requests than this for one invitation: flood notice. */
    const val FLOOD_ABOVE = 10
    /** A move with more lists is sent as two events. */
    const val MOVE_LISTS_PER_EVENT = 180
    const val MAX_NAME_CODE_POINTS = 40
}

/** created_at for a new event: the clock, but never equal to or below the last one (relays keep the newest). */
fun nextCreatedAt(now: Long, last: Long?): Long = if (last == null || now > last) now else last + 1
