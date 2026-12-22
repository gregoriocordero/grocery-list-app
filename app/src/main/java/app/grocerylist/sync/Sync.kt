package app.grocerylist.sync

import app.grocerylist.data.bundleOfEpoch
import app.grocerylist.crypto.Base64Text
import app.grocerylist.crypto.Derive
import app.grocerylist.crypto.GROCERY_KIND
import app.grocerylist.crypto.Hashing
import app.grocerylist.crypto.Hex
import app.grocerylist.crypto.KeyPair
import app.grocerylist.crypto.Nostr
import app.grocerylist.crypto.NostrEvent
import app.grocerylist.crypto.Schnorr
import app.grocerylist.crypto.SecretKey
import app.grocerylist.data.ListGone
import app.grocerylist.data.ListStore
import app.grocerylist.data.LocalList
import app.grocerylist.data.LocalState
import app.grocerylist.messages.Bundle
import app.grocerylist.messages.ClosedNotice
import app.grocerylist.messages.KeyFile
import app.grocerylist.messages.ListKeys
import app.grocerylist.messages.StateMessage
import app.grocerylist.messages.Roster
import app.grocerylist.messages.Limits
import app.grocerylist.messages.nextCreatedAt
import app.grocerylist.relay.Filter
import app.grocerylist.relay.PublishResult
import app.grocerylist.relay.PublishStatus
import app.grocerylist.relay.RelayAddress
import app.grocerylist.relay.QueryResult
import app.grocerylist.relay.QueryStatus
import app.grocerylist.relay.connectionOrder
import app.grocerylist.shared.ListCodec
import app.grocerylist.shared.ListState
import app.grocerylist.shared.merge
import android.database.sqlite.SQLiteException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Semaphore

/**
 * One sync round for one list. Every step writes one thing, in this order: the key file,
 * then the database (one transaction per step), then the relays. A round stopped at any point leaves a state the
 * next round finishes: merges are idempotent, edits are made only through ListStore, and a sealed event is kept
 * in the database until a relay accepts it, so a retry sends the same bytes.
 */
