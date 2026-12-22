package app.grocerylist.sync

import app.grocerylist.data.ListGone
import app.grocerylist.messages.Welcome

/**
 * Why a sharing step wrote nothing. Data only: the pages turn each case into a text in English or Italian.
 * Used by [Share], [Invitations], [Approve] and [Requests].
 */
sealed interface SharingRefusal {
    /** No list with this id on this phone. */
    data object NoList : SharingRefusal
    /** The key file has no usable keys for the list (missing, damaged, or another member key). */
    data object NoKeys : SharingRefusal
    /** The list is read-only here (left, moving). */
    data object NotWritable : SharingRefusal
    data object NotCreator : SharingRefusal
    data object BadCreatorName : SharingRefusal
    data object BadRelays : SharingRefusal
    /** The list has no relay: it is not shared yet. */
    data object NoRelay : SharingRefusal
    data object NoSuchInvitation : SharingRefusal
    data object InvitationClosed : SharingRefusal
    /** One-person-only invitation already used by [name]. */
    data class AlreadyUsed(val name: String) : SharingRefusal
    data object CodeMismatch : SharingRefusal
    data object RequestNotFound : SharingRefusal
    /** The newest request of this person has another name than the one the page showed. */
    data object RequestChanged : SharingRefusal
    /** The list has 8 members. */
    data object ListFull : SharingRefusal
    data object AlreadyMember : SharingRefusal
    /** This phone's next counter would pass 2^53: the add record cannot be written, so no Welcome is made. */
    data object CounterLimit : SharingRefusal
    /** The epoch changed while the approval waited for the relays. */
    data object EpochChanged : SharingRefusal
    /** The bundle needed for this epoch is missing or not readable. */
    data object NoBundle : SharingRefusal
    /** Another reason of the Welcome builder (messages.Welcome.Refusal). */
    data class CannotWelcome(val reason: Welcome.Refusal) : SharingRefusal
}

/** Runs one sharing step: a list deleted meanwhile ([ListGone]) gives [gone], the step's own refusal, never a crash. */
internal inline fun <T> ifGone(gone: T, step: () -> T): T = try { step() } catch (e: ListGone) { gone }
