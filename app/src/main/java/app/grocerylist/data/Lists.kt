package app.grocerylist.data

import app.grocerylist.crypto.Base64Text
import app.grocerylist.crypto.Derive
import app.grocerylist.crypto.Hex
import app.grocerylist.crypto.Schnorr
import app.grocerylist.messages.KeyData
import app.grocerylist.messages.KeyFile
import app.grocerylist.messages.ListKeys
import app.grocerylist.shared.Field
import app.grocerylist.shared.Ids
import app.grocerylist.shared.ListState
import app.grocerylist.shared.Outcome
import app.grocerylist.shared.Refusal
import app.grocerylist.shared.Stamp
import app.grocerylist.shared.addCategory
import app.grocerylist.shared.renameList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.security.SecureRandom

/** Whether this phone may change a list. Anything but WRITABLE is read-only. */
enum class Access { WRITABLE, NO_KEYS, KEYS_DAMAGED, LEFT, MOVING, GONE }

/** [ReadOnly]: the list is not writable here (see [Access]); nothing was written. */
sealed interface EditResult {
    data class Done(val state: ListState) : EditResult
    data class Refused(val reason: Refusal) : EditResult
    data object ReadOnly : EditResult
}

sealed interface CreateResult {
    data class Created(val listId: String) : CreateResult
    /** The key file could not be written or is damaged. Nothing was created. */
    data object KeyFileFailed : CreateResult
}

sealed interface DeleteResult {
    data object Deleted : DeleteResult
    /** Shared lists are not deleted here yet: they have relays. */
    data object Shared : DeleteResult
}

enum class NameError { EMPTY, TOO_LONG }

/** List names: trimmed, not empty, at most 100 characters. */
object ListNames {
    const val MAX = 100
    fun error(raw: String): NameError? = when {
        raw.trim().isEmpty() -> NameError.EMPTY
        raw.trim().length > MAX -> NameError.TOO_LONG
        else -> null
    }
}

/**
 * The app's one place for list data. Order of writes: a new list gets its key first, then its rows, so a
 * list without its key cannot exist. Deleting removes the rows first, then the keys.
 */
class Lists(val store: ListStore, val keys: KeyFile, private val random: SecureRandom = SecureRandom()) {

    fun observeOverview() = store.observeOverview()

    /** Tokens of the lists whose keys are on this phone, or null when the key file is damaged. */
    suspend fun readableTokens(): Set<String>? = withContext(Dispatchers.IO) {
        when (val l = keys.load()) {
            is KeyFile.Load.Ok -> l.data.lists.keys
            KeyFile.Load.Missing -> emptySet()
            is KeyFile.Load.Damaged -> null
        }
    }

    suspend fun access(listId: String): Access {
        val local = store.local(listId) ?: return Access.GONE
        when (local.state) {
            LocalState.LEFT -> return Access.LEFT
            LocalState.MOVING -> return Access.MOVING
            LocalState.NORMAL -> Unit
        }
        return when (val l = withContext(Dispatchers.IO) { keys.load() }) {
            is KeyFile.Load.Ok -> if (listId in l.data.lists) Access.WRITABLE else Access.NO_KEYS
            KeyFile.Load.Missing -> Access.NO_KEYS
            is KeyFile.Load.Damaged -> Access.KEYS_DAMAGED
        }
    }

    /** Creates a list named [name] with [categoryNames] in order (none for an empty list). [name] must pass [ListNames.error]. */
    suspend fun create(name: String, categoryNames: List<String>): CreateResult = withContext(Dispatchers.IO) {
        val pair = Schnorr.generate(random)
        val nonce = ByteArray(16).also { random.nextBytes(it) }
        val token = Derive.listIdToken(Derive.listId(pair.publicKey, nonce))
        val listKey = ByteArray(32).also { random.nextBytes(it) }
        val written = keys.update { d ->
            KeyData(d.lists + (token to ListKeys(pair.secret.bytes(), 0, mapOf(0L to listKey))), d.move)
        }
        if (written !is KeyFile.Outcome.Written) return@withContext CreateResult.KeyFileFailed
        val me = Hex.encode(pair.publicKey)
        try {
            var state = ListState(
                id = token, hi = 0,
                name = Field(Stamp(0, me), ""), creatorName = Field(Stamp(0, me), null),
                categories = emptyMap(), items = emptyMap(), deletedItems = emptySet(),
                adds = emptySet(), invitations = emptyMap(), relays = emptySet(),
            )
            state = done(renameList(state, me, name))
            for (category in categoryNames) {
                val known = state.categories.keys + state.items.keys + state.deletedItems
                state = done(addCategory(state, me, Ids.next(known, random), category))
            }
            store.createList(
                state,
                LocalList(token, me, Base64Text.encodeUrl(nonce), me, 0, LocalState.NORMAL),
            )
            CreateResult.Created(token)
        } catch (e: Exception) {
            keys.update { d -> KeyData(d.lists - token, d.move) }
            throw e
        }
    }

    /** Deletes a list that is not shared: rows first, then its keys. */
    suspend fun delete(listId: String): DeleteResult = withContext(Dispatchers.IO) {
        val state = store.read(listId) ?: return@withContext DeleteResult.Deleted
        if (state.relays.isNotEmpty()) return@withContext DeleteResult.Shared
        store.deleteList(listId)
        keys.update { d -> KeyData(d.lists - listId, d.move) }
        DeleteResult.Deleted
    }

    /** Runs one edit from Edits.kt as this phone's member. [change] gets the state and the phone's member key. */
    suspend fun edit(listId: String, change: (ListState, String) -> Outcome): EditResult {
        if (access(listId) != Access.WRITABLE) return EditResult.ReadOnly
        val local = store.local(listId) ?: return EditResult.ReadOnly
        var outcome: Outcome? = null
        store.update(listId) { s ->
            val o = change(s, local.ownMemberPub)
            outcome = o
            (o as? Outcome.Done)?.state ?: s
        }
        return when (val o = outcome) {
            is Outcome.Done -> EditResult.Done(o.state)
            is Outcome.Refused -> EditResult.Refused(o.reason)
            null -> EditResult.ReadOnly
        }
    }

    private fun done(o: Outcome): ListState = when (o) {
        is Outcome.Done -> o.state
        is Outcome.Refused -> error("new list refused: ${o.reason}")
    }
}