class Sync(
    private val store: ListStore,
    private val keys: KeyFile,
    private val relays: RelayPort,
    private val clock: () -> Long,
    private val random: SecureRandom = SecureRandom(),
    /** Called after each write, with its name. Tests throw here to stop a round at that point. */
    private val written: (String) -> Unit = {},
) {
    sealed interface Outcome {
        /** The round finished. [accepted] relays took the state event; 0 when nothing was sent. [answered]: a relay answered COMPLETE on the read. */
        data class Done(val accepted: Int, val sizeBytes: Int, val answered: Boolean = false) : Outcome
        /** The newest bundle does not hold our key: the list stays read-only and the round is tried again. */
        data object NotInList : Outcome
        /** Above 60,000 bytes: nothing is uploaded; reading and merging go on. */
        data class TooLarge(val bytes: Int) : Outcome
        /** The round did not finish; [reason] says why. The next round starts again from the stored state. */
        data class Stopped(val reason: String) : Outcome
    }

    /** Rounds of one list never overlap; rounds of different lists share the 12 connections. */
    suspend fun round(listId: String, ownRelays: List<String>): Outcome = exclusive(listId) {
        // A list deleted here while the round ran: its transaction found no row and wrote nothing.
        try {
            run(listId, ownRelays)
        } catch (e: ListGone) {
            Outcome.Stopped("list deleted here")
        } catch (e: SQLiteException) {
            if (!isDiskFailure(e)) throw e
            // A full disk: every step of a round is repeated by the next one, so this ends quietly (the order key file, then rows, keeps both usable).
            Outcome.Stopped("write failed")
        }
    }

    /** Runs [body] with no round of this list running: the removal and the leave use it for their writes. */
    internal suspend fun <T> exclusive(listId: String, body: suspend () -> T): T =
        locks.getOrPut(listId) { Mutex() }.withLock { body() }

    private suspend fun run(listId: String, ownRelays: List<String>): Outcome {
        var local = store.local(listId) ?: return Outcome.Stopped("no list")
        // A left list sends nothing: its keys are gone or going.
        if (local.state == LocalState.LEFT) return Outcome.Stopped("left the list")
        val state0 = store.read(listId) ?: return Outcome.Stopped("no list")
        // A list without relays is not shared: no network call for it, whatever the Settings relays are.
        if (state0.relays.isEmpty()) return Outcome.Stopped("list is not shared")
        val kd = (keys.load() as? KeyFile.Load.Ok)?.data ?: return Outcome.Stopped("key file unavailable")
        val lk = kd.lists[listId] ?: return Outcome.Stopped("no keys for this list")
        val listId16 = Base64Text.decodeUrl(listId)?.takeIf { it.size == 16 } ?: return Outcome.Stopped("bad list id")
        val sk = SecretKey.fromBytes(lk.member) ?: return Outcome.Stopped("bad member key")
        val me = KeyPair(sk, Schnorr.publicKey(sk))
        if (Hex.encode(me.publicKey) != local.ownMemberPub) return Outcome.Stopped("key does not match the list")
        val urls = connectionOrder(local.usable(state0.relays), local.usable(ownRelays).toList())
        if (urls.isEmpty()) return Outcome.Stopped("no relay")

        // 1. The creator's unsent bundle goes first, with the key it was made with.
        if (local.pendingBundle != null) {
            local = sendPendingBundle(listId, urls, local) ?: return Outcome.Stopped("bundle not accepted by any relay")
        }

        // 2. The newest bundle (only the creator's). A bundle without our key means we were removed.
        val seen = HashMap<String, QueryResult>()
        val found = findBundle(urls, local.creatorPub, listId16, me, seen)
        if (found?.opened is Bundle.Opened.NotInList && found.epoch > local.epoch) {
            written("notInList")
            store.changeLocal(listId) { it.copy(notInList = true) }
            return Outcome.NotInList
        }
        val member = found?.opened as? Bundle.Opened.Member
        // 2b. The creator gives the newest bundle to every usable relay of the list that does not return it: a joiner reads only the link's hosts.
        if (local.creatorPub == Hex.encode(me.publicKey) && local.epoch > 0 && (found == null || found.epoch <= local.epoch)) {
            val own = local.bundle?.let { Nostr.fromJson(it) }
            val missing = connectionOrder(local.usable(state0.relays), emptyList()).filter { url -> own != null && seen[url]?.events.orEmpty().none { it.id == own.id } }
            if (own != null && missing.isNotEmpty()) publish(missing, own)
        }

        // 3a. The key file is older than the database: the key of this epoch comes from the bundle, into the key file first.
        var key = lk.keys[local.epoch]
        if (member != null && member.epoch == local.epoch && key == null) {
            val w = keys.update { d ->
                val l = d.lists[listId] ?: return@update d
                d.copy(lists = d.lists + (listId to ListKeys(l.member, member.epoch, l.keys + (member.epoch to member.key))))
            }
            if (w !is KeyFile.Outcome.Written) return Outcome.Stopped("key file not written")
            written("keys")
            key = member.key
        }

        // 3. A newer epoch: key file first, then the old epoch read once more and the switch in one transaction.
        var epoch = local.epoch
        if (member != null && member.epoch > local.epoch) {
            val written = keys.update { d ->
                val l = d.lists[listId] ?: return@update d
                d.copy(lists = d.lists + (listId to ListKeys(l.member, member.epoch, l.keys + (member.epoch to member.key))))
            }
            if (written !is KeyFile.Outcome.Written) return Outcome.Stopped("key file not written")
            written("keys")
            val oldKey = key
            val old = if (oldKey != null) fetch(urls, state0, local, local.epoch, oldKey, listId16, Hex.encode(me.publicKey)) else null
            val oldStates = old?.states.orEmpty()
            local = updateUnlessLeft(listId) { s, l ->
                var m = s
                oldStates.forEach { m = merge(m, it) }
                m.copy(adds = emptySet()) to l.copy(
                    epoch = member.epoch,
                    bundle = Nostr.toJson(found.event),
                    pendingEvent = null,
                    pendingHash = null,
                    publishedHash = null,
                    lastEvent = null,
                )
            }?.second ?: return Outcome.Stopped("left the list")
            written("switch")
            epoch = member.epoch
            key = member.key
        }
        val k = key ?: return Outcome.Stopped("no key for epoch $epoch")

        // 4. Read the current epoch, merge, and seal our state when it differs from what was last accepted.
        val cur = store.read(listId) ?: return Outcome.Stopped("no list")
        val fetched = fetch(urls, cur, local, epoch, k, listId16, me.publicKey.let { Hex.encode(it) }) ?: return Outcome.Stopped("no roster for epoch $epoch")
        val now = clock()
        val (merged, l2) = updateUnlessLeft(listId) { s, l ->
            var m = s
            fetched.states.forEach { m = merge(m, it) }
            // Limit: the floor is capped at now + 5 minutes. A relay that does not check created_at and holds our event dated far ahead
            // (our clock was wrong) keeps it as the newest and refuses ours as older, until our clock catches up. Lifting the cap would
            // make every relay that does check refuse our events, so the cap stays.
            val floor = minOf(maxOf(l.lastCreatedAt, fetched.ownNewest), now + MAX_FUTURE_S)
            val withHeard = l.copy(
                heard = heardMerge(l.heard, fetched.heard),
                syncedAt = if (fetched.answered) now else l.syncedAt,
                // Kept when no relay answered completely: an empty answer is not a fact about the members.
                unheard = if (fetched.answered) JSONArray(fetched.roster.filter { it !in fetched.heard }).toString() else l.unheard,
                impossibleFrom = if (fetched.answered) JSONArray(fetched.impossible.toList()).toString() else l.impossibleFrom,
                notInList = false,
            )
            // The acknowledgement of a move travels in every snapshot of this phone once set.
            val ack = l.movedAck?.let { Hex.decode(it) }
            val hash = hashOf(m, ack)
            val waiting = l.pendingEvent?.let { Nostr.fromJson(it) }
            // Kept while a relay can take it: at most 5 min ahead, and newer than our newest on the relays, or the same event.
            val keep = waiting != null && waiting.createdAt <= now + MAX_FUTURE_S &&
                (waiting.createdAt > fetched.ownNewest || (waiting.createdAt == fetched.ownNewest && waiting.id in fetched.ownIds))
            when {
                hash == l.publishedHash -> m to withHeard.copy(pendingEvent = null, pendingHash = null)
                keep && l.pendingHash == hash -> m to withHeard
                else -> {
                    val createdAt = nextCreatedAt(now, floor)
                    val sealed = StateMessage.seal(me, m, listId16, epoch, k, ack, createdAt, random)
                    m to withHeard.copy(pendingEvent = sealed.json, pendingHash = hash)
                }
            }
        } ?: return Outcome.Stopped("left the list")
        written("sealed")

        // 5. Upload. A relay that accepted or already had it counts (DUPLICATE). Then the record of what was accepted.
        // Left or deleted here during the round: nothing more is sent.
        val here = store.local(listId) ?: return Outcome.Stopped("no list")
        if (here.state == LocalState.LEFT) return Outcome.Stopped("left the list")
        val pending = l2.pendingEvent
        var accepted = 0
        var size = 0
        if (pending != null) {
            val ev = Nostr.fromJson(pending) ?: return Outcome.Stopped("bad pending event")
            size = pending.toByteArray(Charsets.UTF_8).size
            if (size > RELAY_BYTES) {
                store.changeLocal(listId) { it.copy(lastSize = size) }
                written("tooLarge")
                return Outcome.TooLarge(size)
            }
            val res = publish(urls, ev)
            accepted = accepted(res)
            store.updateWithLocal(listId) { s, l ->
                if (accepted == 0) s to l.copy(acceptedRelays = 0, relayReport = reportOf(res))
                else s to l.copy(
                    lastCreatedAt = minOf(ev.createdAt, now + MAX_FUTURE_S),
                    publishedHash = l2.pendingHash,
                    lastEvent = pending,
                    lastSize = size,
                    pendingEvent = null,
                    pendingHash = null,
                    acceptedRelays = accepted,
                    relayReport = reportOf(res),
                )
            }
            written("published")
        } else {
            // Unchanged: send the last accepted event again to the relays that did not return it.
            l2.lastEvent?.let { last ->
                val ev = Nostr.fromJson(last)
                if (ev != null) {
                    size = last.toByteArray(Charsets.UTF_8).size
                    val targets = urls.filter { ev.id !in fetched.returned[it].orEmpty() }
                    if (targets.isNotEmpty()) publish(targets, ev)
                }
            }
        }

        // 5b. Welcomes this phone made for new members go out once the state with their add was accepted.
        if (pending == null || accepted > 0) sendWelcomes(listId, urls)
        // 5c. Closed notices, once the state that closed the invitation is accepted.
        if (accepted > 0 || (pending == null && l2.lastEvent != null)) sendNotices(listId, merged, me)

        // 6. Old keys go last, once the new epoch is in the database and accepted.
        val stored = (keys.load() as? KeyFile.Load.Ok)?.data?.lists?.get(listId)
        // Dropped only with a snapshot of this epoch accepted by a relay: now, or in an earlier round (lastEvent is set only then).
        if (stored != null && stored.current == epoch && stored.keys.keys.any { it < epoch } && (accepted > 0 || (pending == null && l2.lastEvent != null))) {
            keys.dropEpochsBefore(listId, epoch)
            written("dropped")
        }
        return Outcome.Done(accepted, size, fetched.answered)
    }

    /** Publishes each waiting Welcome (joiner to event in the local record) and removes the ones a relay took. */
    private suspend fun sendWelcomes(listId: String, urls: List<String>) {
        val waiting = JSONObject(store.local(listId)?.pendingWelcomes ?: return)
        for (joiner in waiting.keys().asSequence().toList().sorted()) {
            val ev = Nostr.fromJson(waiting.getString(joiner)) ?: continue
            if (accepted(publish(urls, ev)) == 0) continue
            store.changeLocal(listId) { l -> l.copy(pendingWelcomes = JSONObject(l.pendingWelcomes).apply { remove(joiner) }.toString()) }
            written("welcome")
        }
    }

    /**
     * Creator only: a closed notice for each invitation closed within 24 hours, sent to the usable relays of the list
     * that have not taken it yet. The joiner reads the two link relays, so one relay is not enough. noticesTaken:
     * invitation id to the hosts that took it; entries of older or removed invitations are dropped.
     */
    private suspend fun sendNotices(listId: String, state: ListState, me: KeyPair) {
        val local = store.local(listId) ?: return
        if (local.creatorPub != Hex.encode(me.publicKey)) return
        val nonce = Base64Text.decodeUrl(local.nonce)?.takeIf { it.size == 16 } ?: return
        val now = clock()
        val hosts = local.usable(state.relays)
        val live = { id: String -> state.invitations[id]?.let { it.created + Limits.INVITATION_SECONDS >= now } == true }
        val taken = noticesTakenOf(local.noticesTaken).filterKeys(live).toMutableMap()
        for (inv in state.invitations.values.sortedBy { it.id }) {
            if (!inv.closed || !live(inv.id)) continue
            val joinKey = Base64Text.decodeUrl(inv.secret) ?: continue
            val missing = hosts - taken[inv.id].orEmpty()
            if (missing.isEmpty()) continue
            val res = publish(connectionOrder(missing, emptyList()), ClosedNotice.make(me, nonce, joinKey, now, random))
            val got = missing.filter { h -> RelayAddress.url(h)?.let { res[it] }?.let { it.status == PublishStatus.ACCEPTED || it.status == PublishStatus.DUPLICATE } == true }
            if (got.isEmpty()) continue
            taken[inv.id] = taken[inv.id].orEmpty() + got
            store.changeLocal(listId) { it.copy(noticesTaken = noticesTakenJson(taken)) }
            written("notice")
        }
        if (taken.keys != noticesTakenOf(local.noticesTaken).keys) {
            store.changeLocal(listId) { it.copy(noticesTaken = noticesTakenJson(taken)) }
        }
    }

    private fun noticesTakenOf(json: String): Map<String, Set<String>> {
        val o = JSONObject(json)
        return o.keys().asSequence().associateWith { k -> o.getJSONArray(k).let { a -> (0 until a.length()).map { a.getString(it) }.toSet() } }
    }

    private fun noticesTakenJson(taken: Map<String, Set<String>>): String =
        JSONObject(taken.mapValues { JSONArray(it.value.sorted()) }).toString()

    /** Thrown inside a round's transaction when the list was left here: the transaction writes nothing. */
    private class LeftHere : RuntimeException()

    /** [ListStore.updateWithLocal] for a round: null, with nothing written, when the list was left here meanwhile. */
    private suspend fun updateUnlessLeft(
        listId: String,
        change: (ListState, LocalList) -> Pair<ListState, LocalList>,
    ): Pair<ListState, LocalList>? = try {
        store.updateWithLocal(listId) { s, l -> if (l.state == LocalState.LEFT) throw LeftHere() else change(s, l) }
    } catch (e: LeftHere) {
        null
    }

    /** Publishes [local]'s pending bundle; null when no relay took it (the bundle stays pending). */
    private suspend fun sendPendingBundle(listId: String, urls: List<String>, local: LocalList): LocalList? {
        val json = local.pendingBundle ?: return local
        val ev = Nostr.fromJson(json) ?: return null
        if (accepted(publish(urls, ev)) == 0) return null
        return store.changeLocal(listId) { it.copy(bundle = json, pendingBundle = null) }.also { written("bundle") }
    }

    internal class Found(val event: NostrEvent, val epoch: Long, val opened: Bundle.Opened)

    internal class Fetched(
        val states: List<ListState>,
        /** Newest created_at of each member's valid snapshot in this read. */
        val heard: Map<String, Long>,
        /** Event ids each relay returned. */
        val returned: Map<String, Set<String>>,
        /** A relay answered COMPLETE (only then the list counts as synced). */
        val answered: Boolean,
        /** Newest created_at of our own events on the relays. */
        val ownNewest: Long,
        /** Ids of our own events on the relays. */
        val ownIds: Set<String>,
        val roster: List<String>,
        val impossible: Set<String>,
    )

    /** The newest bundle of the creator by (epoch, created_at), opened with our key if we can. [answeredBy] gets each relay url's answer. */
    internal suspend fun findBundle(urls: List<String>, creatorPub: String, listId16: ByteArray, me: KeyPair, answeredBy: MutableMap<String, QueryResult>? = null): Found? {
        val filter = Filter(kinds = listOf(GROCERY_KIND), authors = listOf(creatorPub), dTags = listOf(Derive.dBundle(listId16)))
        val answers = query(urls, filter)
        answeredBy?.putAll(answers)
        val events = answers.values.flatMap { it.events }.distinctBy { it.id }
        val newest = events.mapNotNull { e ->
            Bundle.epochOf(e, creatorPub, listId16)?.let { e to it }
        }.maxWithOrNull(compareBy({ it.second }, { it.first.createdAt })) ?: return null
        val opened = Bundle.open(newest.first, creatorPub, listId16, -1, me)
        if (opened is Bundle.Opened.Ignored) return null
        return Found(newest.first, newest.second, opened)
    }

    /** The states of one epoch, read with its key and its roster (only snapshots of this epoch). */
    internal suspend fun fetch(urls: List<String>, state: ListState, local: LocalList, epoch: Long, key: ByteArray, listId16: ByteArray, me: String): Fetched? {
        val roster = rosterOf(state, local, epoch, key, listId16) ?: return null
        // Since a day before the oldest snapshot we have from the roster; a member never heard from means no since.
        val seen = JSONObject(local.heard)
        val since = if (roster.all { seen.has(it) }) roster.minOf { seen.getLong(it) } - SINCE_MARGIN_S else null
        val results = query(urls, Filter(kinds = listOf(GROCERY_KIND), authors = roster.toList(), dTags = listOf(Derive.dState(key)), since = since))
        val events = results.values.flatMap { it.events }.distinctBy { it.id }
        val states = ArrayList<ListState>()
        val heard = HashMap<String, Long>()
        val impossible = HashSet<String>()
        for (e in events) {
            when (val o = StateMessage.open(e, roster, listId16, epoch, key)) {
                is StateMessage.Opened.Ok -> {
                    states += o.state
                    heard.merge(e.pubkey, e.createdAt, ::maxOf)
                }
                is StateMessage.Opened.ImpossibleCounter -> impossible += o.author
                else -> {}
            }
        }
        return Fetched(
            states = states,
            heard = heard,
            returned = results.mapValues { (_, r) -> r.events.map { it.id }.toSet() },
            answered = results.values.any { it.status == QueryStatus.COMPLETE },
            ownNewest = events.filter { it.pubkey == me }.maxOfOrNull { it.createdAt } ?: 0L,
            ownIds = events.filter { it.pubkey == me }.mapTo(HashSet()) { it.id },
            roster = roster.toList(),
            impossible = impossible,
        )
    }

    internal fun rosterOf(state: ListState, local: LocalList, epoch: Long, key: ByteArray, listId16: ByteArray): Set<String>? {
        val base = if (epoch == 0L) null else {
            val ev = local.bundleOfEpoch()?.let { Nostr.fromJson(it) } ?: return null
            when (val r = Bundle.rosterWithKey(ev, local.creatorPub, listId16, epoch, key)) {
                is Bundle.RosterRead.Ok -> r.roster
                is Bundle.RosterRead.Ignored -> return null
            }
        }
        return Roster.compute(listId16, epoch, local.creatorPub, state.creatorName.value, base, state.adds)
            .members.keys
    }

    internal suspend fun publish(urls: List<String>, event: NostrEvent): Map<String, PublishResult> =
        onConnections(urls.size) { relays.publish(urls, event) }

    internal suspend fun query(urls: List<String>, filter: Filter): Map<String, QueryResult> =
        onConnections(urls.size) { relays.query(urls, filter) }

    private suspend fun <T> onConnections(n: Int, body: suspend () -> T): T {
        val want = n.coerceIn(1, MAX_CONNECTIONS)
        withContext(Dispatchers.IO) { runInterruptible { connections.acquire(want) } }
        try {
            return body()
        } finally {
            connections.release(want)
        }
    }

    private fun accepted(res: Map<String, PublishResult>): Int =
        res.values.count { it.status == PublishStatus.ACCEPTED || it.status == PublishStatus.DUPLICATE }

    private fun reportOf(res: Map<String, PublishResult>): String {
        val o = JSONObject()
        res.forEach { (url, r) -> o.put(url, "${r.status.name} ${r.message}".trim()) }
        return o.toString()
    }

    private fun heardMerge(old: String, new: Map<String, Long>): String {
        val o = JSONObject(old)
        new.forEach { (member, at) -> if (at > o.optLong(member, 0)) o.put(member, at) }
        return o.toString()
    }

    private fun hashOf(s: ListState, ack: ByteArray?): String = Hex.encode(Hashing.sha256(ListCodec.encode(s), ack ?: ByteArray(0)))

    companion object {
        /** Process-wide, so that the worker and the app (two Sync objects) never overlap rounds of one list or pass 12 connections. */
        private val locks = ConcurrentHashMap<String, Mutex>()
        private val connections = Semaphore(MAX_CONNECTIONS, true)

        const val MAX_CONNECTIONS = 12
        const val RELAY_BYTES = 60_000
        /** A created_at of another phone or relay is trusted up to five minutes ahead. */
        const val MAX_FUTURE_S = 300L
        const val SINCE_MARGIN_S = 86_400L
    }
}
