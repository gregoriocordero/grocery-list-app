package app.grocerylist.ui

import androidx.annotation.StringRes
import app.grocerylist.R
import app.grocerylist.messages.Welcome
import app.grocerylist.relay.PublishStatus
import app.grocerylist.shared.safeText
import app.grocerylist.sync.DeleteResult
import app.grocerylist.sync.LeaveResult
import app.grocerylist.sync.RelayChange
import app.grocerylist.sync.RemoveRefusal
import app.grocerylist.sync.SharingRefusal
import app.grocerylist.sync.Sync

/** A text for the Share page: a string resource and, for some, one name that comes from outside (cleaned with [screenName]). */
data class Notice(@StringRes val res: Int, val arg: String? = null) {
    companion object {
        fun named(@StringRes res: Int, name: String) = Notice(res, screenName(name))
    }
}

private const val SCREEN_NAME_MAX = 40
private val DIRECTION_MARKS = "\u202A\u202B\u202C\u202D\u202E\u2066\u2067\u2068\u2069\u200E\u200F".toSet()

/** A person's name as a screen shows it: one line, no direction marks, at most 40 characters (code points). */
fun screenName(raw: String): String {
    val oneLine = safeText(raw).map { if (it.isISOControl() || it == '\u2028' || it == '\u2029') ' ' else it }
        .filterNot { it in DIRECTION_MARKS }.joinToString("").trim()
    val cut = oneLine.codePoints().limit(SCREEN_NAME_MAX.toLong()).toArray()
    return String(cut, 0, cut.size)
}

/** What a sync round says to the person. Null: it went well and needs no text. Every value has its own text. */
fun Sync.Outcome.notice(): Notice? = when (this) {
    is Sync.Outcome.Done -> when {
        accepted > 0 -> null
        answered -> Notice(R.string.share_o_not_taken)
        else -> Notice(R.string.share_o_no_relay)
    }
    Sync.Outcome.NotInList -> Notice(R.string.share_o_not_in_list)
    is Sync.Outcome.TooLarge -> Notice(R.string.share_o_too_large)
    is Sync.Outcome.Stopped -> Notice(R.string.share_o_stopped)
}

fun SharingRefusal.notice(): Notice = when (this) {
    SharingRefusal.NoList -> Notice(R.string.share_r_no_list)
    SharingRefusal.NoKeys -> Notice(R.string.share_r_no_keys)
    SharingRefusal.NotWritable -> Notice(R.string.share_r_not_writable)
    SharingRefusal.NotCreator -> Notice(R.string.share_r_not_creator)
    SharingRefusal.BadCreatorName -> Notice(R.string.share_r_bad_name)
    SharingRefusal.BadRelays -> Notice(R.string.share_r_bad_relays)
    SharingRefusal.NoRelay -> Notice(R.string.share_r_no_relay)
    SharingRefusal.NoSuchInvitation -> Notice(R.string.share_r_no_invitation)
    SharingRefusal.InvitationClosed -> Notice(R.string.share_r_closed)
    is SharingRefusal.AlreadyUsed -> Notice.named(R.string.share_r_used, name)
    SharingRefusal.CodeMismatch -> Notice(R.string.share_r_code)
    SharingRefusal.RequestNotFound -> Notice(R.string.share_r_not_found)
    SharingRefusal.RequestChanged -> Notice(R.string.share_r_changed)
    SharingRefusal.ListFull -> Notice(R.string.share_r_full)
    SharingRefusal.AlreadyMember -> Notice(R.string.share_r_member)
    SharingRefusal.CounterLimit -> Notice(R.string.share_r_counter)
    SharingRefusal.EpochChanged -> Notice(R.string.share_r_epoch)
    SharingRefusal.NoBundle -> Notice(R.string.share_r_bundle)
    is SharingRefusal.CannotWelcome -> Notice(reason.textRes())
}

@StringRes
fun Welcome.Refusal.textRes(): Int = when (this) {
    Welcome.Refusal.RosterFull -> R.string.share_r_full
    Welcome.Refusal.AlreadyMember -> R.string.share_r_member
    Welcome.Refusal.NotInRoster -> R.string.share_w_roster
    Welcome.Refusal.NoBundle -> R.string.share_r_bundle
    Welcome.Refusal.BadJoiner -> R.string.share_w_joiner
    Welcome.Refusal.BadName -> R.string.share_w_name
    Welcome.Refusal.BadRelays -> R.string.share_w_relays
    Welcome.Refusal.BadInvitation -> R.string.share_w_invitation
    Welcome.Refusal.TooLarge -> R.string.share_w_large
}

@StringRes
fun RemoveRefusal.textRes(): Int = when (this) {
    RemoveRefusal.NO_LIST -> R.string.share_r_no_list
    RemoveRefusal.NOT_CREATOR -> R.string.share_r_not_creator
    RemoveRefusal.NO_ANSWER -> R.string.share_x_no_answer
    RemoveRefusal.KEY_FILE -> R.string.share_x_key_file
    RemoveRefusal.BAD_KEY -> R.string.share_x_bad_key
    RemoveRefusal.NO_KEY -> R.string.share_x_no_key
    RemoveRefusal.BUNDLE_UNREADABLE -> R.string.share_x_bundle
    RemoveRefusal.NOT_A_MEMBER -> R.string.share_x_not_member
    RemoveRefusal.PLAN_CHANGED -> R.string.share_x_plan
    RemoveRefusal.KEEP_NOT_IN_PLAN -> R.string.share_x_keep
    RemoveRefusal.ANOTHER_REMOVAL_PENDING -> R.string.share_x_pending
    RemoveRefusal.LOCKED -> R.string.share_x_locked
}

/** Null: the list was left and needs no text, the page shows the read-only copy. */
@StringRes
fun LeaveResult.textRes(): Int? = when (this) {
    LeaveResult.LEFT -> null
    LeaveResult.NO_LIST -> R.string.share_r_no_list
    LeaveResult.CREATOR -> R.string.share_l_creator
    LeaveResult.MOVING -> R.string.share_l_moving
    LeaveResult.KEY_FILE_NOT_WRITTEN -> R.string.share_l_key_file
}

/** Null: the copy is gone, the page closes. */
@StringRes
fun DeleteResult.textRes(): Int? = when (this) {
    DeleteResult.DELETED_MEMBER, DeleteResult.DELETED_CREATOR -> null
    DeleteResult.NO_LIST -> R.string.share_r_no_list
    DeleteResult.MOVING -> R.string.share_l_moving
    DeleteResult.KEY_FILE_NOT_WRITTEN -> R.string.share_d_key_file
}

/** Null: changed, nothing to say. */
@StringRes
fun RelayChange.textRes(): Int? = when (this) {
    RelayChange.CHANGED -> null
    RelayChange.NO_LIST -> R.string.share_r_no_list
    RelayChange.NOT_A_RELAY_OF_THIS_LIST -> R.string.share_y_not_relay
    RelayChange.LAST_ONE_LEFT -> R.string.share_y_last
}

/** The text for a relay's answer to the last upload; null status: the relay was not tried in it. */
@StringRes
fun PublishStatus?.textRes(): Int = when (this) {
    PublishStatus.ACCEPTED -> R.string.share_p_accepted
    PublishStatus.DUPLICATE -> R.string.share_p_duplicate
    PublishStatus.REFUSED -> R.string.share_p_refused
    PublishStatus.NO_ANSWER -> R.string.share_p_no_answer
    PublishStatus.UNREACHABLE -> R.string.share_p_unreachable
    PublishStatus.DROPPED -> R.string.share_p_dropped
    null -> R.string.share_p_untried
}
