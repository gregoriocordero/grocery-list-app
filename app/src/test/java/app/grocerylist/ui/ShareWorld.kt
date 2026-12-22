package app.grocerylist.ui

import app.grocerylist.crypto.Derive
import app.grocerylist.crypto.Hex
import app.grocerylist.data.Lists
import app.grocerylist.messages.InviteLink
import app.grocerylist.sync.Approve
import app.grocerylist.sync.ATTACK_NOW
import app.grocerylist.sync.Cluster
import app.grocerylist.sync.FakeRelays
import app.grocerylist.sync.Invitations
import app.grocerylist.sync.Join
import app.grocerylist.sync.Leave
import app.grocerylist.sync.ListRelays
import app.grocerylist.sync.Phone
import app.grocerylist.sync.Remove
import app.grocerylist.sync.Requests
import app.grocerylist.sync.Share
import app.grocerylist.sync.freshPhone
import app.grocerylist.sync.pendingKeyPair
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.random.Random

/** A person who asked to join in a test: the phone, the member key and the code that phone shows. Invented names only. */
class Joiner(val phone: Phone, val hex: String, val code: String)

/**
 * A creator and two members on one shared list (Cluster), on in-memory relays that never touch the network, and the
 * Share tools of any of the phones. [clock] is one number the tests move.
 */
class ShareWorld(root: File, seed: Long = 7) {
    val clock = longArrayOf(ATTACK_NOW)
    val relays = FakeRelays(Random(seed)).apply { healthy() }
    val c = Cluster(root, Cluster.ctx(), relays, seed) { clock[0] }.also { it.setUp() }
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val root = root
    private var nextPhone = 50

    fun tools(p: Phone, own: List<String> = c.hosts): ShareTools {
        val now = { clock[0] }
        return ShareTools(
            Share(p.store, p.keys, p.sync), Invitations(p.store, p.keys, p.sync, now), Requests(p.store, p.keys, p.sync, now),
            Approve(p.store, p.keys, p.sync, now), Remove(p.store, p.keys, p.sync, now), Leave(p.store, p.keys), ListRelays(p.store),
            p.store, Lists(p.store, p.keys), { own }, { block -> scope.launch { block() } }, {}, now,
        )
    }

    /** A new invitation made by [by] (default the creator). Returns the link and the invitation id. */
    fun invite(by: Phone = c.creatorPhone, single: Boolean = false): Invitations.Made.Ok = runBlocking {
        val now = { clock[0] }
        Invitations(by.store, by.keys, by.sync, now).make(c.listId, single, c.hosts) as Invitations.Made.Ok
    }

    /** A phone that opens [link] and asks to join as [name]. */
    fun joiner(link: String, name: String): Joiner = runBlocking {
        val j = c.freshPhone(root, relays, nextPhone++)
        Join(j.store, j.keys, j.sync, { clock[0] }).start(link, name, c.hosts)
        val pub = j.pendingKeyPair(c.listId).publicKey
        Joiner(j, Hex.encode(pub), Derive.checkCode(c.listId16, pub))
    }

    fun listCode(): String = InviteLink.listCode(c.listId16)
}
