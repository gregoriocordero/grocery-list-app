package app.grocerylist.data

import app.grocerylist.crypto.Base64Text
import app.grocerylist.crypto.Derive
import app.grocerylist.crypto.Hex
import app.grocerylist.crypto.KeyPair
import app.grocerylist.crypto.Schnorr
import app.grocerylist.messages.KeyFile
import app.grocerylist.messages.Limits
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
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.security.SecureRandom

/** Whether this phone may change a list. Anything but WRITABLE is read-only. */
enum class Access { WRITABLE, NO_KEYS, KEYS_DAMAGED, LEFT, MOVING, GONE }

/** [ReadOnly]: the list is not writable here (see [Access]); nothing was written. */
sealed interface EditResult {
    data class Done(val state: ListState) : EditResult
    data class Refused(val reason: Refusal) : EditResult
    data object ReadOnly : EditResult
    /** The write failed (a full disk, an I/O error): the transaction rolled back, nothing was changed. */
    data object SaveFailed : EditResult
}

sealed interface CreateResult {
    data class Created(val listId: String) : CreateResult
    /** The key file could not be written or is damaged. Nothing was created. */
    data object KeyFileFailed : CreateResult
    /** The rows could not be written; the new key was removed again. Nothing was created. */
    data object Failed : CreateResult
}

sealed interface CreateAllResult {
    data class Created(val listIds: List<String>) : CreateAllResult
    data object KeyFileFailed : CreateAllResult
    /** The rows could not be written; the keys were removed again. */
    data object Failed : CreateAllResult
}

