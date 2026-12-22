package app.grocerylist.ui

import app.grocerylist.crypto.Base64Text
import app.grocerylist.messages.InviteLink
import app.grocerylist.messages.LinkResult
import app.grocerylist.sync.Join
import app.grocerylist.sync.JoinState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Runs the joins for the Join page and the Lists page. The work runs in the app's scope, so closing a page does not stop
 * it; the pages watch [results]. The invitation text (it holds the secret J) lives here in memory only: never saved,
 * never logged, gone with the process.
 */
class JoinRuns(
    private val join: Join,
    private val scope: CoroutineScope,
    private val relays: () -> List<String>,
    private val clock: () -> Long,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    private val incomingText = MutableStateFlow<String?>(null)
    /** The invitation text on screen: from a link, a scan, or what was typed or pasted. */
    val incoming: StateFlow<String?> = incomingText.asStateFlow()
    private val arrivalCount = MutableStateFlow(0)
    /** Counts the links that came from outside, so that a page opens once for each. */
    val arrivals: StateFlow<Int> = arrivalCount.asStateFlow()
    private val arrivalWaits = MutableStateFlow(false)
    /** A link arrived and no page has shown it yet: the page host opens the Join page, then calls [arrivalShown]. Memory only. */
    val arrivalPending: StateFlow<Boolean> = arrivalWaits.asStateFlow()
    private val resultMap = MutableStateFlow<Map<String, JoinState>>(emptyMap())
    /** The last answer per list id ([RESULT_NO_LIST] when the text named no list). */
    val results: StateFlow<Map<String, JoinState>> = resultMap.asStateFlow()
    private val runningSet = MutableStateFlow<Set<String>>(emptySet())
    /** Keys of the work that runs now: [START_KEY] for a join request, a list id for a check, "cancel:" plus a list id for a cancel. */
    val running: StateFlow<Set<String>> = runningSet.asStateFlow()
    private val lastCheck = HashMap<String, Long>()
    /** The link piece on screen when the answer for a list came: a different invitation drops an old end state. */
    private val resultText = java.util.concurrent.ConcurrentHashMap<String, String>()
    private var looked: String? = null

    /** A link or scan from outside: the Join page opens with it. */
    fun arrive(text: String) {
        incomingText.value = text
        textChanged(text, again = true)
        arrivalCount.value = arrivalCount.value + 1
        arrivalWaits.value = true
    }

    /** The page host has shown the arrival: it opened the Join page, or the Join page was open and takes it itself. */
    fun arrivalShown() {
        arrivalWaits.value = false
    }

    /** The list [listId] is being opened: an invitation to it that is still on screen has done its work, if this phone is a member by it. */
    fun forget(listId: String) {
        if (listIdOf(incomingText.value) != listId) return
        val state = resultMap.value[listId]
        if (state !is JoinState.Joined && state != JoinState.AlreadyMember) return
        incomingText.value = null
        looked = null
        resultMap.update { it - listId }
    }

    /** Typed or pasted text. The page does not change. */
    fun draft(text: String?) {
        incomingText.value = text
        resultMap.update { it - RESULT_NO_LIST }
        textChanged(text)
    }

    private fun put(key: String, state: JoinState, text: String? = incomingText.value) {
        resultText[key] = piece(text).orEmpty()
        resultMap.update { it + (key to state) }
    }

    /**
     * A new text: an end state of an earlier request for its list goes, and so does Joined (Waiting and NoRelay stay), and a link gets
     * one look at the relays. A typed text that is no complete link, or the same link again, starts nothing; a link that
     * arrives (opened, scanned) is always looked at.
     */
    private fun textChanged(text: String?, again: Boolean = false) {
        val p = piece(text)
        if (p == looked && !again) return
        looked = p
        val id = listIdOf(text) ?: return
        resultMap.update { m ->
            val old = m[id]
            // Joined goes on every arrival or new text: the person may have left since, and the look says AlreadyMember if not.
            val gone = old is JoinState.Joined || (old != null && old !is JoinState.Waiting && old != JoinState.NoRelay && resultText[id] != p)
            if (gone) m - id else m
        }
        if (parse(text) !is LinkResult.Ok) return
        scope.launch {
            // A cut link can parse too: the look waits until the text has stopped changing.
            delay(LOOK_DELAY_MS)
            if (piece(incomingText.value) != p) return@launch
            // A request that waits here opens the waiting card; else one look, which sends and stores nothing.
            // A look that fails (storage closed or busy) knows nothing: the request itself reports what is wrong.
            val s = try {
                join.state(id).takeIf { it is JoinState.Waiting } ?: join.look(text.orEmpty(), relays())
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            // The answer is for the text that was looked at: not for a newer one.
            if (piece(incomingText.value) != p) return@launch
            val old = resultMap.value[id]
            when {
                // Waiting, no relay and joined stay; so does everything while the request of this page runs.
                old is JoinState.Waiting || old == JoinState.NoRelay || old is JoinState.Joined || JoinRuns.START_KEY in runningSet.value -> Unit
                s != null -> put(id, s, text)
                // Member and moving are facts of this phone: no answer means they no longer hold.
                old == JoinState.AlreadyMember || old == JoinState.ListMoving -> resultMap.update { it - id }
            }
        }
    }

    /** The parsed invitation text, checked against the clock (null when there is no text). */
    fun parse(text: String?): LinkResult? = parseAt(text, clock())

    private fun parseAt(text: String?, nowSeconds: Long): LinkResult? = piece(text)?.let { InviteLink.parse(it, nowSeconds) }

    /** The link inside [text]: from its prefix to the next white space. */
    private fun piece(text: String?): String? {
        if (text == null) return null
        val i = text.indexOf(InviteLink.PREFIX)
        return if (i < 0) text else text.substring(i).takeWhile { !it.isWhitespace() }
    }

    /**
     * The list id (base64url) of an invitation text, or null. Expiry is not checked: an expired link still names its list,
     * so that the answer of an earlier request for it is shown.
     */
    fun listIdOf(text: String?): String? = (parseAt(text, 0) as? LinkResult.Ok)?.let { Base64Text.encodeUrl(it.link.listId16) }

    /**
     * Marks [key] as running, or returns false when it is running already. One atomic step on the caller's thread, so two taps
     * before the work has begun cannot both win.
     */
    private fun claim(key: String): Boolean {
        while (true) {
            val now = runningSet.value
            if (key in now) return false
            if (runningSet.compareAndSet(now, now + key)) return true
        }
    }

    /** Sends the request for [text] with [name], unless one is running. */
    fun start(text: String, name: String) {
        if (!claim(START_KEY)) return
        val key = listIdOf(text) ?: RESULT_NO_LIST
        // ATOMIC: the work starts even if the scope is cancelled meanwhile, so the finally below always frees the key.
        scope.launch(start = CoroutineStart.ATOMIC) {
            try {
                put(key, join.start(text, name, relays()), text)
            } finally {
                runningSet.update { it - START_KEY }
            }
        }
    }

    /** One look at the relays for [listId]. At most one per [MIN_CHECK_MS]; false when skipped. */
    fun check(listId: String): Boolean {
        val now = nowMs()
        synchronized(lastCheck) {
            val last = lastCheck[listId]
            if (last != null && now - last < MIN_CHECK_MS) return false
            lastCheck[listId] = now
        }
        if (!claim(listId)) return false
        scope.launch(start = CoroutineStart.ATOMIC) {
            try {
                put(listId, join.check(listId, relays()))
            } finally {
                runningSet.update { it - listId }
            }
        }
        return true
    }

    /** Cancels the request on this phone. A second tap while the first runs does nothing. */
    fun cancel(listId: String) {
        val key = CANCEL_PREFIX + listId
        if (!claim(key)) return
        scope.launch(start = CoroutineStart.ATOMIC) {
            try {
                put(listId, join.cancel(listId))
            } finally {
                runningSet.update { it - key }
            }
        }
    }

    /** The waiting joins of this phone, for the Lists page: list id and what this phone knows. */
    suspend fun waiting(): List<Pair<String, JoinState>> = join.pending().map { it to join.state(it) }

    /** What the page shows for [listId]: the last answer of this run, else what the key file says. */
    suspend fun stateOf(listId: String): JoinState = resultMap.value[listId] ?: join.state(listId)

    companion object {
        const val START_KEY = "start"
        private const val CANCEL_PREFIX = "cancel:"
        const val RESULT_NO_LIST = ""
        const val MIN_CHECK_MS = 10_000L
        const val LOOK_DELAY_MS = 300L

        /** The longest text that can be a link. */
        private const val MAX_LINK_CHARS = InviteLink.PREFIX.length + InviteLink.BODY_MAX

        /** The invitation text from an intent's data, or null. Only links of the app's own prefix, and no longer than a link, count. */
        fun invitationFrom(data: String?): String? = data?.takeIf { it.startsWith(InviteLink.PREFIX) && it.length <= MAX_LINK_CHARS }

        /** The text an intent's data gives the Join page: the link, "" for a too long one (the page shows its broken text), or null. */
        fun textFrom(data: String?): String? = invitationFrom(data) ?: "".takeIf { data?.startsWith(InviteLink.PREFIX) == true }
    }
}
