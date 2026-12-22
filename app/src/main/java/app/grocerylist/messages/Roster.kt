package app.grocerylist.messages

import app.grocerylist.crypto.Derive
import app.grocerylist.crypto.Hex
import app.grocerylist.shared.AddRecord

/**
 * Who is in the list at one epoch.
 *
 * Base: the creator alone at epoch 0; the creator's bundle roster at epoch e > 0.
 * An add counts when its signature is valid for this list and epoch. Membership is breadth first from the base:
 * a person enters one step after the approver. Two valid adds for one person: the winner is the candidate from an
 * approver one step earlier, then the smallest approver key, then the smallest invitation id, then the smallest signature.
 * The result depends only on the set of adds, not on their order, and the tree has no cycles.
 */
object Roster {
    /** [addedBy] is null for the creator and for base members that the base gives no approver. */
    data class Member(val key: String, val name: String?, val addedBy: String?) {
        override fun toString(): String = "Member(key=$key, addedBy=$addedBy, name=redacted)"
    }

    class Result(
        val creator: String,
        val members: Map<String, Member>,
        /** The add that won for each member who came in through an add. */
        val winners: Map<String, AddRecord>,
        /** Valid adds whose member and approver are both unknown yet. Sorted. */
        val pending: List<AddRecord>,
    )

    // A member with a smaller key can become "added by" for another person; the Remove dialog lists who goes too, and the creator can keep them.
    private val WINNER = compareBy<AddRecord>({ it.approver }, { it.invitation }, { it.signature })
    private val ORDER = compareBy<AddRecord>({ it.member }, { it.approver }, { it.invitation }, { it.signature })

    /** Checks each add's signature, then resolves. */
    fun compute(
        listId16: ByteArray,
        epoch: Long,
        creatorPub: String,
        creatorName: String?,
        base: List<Member>?,
        adds: Collection<AddRecord>,
    ): Result = resolve(creatorPub, creatorName, base, adds.filter { validAdd(it, listId16, epoch) })

    /** The graph rule alone, for adds whose signatures are already checked. */
    fun resolve(creatorPub: String, creatorName: String?, base: List<Member>?, adds: Collection<AddRecord>): Result {
        val start = base ?: listOf(Member(creatorPub, creatorName, null))
        val members = LinkedHashMap<String, Member>()
        start.forEach { members[it.key] = it }
        val winners = HashMap<String, AddRecord>()
        var frontier: Set<String> = members.keys.toSet()
        while (true) {
            val candidates = HashMap<String, MutableList<AddRecord>>()
            for (a in adds) {
                if (a.member !in members && a.approver in frontier) candidates.getOrPut(a.member) { ArrayList() }.add(a)
            }
            if (candidates.isEmpty()) break
            val entered = HashSet<String>()
            for ((member, options) in candidates) {
                val win = options.minWith(WINNER)
                winners[member] = win
                members[member] = Member(member, win.name, win.approver)
                entered.add(member)
            }
            frontier = entered
        }
        val pending = adds.filter { it.member !in members && it.approver !in members }.distinct().sortedWith(ORDER)
        return Result(creatorPub, members, winners, pending)
    }

    /** The adds that connect [key] to the base, nearest to the base first. Null if [key] is not a member. */
    fun chainTo(r: Result, key: String): List<AddRecord>? {
        if (key !in r.members) return null
        val chain = ArrayList<AddRecord>()
        var cur = key
        while (true) {
            val a = r.winners[cur] ?: break
            chain.add(a)
            cur = a.approver
        }
        return chain.asReversed()
    }

    /** Everyone that [key] added, directly and through others. Not [key]. */
    fun addedBelow(r: Result, key: String): Set<String> {
        val children = HashMap<String, MutableList<String>>()
        for (m in r.members.values) m.addedBy?.let { children.getOrPut(it) { ArrayList() }.add(m.key) }
        val found = HashSet<String>()
        val todo = ArrayDeque(listOf(key))
        while (todo.isNotEmpty()) {
            for (c in children[todo.removeFirst()].orEmpty()) if (found.add(c)) todo.addLast(c)
        }
        found.remove(key)
        return found
    }

    /**
     * The new member list after removing [removed]: the creator is never removed; the people [removed] added are
     * removed too unless [keepAddedBy]. Null if [removed] is the creator or not a member.
     */
    fun afterRemoval(r: Result, removed: String, keepAddedBy: Boolean): List<Member>? {
        if (removed == r.creator || removed !in r.members) return null
        val drop = HashSet<String>().apply { add(removed); if (!keepAddedBy) addAll(addedBelow(r, removed)) }
        return r.members.values.filter { it.key !in drop }.sortedBy { it.key }
    }

    /** One add: a valid signature by an approver, for this list and epoch, over this member and name; the name must pass the rule for people's names. Never throws. */
    fun validAdd(a: AddRecord, listId16: ByteArray, epoch: Long): Boolean = try {
        val approver = Hex.decode(a.approver)?.takeIf { it.size == 32 }
        val member = Hex.decode(a.member)?.takeIf { it.size == 32 }
        val sig = Hex.decode(a.signature)?.takeIf { it.size == 64 }
        approver != null && member != null && sig != null &&
            JoinRequest.cleanName(a.name) == a.name &&
            Derive.verifyAddSignature(approver, sig, listId16, epoch, member, a.invitation, a.name)
    } catch (e: RuntimeException) {
        false
    }
}
