package app.grocerylist.sync

import app.grocerylist.data.ListStore
import app.grocerylist.data.LocalState
import app.grocerylist.messages.KeyFile

enum class LeaveResult { LEFT, NO_LIST, CREATOR, MOVING, KEY_FILE_NOT_WRITTEN }

enum class DeleteResult { DELETED_MEMBER, DELETED_CREATOR, NO_LIST, MOVING, KEY_FILE_NOT_WRITTEN }

/**
 * Leave a shared list and delete a shared list from this phone. Nothing is sent to a relay.
 * Order of the writes, so that a stop in between leaves neither a list that cannot be opened nor a key without a list:
 * leave: database (state LEFT, a read-only copy), then key file (the keys go). The list stays with no keys, which is
 * allowed for a LEFT list. Delete: database (LEFT), key file, then database (the list rows go). A repeated call
 * finishes the step that stopped.
 */
class Leave(
    private val store: ListStore,
    private val keys: KeyFile,
    /** Called after each write, with its name (tests stop a flow here). */
    private val written: (String) -> Unit = {},
) {
    /** The creator has no Leave: Delete list warns first. */
    /** A list deleted meanwhile gives a refusal, never a crash, and nothing more is written. */
    suspend fun leave(listId: String): LeaveResult =
        ifGone(LeaveResult.NO_LIST) { leaveNow(listId) }

    private suspend fun leaveNow(listId: String): LeaveResult {
        val local = store.local(listId) ?: return LeaveResult.NO_LIST
        if (local.ownMemberPub == local.creatorPub) return LeaveResult.CREATOR
        if (local.state == LocalState.MOVING) return LeaveResult.MOVING
        if (local.state != LocalState.LEFT) {
            store.changeLocal(listId) { it.copy(state = LocalState.LEFT) }
            written("left")
        }
        if (keys.remove(listId) !is KeyFile.Outcome.Written) return LeaveResult.KEY_FILE_NOT_WRITTEN
        written("keys")
        return LeaveResult.LEFT
    }

    /** Deletes this phone's copy and keys. The others keep theirs; nothing is deleted on the relays. */
    /** A list deleted meanwhile gives a refusal, never a crash, and nothing more is written. */
    suspend fun deleteShared(listId: String): DeleteResult =
        ifGone(DeleteResult.NO_LIST) { deleteSharedNow(listId) }

    private suspend fun deleteSharedNow(listId: String): DeleteResult {
        val local = store.local(listId) ?: return DeleteResult.NO_LIST
        if (local.state == LocalState.MOVING) return DeleteResult.MOVING
        val creator = local.ownMemberPub == local.creatorPub
        if (local.state != LocalState.LEFT) {
            store.changeLocal(listId) { it.copy(state = LocalState.LEFT) }
            written("left")
        }
        if (keys.remove(listId) !is KeyFile.Outcome.Written) return DeleteResult.KEY_FILE_NOT_WRITTEN
        written("keys")
        store.deleteList(listId)
        written("deleted")
        return if (creator) DeleteResult.DELETED_CREATOR else DeleteResult.DELETED_MEMBER
    }
}
