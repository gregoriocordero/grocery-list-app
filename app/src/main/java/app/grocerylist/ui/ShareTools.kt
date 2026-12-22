package app.grocerylist.ui

import android.database.sqlite.SQLiteException
import app.grocerylist.R
import app.grocerylist.crypto.Base64Text
import app.grocerylist.data.ListStore
import app.grocerylist.data.Lists
import app.grocerylist.messages.InviteLink
import app.grocerylist.shared.Invitation
import app.grocerylist.sync.Approve
import app.grocerylist.sync.Invitations
import app.grocerylist.sync.Leave
import app.grocerylist.sync.ListRelays
import app.grocerylist.sync.OpenRequests
import app.grocerylist.sync.Remove
import app.grocerylist.sync.Requests
import app.grocerylist.sync.Share
import app.grocerylist.sync.isDiskFailure
import app.grocerylist.sync.usable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap

/**
 * What the Share page needs: the sharing objects and the app's scope that runs their work (GroceryApp.inApp), so that
 * a round, an approval or a removal goes on when the page is closed or turned. The page keeps no rules of its own.
 * Everything here lives in memory only: the code typed by the approver is never saved, in a page state or on disk.
 */
class ShareTools(
    val share: Share,
    val invitations: Invitations,
    val requests: Requests,
    val approve: Approve,
    val remove: Remove,
    val leave: Leave,
    val relays: ListRelays,
    val store: ListStore,
    val lists: Lists,
    private val ownRelays: () -> List<String>,
    private val inApp: (suspend () -> Unit) -> Unit,
    private val sharingChanged: suspend () -> Unit,
    val clock: () -> Long,
) {
    /** The state of one list's Share page that must outlive the page. */
    class Work {
        val busy = MutableStateFlow(false)
        val notice = MutableStateFlow<Notice?>(null)
        /** The last read of the requests; null before the first. */
        val open = MutableStateFlow<OpenRequests?>(null)
        val checking = MutableStateFlow(false)
        /** Reads of the requests go one after another: an older one that ended last would put back what was hidden or approved. */
        val reading = Mutex()
        /** The code from the new person, as typed, scanned or pasted. */
        val typedCode = MutableStateFlow("")
        /** Counts finished works. */
        val finished = MutableStateFlow(0)
    }

    private val works = ConcurrentHashMap<String, Work>()
    fun work(listId: String): Work = works.getOrPut(listId) { Work() }

    /** Runs [job] in the app's scope. Nothing starts, and false comes back, while another work of this list runs. */
    private fun run(listId: String, job: suspend (Work) -> Notice?): Boolean {
        val w = work(listId)
        if (!w.busy.compareAndSet(false, true)) return false
        w.notice.value = null
        inApp {
            try {
                w.notice.value = try { job(w) } catch (e: SQLiteException) { if (isDiskFailure(e)) Notice(R.string.save_failed) else throw e }
            } finally {
                w.busy.value = false
                w.finished.value += 1
            }
        }
        return true
    }

    fun shareList(listId: String, creatorName: String): Boolean = run(listId) {
        when (val r = share.share(listId, creatorName.ifBlank { null }, ownRelays(), ownRelays())) {
            is Share.Made.Ok -> { sharingChanged(); r.round.notice() ?: Notice(R.string.share_done) }
            is Share.Made.Refused -> r.reason.notice()
        }
    }

    fun newInvitation(listId: String, single: Boolean): Boolean = run(listId) {
        when (val r = invitations.make(listId, single, ownRelays())) {
            is Invitations.Made.Ok -> r.round.notice()
            is Invitations.Made.Refused -> r.reason.notice()
        }
    }

    fun closeInvitation(listId: String, id: String): Boolean = run(listId) {
        when (val r = invitations.close(listId, id, ownRelays())) {
            is Invitations.Closed.Ok -> { load(listId); r.round.notice() ?: Notice(R.string.share_closed_ok) }
            is Invitations.Closed.Refused -> r.reason.notice()
        }
    }

    /** One read of the requests, now, in the app's scope. Skipped while a read runs. */
    fun check(listId: String) {
        val w = work(listId)
        if (!w.checking.compareAndSet(false, true)) return
        inApp {
            try {
                load(listId)
            } finally {
                w.checking.value = false
            }
        }
    }

    private suspend fun load(listId: String) {
        val w = work(listId)
        w.reading.withLock { read(listId, w) }
    }

    private suspend fun read(listId: String, w: Work) {
        when (val r = requests.requests(listId, ownRelays())) {
            is Requests.Listed.Ok -> w.open.value = r.open
            is Requests.Listed.Refused -> { w.open.value = null; if (w.notice.value == null) w.notice.value = r.reason.notice() }
        }
    }

    fun hide(listId: String, joiner: String, hidden: Boolean): Boolean = run(listId) {
        if (hidden) requests.hide(listId, joiner) else requests.unhide(listId, joiner)
        load(listId)
        null
    }

    /** Approves [joiner]. [shownName] is the name the page showed: Approve compares it with the newest request. */
    fun approve(listId: String, invitationId: String, joiner: String, shownName: String): Boolean = run(listId) { w ->
        val r = approve.approve(listId, invitationId, joiner, w.typedCode.value, shownName, ownRelays())
        when (r) {
            is Approve.Made.Ok -> {
                w.typedCode.value = ""
                load(listId)
                if (r.welcomeSent) Notice.named(R.string.share_approved, shownName) else Notice.named(R.string.share_approved_waiting, shownName)
            }
            is Approve.Made.Refused -> {
                // A changed name or a gone request: the list is read again so that the page shows what is true now.
                load(listId)
                r.reason.notice()
            }
        }
    }

    fun remove(listId: String, member: String, keep: Set<String>, shown: Set<String>): Boolean = run(listId) { w ->
        when (val r = remove.remove(listId, member, keep, shown, ownRelays())) {
            is Remove.Made.Ok -> { w.reading.withLock { w.open.value = null }; Notice(if (r.round.notice() == null) R.string.share_removed else R.string.share_removed_waiting) }
            is Remove.Made.Refused -> Notice(r.reason.textRes())
        }
    }

    fun leaveList(listId: String): Boolean = run(listId) {
        val r = leave.leave(listId)
        sharingChanged()
        r.textRes()?.let { Notice(it) }
    }

    /** Deletes this phone's copy of a shared list. Null when it is gone; else the text of the refusal. */
    suspend fun deleteShared(listId: String): Int? {
        val r = leave.deleteShared(listId)
        sharingChanged()
        return r.textRes()
    }

    fun stopUsing(listId: String, host: String): Boolean = run(listId) { relays.stopUsing(listId, host).textRes()?.let { Notice(it) } }
    fun useAgain(listId: String, host: String): Boolean = run(listId) { relays.useAgain(listId, host).textRes()?.let { Notice(it) } }

    /**
     * The link of an open invitation, made again from the state: the same text that Invitations.make gave. Null when
     * the list, the keys or the secret are not there. The link is never kept: a page asks for it when it draws.
     */
    suspend fun linkOf(listId: String, inv: Invitation): String? {
        val local = store.local(listId) ?: return null
        val state = store.read(listId) ?: return null
        val listId16 = Base64Text.decodeUrl(listId)?.takeIf { it.size == 16 } ?: return null
        val joinKey = Base64Text.decodeUrl(inv.secret)?.takeIf { it.size == 16 } ?: return null
        val hosts = Invitations.linkHosts(local.usable(state.relays), local.relayReport)
        return InviteLink.make(listId16, joinKey, inv.created + Invitations.EXPIRY_S, hosts)
    }
}

/**
 * The invitation the page shows: the newest one that is open and not older than 24 hours on this phone's clock.
 * Closed by a removal, by a one-person approval or by the creator: no longer returned, so no old QR code stays.
 */
fun currentInvitation(invitations: Collection<Invitation>, now: Long): Invitation? =
    invitations.filter { !it.closed && now < it.created + Invitations.EXPIRY_S }.maxByOrNull { it.created }

private val CLOCK_WORDS = Regex("created_at|future|too far|clock|date|too late|too early", RegexOption.IGNORE_CASE)

/**
 * True when a relay refused the last upload with words about the date. A relay refuses events dated more than
 * 15 minutes ahead; the text of that answer is the relay's own, so this is a guess from the words
 * (UNVERIFIED against a real relay).
 */
fun clockLooksWrong(refusedMessages: Collection<String>): Boolean = refusedMessages.any { CLOCK_WORDS.containsMatchIn(it) }
