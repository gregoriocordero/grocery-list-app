package app.grocerylist.relay

import app.grocerylist.crypto.Nostr
import app.grocerylist.crypto.NostrEvent
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

/** Relay-to-client messages (NIP-01). Anything else is [Other]; anything malformed is [Broken]. */
internal sealed interface Frame {
    data class Ok(val id: String, val accepted: Boolean, val message: String) : Frame
    data class Eose(val sub: String) : Frame
    data class Event(val sub: String, val event: NostrEvent?) : Frame
    data class Closed(val sub: String, val message: String) : Frame
    data class Notice(val message: String) : Frame
    data object Other : Frame
    data object Broken : Frame
}

/** Frames above this many characters are not parsed. Escapes make a frame longer than its bytes; 6 bytes per escape at most. */
internal const val MAX_FRAME_CHARS = 400_000

internal fun parseFrame(text: String): Frame {
    if (text.length > MAX_FRAME_CHARS || Nostr.tooDeep(text, 4)) return Frame.Broken
    val tokener = JSONTokener(text)
    val arr = try {
        tokener.nextValue() as? JSONArray
    } catch (e: Exception) {
        null
    } ?: return Frame.Broken
    if (tokener.nextClean() != '\u0000' || arr.length() < 2) return Frame.Broken
    return try {
        frameOf(arr)
    } catch (e: Exception) {
        Frame.Broken
    }
}

private fun frameOf(arr: JSONArray): Frame =
    when (arr.opt(0)) {
        "OK" -> if (arr.length() >= 3 && arr.opt(1) is String && arr.opt(2) is Boolean) {
            Frame.Ok(arr.getString(1), arr.getBoolean(2), arr.optString(3, ""))
        } else {
            Frame.Broken
        }
        "EOSE" -> Frame.Eose(arr.getString(1))
        "CLOSED" -> Frame.Closed(arr.getString(1), arr.optString(2, ""))
        "NOTICE" -> Frame.Notice(arr.getString(1))
        "EVENT" -> if (arr.length() >= 3 && arr.opt(2) is JSONObject) {
            Frame.Event(arr.getString(1), Nostr.fromJsonObject(arr.getJSONObject(2)))
        } else {
            Frame.Broken
        }
        else -> Frame.Other
    }

/** Text that is safe to show: no control characters, at most 200 characters. */
internal fun safeText(s: String): String = s.filter { it >= ' ' && it != '\u007f' }.take(200)
