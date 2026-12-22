package app.grocerylist.sync

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** A list that is shared, with the phone's own Settings relays. */
class SharedList(val listId: String, val ownRelays: List<String>)

/**
 * When rounds run: 5 s after an edit and at most one round every 10 s per list; at once on
 * foreground and on background with changes; every 15 minutes while a list is shared. One round per list at a
 * time; a start while a round runs gives one more round after it, 10 s after the last start. Nothing runs while
 * no list is shared. [nowMs] and [round] are injected so tests run on virtual time.
 */
class SyncScheduler(
    private val scope: CoroutineScope,
    private val nowMs: () -> Long,
    private val shared: suspend () -> List<SharedList>,
    private val round: suspend (String, List<String>) -> Unit,
) {
    /** Every map and set below is read and written under this lock only: rounds end on other threads. */
    private val lock = Any()
    private val pending = HashMap<String, Job>()
    private val running = HashSet<String>()
    private val again = HashSet<String>()
    private val lastStart = HashMap<String, Long>()
    private var periodic: Job? = null

    /** An edit to [listId]: its round starts 5 s later, or 10 s after the last start, whichever is later. */
    fun edited(listId: String) {
        synchronized(lock) {
            if (listId in pending) return
            val due = maxOf(nowMs() + EDIT_DELAY_MS, (lastStart[listId] ?: Long.MIN_VALUE / 2) + MIN_GAP_MS)
            pending[listId] = scope.launch {
                delay(maxOf(0, due - nowMs()))
                synchronized(lock) { pending.remove(listId) }
                shared().firstOrNull { it.listId == listId }?.let { start(it) }
            }
        }
    }

    /** The app came to the foreground: every shared list syncs now. */
    fun foreground() {
        scope.launch { shared().forEach { start(it) } }
    }

    /** The app went to the background: the lists in [listIds] (see [unsent]) sync once. */
    fun background(listIds: Collection<String>) {
        scope.launch { shared().filter { it.listId in listIds }.forEach { start(it) } }
    }

    /** Lists with an edit waiting for its round: the ones with unsent changes. */
    fun unsent(): Set<String> = synchronized(lock) { pending.keys.toSet() }

    /** Starts the 15-minute rounds while at least one list is shared; stops them when none is. */
    fun startPeriodic() {
        synchronized(lock) {
            if (periodic != null) return
            periodic = scope.launch {
                while (true) {
                    delay(PERIOD_MS)
                    if (shared().isEmpty()) { synchronized(lock) { periodic = null }; break }
                    foreground()
                }
            }
        }
    }

    private fun start(list: SharedList) {
        synchronized(lock) {
            if (list.listId in running) { again += list.listId; return }
            running += list.listId
            lastStart[list.listId] = nowMs()
        }
        scope.launch {
            try {
                round(list.listId, list.ownRelays)
            } finally {
                val rerun = synchronized(lock) { running -= list.listId; again.remove(list.listId) }
                if (rerun) {
                    val wait = synchronized(lock) { (lastStart[list.listId] ?: 0L) + MIN_GAP_MS - nowMs() }
                    scope.launch { delay(maxOf(0L, wait)); start(list) }
                }
            }
        }
    }

    companion object {
        const val EDIT_DELAY_MS = 5_000L
        const val MIN_GAP_MS = 10_000L
        const val PERIOD_MS = 15 * 60 * 1000L
    }
}
