package app.grocerylist.sync

import app.grocerylist.data.bundleOfEpoch
import app.grocerylist.crypto.Base64Text
import app.grocerylist.crypto.Hex
import app.grocerylist.crypto.KeyPair
import app.grocerylist.crypto.Nostr
import app.grocerylist.crypto.Schnorr
import app.grocerylist.crypto.SecretKey
import app.grocerylist.data.ListGone
import app.grocerylist.data.ListStore
import app.grocerylist.data.LocalList
import app.grocerylist.data.LocalState
import app.grocerylist.messages.Bundle
import app.grocerylist.messages.KeyFile
import app.grocerylist.messages.Limits
import app.grocerylist.messages.ListKeys
import app.grocerylist.messages.Roster
import app.grocerylist.messages.nextCreatedAt
import app.grocerylist.shared.ListState
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom

/** One person in the Members section. Plain values: the page writes the words. */
data class MemberRow(
    val key: String,
    val name: String?,
    val creator: Boolean,
    val addedBy: String?,
    /** created_at of the newest snapshot heard from this member; null when never heard. */
    val heardAt: Long?,
    /** Creator's view only: the member's snapshot of the current epoch is not read yet ("has not switched yet"). */
    val notSwitched: Boolean,
) {
    /** The name of a person is not printed. */
    override fun toString(): String = "MemberRow(creator=$creator, addedBy=$addedBy, heardAt=$heardAt, name=redacted)"
}

/** The Members section: the rows and the limit of members. */
data class Members(val rows: List<MemberRow>, val limit: Int = Limits.MAX_MEMBERS)

/** The people a removal of [member] takes with them: those added through [member], directly or through others. */
data class RemovalPlan(val member: String, val addedBelow: List<String>)

enum class RemoveRefusal {
    NO_LIST, NOT_CREATOR, NO_ANSWER, KEY_FILE, BAD_KEY, NO_KEY, BUNDLE_UNREADABLE,
    NOT_A_MEMBER, PLAN_CHANGED, KEEP_NOT_IN_PLAN, ANOTHER_REMOVAL_PENDING, LOCKED,
}

/**
 * Removal of a member by the creator. Order of the writes: a full sync round first (refused when no
 * relay answered completely); the key of the next epoch into the key file; then one database transaction that takes
 * the roster of that moment, the closing of the open invitations, the bundle to send, and the switch to the new epoch with no
 * adds; then the relays through [Sync.round]. A call repeated after a stop uses the same key and finishes the same
 * removal; a different member while a bundle still waits to be sent is refused.
 */