sealed interface DeleteResult {
    data object Deleted : DeleteResult
    /** Shared lists are not deleted here yet: they have relays. */
    data object Shared : DeleteResult
    /** The rows could not be removed (a full disk, an I/O error): the list is still there. */
    data object Failed : DeleteResult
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
class Lists(
    val store: ListStore,
    val keys: KeyFile,
    private val random: SecureRandom = SecureRandom(),
    /** Called after an edit that was Done, with the list id: the sync schedule starts its round. */
    private val onEdited: (String) -> Unit = {},
) {
    /** Creates and removes keys and rows together: one at a time. */
    private val gate = Mutex()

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
    suspend fun create(name: String, categoryNames: List<String>): CreateResult = gate.withLock { withContext(Dispatchers.IO) {
        val pair = Schnorr.generate(random)
        val nonce = ByteArray(16).also { random.nextBytes(it) }
        val token = Derive.listIdToken(Derive.listId(pair.publicKey, nonce))
        val listKey = ByteArray(32).also { random.nextBytes(it) }
        // From the first key write to the end: a cancelled caller must not leave a key whose rows were written.
        withContext(NonCancellable) {
            val written = keys.update { d ->
                d.copy(lists = d.lists + (token to ListKeys(pair.secret.bytes(), 0, mapOf(0L to listKey))))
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
                keys.update { d -> d.copy(lists = d.lists - token) }
                CreateResult.Failed
            }
        }
    } }

    /**
     * Creates every list in [lists] as a new list with new ids and keys: all or nothing. The keys go first (one
     * step to the key file), then all rows in one transaction. A failed transaction removes the new keys again.
     * A crash in between leaves a key without rows. That does no harm, and no clean-up removes keys: Join and Move
     * write their keys before their rows too.
     */
    suspend fun createAll(lists: List<ListData>): CreateAllResult = gate.withLock { withContext(Dispatchers.IO) {
        val plans = lists.map { data ->
            val pair = Schnorr.generate(random)
            val nonce = ByteArray(16).also { random.nextBytes(it) }
            val token = Derive.listIdToken(Derive.listId(pair.publicKey, nonce))
            Plan(data, pair, nonce, token, ByteArray(32).also { random.nextBytes(it) })
        }
        // From the first key write to the end: a cancelled caller must not leave keys without rows, or rows without keys.
        withContext(NonCancellable) {
            val written = keys.update { d ->
                d.copy(lists = d.lists + plans.associate { it.token to ListKeys(it.pair.secret.bytes(), 0, mapOf(0L to it.listKey)) })
            }
            if (written !is KeyFile.Outcome.Written) return@withContext CreateAllResult.KeyFileFailed
            try {
                store.createLists(plans.map { p ->
                    val me = Hex.encode(p.pair.publicKey)
                    importedState(p.token, me, p.data, random) to
                        LocalList(p.token, me, Base64Text.encodeUrl(p.nonce), me, 0, LocalState.NORMAL)
                })
                CreateAllResult.Created(plans.map { it.token }).also { r -> r.listIds.forEach(onEdited) }
            } catch (e: Exception) {
                keys.update { d -> d.copy(lists = d.lists - plans.map { it.token }.toSet()) }
                CreateAllResult.Failed
            }
        }
    } }

    /**
     * A new list with the live categories and items of [listId] under [name], every item to buy and stock 0. New
     * keys and ids, not shared: nothing of the original's members, relays or stamps comes along.
     */
    suspend fun copy(listId: String, name: String): CreateAllResult {
        val data = try {
            store.read(listId)?.toListData()
        } catch (e: android.database.sqlite.SQLiteException) {
            null
        } ?: return CreateAllResult.Failed
        val categories = data.categories.map { c -> c.copy(items = c.items.map { it.copy(toBuy = true, stock = 0) }) }
        return createAll(listOf(ListData(name, categories)))
    }

    private class Plan(val data: ListData, val pair: KeyPair, val nonce: ByteArray, val token: String, val listKey: ByteArray)

    /** Deletes a list that is not shared: rows first, then its keys. */
    suspend fun delete(listId: String): DeleteResult = withContext(Dispatchers.IO) {
        try {
            val state = store.read(listId) ?: return@withContext DeleteResult.Deleted
            if (state.relays.isNotEmpty()) return@withContext DeleteResult.Shared
            store.deleteList(listId)
        } catch (e: android.database.sqlite.SQLiteException) {
            return@withContext DeleteResult.Failed
        }
        keys.update { d -> d.copy(lists = d.lists - listId) }
        DeleteResult.Deleted
    }

    /** Runs one edit from Edits.kt as this phone's member. [change] gets the state and the phone's member key. */
    suspend fun edit(listId: String, change: (ListState, String) -> Outcome): EditResult {
        var outcome: Outcome? = null
        var added = 0
        try {
            if (access(listId) != Access.WRITABLE) return EditResult.ReadOnly
            val local = store.local(listId) ?: return EditResult.ReadOnly
            store.update(listId) { s ->
                val o = change(s, local.ownMemberPub)
                added = if (o is Outcome.Done && s.relays.isNotEmpty()) addedBytes(s, o.state) else 0
                // At 48,000 measured bytes a shared list takes no new item or category. Everything else stays allowed.
                if (added > 0 && local.lastSize >= Limits.REFUSE_BYTES) {
                    outcome = Outcome.Refused(Refusal.SIZE_LIMIT)
                    return@update s
                }
                outcome = o
                (o as? Outcome.Done)?.state ?: s
            }
            // Offline, no round measures the list: count what was just added, so that the next add sees it. A round replaces the number.
            if (added > 0 && outcome is Outcome.Done) store.changeLocal(listId) { it.copy(lastSize = it.lastSize + added) }
        } catch (e: ListLocked) {
            // The list started to move to a new phone after the check above.
            return EditResult.ReadOnly
        } catch (e: ListGone) {
            return EditResult.ReadOnly
        } catch (e: android.database.sqlite.SQLiteException) {
            // Storage full or the file unwritable: the transaction rolled back. The page shows "Could not save the list."
            return EditResult.SaveFailed
        }
        return when (val o = outcome) {
            is Outcome.Done -> EditResult.Done(o.state).also { onEdited(listId) }
            is Outcome.Refused -> EditResult.Refused(o.reason)
            null -> EditResult.ReadOnly
        }
    }

    /** Bytes that the items and categories new in [after] add to a snapshot, by estimate: their names plus a fixed share each. */
    private fun addedBytes(before: ListState, after: ListState): Int {
        val items = (after.items.keys - before.items.keys).sumOf { ITEM_SHARE + after.items.getValue(it).name.value.toByteArray(Charsets.UTF_8).size }
        val categories = (after.categories.keys - before.categories.keys).sumOf { CATEGORY_SHARE + after.categories.getValue(it).name.value.toByteArray(Charsets.UTF_8).size }
        return items + categories
    }

    companion object {
        /**
         * The size table gives 60,000 / 467 = 128 bytes for the worst item of an 8-member list (its names included),
         * 60,000 / 738 = 81 for a realistic one. 128 plus the name is on the safe side. A category has three fields and a name.
         */
        const val ITEM_SHARE = 128
        const val CATEGORY_SHARE = 100
    }

    private fun done(o: Outcome): ListState = when (o) {
        is Outcome.Done -> o.state
        is Outcome.Refused -> error("new list refused: ${o.reason}")
    }
}
