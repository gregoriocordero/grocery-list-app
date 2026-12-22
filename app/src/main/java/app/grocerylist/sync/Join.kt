package app.grocerylist.sync

import app.grocerylist.crypto.Base64Text
import app.grocerylist.crypto.Derive
import app.grocerylist.crypto.GROCERY_KIND
import app.grocerylist.crypto.Hex
import app.grocerylist.crypto.KeyPair
import app.grocerylist.crypto.Nostr
import app.grocerylist.crypto.Schnorr
import app.grocerylist.crypto.SecretKey
import app.grocerylist.data.ListGone
import app.grocerylist.data.ListStore
import app.grocerylist.data.LocalList
import app.grocerylist.data.LocalState
import app.grocerylist.shared.AddRecord
import app.grocerylist.messages.Bundle
import app.grocerylist.messages.ClosedNotice
import app.grocerylist.messages.InviteLink
import app.grocerylist.messages.JoinRequest
import app.grocerylist.messages.KeyFile
import app.grocerylist.messages.Link
import app.grocerylist.messages.LinkResult
import app.grocerylist.messages.ListKeys
import app.grocerylist.messages.MoveSlot
import app.grocerylist.messages.PendingJoin
import app.grocerylist.messages.Welcome
import app.grocerylist.relay.Filter
import app.grocerylist.relay.QueryStatus
import app.grocerylist.relay.connectionOrder
import app.grocerylist.shared.Field
import app.grocerylist.shared.ListState
import app.grocerylist.shared.Stamp
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import java.security.SecureRandom

/** What the Join page shows. Data only; the page turns each case into a text. */
sealed interface JoinState {
    /** The request is out. [code]: the 16 characters in 4 groups for the person to give to a member; [expiry]: seconds since 1970. */
    data class Waiting(val code: String, val expiry: Long, val listId: String) : JoinState {
        override fun toString(): String = "Waiting(listId=$listId, expiry=$expiry, code=redacted)"
    }
    /** The Welcome came; the list is on this phone with its keys and the first round has run. */
    data class Joined(val listId: String) : JoinState
    /** The link ran out before a member approved. */
    data object Expired : JoinState
    /** The creator closed the invitation: its closed notice is on the relays. A Welcome still wins while the link is valid. */
    data object NoLongerValid : JoinState
    /** The person cancelled the join on this phone. */
    data object Cancelled : JoinState
    /** No request for this list is on this phone. Nothing to say. */
    data object NoRequest : JoinState
    /** No relay took the request or answered. Try again when online. */
    data object NoRelay : JoinState
    /** This phone is a member of the list already. */
    data object AlreadyMember : JoinState
    data object BrokenLink : JoinState
    data object NewerVersion : JoinState
    /** The name is empty, too long or has control characters (1 to 40 characters). */
    data object BadName : JoinState
    /** The key file is damaged: nothing was written. */
    data object KeyFileDamaged : JoinState
    /** The key file could not be written: nothing changed. Try again. */
    data object NotSaved : JoinState
    /** The list is moving to a new phone from here, or its move in is not finished: no new member key now. Nothing was written. */
    data object ListMoving : JoinState
}

/**
 * Joining a list. The pending join (link data, member key, name, time, the signed
 * request) lives in the key file, so it survives the end of the app, and a second scan of the same link finds it and
 * makes no second member key.
 *
 * Order of the writes when the Welcome has come: (1) key file: the list's keys under the member key made for this join;
 * (2) database: the list rows and the local record (a person invited again keeps the read-only copy until now, and goes on
 * in the same list); (3) key file: the pending join is deleted; then the first round. A stop after any write is finished
 * by [check] (or [start] with the same link): the rows are recognised by the member key, so the Welcome is not asked for
 * again. A Welcome counts only when its epoch is above the epoch stored for this list; a second one changes nothing.
 */
