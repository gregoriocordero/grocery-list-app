package app.grocerylist.data

import app.grocerylist.shared.ListState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.concurrent.Callable

/**
 * An edit was made to a list that is locked for a move: nothing is written.
 * For the merge (not on this branch): Lists.edit on branch pages must catch this and return EditResult.ReadOnly,
 * so that an edit racing with the lock shows a read-only list instead of crashing the app.
 */
class ListLocked(listId: String) : IllegalStateException("list $listId is locked: it is moving to a new phone")

/** The list was deleted (on this phone) before a write: the transaction wrote nothing. Sync and the sharing steps catch it. */
class ListGone(listId: String) : RuntimeException("list $listId is gone")

/**
 * The only way the app reads and writes lists. Every read and write is one Room transaction. Its BEGIN takes
 * the write lock, so a second update waits for the first to commit and then reads its result.
 */
/** [beforeListDelete] runs before lists are removed: the app drops its safety copies there. */
class ListStore(private val db: AppDatabase, private val beforeListDelete: () -> Unit = {}) {
    private val dao = db.listDao()

    /** The database this store reads and writes. */
    fun database(): AppDatabase = db

    /** Test seams: [onWritten] runs inside the transaction after the rows are written, [onCommitted] after it ends. */
    internal var onWritten: () -> Unit = {}
    internal var onCommitted: () -> Unit = {}

    suspend fun createList(state: ListState, local: LocalList): Unit = withContext(Dispatchers.IO) {
        require(local.listId == state.id) { "local record is for another list" }
        transaction {
            check(dao.list(state.id) == null) { "list ${state.id} exists" }
            write(null, state.toRows())
            dao.upsertLocal(local)
            onWritten()
        }
        onCommitted()
    }

    /** Writes every list and its local record in one transaction: all of them, or none (a restore). */
    suspend fun createLists(lists: List<Pair<ListState, LocalList>>): Unit = withContext(Dispatchers.IO) {
        transaction {
            for ((state, local) in lists) {
                require(local.listId == state.id) { "local record is for another list" }
                check(dao.list(state.id) == null) { "list ${state.id} exists" }
                write(null, state.toRows())
                dao.upsertLocal(local)
            }
            onWritten()
        }
        onCommitted()
    }

    /** Removes the list with every row that belongs to it (cascade). Deletion marks go with it. */
    suspend fun deleteList(listId: String): Unit = withContext(Dispatchers.IO) {
        beforeListDelete()
        transaction { dao.deleteList(listId) }
    }

    /**
     * Locks the lists [listIds] for a move (state MOVING) in one transaction. Returns false, with nothing
     * written, when one of them is missing or already not NORMAL: a second move is refused.
     */
    suspend fun lockForMove(listIds: List<String>): Boolean = withContext(Dispatchers.IO) {
        transaction {
            val locals = listIds.map { dao.local(it) ?: return@transaction false }
            if (locals.any { it.state != LocalState.NORMAL }) return@transaction false
            locals.forEach { dao.upsertLocal(it.copy(state = LocalState.MOVING)) }
            true
        }
    }

    /**
     * Changes the move locks of [listIds] in one transaction, only while every one of them is MOVING and [ok] holds for
     * Each. Returns false, with nothing written, otherwise: a cancel has unlocked them.
     */
    suspend fun changeMovingLocals(listIds: List<String>, ok: (LocalList) -> Boolean, change: (LocalList) -> LocalList): Boolean =
        withContext(Dispatchers.IO) {
            transaction {
                val locals = listIds.map { dao.local(it) ?: return@transaction false }
                if (locals.any { it.state != LocalState.MOVING || !ok(it) }) return@transaction false
                locals.forEach { dao.upsertLocal(change(it)) }
                true
            }
        }