class Remove(
    private val store: ListStore,
    private val keys: KeyFile,
    private val sync: Sync,
    private val clock: () -> Long,
    private val random: SecureRandom = SecureRandom(),
    /** Called after each write, with its name (tests stop a removal here). */
    private val written: (String) -> Unit = {},
) {
    sealed interface Made {
        /** Written. [round] is the upload; when it is not Done, the next round sends the bundle. */
        data class Ok(val round: Sync.Outcome) : Made
        data class Refused(val reason: RemoveRefusal) : Made
    }

    /** The Members section of [listId] as this phone sees it; null when the list is not readable here. */
    /** A list deleted meanwhile gives a refusal, never a crash, and nothing more is written. */
    suspend fun members(listId: String): Members? =
        ifGone(null) { membersNow(listId) }

    private suspend fun membersNow(listId: String): Members? {
        val c = current(listId) ?: return null
        val unheard = JSONArray(c.l.local.unheard).let { a -> (0 until a.length()).map { a.getString(it) }.toSet() }
        val heard = JSONObject(c.l.local.heard)
        val creatorView = c.l.local.ownMemberPub == c.l.local.creatorPub
        val rows = c.roster.members.values.map { m ->
            MemberRow(
                key = m.key,
                name = m.name,
                creator = m.key == c.l.local.creatorPub,
                addedBy = m.addedBy,
                heardAt = heard.optLong(m.key, 0).takeIf { it > 0 },
                notSwitched = creatorView && m.key != c.l.local.creatorPub && m.key in unheard && m.key !in c.roster.winners,
            )
        }
        return Members(rows.sortedByDescending { it.creator })
    }

    /** The people [member] takes with them, or null when [member] is the creator or not in the list. */
    /** A list deleted meanwhile gives a refusal, never a crash, and nothing more is written. */
    suspend fun removalPlan(listId: String, member: String): RemovalPlan? =
        ifGone(null) { removalPlanNow(listId, member) }

    private suspend fun removalPlanNow(listId: String, member: String): RemovalPlan? {
        val c = current(listId) ?: return null
        if (member == c.l.local.creatorPub || member !in c.roster.members) return null
        return RemovalPlan(member, Roster.addedBelow(c.roster, member).sorted())
    }

    /**
     * Removes [member] and the people added through them, except [keep] (creator only). [shown]: the people the creator
     * saw in the plan. When the people that would go now differ from [shown], nothing is removed and the plan must be
     * shown again. Adds by other members are kept in the roster (not lost).
     */
    /** A list deleted meanwhile gives a refusal, never a crash, and nothing more is written. */
    suspend fun remove(listId: String, member: String, keep: Set<String>, shown: Set<String>, ownRelays: List<String>): Made =
        try {
            removeNow(listId, member, keep, shown, ownRelays)
        } catch (e: ListGone) {
            // The new epoch key was written first: a deleted list keeps no key on this phone.
            keys.update { d -> d.copy(lists = d.lists - listId) }
            Made.Refused(RemoveRefusal.NO_LIST)
        }

    private suspend fun removeNow(listId: String, member: String, keep: Set<String>, shown: Set<String>, ownRelays: List<String>): Made {
        val l = loaded(listId) ?: return Made.Refused(RemoveRefusal.NO_LIST)
        if (l.local.ownMemberPub != l.local.creatorPub) return Made.Refused(RemoveRefusal.NOT_CREATOR)
        if (member == l.local.creatorPub) return Made.Refused(RemoveRefusal.NOT_A_MEMBER)
        // A list that is moving to a new phone stays locked until the move is done.
        if (l.local.state != LocalState.NORMAL) return Made.Refused(RemoveRefusal.LOCKED)
        // A bundle written earlier and not yet accepted: the round sends it. The same removal is finished that way.
        l.local.pendingBundle?.let { json ->
            val roster = pendingRoster(l, json) ?: return Made.Refused(RemoveRefusal.BUNDLE_UNREADABLE)
            return if (roster.none { it.key == member }) Made.Ok(sync.round(listId, ownRelays))
            else Made.Refused(RemoveRefusal.ANOTHER_REMOVAL_PENDING)
        }
        val c = current(listId) ?: return Made.Refused(RemoveRefusal.BUNDLE_UNREADABLE)
        // Already out (a repeated call after the removal was written): nothing to write, the round only sends it on.
        if (c.roster.members.none { it.key == member }) return Made.Ok(sync.round(listId, ownRelays))
        val first = sync.round(listId, ownRelays)
        if (first !is Sync.Outcome.Done || !first.answered) return Made.Refused(RemoveRefusal.NO_ANSWER)
        return when (val step = sync.exclusive(listId) { write(listId, member, keep, shown) }) {
            is Step.Refused -> Made.Refused(step.reason)
            Step.Written -> Made.Ok(sync.round(listId, ownRelays))
        }
    }

    private sealed interface Step {
        data class Refused(val reason: RemoveRefusal) : Step
        data object Written : Step
    }

    private suspend fun write(listId: String, member: String, keep: Set<String>, shown: Set<String>): Step {
        val l = loaded(listId) ?: return Step.Refused(RemoveRefusal.NO_LIST)
        val creatorHex = l.local.creatorPub
        val sk = SecretKey.fromBytes(l.lk.member) ?: return Step.Refused(RemoveRefusal.BAD_KEY)
        val me = KeyPair(sk, Schnorr.publicKey(sk))
        if (Hex.encode(me.publicKey) != creatorHex) return Step.Refused(RemoveRefusal.BAD_KEY)
        val e = l.local.epoch
        val key = l.lk.keys[e] ?: return Step.Refused(RemoveRefusal.NO_KEY)
        if (l.local.pendingBundle != null) return Step.Refused(RemoveRefusal.ANOTHER_REMOVAL_PENDING)

        // 1. The key of the next epoch, drawn once and saved before anything else.
        val next = e + 1
        val newKey = l.lk.keys[next] ?: ByteArray(32).also(random::nextBytes)
        if (l.lk.current != next || l.lk.keys[next] == null) {
            val w = keys.update { d ->
                val cur = d.lists[listId] ?: return@update d
                d.copy(lists = d.lists + (listId to ListKeys(cur.member, next, cur.keys + (next to newKey))))
            }
            if (w !is KeyFile.Outcome.Written) return Step.Refused(RemoveRefusal.KEY_FILE)
            written("keys")
        }

        // 2. The database, one transaction: the roster as of now, the closed invitations, the bundle, the switch.
        var refusal: RemoveRefusal? = null
        store.updateWithLocal(listId) { s, cur ->
            val r = rosterAt(cur, s, l.listId16, key)
            if (r == null) {
                refusal = RemoveRefusal.BUNDLE_UNREADABLE
                return@updateWithLocal s to cur
            }
            val would = Roster.addedBelow(r, member)
            refusal = when {
                member == creatorHex || member !in r.members -> RemoveRefusal.NOT_A_MEMBER
                would != shown -> RemoveRefusal.PLAN_CHANGED
                (keep - would).isNotEmpty() -> RemoveRefusal.KEEP_NOT_IN_PLAN
                else -> null
            }
            if (refusal != null) return@updateWithLocal s to cur

            val drop = setOf(member) + (would - keep)
            val roster = r.members.values.filter { it.key !in drop }.map { Roster.Member(it.key, it.name, it.addedBy) }
            // No stamp: closed only ever goes from false to true, so this works at the counter limit too. The round sends the notices.
            val st = s.copy(invitations = s.invitations.mapValues { (_, inv) -> if (inv.closed) inv else inv.copy(closed = true) })
            val previous = cur.bundleOfEpoch()?.let { Nostr.fromJson(it) }
            if (previous != null && Bundle.epochOf(previous, creatorHex, l.listId16) == null) {
                refusal = RemoveRefusal.BUNDLE_UNREADABLE
                return@updateWithLocal s to cur
            }
            val createdAt = nextCreatedAt(clock(), maxOf(cur.lastCreatedAt, previous?.createdAt ?: 0L))
            val ev = Bundle.make(me, l.listId16, next, newKey, roster, createdAt, random)
            st.copy(adds = emptySet()) to cur.copy(
                epoch = next,
                pendingBundle = Nostr.toJson(ev),
                lastCreatedAt = createdAt,
                // The state of the old epoch is not sent again; the next round seals the state of the new one.
                publishedHash = null,
                pendingEvent = null,
                pendingHash = null,
            )
        }
        refusal?.let { return Step.Refused(it) }
        written("database")
        return Step.Written
    }

    /** The roster of a bundle that is waiting to be sent, read with the key of the local epoch (the switch is written with it). */
    private fun pendingRoster(l: Loaded, json: String): List<Roster.Member>? {
        val key = l.lk.keys[l.local.epoch] ?: return null
        val ev = Nostr.fromJson(json) ?: return null
        return (Bundle.rosterWithKey(ev, l.local.creatorPub, l.listId16, l.local.epoch, key) as? Bundle.RosterRead.Ok)?.roster
    }

    /** The roster of the local epoch with [key]: the creator's bundle roster, then the adds of this epoch. */
    private fun rosterAt(local: LocalList, state: ListState, listId16: ByteArray, key: ByteArray): Roster.Result? {
        val base = if (local.epoch == 0L) null else {
            val ev = local.bundleOfEpoch()?.let { Nostr.fromJson(it) } ?: return null
            (Bundle.rosterWithKey(ev, local.creatorPub, listId16, local.epoch, key) as? Bundle.RosterRead.Ok)?.roster ?: return null
        }
        return Roster.compute(listId16, local.epoch, local.creatorPub, state.creatorName.value, base, state.adds)
    }

    private class Loaded(val local: LocalList, val state: ListState, val listId16: ByteArray, val lk: ListKeys)

    private class Current(val l: Loaded, val roster: Roster.Result)

    private suspend fun loaded(listId: String): Loaded? {
        val local = store.local(listId) ?: return null
        val state = store.read(listId) ?: return null
        val listId16 = Base64Text.decodeUrl(listId)?.takeIf { it.size == 16 } ?: return null
        val lk = (keys.load() as? KeyFile.Load.Ok)?.data?.lists?.get(listId) ?: return null
        return Loaded(local, state, listId16, lk)
    }

    private suspend fun current(listId: String): Current? {
        val l = loaded(listId) ?: return null
        val key = l.lk.keys[l.local.epoch] ?: return null
        val roster = rosterAt(l.local, l.state, l.listId16, key) ?: return null
        return Current(l, roster)
    }
}