class Join(
    private val store: ListStore,
    private val keys: KeyFile,
    private val sync: Sync,
    private val clock: () -> Long,
    private val random: SecureRandom = SecureRandom(),
    /** Called after each write, with its name (tests stop a flow here). */
    private val written: (String) -> Unit = {},
) {
    /**
     * [text]: the invitation link or text that contains it. [name]: the person's own name. Makes the member key and
     * the request once per link, sends it and looks for the Welcome.
     */
    suspend fun start(text: String, name: String, ownRelays: List<String>): JoinState {
        val link = when (val r = parse(text)) {
            LinkResult.Broken -> return JoinState.BrokenLink
            LinkResult.Expired -> return JoinState.Expired
            is LinkResult.NewerVersion -> return JoinState.NewerVersion
            is LinkResult.Ok -> r.link
        }
        val token = Base64Text.encodeUrl(link.listId16)
        held(token)?.let { return it }
        val clean = JoinRequest.cleanName(name) ?: return JoinState.BadName
        if (closed(link, token, ownRelays)) return JoinState.NoLongerValid
        val kp = Schnorr.generate(random)
        val now = clock()
        val request = Nostr.toJson(JoinRequest.make(kp, clean, link.listId16, link.joinKey, now, random))
        val made = PendingJoin(link.joinKey, link.expiry, link.hosts, kp.secret.bytes(), clean, now, request)
        // The same link keeps its pending join (one member key); another link for this list replaces it.
        val wrote = keys.update { d ->
            val old = d.joins[token]
            if (old != null && old.joinKey.contentEquals(link.joinKey)) d else d.copy(joins = d.joins + (token to made))
        }
        if (wrote !is KeyFile.Outcome.Written) return wrote.failed()
        written("keys")
        return check(token, ownRelays)
    }

    /**
     * What is known against the invitation in [text] before any request: AlreadyMember, ListMoving, NoLongerValid,
     * or null (nothing known, no valid link, or no relay reached). Sends nothing and stores nothing.
     */
    suspend fun look(text: String, ownRelays: List<String>): JoinState? {
        val link = (parse(text) as? LinkResult.Ok)?.link ?: return null
        val token = Base64Text.encodeUrl(link.listId16)
        return held(token) ?: JoinState.NoLongerValid.takeIf { closed(link, token, ownRelays) }
    }

    private fun parse(text: String): LinkResult {
        val i = text.indexOf(InviteLink.PREFIX)
        return InviteLink.parse(if (i < 0) text else text.substring(i).takeWhile { !it.isWhitespace() }, clock())
    }

    /** The checks that need no relay: a member already, or the list is moving. */
    private suspend fun held(token: String): JoinState? = when {
        isMember(token) -> JoinState.AlreadyMember
        movingHere(token) -> JoinState.ListMoving
        else -> null
    }

    private suspend fun closed(link: Link, token: String, ownRelays: List<String>): Boolean {
        val here = store.local(token)
        return noticeOn(connectionOrder(here.usable(link.hosts), here.usable(ownRelays).toList()), link.joinKey, link.listId16)
    }

    /** What this phone knows without the network: waiting, expired, joined, or NoRequest. Right after a restart. */
    suspend fun state(listId: String): JoinState {
        val load = keys.load()
        if (load is KeyFile.Load.Damaged) return JoinState.KeyFileDamaged
        val pending = (load as? KeyFile.Load.Ok)?.data?.joins?.get(listId)
        if (pending == null) return if (isMember(listId)) JoinState.Joined(listId) else JoinState.NoRequest
        return waitingOrExpired(listId, pending)
    }

    /** The list ids of joins that wait for a Welcome. The app calls [check] for each when it starts. */
    fun pending(): List<String> = ((keys.load() as? KeyFile.Load.Ok)?.data?.joins?.keys ?: emptySet()).sorted()

    /** The Join page's state, first from the key file, then from the relays every [everyMs] until it is final. */
    fun observe(listId: String, ownRelays: List<String>, everyMs: Long = 10_000L): Flow<JoinState> = flow {
        emit(state(listId))
        while (true) {
            val s = check(listId, ownRelays)
            emit(s)
            if (s !is JoinState.Waiting && s != JoinState.NoRelay && s != JoinState.NoLongerValid && s != JoinState.NotSaved) break
            delay(everyMs)
        }
    }.distinctUntilChanged()

    /** Cancel on this phone: the pending join and its member key are deleted. A request already on relays stays; nobody can approve it without the code. */
    suspend fun cancel(listId: String): JoinState {
        val wrote = keys.update { d -> d.copy(joins = d.joins - listId) }
        return if (wrote is KeyFile.Outcome.Written) JoinState.Cancelled else wrote.failed()
    }

    /** One look at the relays for [listId]: sends the request again (same bytes), looks for the Welcome, finishes the join. */
    /** A list deleted meanwhile gives a refusal, never a crash, and nothing more is written. */
    suspend fun check(listId: String, ownRelays: List<String>): JoinState =
        ifGone(JoinState.NoRequest) { checkNow(listId, ownRelays) }

    private suspend fun checkNow(listId: String, ownRelays: List<String>): JoinState {
        val pending = when (val l = keys.load()) {
            is KeyFile.Load.Ok -> l.data.joins[listId]
            KeyFile.Load.Missing -> null
            is KeyFile.Load.Damaged -> return JoinState.KeyFileDamaged
        } ?: return if (isMember(listId)) JoinState.Joined(listId) else JoinState.NoRequest
        val listId16 = Base64Text.decodeUrl(listId)?.takeIf { it.size == 16 } ?: return JoinState.NoRequest
        // A move began after this join was made: its member key must not replace the moving one. The pending join waits.
        if (movingHere(listId)) return JoinState.ListMoving
        val sk = SecretKey.fromBytes(pending.member) ?: return JoinState.NoRequest
        val me = KeyPair(sk, Schnorr.publicKey(sk))
        val myHex = Hex.encode(me.publicKey)

        // The rows were written before a stop: only the pending join is left to delete.
        val stored = store.local(listId)
        if (stored != null && stored.ownMemberPub == myHex) return finish(listId, ownRelays)

        val urls = connectionOrder(store.local(listId).usable(pending.hosts), store.local(listId).usable(ownRelays).toList())
        // An expired join sends nothing (the invitation is no longer valid), but the Welcome is still looked for: the approval may have come in time.
        val expired = clock() >= pending.expiry
        val sent = !expired && (Nostr.fromJson(pending.request)?.let { sync.publish(urls, it).values.any { r -> r.accepted } } ?: false)
        val found = sync.query(urls, Filter(kinds = listOf(GROCERY_KIND), dTags = listOf(Derive.dWelcome(pending.joinKey, me.publicKey))))
        val heard = found.values.any { it.status != QueryStatus.UNREACHABLE }
        // A Welcome must be above the stored epoch; a person who left, or who has no key here, gets in at that epoch.
        val keyHere = (keys.load() as? KeyFile.Load.Ok)?.data?.lists?.containsKey(listId) == true
        val sameEpochAllowed = stored != null && (stored.state == LocalState.LEFT || !keyHere)
        val welcomes = found.values.flatMap { it.events }.distinctBy { it.id }
            .mapNotNull { (Welcome.open(it, pending.joinKey, listId16, me) as? Welcome.Opened.Ok)?.joined }
            .filter { stored == null || it.epoch > stored.epoch || (sameEpochAllowed && it.epoch == stored.epoch) }
        // The newest Welcome decides: when it is below the creator's newest bundle, every older one is too.
        val joined = welcomes.maxByOrNull { it.epoch }
        if (joined != null && joined.epoch >= (bundleEpoch(joined, listId16, pending, ownRelays) ?: 0L)) return complete(listId, pending, joined, myHex, ownRelays)
        if (clock() < pending.expiry && noticeOn(urls, pending.joinKey, listId16)) return JoinState.NoLongerValid
        if (!sent && !heard) return if (expired) JoinState.Expired else JoinState.NoRelay
        // A relay answered and there is no Welcome: Expired stays until the user closes the message ([cancel]), at the latest EXPIRED_KEEP_SECONDS after the expiry.
        if (expired && clock() >= pending.expiry + EXPIRED_KEEP_SECONDS) keys.update { d -> d.copy(joins = d.joins - listId) }
        return waitingOrExpired(listId, pending)
    }

    /** True when the creator's closed notice for this invitation is on these relays. Nobody else can make one. */
    private suspend fun noticeOn(urls: List<String>, joinKey: ByteArray, listId16: ByteArray): Boolean {
        val found = sync.query(urls, Filter(kinds = listOf(GROCERY_KIND), dTags = listOf(Derive.dClosed(joinKey))))
        return found.values.flatMap { it.events }.any { ClosedNotice.open(it, listId16, joinKey) is ClosedNotice.Opened.Ok }
    }

    /**
     * The highest epoch of the creator's bundle on the link hosts, the relays the Welcome names and this phone's relays;
     * null when no bundle is seen. Limit: a relay that hides the bundle makes a removed member's old Welcome count.
     */
    private suspend fun bundleEpoch(joined: Welcome.Joined, listId16: ByteArray, pending: PendingJoin, ownRelays: List<String>): Long? {
        val local = store.local(Base64Text.encodeUrl(listId16))
        val urls = connectionOrder(local.usable(pending.hosts + joined.relays), local.usable(ownRelays).toList())
        val found = sync.query(urls, Filter(kinds = listOf(GROCERY_KIND), authors = listOf(joined.creatorPub), dTags = listOf(Derive.dBundle(listId16))))
        val seen = found.values.flatMap { it.events }.mapNotNull { Bundle.epochOf(it, joined.creatorPub, listId16) }
        return (seen + listOfNotNull(joined.bundle?.let { Bundle.epochOf(it, joined.creatorPub, listId16) })).maxOrNull()
    }

    private suspend fun complete(listId: String, pending: PendingJoin, joined: Welcome.Joined, myHex: String, ownRelays: List<String>): JoinState {
        // 1. Keys first. A person invited again gets the new member key and the new epoch key in the old list's place.
        val wrote = keys.update { d ->
            d.copy(lists = d.lists + (listId to ListKeys(pending.member, joined.epoch, mapOf(joined.epoch to joined.key))))
        }
        if (wrote !is KeyFile.Outcome.Written) return wrote.failed()
        written("keys")
        // 2. Rows: a new list, or the read-only copy goes on under the new key (state, epoch and bundle replaced; content kept).
        val adds = joined.roster.winners.values.toSet()
        val relays = joined.relays.toSet()
        val bundle = joined.bundle?.let { Nostr.toJson(it) }
        try {
            writeRows(listId, joined, myHex, adds, relays, bundle)
        } catch (e: ListGone) {
            // The list was deleted meanwhile: the keys written in step 1 go too, so nothing is left half done.
            keys.update { d -> d.copy(lists = d.lists - listId) }
            return JoinState.NoRequest
        }
        written("rows")
        return finish(listId, ownRelays)
    }

    private suspend fun writeRows(listId: String, joined: Welcome.Joined, myHex: String, adds: Set<AddRecord>, relays: Set<String>, bundle: String?) {
        if (store.local(listId) == null) {
            val creator = Stamp(0, joined.creatorPub)
            val state = ListState(
                id = listId, hi = 0, name = Field(creator, ""), creatorName = Field(creator, null),
                categories = emptyMap(), items = emptyMap(), deletedItems = emptySet(), adds = adds,
                invitations = emptyMap(), relays = relays,
            )
            store.createList(
                state,
                LocalList(listId, joined.creatorPub, Base64Text.encodeUrl(joined.nonce), myHex, joined.epoch, LocalState.NORMAL, bundle = bundle),
            )
        } else {
            store.updateWithLocal(listId) { s, l ->
                s.copy(adds = adds, relays = s.relays + relays) to l.copy(
                    ownMemberPub = myHex, epoch = joined.epoch, state = LocalState.NORMAL, bundle = bundle,
                    notInList = false, publishedHash = null, pendingEvent = null, pendingHash = null, lastEvent = null,
                    pendingBundle = null, pendingWelcomes = "{}", heard = "{}", unheard = "[]", hiddenRequests = "[]",
                )
            }
        }
    }

    /** 3. The pending join is deleted, then the first round. */
    private suspend fun finish(listId: String, ownRelays: List<String>): JoinState {
        val wrote = keys.update { d -> d.copy(joins = d.joins - listId) }
        if (wrote is KeyFile.Outcome.Damaged) return JoinState.KeyFileDamaged
        // A failed write leaves only the pending join behind: the list is stored, and the next check deletes it.
        if (wrote is KeyFile.Outcome.Written) written("pending")
        sync.round(listId, ownRelays)
        return JoinState.Joined(listId)
    }

    private fun waitingOrExpired(listId: String, pending: PendingJoin): JoinState {
        if (clock() >= pending.expiry) return JoinState.Expired
        val sk = SecretKey.fromBytes(pending.member) ?: return JoinState.NoRequest
        val listId16 = Base64Text.decodeUrl(listId) ?: return JoinState.NoRequest
        return JoinState.Waiting(Derive.checkCode(listId16, Schnorr.publicKey(sk)), pending.expiry, listId)
    }

    private fun KeyFile.Outcome.failed(): JoinState = if (this is KeyFile.Outcome.Damaged) JoinState.KeyFileDamaged else JoinState.NotSaved

    /** The list is locked for a move out of this phone, or a move in that has not stored it yet: its member key is not replaced. */
    private suspend fun movingHere(listId: String): Boolean =
        store.local(listId)?.state == LocalState.MOVING ||
            (keys.load() as? KeyFile.Load.Ok)?.data?.move.let { it is MoveSlot.Ack && listId in it.lists }

    private companion object {
        /** An expired pending join that nobody closed is deleted at the first check after this many seconds (7 days) past its expiry. */
        const val EXPIRED_KEEP_SECONDS = 7 * 86_400L
    }

    /** A member of this list: rows, keys, the same member key, writable and not removed. */
    private suspend fun isMember(listId: String): Boolean {
        val local = store.local(listId) ?: return false
        val lk = (keys.load() as? KeyFile.Load.Ok)?.data?.lists?.get(listId) ?: return false
        val sk = SecretKey.fromBytes(lk.member) ?: return false
        return local.state == LocalState.NORMAL && !local.notInList && local.ownMemberPub == Hex.encode(Schnorr.publicKey(sk))
    }
}
