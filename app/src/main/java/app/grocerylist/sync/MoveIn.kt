package app.grocerylist.sync

import app.grocerylist.crypto.Base64Text
import app.grocerylist.crypto.Derive
import app.grocerylist.crypto.GROCERY_KIND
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
import app.grocerylist.messages.Hosts
import app.grocerylist.messages.KeyFile
import app.grocerylist.messages.ListKeys
import app.grocerylist.messages.Move
import app.grocerylist.messages.Received
import app.grocerylist.messages.MoveSlot
import app.grocerylist.messages.Roster
import app.grocerylist.messages.StateMessage
import app.grocerylist.relay.Filter
import app.grocerylist.relay.PublishResult
import app.grocerylist.relay.PublishStatus
import app.grocerylist.relay.QueryStatus
import app.grocerylist.relay.connectionOrder
import app.grocerylist.shared.ListState
import app.grocerylist.shared.merge
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.security.SecureRandom

/**
 * The new phone's move. Every list is checked first; nothing is written before.
 * Order of the writes: [confirm] 1 key file, one write: the keys of every list, and the slot [MoveSlot.Ack] with the whole
 * move (E goes). Then [resume], which the app also calls at start, on foreground and in the 15-minute work: 2 database: the
 * rows of each list not stored yet, read again from the relays (a list that exists here is merged); 3 key file: those
 * lists marked stored; 4 relays: the acknowledgement of each list; 5 key file: the lists whose acknowledgement a relay
 * took leave the slot, and the slot goes with the last one. Keys come before rows and rows before the acknowledgement, so
 * a stop at any write leaves no rows without keys, and the old phone, which deletes its keys after the acknowledgement,
 * never holds the only copy of a key that is not here. After a stop [resume] goes on from the slot, without the code.
 */
