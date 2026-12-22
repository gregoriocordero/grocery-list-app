package app.grocerylist.sync

import app.grocerylist.crypto.Base64Text
import app.grocerylist.crypto.Derive
import app.grocerylist.crypto.GROCERY_KIND
import app.grocerylist.crypto.Hex
import app.grocerylist.crypto.KeyPair
import app.grocerylist.crypto.Schnorr
import app.grocerylist.crypto.SecretKey
import app.grocerylist.data.ListStore
import app.grocerylist.data.LocalList
import app.grocerylist.data.ListGone
import app.grocerylist.data.LocalState
import app.grocerylist.messages.Bundle
import app.grocerylist.messages.KeyFile
import app.grocerylist.messages.Limits
import app.grocerylist.messages.Move
import app.grocerylist.messages.MoveSlot
import app.grocerylist.messages.StateMessage
import app.grocerylist.crypto.NostrEvent
import app.grocerylist.relay.Filter
import app.grocerylist.relay.PublishResult
import app.grocerylist.relay.PublishStatus
import app.grocerylist.relay.QueryResult
import app.grocerylist.relay.QueryStatus
import app.grocerylist.relay.RelayAddress
import app.grocerylist.relay.connectionOrder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.security.SecureRandom

/**
 * The old phone's side of a move. Order of the writes in [start]:
 * 1 database: the shared lists are locked (MOVING) in one transaction; 2 one sync round per list, the last snapshot
 * (a list that no relay accepts unlocks all and stops); 3 key file: the move slot takes the new phone's receive key, the hosts, the relays and
 * the throwaway keys of the events; 4 database: each list gets the move code; 5 relays: the move events. A stop leaves
 * a state that [cancel] or [status] can read: the lists are locked until the acknowledgement or a cancel.
 */