    /**
     * Changes the local records of [listIds] in one transaction (move unlock). A list that was deleted meanwhile is
     * skipped: the others are still changed.
     */
    suspend fun changeLocals(listIds: List<String>, change: (LocalList) -> LocalList): Unit = withContext(Dispatchers.IO) {
        transaction {
            listIds.forEach { id ->
                val old = dao.local(id) ?: return@forEach
                dao.upsertLocal(change(old).also { require(it.listId == id) { "change must keep the list id" } })
            }
        }
    }

    /** Removes [listIds] with all their rows, in one transaction (the old phone, after every acknowledgement). */
    suspend fun deleteLists(listIds: List<String>): Unit = withContext(Dispatchers.IO) {
        if (listIds.isNotEmpty()) beforeListDelete()
        transaction { listIds.forEach { dao.deleteList(it) } }
    }

    /** Every local record. Used by the move screens, which read the moving state. */
    fun observeLocals(): Flow<List<LocalList>> = db.invalidationTracker.createFlow(*TABLES)
        .map { withContext(Dispatchers.IO) { transaction { dao.allLocal() } } }
        .distinctUntilChanged()

    suspend fun allLocal(): List<LocalList> = withContext(Dispatchers.IO) { transaction { dao.allLocal() } }

    suspend fun read(listId: String): ListState? = withContext(Dispatchers.IO) {
        transaction { loadRows(listId)?.toState() }
    }

    /**
     * Applies [change] to the stored state in one transaction and writes only the rows that differ.
     * [change] must not call the store. Returns the new state.
     */
    suspend fun update(listId: String, change: (ListState) -> ListState): ListState = withContext(Dispatchers.IO) {
        transaction {
            if (dao.local(listId)?.state == LocalState.MOVING) throw ListLocked(listId)
            val old = loadRows(listId) ?: throw ListGone(listId)
            val oldState = old.toState()
            val new = change(oldState)
            require(new.id == listId) { "change must keep the list id" }
            if (new != oldState) write(old, new.toRows())
            new
        }
    }

    /**
     * Like [update], and the local record changes in the same transaction. Sync uses it so that a merge and the
     * sync record it belongs to are written together or not at all.
     */
    suspend fun updateWithLocal(
        listId: String,
        change: (ListState, LocalList) -> Pair<ListState, LocalList>,
    ): Pair<ListState, LocalList> = withContext(Dispatchers.IO) {
        transaction {
            val old = loadRows(listId) ?: throw ListGone(listId)
            val oldLocal = dao.local(listId) ?: throw ListGone(listId)
            val oldState = old.toState()
            val (new, newLocal) = change(oldState, oldLocal)
            require(new.id == listId && newLocal.listId == listId) { "change must keep the list id" }
            if (new != oldState) write(old, new.toRows())
            if (newLocal != oldLocal) dao.upsertLocal(newLocal)
            new to newLocal
        }
    }

    /** Every list whose rows are on this phone, in one transaction (a backup). */
    suspend fun readAll(): List<ListState> = withContext(Dispatchers.IO) {
        transaction { dao.allIds().mapNotNull { loadRows(it)?.toState() } }
    }

    suspend fun local(listId: String): LocalList? = withContext(Dispatchers.IO) {
        transaction { dao.local(listId) }
    }

    /** Changes the local record of a list. It never touches the list's rows. */
    suspend fun changeLocal(listId: String, change: (LocalList) -> LocalList): LocalList = withContext(Dispatchers.IO) {
        transaction {
            val old = dao.local(listId) ?: throw ListGone(listId)
            change(old).also { require(it.listId == listId) { "change must keep the list id" }; dao.upsertLocal(it) }
        }
    }

    /** Emits the local record now and after every write to a list. Null after the list is deleted. */
    fun observeLocal(listId: String): Flow<LocalList?> = db.invalidationTracker.createFlow(*TABLES)
        .map { withContext(Dispatchers.IO) { transaction { dao.local(listId) } } }
        .distinctUntilChanged()