class MoveIn(
    private val store: ListStore,
    private val keys: KeyFile,
    private val sync: Sync,
    private val random: SecureRandom = SecureRandom(),
    /** Seconds since 1970: the created_at of the acknowledgement. */
    private val clock: () -> Long = { System.currentTimeMillis() / 1000 },
    /** Called after each write, with its name. Tests throw here to stop the move at that point. */
    private val written: (String) -> Unit = {},
) {
    sealed interface Receive {
        /** The QR text to show: the one-time key E and the two relay hosts. */
        data class Ready(val qr: String) : Receive
        /** No key was written. */
        data object Refused : Receive
        /** No key was written: an earlier move waits for the old phone's acknowledgement (see [resume]). */
        data object WaitingForAck : Receive
        /** The key file could not be written: no code is made. */
        data object NotSaved : Receive
        /** The key file is damaged and was not overwritten. */
        data object KeyFileDamaged : Receive
    }

    sealed interface Confirmed {
        /** Nothing was written: no move event has reached the relays yet. Ask again. */
        data object NoEventYet : Confirmed
        /** Nothing was written: no relay answered, so whether the move is there is not known. Ask again. */
        data object Unreachable : Confirmed
        /** Nothing was written: the code or a check failed. The old phone needs a new QR code. */
        data object NothingMoved : Confirmed
        /** Nothing was written: there is no one-time key on this phone. */
        data object NoReceive : Confirmed
        /** Nothing was written: the key file could not be written. Confirm again. */
        data class Stopped(val reason: String) : Confirmed
        /** The keys of [lists] lists are here. [acknowledged]: every list is stored and has its acknowledgement accepted by a relay; if not, [resume] goes on. */
        data class Moved(val lists: Int, val acknowledged: Boolean, val oldEntryStays: Boolean = false) : Confirmed
    }

    /** Creates E, stores it in the key file, and returns the QR text for the old phone. */
    suspend fun receive(hosts: List<String>): Receive {
        if (hosts.size != 2 || hosts[0] == hosts[1] || hosts.any { !Hosts.isRelayHost(it) }) return Receive.Refused
        val e = Schnorr.generate(random)
        // Decided inside the write, so that a confirm or a move out that wrote its slot a moment ago is never replaced.
        var open: MoveSlot? = null
        val wrote = keys.update { d ->
            if (d.move is MoveSlot.Out || d.move is MoveSlot.Retired || d.move is MoveSlot.Ack) { open = d.move; d }
            else d.copy(move = MoveSlot.Ephemeral(e.secret.bytes()))
        }
        if (open is MoveSlot.Ack) return Receive.WaitingForAck
        if (open != null) return Receive.Refused
        if (wrote is KeyFile.Outcome.Damaged) return Receive.KeyFileDamaged
        if (wrote !is KeyFile.Outcome.Written) return Receive.NotSaved
        written("ephemeral")
        return Receive.Ready(MoveQr.make(e.publicKey, hosts))
    }

    /** Deletes the receive key E, so that a phone that once showed its code is not blocked for ever. Nothing else in the slot is touched. True when no receive key is left. */
    suspend fun stopReceiving(): Boolean =
        keys.update { d -> if (d.move is MoveSlot.Ephemeral) d.copy(move = null) else d } is KeyFile.Outcome.Written

    /**
     * The move code from the old phone, read from the relays of [hosts] (the two hosts of the QR). Every list is
     * checked first (creator lists by hash in [Move.open]; other lists: the member key is in the roster read with
     * the list key). Then the writes of the class comment. With a confirmation already open, it only goes on with it.
     */
    suspend fun confirm(typedCode: String, hosts: List<String>, ownRelays: List<String>): Confirmed {
        val move = (keys.load() as? KeyFile.Load.Ok)?.data?.move
        if (move is MoveSlot.Ack) return Confirmed.Moved(move.lists.size, resume(ownRelays))
        val slot = move as? MoveSlot.Ephemeral ?: return Confirmed.NoReceive
        val e = SecretKey.fromBytes(slot.secret) ?: return Confirmed.NoReceive
        val ePub = Schnorr.publicKey(e)
        val answers = sync.query(connectionOrder(hosts, emptyList()), Filter(kinds = listOf(GROCERY_KIND), dTags = listOf(Derive.dMove(ePub)))).values
        val all = answers.flatMap { it.events }.distinctBy { it.id }
        // "Nothing there yet" needs one relay that answered in full.
        if (all.isEmpty()) return if (answers.any { it.status == QueryStatus.COMPLETE }) Confirmed.NoEventYet else Confirmed.Unreachable
        val events = notCancelled(all)
        val opened = Move.open(events, e, ePub, typedCode) as? Move.Opened.Ok ?: return Confirmed.NothingMoved
        val urls = connectionOrder(opened.relays, ownRelays)
        val verified = opened.entries.map { entry -> verify(entry, urls) ?: return Confirmed.NothingMoved }

        // 1. The key file, one write: all keys and the open confirmation with the whole move. A creator's list keeps its
        // Own key; the old phone's member key of it is in the slot, to sign that list's acknowledgement. E goes.
        val keeps = verified.map { keeps(store.local(Derive.listIdToken(it.entry.listId16)), it.entry) }
        // This phone's own member key is given up for the old phone's: its entry stays in the list's member list.
        val oldEntryStays = verified.indices.any { i ->
            val own = store.local(Derive.listIdToken(verified[i].entry.listId16))?.ownMemberPub
            !keeps[i] && own != null && own != Hex.encode(Schnorr.publicKey(verified[i].entry.member))
        }
        var replaced = false
        val wrote = keys.update { d ->
            // A receive in between made a new E: this confirm is for the old one, and writes nothing.
            if ((d.move as? MoveSlot.Ephemeral)?.secret?.contentEquals(slot.secret) != true) { replaced = true; return@update d }
            val lists = HashMap(d.lists)
            verified.forEachIndexed { i, v ->
                val token = Derive.listIdToken(v.entry.listId16)
                val old = d.lists[token]
                lists[token] = ListKeys(
                    member = if (keeps[i] && old != null) old.member else v.entry.member.bytes(),
                    current = maxOf(old?.current ?: v.entry.epoch, v.entry.epoch),
                    keys = old?.keys.orEmpty() + (v.entry.epoch to v.entry.key),
                )
            }
            val received = verified.associate { Derive.listIdToken(it.entry.listId16) to Received(it.entry, stored = false) }
            d.copy(lists = lists, move = MoveSlot.Ack(Move.ack(ePub), opened.relays, received))
        }
        if (replaced) return Confirmed.NoReceive
        if (wrote !is KeyFile.Outcome.Written) return Confirmed.Stopped("key file")
        written("keys")
        return Confirmed.Moved(verified.size, acknowledged = resume(ownRelays), oldEntryStays = oldEntryStays)
    }

    /**
     * A cancel is final: a payload is dropped when its author has an empty event for the same d tag with an
     * equal or newer created_at in any relay's answer, so one honest relay that took the empty event is enough here,
     * and a relay that serves the old payload afterwards cannot revive it. What stays possible: every relay that the
     * new phone reads hides the empty event (or never got it, the old phone being offline when it cancelled), and then the
     * payload is read as if no cancel happened. The old phone's cancel result says so ([MoveOut.Cancelled.RelaysNotInformed]).
     */
    private fun notCancelled(events: List<NostrEvent>): List<NostrEvent> {
        val empties = events.filter { it.content.isEmpty() && Nostr.verify(it) }
        return events.filter { e -> e.content.isEmpty() || empties.none { it.pubkey == e.pubkey && it.createdAt >= e.createdAt } }
    }

    /**
     * Goes on with an open confirmation, from the slot alone: stores the rows of every list not stored yet, sends the
     * acknowledgements, and clears the slot once every list was accepted by a relay. [confirm] calls it; the app calls it
     * at start, on foreground and in the 15-minute work, where it costs one read of the key file when nothing is open. A
     * creator's list that kept its own key is acknowledged with the old phone's member key from the slot; the others by
     * their next round, which carries movedAck. A list left or deleted here after its rows were stored holds nothing.
     * Returns true when nothing is open any more.
     */
    suspend fun resume(ownRelays: List<String>): Boolean = running.withLock { resumeNow(ownRelays) }

    private suspend fun resumeNow(ownRelays: List<String>): Boolean {
        val data = (keys.load() as? KeyFile.Load.Ok)?.data ?: return false
        val slot = data.move as? MoveSlot.Ack ?: return true
        val urls = connectionOrder(slot.relays, ownRelays)

        // 2. The rows. A list whose snapshots cannot be read now stays open: the next call tries again.
        val stored = ArrayList<String>()
        for ((token, r) in slot.lists.toSortedMap()) {
            if (r.stored) continue
            try {
                if (store.local(token)?.movedAck != Hex.encode(slot.ack)) {
                    storeList(verify(r.entry, urls) ?: continue, slot.ack)
                    written("stored")
                }
                stored += token
            } catch (e: ListGone) {
                // Deleted during this call: stored again by the next one.
            }
        }
        // 3. Marked, so that a list the user deletes later is not stored again.
        if (stored.isNotEmpty()) {
            val marked = keys.update { d -> d.copy(move = (d.move as? MoveSlot.Ack)?.let { s -> mark(s, stored) } ?: d.move) }
            if (marked !is KeyFile.Outcome.Written) return false
            written("marked")
        }

        // 4. The acknowledgements.
        val done = HashSet<String>()
        for ((token, r) in slot.lists.toSortedMap()) {
            if (!r.stored && token !in stored) continue
            try {
                if (acknowledge(token, r.entry, slot.ack, ownRelays)) done += token
            } catch (e: ListGone) {
                done += token
            }
        }

        // 5. The finished lists leave the slot.
        var open = slot.lists.size - done.size
        if (done.isNotEmpty() || open == 0) {
            val left = keys.update { d ->
                val s = d.move as? MoveSlot.Ack ?: return@update d
                open = s.lists.size - s.lists.keys.count { it in done }
                d.copy(move = if (open == 0) null else MoveSlot.Ack(s.ack, s.relays, s.lists - done))
            }
            if (left !is KeyFile.Outcome.Written) return false
            written("slot")
        }
        return open == 0
    }

    private fun mark(s: MoveSlot.Ack, tokens: List<String>) =
        MoveSlot.Ack(s.ack, s.relays, s.lists.mapValues { (t, r) -> if (t in tokens) Received(r.entry, stored = true) else r })

    /**
     * Whether the acknowledgement of one stored list is accepted by a relay. A creator's list that kept its own key is
     * signed with the old phone's member key; the others send it in their next snapshot.
     */
    private suspend fun acknowledge(token: String, entry: Move.Entry, ack: ByteArray, ownRelays: List<String>): Boolean {
        val local = store.local(token)
        if (local == null || local.state == LocalState.LEFT) return true
        if (Hex.encode(Schnorr.publicKey(entry.member)) != local.ownMemberPub) return acknowledgeAsOldMember(token, entry.member.bytes(), ack, ownRelays)
        val out = sync.round(token, ownRelays)
        // A list left or deleted meanwhile has nothing to acknowledge: it must not hold the slot.
        val now = store.local(token)
        return now == null || now.state == LocalState.LEFT || (out is Sync.Outcome.Done && now.pendingEvent == null)
    }

    /** Whether this phone keeps its own key for the list: it is the creator, and the old phone is not. */
    private fun keeps(local: LocalList?, e: Move.Entry): Boolean {
        val creatorHex = Hex.encode(e.creatorPub)
        return local != null && local.ownMemberPub == creatorHex && Hex.encode(Schnorr.publicKey(e.member)) != creatorHex
    }

    private class Verified(val entry: Move.Entry, val state: ListState, val bundle: NostrEvent?)

    /** The list as the old phone gives it: its snapshots read with the entry's key, and the member key in the roster. */
    private suspend fun verify(entry: Move.Entry, urls: List<String>): Verified? {
        val token = Derive.listIdToken(entry.listId16)
        val creatorHex = Hex.encode(entry.creatorPub)
        val member = Hex.encode(Schnorr.publicKey(entry.member))
        val events = sync.query(urls, Filter(kinds = listOf(GROCERY_KIND), dTags = listOf(Derive.dState(entry.key))))
            .values.flatMap { it.events }.distinctBy { it.id }
        // Any author is read here, but these states only find the roster: the roster decides whose states count.
        val read = events.mapNotNull { e ->
            (StateMessage.open(e, setOf(e.pubkey), entry.listId16, entry.epoch, entry.key) as? StateMessage.Opened.Ok)?.let { e.pubkey to it.state }
        }
        val everyone = read.map { it.second }.reduceOrNull { a, b -> merge(a, b) } ?: return null

        var base: List<Roster.Member>? = null
        var bundle: NostrEvent? = null
        if (entry.epoch != 0L) {
            val found = sync.query(urls, Filter(kinds = listOf(GROCERY_KIND), authors = listOf(creatorHex), dTags = listOf(Derive.dBundle(entry.listId16))))
                .values.flatMap { it.events }.distinctBy { it.id }
            for (e in found) {
                val r = Bundle.rosterWithKey(e, creatorHex, entry.listId16, entry.epoch, entry.key) as? Bundle.RosterRead.Ok ?: continue
                base = r.roster
                bundle = e
                break
            }
            if (base == null) return null
        }
        val members = Roster.compute(entry.listId16, entry.epoch, creatorHex, everyone.creatorName.value, base, everyone.adds).members.keys
        if (member !in members) return null
        // Only the states of roster members make the list.
        val state = read.filter { it.first in members }.map { it.second }.reduceOrNull { a, b -> merge(a, b) } ?: return null
        if (state.id != token) return null
        return Verified(entry, state, bundle)
    }

    /**
     * One list in one transaction. A list that is new here is stored as it is. An existing list takes the old phone's
     * member key, unless this phone is the creator and the old phone is not: then this phone keeps its own key. Epochs:
     * Only the newer epoch brings its adds and its bundle.
     */
    private suspend fun storeList(v: Verified, ack: ByteArray) {
        val e = v.entry
        val token = Derive.listIdToken(e.listId16)
        val member = Hex.encode(Schnorr.publicKey(e.member))
        val creatorHex = Hex.encode(e.creatorPub)
        val bundleJson = v.bundle?.let { Nostr.toJson(it) }
        val ackHex = Hex.encode(ack)
        val local = store.local(token)
        if (local == null) {
            store.createList(
                v.state,
                LocalList(
                    listId = token,
                    creatorPub = creatorHex,
                    nonce = Base64Text.encodeUrl(e.nonce16),
                    ownMemberPub = member,
                    epoch = e.epoch,
                    state = LocalState.NORMAL,
                    bundle = bundleJson,
                    movedAck = ackHex,
                ),
            )
            return
        }
        val keep = keeps(local, e)
        store.updateWithLocal(token) { s, l ->
            val newer = e.epoch > l.epoch
            // The state's adds belong to its epoch: only the newer epoch's adds are kept.
            val base = if (newer) s.copy(adds = emptySet()) else s
            val incoming = if (e.epoch < l.epoch) v.state.copy(adds = emptySet()) else v.state
            val merged = merge(base, incoming)
            val epoch = maxOf(l.epoch, e.epoch)
            val bundle = if (newer) bundleJson else l.bundle
            if (keep) {
                merged to l.copy(state = LocalState.NORMAL, notInList = false, epoch = epoch, bundle = bundle, movedAck = ackHex)
            } else {
                // The old phone's membership wins: everything that belonged to this phone's own member key goes.
                merged to l.copy(
                    ownMemberPub = member,
                    epoch = epoch,
                    bundle = bundle,
                    movedAck = ackHex,
                    state = LocalState.NORMAL,
                    notInList = false,
                    publishedHash = null,
                    pendingEvent = null,
                    pendingHash = null,
                    lastEvent = null,
                    pendingWelcomes = "{}",
                    lastCreatedAt = 0,
                )
            }
        }
    }

    /**
     * The acknowledgement of a creator's list: a snapshot of the list signed with the old phone's member key [secret]
     * and the list's epoch key. Its created_at is past the old phone's newest snapshot, so a relay replaces that one.
     * Accepted by a relay: the list stops sending it (movedAck is cleared).
     */
    private suspend fun acknowledgeAsOldMember(listToken: String, secret: ByteArray, ack: ByteArray, ownRelays: List<String>): Boolean {
        val local = store.local(listToken) ?: return false
        val state = store.read(listToken) ?: return false
        val key = (keys.load() as? KeyFile.Load.Ok)?.data?.lists?.get(listToken)?.keys?.get(local.epoch) ?: return false
        val listId16 = Base64Text.decodeUrl(listToken)?.takeIf { it.size == 16 } ?: return false
        val sk = SecretKey.fromBytes(secret) ?: return false
        val oldKey = KeyPair(sk, Schnorr.publicKey(sk))
        val urls = connectionOrder(state.relays, ownRelays)
        val newest = sync.query(
            urls,
            Filter(kinds = listOf(GROCERY_KIND), authors = listOf(Hex.encode(oldKey.publicKey)), dTags = listOf(Derive.dState(key))),
        ).values.flatMap { it.events }.maxOfOrNull { it.createdAt } ?: 0L
        val createdAt = maxOf(clock(), newest + 1)
        val event = Nostr.fromJson(StateMessage.seal(oldKey, state, listId16, local.epoch, key, ack, createdAt, random).json) ?: return false
        if (accepted(sync.publish(urls, event)) == 0) return false
        written("ackSent")
        store.changeLocal(listToken) { it.copy(movedAck = null) }
        written("ackRecorded")
        return true
    }

    private fun accepted(res: Map<String, PublishResult>): Int =
        res.values.count { it.status == PublishStatus.ACCEPTED || it.status == PublishStatus.DUPLICATE }

    private companion object {
        /** One resume at a time in the process: the app and the 15-minute work must not store a list twice. */
        val running = Mutex()
    }
}
