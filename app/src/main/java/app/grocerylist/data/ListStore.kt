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
 * The only way the app reads and writes lists. Every read and write is one Room transaction. Its BEGIN takes
 * the write lock, so a second update waits for the first to commit and then reads its result.
 */
class ListStore(private val db: AppDatabase) {
    private val dao = db.listDao()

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
        transaction { dao.deleteList(listId) }
    }

    suspend fun read(listId: String): ListState? = withContext(Dispatchers.IO) {
        transaction { loadRows(listId)?.toState() }
    }

    /**
     * Applies [change] to the stored state in one transaction and writes only the rows that differ.
     * [change] must not call the store. Returns the new state.
     */
    suspend fun update(listId: String, change: (ListState) -> ListState): ListState = withContext(Dispatchers.IO) {
        transaction {
            val old = loadRows(listId) ?: throw NoSuchElementException("no list $listId")
            val oldState = old.toState()
            val new = change(oldState)
            require(new.id == listId) { "change must keep the list id" }
            if (new != oldState) write(old, new.toRows())
            new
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
            val old = dao.local(listId) ?: throw NoSuchElementException("no local record for $listId")
            change(old).also { require(it.listId == listId) { "change must keep the list id" }; dao.upsertLocal(it) }
        }
    }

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