    /** The Lists page: name order ignores case; ties by exact name, then id. */
    fun observeOverview(): Flow<List<ListOverview>> = dao.overview()
        .map { rows -> rows.sortedWith(compareBy({ it.name.lowercase(Locale.ROOT) }, { it.name }, { it.id })) }
        .distinctUntilChanged()

    /**
     * Emits the state now and after every write to a list. Room's flow does not buffer: a slow collector
     * reads the state when it is ready, so it gets the final state. Completes when the list is deleted,
     * and at once when the list does not exist.
     */
    fun observe(listId: String): Flow<ListState> = db.invalidationTracker.createFlow(*TABLES)
        .map { withContext(Dispatchers.IO) { transaction { loadRows(listId)?.toState() } } }
        .transformWhile { state -> if (state == null) false else { emit(state); true } }
        .distinctUntilChanged()

    /** Every list now and after every write (the search of the Lists page). */
    fun observeAll(): Flow<List<ListState>> = db.invalidationTracker.createFlow(*TABLES)
        .map { readAll() }
        .distinctUntilChanged()

    private fun <T> transaction(body: () -> T): T = db.runInTransaction(Callable { body() })

    private fun loadRows(listId: String): ListRows? {
        val list = dao.list(listId) ?: return null
        return ListRows(
            list = list,
            categories = dao.categories(listId),
            items = dao.items(listId),
            tallies = dao.tallies(listId),
            counts = dao.counts(listId),
            deleted = dao.deleted(listId),
            adds = dao.adds(listId),
            invitations = dao.invitations(listId),
            relays = dao.relays(listId),
        )
    }

    /** Writes the rows of [new] that differ from [old] (null: a new list). Runs inside [transaction]. */
    private fun write(old: ListRows?, new: ListRows) {
        val categories = change(old?.categories.orEmpty(), new.categories) { it.id }
        val items = change(old?.items.orEmpty(), new.items) { it.id }
        val tallies = change(old?.tallies.orEmpty(), new.tallies) { Triple(it.itemId, it.seen, it.memberKey) }
        val counts = change(old?.counts.orEmpty(), new.counts) { it.itemId }
        val deleted = change(old?.deleted.orEmpty(), new.deleted) { it.itemId }
        val adds = change(old?.adds.orEmpty(), new.adds) { it }
        val invitations = change(old?.invitations.orEmpty(), new.invitations) { it.id }
        val relays = change(old?.relays.orEmpty(), new.relays) { it.host }

        // Children go before their parents; parents are written before their children.
        dao.deleteTallies(tallies.delete)
        dao.deleteCounts(counts.delete)
        dao.deleteDeleted(deleted.delete)
        dao.deleteAdds(adds.delete)
        dao.deleteInvitations(invitations.delete)
        dao.deleteRelays(relays.delete)
        dao.deleteItems(items.delete)
        dao.deleteCategories(categories.delete)
        if (old?.list != new.list) dao.upsertList(new.list)
        dao.upsertCategories(categories.upsert)
        dao.upsertItems(items.upsert)
        dao.upsertTallies(tallies.upsert)
        dao.upsertCounts(counts.upsert)
        dao.upsertDeleted(deleted.upsert)
        dao.upsertAdds(adds.upsert)
        dao.upsertInvitations(invitations.upsert)
        dao.upsertRelays(relays.upsert)
    }

    private class Change<T>(val upsert: List<T>, val delete: List<T>)

    /** Rows of [new] that are new or differ (data class equality), and rows of [old] whose key is gone. */
    private fun <T, K> change(old: List<T>, new: List<T>, key: (T) -> K): Change<T> {
        val before = old.associateBy(key)
        val after = new.associateBy(key)
        return Change(
            upsert = new.filter { before[key(it)] != it },
            delete = old.filter { key(it) !in after },
        )
    }

    private companion object {
        val TABLES = arrayOf(
            "lists", "categories", "items", "tallies", "counts",
            "deleted_items", "adds", "invitations", "relays", "local_lists",
        )
    }
}