class MoveOut(
    private val store: ListStore,
    private val keys: KeyFile,
    private val sync: Sync,
    private val clock: () -> Long,
    private val random: SecureRandom = SecureRandom(),
    /** Called after each write, with its name. Tests throw here to stop the move at that point. */
    private val written: (String) -> Unit = {},
) {
    /** [moving]: shared lists, locked by the move. [notShared]: lists without keys here; they stay unlocked. */
    data class Plan(val moving: List<String>, val notShared: List<String>)

    sealed interface Status {
        data object Idle : Status
        /** Locked, acknowledgement stored, code known: the new phone is to enter [code]. */
        data class Waiting(val code: String, val lists: Int) : Status {
            override fun toString(): String = "Waiting(lists=$lists, code=redacted)"
        }
        /** Locked, but the move did not reach the waiting state (a stop in the middle): cancel to unlock. */
        data class Interrupted(val lists: Int) : Status
    }

    enum class Refusal {
        BadQr, AlreadyMoving, NothingToMove, TooManyRelays, KeyFileUnavailable, CleanupPending, NoList,
        /** This phone shows its code to receive lists (a receive key is open): [MoveIn.stopReceiving] ends that. */
        ReceiveOpen,
        /** The key file could not be written: nothing is locked. */
        NotSaved,
        /** A cancel ran while the move started: the lists are unlocked, so no code is shown. */
        Cancelled,
    }

    sealed interface Started {
        /** Waiting. [sent] is false when no relay accepted one of the move events: the new phone cannot see the move. */
        data class Shown(val code: String, val notShared: List<String>, val sent: Boolean) : Started {
            override fun toString(): String = "Shown(sent=$sent, code=redacted)"
        }
        data class Refused(val reason: Refusal) : Started
        /** No relay accepted the last snapshot of a list: nothing was sent and every list is unlocked again. */
        data object LatestNotSaved : Started
    }

    /** Which lists move and which stay: only shared lists move, see [isShared]. */
    suspend fun plan(): Plan {
        val keyed = (keys.load() as? KeyFile.Load.Ok)?.data?.lists?.keys.orEmpty()
        val locals = store.allLocal()
        val moving = locals.filter { it.listId in keyed && it.state == LocalState.NORMAL && isShared(store, it.listId) }
            .map { it.listId }.sorted()
        return Plan(moving = moving, notShared = locals.map { it.listId }.filter { it !in moving }.sorted())
    }

    suspend fun status(): Status = statusOf(store.allLocal())

    /** Emits the status now and after every write to the lists. The key file is read at each emission. */
    fun observe(): Flow<Status> = store.observeLocals()
        .map { withContext(Dispatchers.IO) { statusOf(it) } }
        .distinctUntilChanged()

    private fun statusOf(locals: List<LocalList>): Status {
        val moving = locals.filter { it.state == LocalState.MOVING }
        if (moving.isEmpty()) return Status.Idle
        val slot = (keys.load() as? KeyFile.Load.Ok)?.data?.move
        val code = moving.first().moveCode
        return if (slot is MoveSlot.Out && code != null && moving.all { it.moveCode == code }) {
            Status.Waiting(code, moving.size)
        } else {
            Status.Interrupted(moving.size)
        }
    }

    /**
     * Starts the move to the phone that showed [qrText]. Nothing is locked for a refused start.
     * [ownRelays]: this phone's Settings relays, used for the snapshot rounds.
     */
    /** A list deleted meanwhile gives a refusal, never a crash, and nothing more is written. */
    suspend fun start(qrText: String, ownRelays: List<String>): Started =
        ifGone(Started.Refused(Refusal.NoList)) { startNow(qrText, ownRelays) }

    private suspend fun startNow(qrText: String, ownRelays: List<String>): Started {
        val qr = MoveQr.parse(qrText) ?: return Started.Refused(Refusal.BadQr)
        if (status() != Status.Idle) return Started.Refused(Refusal.AlreadyMoving)
        val move = (keys.load() as? KeyFile.Load.Ok ?: return Started.Refused(Refusal.KeyFileUnavailable)).data.move
        // The slot holds one move: an unfinished move to this phone keeps it, and a cancelled move's events must be emptied first.
        if (move is MoveSlot.Ack) return Started.Refused(Refusal.AlreadyMoving)
        if (move is MoveSlot.Ephemeral) return Started.Refused(Refusal.ReceiveOpen)
        if (move is MoveSlot.Retired && !finishCleanup()) return Started.Refused(Refusal.CleanupPending)
        val plan = plan()
        if (plan.moving.isEmpty()) return Started.Refused(Refusal.NothingToMove)
        // 1. Lock. A second move or an edit that is in progress makes this refuse with nothing written.
        if (!store.lockForMove(plan.moving)) return Started.Refused(Refusal.AlreadyMoving)
        return try { afterLock(qr, plan, ownRelays) } catch (e: ListGone) {
            // A list gone meanwhile: the others must not stay locked.
            unlock(plan.moving)
            Started.Refused(Refusal.NoList)
        }
    }

    private suspend fun afterLock(qr: MoveQr.Parsed, plan: Plan, ownRelays: List<String>): Started {
        written("locked")

        // 2. The last snapshot of each list: a round that did not get it accepted by a relay stops the move.
        for (id in plan.moving) {
            val outcome = sync.round(id, ownRelays)
            if (store.local(id) == null) {
                unlock(plan.moving)
                return Started.Refused(Refusal.NoList)
            }
            if (outcome !is Sync.Outcome.Done || waiting(id)) {
                unlock(plan.moving)
                return Started.LatestNotSaved
            }
        }

        // The payload: the two QR hosts and one relay per list that accepted its last snapshot. Only the
        // hosts and those relays are named; a relay already named is reused. Refused after the rounds: unlock first.
        val payloadRelays = payloadOf(qr.hosts, plan.moving)
        if (payloadRelays.size > Limits.MAX_RELAYS) {
            unlock(plan.moving)
            return Started.Refused(Refusal.TooManyRelays)
        }

        // Entries are read after the rounds: a round may have switched the list to a newer epoch.
        val entries = entriesOf(plan.moving)
        if (entries == null) {
            unlock(plan.moving)
            return Started.Refused(Refusal.KeyFileUnavailable)
        }
        val made = Move.make(qr.ephemeralPub, payloadRelays, entries, clock(), random)

        // 3. The move slot: the new phone's receive key, the hosts, the relays and the throwaway keys of the events. Written before the code is shown.
        val slotBefore = (keys.load() as? KeyFile.Load.Ok)?.data?.move
        var confirming = false
        val wrote = keys.update { d ->
            // A move in that wrote its confirmation during the rounds keeps the slot.
            if (d.move is MoveSlot.Ack) { confirming = true; d } else d.copy(move = MoveSlot.Out(qr.ephemeralPub, qr.hosts, payloadRelays, made.signers))
        }
        if (confirming || wrote !is KeyFile.Outcome.Written) {
            unlock(plan.moving)
            return Started.Refused(
                when {
                    confirming -> Refusal.AlreadyMoving
                    wrote is KeyFile.Outcome.Damaged -> Refusal.KeyFileUnavailable
                    else -> Refusal.NotSaved
                },
            )
        }
        written("slot")

        // 4. The code on each list, only while every list is still locked by this start (no code, MOVING). A cancel during
        // the rounds or the slot write unlocks them: then the slot goes back and no code is shown.
        if (!store.changeMovingLocals(plan.moving, ok = { it.moveCode == null }) { it.copy(moveCode = made.code) }) {
            keys.update { d -> d.copy(move = slotBefore) }
            return Started.Refused(Refusal.Cancelled)
        }
        written("code")

        // 5. The events go to the new phone's relays. Each event is sent once (a new try would need a new QR).
        val urls = connectionOrder(payloadRelays, emptyList())
        val sent = made.events.all { ev -> accepted(sync.publish(urls, ev)) > 0 }
        written("events")
        // A cancel that ran meanwhile unlocked the lists: the events just sent are emptied again and no code is shown.
        if (!store.changeMovingLocals(plan.moving, ok = { it.moveCode == made.code }) { it }) {
            val createdAt = clock() + 1
            made.signers.forEach { s -> sync.publish(urls, Move.emptied(s, qr.ephemeralPub, createdAt, random)) }
            return Started.Refused(Refusal.Cancelled)
        }
        return Started.Shown(made.code, plan.notShared, sent)
    }

    /**
     * A state event, a creator's bundle or a Welcome of [id] still waits for a relay: the move must not go on.
     * Closed notices do not hold the move: the list is locked here, so the new phone sends them itself (it then has the creator key).
     */
    private suspend fun waiting(id: String): Boolean {
        val l = store.local(id) ?: return true
        return l.pendingEvent != null || l.pendingBundle != null || l.pendingWelcomes != "{}"
    }

    /** The relay hosts of the move payload: [hosts], then for each list one relay that accepted its last snapshot (if none is named yet). */
    private suspend fun payloadOf(hosts: List<String>, ids: List<String>): List<String> {
        val payload = LinkedHashSet(hosts)
        for (id in ids) {
            // Relays this phone stopped for the list are never named.
            val local = store.local(id)
            val stopped = stoppedHosts(local?.stoppedRelays ?: "[]")
            val accepted = local?.let { acceptedHosts(it.relayReport) }.orEmpty().filter { it !in stopped }
            if (accepted.none { it in payload }) {
                (accepted.firstOrNull() ?: store.read(id)?.relays?.filter { it !in stopped }?.minOrNull())?.let { payload += it }
            }
        }
        return payload.toList()
    }

    /** The hosts whose relay report says that they accepted the list's last upload (ACCEPTED or DUPLICATE). */
    private fun acceptedHosts(report: String): List<String> {
        val o = JSONObject(report)
        return o.keys().asSequence()
            .filter { o.optString(it).let { s -> s.startsWith("ACCEPTED") || s.startsWith("DUPLICATE") } }
            .map { it.removePrefix("wss://").removeSuffix("/") }
            .sorted().toList()
    }

    /** The keys of [ids] as the move payload needs them, or null when one is missing. */
    private suspend fun entriesOf(ids: List<String>): List<Move.Entry>? {
        val data = (keys.load() as? KeyFile.Load.Ok)?.data ?: return null
        return ids.map { id ->
            val local = store.local(id) ?: return null
            val lk = data.lists[id] ?: return null
            Move.Entry(
                listId16 = Base64Text.decodeUrl(id)?.takeIf { it.size == 16 } ?: return null,
                member = SecretKey.fromBytes(lk.member) ?: return null,
                key = lk.keys[local.epoch] ?: return null,
                epoch = local.epoch,
                creatorPub = Hex.decode(local.creatorPub) ?: return null,
                nonce16 = Base64Text.decodeUrl(local.nonce)?.takeIf { it.size == 16 } ?: return null,
            )
        }
    }

    sealed interface Check {
        /** [acknowledged] of [lists] moving lists have the new phone's acknowledgement so far. */
        data class Waiting(val acknowledged: Int, val lists: Int) : Check
        /** Every list is acknowledged: the keys and lists are gone from this phone. */
        data object Done : Check
        /** Every list is acknowledged, but the key file could not be changed: nothing was deleted. */
        data object NotSaved : Check
    }

    /**
     * "Check again": every moving list must have a snapshot from this member key that carries the
     * acknowledgement (the slot holds it). Then the keys and lists go ([finish]).
     */
    /** A list deleted meanwhile gives a refusal, never a crash, and nothing more is written. */
    suspend fun checkAgain(ownRelays: List<String>): Check =
        ifGone(Check.Waiting(0, 0)) { checkAgainNow(ownRelays) }

    private suspend fun checkAgainNow(ownRelays: List<String>): Check {
        val slot = (keys.load() as? KeyFile.Load.Ok)?.data?.move as? MoveSlot.Out
        val moving = store.allLocal().filter { it.state == LocalState.MOVING }.map { it.listId }
        if (slot == null) return Check.Waiting(0, moving.size)
        val acked = look(slot, moving, ownRelays).acked
        if (acked < moving.size) {
            if (!eventOnRelays(slot)) resend(slot)
            return Check.Waiting(acked, moving.size)
        }
        return if (finish()) Check.Done else Check.NotSaved
    }

    /** [acked] of the moving lists carry the acknowledgement; [unknown]: for one without it no relay answered completely. */
    private data class Look(val acked: Int, val unknown: Boolean)

    private suspend fun look(slot: MoveSlot.Out, moving: List<String>, ownRelays: List<String>): Look {
        val found = moving.map { acknowledged(it, Move.ack(slot.ephemeralPub), ownRelays) }
        return Look(found.count { it == true }, null in found)
    }

    /** Whether a relay has the move event of [slot]. */
    private suspend fun eventOnRelays(slot: MoveSlot.Out): Boolean =
        sync.query(
            connectionOrder(slot.relays, emptyList()),
            Filter(kinds = listOf(GROCERY_KIND), dTags = listOf(Derive.dMove(slot.ephemeralPub))),
        ).values.any { it.events.isNotEmpty() }

    /**
     * Sends the move events again, made anew from the keys on this phone. The code does not change: it depends
     * only on the new phone's receive key, the list ids and the member keys. The slot takes the new throwaway keys.
     */
    private suspend fun resend(slot: MoveSlot.Out) {
        val moving = store.allLocal().filter { it.state == LocalState.MOVING }.map { it.listId }
        val entries = entriesOf(moving) ?: return
        val made = Move.make(slot.ephemeralPub, slot.relays, entries, clock(), random)
        // The signers accumulate: a cancel empties every event that was sent for this move, also one a start sent meanwhile.
        // No slot any more (a cancel ran): nothing is sent.
        var held = false
        val wrote = keys.update { d ->
            val o = d.move as? MoveSlot.Out ?: return@update d
            held = true
            d.copy(move = MoveSlot.Out(o.ephemeralPub, o.hosts, o.relays, o.signers + made.signers))
        }
        if (wrote !is KeyFile.Outcome.Written || !held) return
        written("slotResent")
        val urls = connectionOrder(slot.relays, emptyList())
        made.events.forEach { sync.publish(urls, it) }
        written("resent")
    }

    /** "The new phone works: delete here": the keys and lists go without the acknowledgement. Only while Waiting. */
    suspend fun deleteHere(): Boolean = status() is Status.Waiting && finish()

    /**
     * Whether the new phone has written a snapshot of [id] with the acknowledgement [ack], from this member key: under
     * this phone's list key or, after a key change, under the key of the creator's newest bundle. False: not found, and
     * a relay of the list answered completely (this phone's own relays may not be where the new phone wrote). Null:
     * cannot know. Nothing is written or stored: the lists are locked.
     */
    private suspend fun acknowledged(id: String, ack: ByteArray, ownRelays: List<String>): Boolean? {
        val local = store.local(id) ?: return null
        val read = store.read(id) ?: return null
        val lk = (keys.load() as? KeyFile.Load.Ok)?.data?.lists?.get(id) ?: return null
        val key = lk.keys[local.epoch] ?: return null
        val sk = SecretKey.fromBytes(lk.member) ?: return null
        val me = KeyPair(sk, Schnorr.publicKey(sk))
        val myHex = Hex.encode(me.publicKey)
        val listId16 = Base64Text.decodeUrl(id)?.takeIf { it.size == 16 } ?: return null
        val urls = connectionOrder(read.relays, ownRelays)
        val listUrls = connectionOrder(read.relays, emptyList())
        fun complete(answers: Map<String, QueryResult>) = listUrls.any { answers[it]?.status == QueryStatus.COMPLETE }
        suspend fun under(epoch: Long, listKey: ByteArray): Boolean? {
            val answers = sync.query(urls, Filter(kinds = listOf(GROCERY_KIND), authors = listOf(myHex), dTags = listOf(Derive.dState(listKey))))
            val found = answers.values.flatMap { it.events }.any { e ->
                (StateMessage.open(e, setOf(myHex), listId16, epoch, listKey) as? StateMessage.Opened.Ok)?.movedAck?.contentEquals(ack) == true
            }
            return if (found) true else if (complete(answers)) false else null
        }

        val before = under(local.epoch, key)
        if (before == true) return true
        val answers = HashMap<String, QueryResult>()
        val newest = sync.findBundle(urls, local.creatorPub, listId16, me, answers)
        if (!complete(answers)) return null
        // A bundle came back but none can be used: the key may have changed, so this is not a "no".
        if (newest == null) return before.takeIf { answers.values.all { it.events.isEmpty() } }
        if (newest.epoch <= local.epoch) return before
        val member = newest.opened as? Bundle.Opened.Member ?: return null
        val after = under(member.epoch, member.key)
        if (after == true) return true
        // The keys of epochs in between are gone from the relays: the acknowledgement may be under one of them.
        return before.takeIf { after == false && member.epoch == local.epoch + 1 }
    }

    /**
     * Keys and move slot first (the slot becomes [MoveSlot.Retired]), then the lists, then the empty events. A stop
     * between the writes is finished by [completeDeletion] and [finishCleanup].
     */
    private suspend fun finish(): Boolean {
        val moving = store.allLocal().filter { it.state == LocalState.MOVING }.map { it.listId }
        if (keys.update { d -> d.copy(lists = d.lists - moving.toSet(), move = retired(d.move)) } !is KeyFile.Outcome.Written) return false
        written("keysGone")
        store.deleteLists(moving)
        written("listsGone")
        finishCleanup()
        return true
    }

    /** The slot a cancel or finish leaves: the move events of an Out slot are to be emptied; a Retired slot still has events to empty; anything else goes. */
    private fun retired(move: MoveSlot?): MoveSlot? = when (move) {
        is MoveSlot.Out -> MoveSlot.Retired(move.ephemeralPub, move.relays, move.signers)
        is MoveSlot.Retired -> move
        else -> null
    }

    /**
     * Replaces the move events of a cancelled or finished move by empty ones: same author, kind and d tag, newer
     * created_at. Every relay of the slot (the two QR hosts and the list relays, which is where the payload went) must
     * hold the empty event of every signer: one relay that took it is not enough, because the new phone may read only
     * another one. Until then the slot stays [MoveSlot.Retired] and the next call (app start, foreground, the 15-minute
     * work, the next cancel or finish, "Check again") tries again. Returns true when nothing is left. Limit: a relay that never comes
     * back keeps the slot, so no new move or receive is possible until it answers (shortcut: no time limit; add one if it shows in use).
     */
    suspend fun finishCleanup(): Boolean = cleanupRound().isEmpty()

    private val leftNow = MutableStateFlow<List<String>?>(null)

    /** What the last round of this run found, for a page: the hosts still to answer; null before any round in this run. Not stored. */
    val cleanupLeft: StateFlow<List<String>?> get() = leftNow

    /** One clean-up round: the hosts of the slot's relays that still have to answer, empty when the slot is cleared (or there was none). */
    suspend fun cleanupRound(): List<String> = roundNow().also { leftNow.value = it }

    private suspend fun roundNow(): List<String> {
        val r = (keys.load() as? KeyFile.Load.Ok)?.data?.move as? MoveSlot.Retired ?: return emptyList()
        val urls = connectionOrder(r.relays, emptyList())
        val createdAt = clock() + 1 // newer than every move event, made at or before now; [emptyHeld] covers a clock that went back
        val left = LinkedHashSet<String>()
        for (s in r.signers) {
            val ev = Move.emptied(s, r.ephemeralPub, createdAt, random)
            val res = sync.publish(urls, ev)
            for (u in urls) if (!emptyHeld(u, res[u], ev, s, r.ephemeralPub)) left += r.relays.first { h -> RelayAddress.url(h) == u }
        }
        if (left.isNotEmpty()) return left.toList()
        val wrote = keys.update { d -> if (d.move is MoveSlot.Retired) d.copy(move = null) else d } is KeyFile.Outcome.Written
        return if (wrote) emptyList() else r.relays
    }

    /** The hosts the open clean-up has to tell, from the stored slot (no answer is stored): empty without one. */
    suspend fun cleanupHosts(): List<String> = ((keys.load() as? KeyFile.Load.Ok)?.data?.move as? MoveSlot.Retired)?.relays?.sorted().orEmpty()

    /**
     * Whether the relay at [url] now holds an empty event of this signer. Taken: it accepted [ev]. Otherwise (a refusal such as
     * "replaced: have newer event", or a duplicate answer that does not say which event it has) the relay is asked what it
     * holds: an empty event is ours and newer, so the goal is reached; the payload with a created_at at or past ours (a clock
     * set back since) is replaced by an empty event one second later. A query that ended COMPLETE with no event of this signer
     * and d tag means a relay that takes no writes of ours and never held the payload: nothing to read there, so it is told.
     * Anything else, an unreachable relay or a query that timed out, dropped or was CLOSED (auth-required), stays open.
     */
    private suspend fun emptyHeld(url: String, res: PublishResult?, ev: NostrEvent, signer: ByteArray, e: ByteArray): Boolean {
        if (res == null) return false
        if (res.status == PublishStatus.ACCEPTED) return true
        if (res.status != PublishStatus.REFUSED && res.status != PublishStatus.DUPLICATE) return false
        val found = sync.query(listOf(url), Filter(kinds = listOf(GROCERY_KIND), authors = listOf(ev.pubkey), dTags = listOf(Derive.dMove(e))))[url] ?: return false
        val held = found.events.maxWithOrNull(compareBy({ it.createdAt }, { it.id })) ?: return found.status == QueryStatus.COMPLETE
        if (held.id == ev.id || held.content.isEmpty()) return true
        val past = sync.publish(listOf(url), Move.emptied(signer, e, maxOf(ev.createdAt, held.createdAt + 1), random))[url]
        return past?.status == PublishStatus.ACCEPTED
    }

    /** True while empty events are still to be sent: after a [cancelResult] of [Cancelled.RelaysNotInformed] the page keeps its warning until this is false. */
    suspend fun cleanupPending(): Boolean = (keys.load() as? KeyFile.Load.Ok)?.data?.move is MoveSlot.Retired

    /**
     * The way out of a clean-up that never ends (a relay that does not answer again): the [MoveSlot.Retired] slot becomes empty, so a new
     * move or receive is possible. Only a Retired slot is touched; any other slot stays. True when a clean-up was given up. Risk: a new
     * phone that reads a relay that never got the empty events can still finish the old move (both phones then write as the same person).
     */
    suspend fun giveUpCleanup(): Boolean {
        var gave = false
        val wrote = keys.update { d -> if (d.move is MoveSlot.Retired) { gave = true; d.copy(move = null) } else d }
        return wrote is KeyFile.Outcome.Written && gave
    }

    /** At start: a finish that removed the keys but not the lists is completed (the lists have no keys any more). */
    suspend fun completeDeletion() {
        val data = (keys.load() as? KeyFile.Load.Ok)?.data ?: return
        val orphans = store.allLocal().filter { it.state == LocalState.MOVING && it.listId !in data.lists }.map { it.listId }
        if (orphans.isNotEmpty()) {
            store.deleteLists(orphans)
            written("listsGone")
        }
    }

    /** What a cancel did. The page warns "do not type the code on the new phone" for [RelaysNotInformed]. */
    enum class Cancelled {
        /** The key file could not be written: nothing changed. */
        Failed,
        /** Unlocked here, and every relay took the empty events: the move cannot be finished any more. */
        Final,
        /** Unlocked here, but not every relay took the empty events yet: a new phone that reads a relay that missed them can still finish. [finishCleanup] goes on. */
        RelaysNotInformed,
        /** Nothing cancelled: the new phone has acknowledged every list, so the move ended as after "Check again". */
        NewPhoneFinished,
        /** Nothing cancelled, still locked: the new phone has acknowledged some lists only. */
        NewPhoneFinishing,
        /** Nothing cancelled, still locked: for a list without an acknowledgement no relay answered completely. */
        Unknown,
    }

    /** "Cancel move": true when the lists are unlocked here. See [cancelResult] for whether the move is final. */
    suspend fun cancel(): Boolean = cancelResult().let { it == Cancelled.Final || it == Cancelled.RelaysNotInformed }

    /**
     * "Cancel move". While a code is shown it first looks, as [checkAgain] does, whether the new phone has finished:
     * with every acknowledgement the move is finished instead. With some of them, or when it cannot know, nothing changes
     * unless [anyway] (the second confirmation). The new phone may be lost after some lists, so that way out stays.
     * Then the move slot goes first, the lists unlock, and the empty events are sent.
     * shortcut: the new phone can store the lists in the seconds between the look and the empty events (both phones then
     * hold them); closing that needs a new message on the relays.
     */
    suspend fun cancelResult(ownRelays: List<String> = emptyList(), anyway: Boolean = false): Cancelled =
        ifGone(Cancelled.Failed) { cancelNow(ownRelays, anyway) }

    private suspend fun cancelNow(ownRelays: List<String>, anyway: Boolean): Cancelled {
        val locals = store.allLocal()
        val moving = locals.filter { it.state == LocalState.MOVING }.map { it.listId }
        val slot = (keys.load() as? KeyFile.Load.Ok)?.data?.move as? MoveSlot.Out
        // Before the code is shown no move event was sent, so there is nothing to look for.
        if (slot != null && statusOf(locals) is Status.Waiting) {
            val found = look(slot, moving, ownRelays)
            written("looked")
            if (found.acked == moving.size) return if (finish()) Cancelled.NewPhoneFinished else Cancelled.Failed
            if (!anyway && found.acked > 0) return Cancelled.NewPhoneFinishing
            if (!anyway && found.unknown) return Cancelled.Unknown
        }
        if (keys.update { d -> d.copy(move = retired(d.move)) } !is KeyFile.Outcome.Written) return Cancelled.Failed
        written("slotGone")
        store.changeLocals(moving) { it.copy(state = LocalState.NORMAL, moveCode = null) }
        written("unlocked")
        return if (finishCleanup()) Cancelled.Final else Cancelled.RelaysNotInformed
    }

    /** Unlocks [ids] without touching the keys: used only before the move slot is written. */
    private suspend fun unlock(ids: List<String>) {
        store.changeLocals(ids) { it.copy(state = LocalState.NORMAL, moveCode = null) }
    }

    private fun accepted(res: Map<String, PublishResult>): Int =
        res.values.count { it.status == PublishStatus.ACCEPTED || it.status == PublishStatus.DUPLICATE }
}
