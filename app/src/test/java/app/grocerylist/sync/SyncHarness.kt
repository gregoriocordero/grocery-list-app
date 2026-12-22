package app.grocerylist.sync

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import app.grocerylist.crypto.Base64Text
import app.grocerylist.crypto.Derive
import app.grocerylist.crypto.Hex
import app.grocerylist.crypto.KeyPair
import app.grocerylist.crypto.Nostr
import app.grocerylist.crypto.NostrEvent
import app.grocerylist.crypto.Schnorr
import app.grocerylist.crypto.SecretKey
import app.grocerylist.data.AppDatabase
import app.grocerylist.data.ListStore
import app.grocerylist.data.LocalList
import app.grocerylist.data.LocalState
import app.grocerylist.messages.Fixture
import app.grocerylist.messages.KeyData
import app.grocerylist.messages.KeyFile
import app.grocerylist.messages.ListKeys
import app.grocerylist.relay.Filter
import app.grocerylist.relay.PublishResult
import app.grocerylist.relay.PublishStatus
import app.grocerylist.relay.QueryResult
import app.grocerylist.relay.QueryStatus
import app.grocerylist.shared.AddRecord
import app.grocerylist.shared.ListState
import java.io.File
import kotlin.random.Random

/** One relay of the test: holds the newest event of each addressable key; switches make it misbehave. */
class FakeRelay {
    @Volatile var silent = false
    @Volatile var withhold = false
    @Volatile var dropQueries = false
    /** Publishes are refused ("blocked"), queries work: the relay is up but takes nothing. */
    @Volatile var refuse = false
    @Volatile var oldVersions = false
    private val current = HashMap<String, NostrEvent>()
    private val history = ArrayList<NostrEvent>()

    /** The newest created_at of an event [hex] signed, 0 when none. */
    fun newestCreatedAt(hex: String): Long = current.values.filter { it.pubkey == hex }.maxOfOrNull { it.createdAt } ?: 0L

    /** Forgets the events [hex] signed, as a relay does when it lost them. */
    fun clearOwn(hex: String) { current.keys.removeAll { current[it]!!.pubkey == hex } }

    /** Events this relay holds that [hex] signed. */
    fun countBy(hex: String): Int = current.values.count { it.pubkey == hex }

    /** Test input that the relay keeps without checks (5,000 junk events). */
    fun inject(e: NostrEvent) { history += e }

    /** As strfry: [relayNow] is the relay's clock; an event more than 900 s ahead of it is refused (null: no check). */
    fun publish(e: NostrEvent, relayNow: Long? = null): PublishResult {
        if (silent) return PublishResult(PublishStatus.UNREACHABLE)
        if (refuse) return PublishResult(PublishStatus.REFUSED, "blocked: test")
        if (!Nostr.verify(e)) return PublishResult(PublishStatus.REFUSED, "invalid: signature")
        if (Nostr.toJson(e).toByteArray().size > 60_000) return PublishResult(PublishStatus.REFUSED, "invalid: event too large")
        if (relayNow != null && e.createdAt > relayNow + 900) return PublishResult(PublishStatus.REFUSED, "invalid: created_at too far in the future")
        if (withhold) return PublishResult(PublishStatus.ACCEPTED)
        val key = e.pubkey + "/" + e.kind + "/" + (e.tags.firstOrNull { it.firstOrNull() == "d" }?.getOrNull(1) ?: "")
        val have = current[key]
        return when {
            have?.id == e.id -> PublishResult(PublishStatus.DUPLICATE)
            have != null && have.createdAt >= e.createdAt -> {
                history += e
                PublishResult(PublishStatus.REFUSED, "replaced: newer version stored")
            }
            else -> {
                if (have != null) history += have
                current[key] = e
                PublishResult(PublishStatus.ACCEPTED)
            }
        }
    }

    fun query(filter: Filter, rnd: Random): QueryResult {
        if (silent) return QueryResult(QueryStatus.UNREACHABLE, emptyList())
        var found = current.values.filter { filter.matches(it) }
        if (dropQueries) found = found.filter { rnd.nextBoolean() }
        if (oldVersions) found = found + history.filter { filter.matches(it) && rnd.nextInt(3) == 0 }
        return QueryResult(if (dropQueries) QueryStatus.NO_ANSWER else QueryStatus.COMPLETE, found.shuffled(rnd))
    }
}

/** The network of a test: one [FakeRelay] per URL, in memory, with no sockets. */
class FakeRelays(private val rnd: Random) : RelayPort {
    val relays = HashMap<String, FakeRelay>()
    /** The relays' clock, set by [Cluster]; null: no created_at check. */
    var relayNow: (() -> Long)? = null
    /** Every filter asked, in order. */
    val asked = ArrayList<Filter>()

    fun relay(url: String): FakeRelay = relays.getOrPut(url) { FakeRelay() }

    /** Runs once, before the next query is answered: a test changes the phone while a flow waits for the network. */
    @Volatile var beforeQuery: (suspend () -> Unit)? = null

    /** When set, the next publish is stored and then the call throws: the relay has it, the phone does not know. */
    @Volatile var crashAfterPublish = false

    fun healthy() {
        relays.values.forEach { it.silent = false; it.refuse = false; it.withhold = false; it.dropQueries = false; it.oldVersions = false }
        crashAfterPublish = false
    }

    /** When set, publish and query go to it (real sockets) and the in-memory relays are not used. */
    @Volatile var through: RelayPort? = null

    override suspend fun publish(urls: List<String>, event: NostrEvent): Map<String, PublishResult> {
        through?.let { return it.publish(urls, event) }
        val res = urls.associateWith { relay(it).publish(event, relayNow?.invoke()) }
        if (crashAfterPublish) { crashAfterPublish = false; throw Crash("after publish") }
        return res
    }

    override suspend fun query(urls: List<String>, filter: Filter): Map<String, QueryResult> {
        through?.let { return it.query(urls, filter) }
        asked += filter
        beforeQuery?.let { beforeQuery = null; it() }
        return urls.associateWith { relay(it).query(filter, rnd) }
    }
}

/** One phone: its own in-memory database, key file and sync engine. */
class Phone(val kp: KeyPair, val secret: ByteArray, val dir: File, context: Context, relays: RelayPort, clock: () -> Long, rnd: java.security.SecureRandom) {
    val hex = Hex.encode(kp.publicKey)
    val db: AppDatabase = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
    val store = ListStore(db)
    val keys = KeyFile.inDirectory(dir)
    /** Tests set this to throw at a named write. */
    @Volatile var hook: (String) -> Unit = {}
    val sync = Sync(store, keys, relays, clock, rnd) { hook(it) }
}

/**
 * A creator and two members on one list at epoch 0. The creator's state holds the two add records; every phone
 * starts with that state and the epoch-0 key, as a Welcome would give it. Invented data only.
 */
class Cluster(root: File, context: Context, val relays: FakeRelays, private val seed: Long, val clock: () -> Long) {
    val rnd = java.security.SecureRandom.getInstance("SHA1PRNG").apply { setSeed(seed) }
    val creatorBytes = secretOf(1)
    val creator = keyOf(creatorBytes)
    val nonce = Fixture.nonce(9)
    val listId16: ByteArray = Fixture.listId(creator, nonce)
    val listId: String = Derive.listIdToken(listId16)
    val k0 = ByteArray(32) { (it * 7 + seed.toInt()).toByte() }
    val hosts = listOf("relay-a.example", "relay-b.example", "relay-c.example")
    val urls = hosts.map { "wss://$it/" }
    val phones: List<Phone>
    val adds: List<AddRecord>

    init {
        relays.relayNow = clock
        val built = ArrayList<Phone>()
        val addList = ArrayList<AddRecord>()
        for (n in 1..3) {
            val bytes = secretOf(n)
            val kp = keyOf(bytes)
            built += Phone(kp, bytes, File(root, "p$n").apply { mkdirs() }, context, relays, clock, rnd)
        }
        phones = built
        for (n in 1..2) {
            val inv = Fixture.inv(n)
            val sig = Hex.encode(Derive.addSignature(creator.secret, listId16, 0, phones[n].kp.publicKey, inv, "Member$n", rnd))
            addList += AddRecord(phones[n].hex, "Member$n", Hex.encode(creator.publicKey), sig, inv)
        }
        adds = addList
    }

    private fun initialState(): ListState = Fixture.state(listId16, creator, hi = 5, relays = hosts.toSet())
        .copy(adds = adds.toSet())

    /** Makes every phone hold the same epoch-0 list, as the Welcome would. */
    fun setUp() = kotlinx.coroutines.runBlocking {
        phones.forEach { p ->
            p.store.createList(initialState(), LocalList(
                listId = listId, creatorPub = Hex.encode(creator.publicKey), nonce = Base64Text.encodeUrl(nonce),
                ownMemberPub = p.hex, epoch = 0, state = LocalState.NORMAL,
            ))
            p.keys.update { KeyData(mapOf(listId to ListKeys(p.secret, 0, mapOf(0L to k0))), null, emptyMap()) }
        }
    }

    val creatorPhone: Phone get() = phones[0]

    /**
     * The creator starts epoch 1 with [members] (phone indexes) as the new roster: key file first, then the bundle
     * is saved as the creator's pending bundle. Nothing is published here; the next round does that.
     */
    fun keyFor(epoch: Long): ByteArray = ByteArray(32) { (it * 11 + 3 * epoch).toByte() }

    fun rotate(epoch: Long = 1, members: List<Int> = listOf(0, 1, 2), newKey: ByteArray = keyFor(epoch)) = kotlinx.coroutines.runBlocking {
        val c = creatorPhone
        c.keys.update { d ->
            val l = d.lists[listId]!!
            d.copy(lists = d.lists + (listId to ListKeys(l.member, epoch, l.keys + (epoch to newKey))))
        }
        val roster = members.map { i ->
            app.grocerylist.messages.Roster.Member(phones[i].hex, if (i == 0) null else "Member$i", if (i == 0) null else c.hex)
        }
        val ev = app.grocerylist.messages.Bundle.make(creator, listId16, epoch, newKey, roster, clock() + 10 * epoch, rnd)
        c.store.changeLocal(listId) { it.copy(pendingBundle = Nostr.toJson(ev)) }
    }

    /** Clears every phone's database and key file, for the next run of a loop. */
    fun reset() {
        phones.forEach { p -> p.db.clearAllTables() }
        relays.relays.clear()
    }

    fun secretOf(n: Int): ByteArray = ByteArray(32) { ((n * 97 + it * 13 + 5) and 0xff).toByte() }.also { it[0] = 0 }
    fun keyOf(bytes: ByteArray): KeyPair {
        val sk = SecretKey.fromBytes(bytes)!!
        return KeyPair(sk, Schnorr.publicKey(sk))
    }


    companion object {
        fun ctx(): Context = ApplicationProvider.getApplicationContext()
    }
}

class Crash(what: String) : RuntimeException(what)

/** A state as ListCodec writes it; equal bytes mean equal states. */
fun Phone.stateBytes(listId: String): ByteArray = app.grocerylist.shared.ListCodec.encode(runBlockingState(listId))

private fun Phone.runBlockingState(listId: String): ListState = kotlinx.coroutines.runBlocking { store.read(listId)!! }

/** An unshared list made by hand, as the app's Lists.create does it: key first, then the rows. Returns the list id. */
fun Phone.createLocalList(name: String, rnd: java.security.SecureRandom): String = kotlinx.coroutines.runBlocking {
    val nonce = ByteArray(16).also(rnd::nextBytes)
    val token = Derive.listIdToken(Derive.listId(kp.publicKey, nonce))
    keys.update { d -> d.copy(lists = d.lists + (token to ListKeys(secret, 0, mapOf(0L to ByteArray(32).also(rnd::nextBytes))))) }
    val empty = ListState(
        id = token, hi = 0,
        name = app.grocerylist.shared.Field(app.grocerylist.shared.Stamp(0, hex), ""),
        creatorName = app.grocerylist.shared.Field(app.grocerylist.shared.Stamp(0, hex), null),
        categories = emptyMap(), items = emptyMap(), deletedItems = emptySet(), adds = emptySet(),
        invitations = emptyMap(), relays = emptySet(),
    )
    val named = (app.grocerylist.shared.renameList(empty, hex, name) as app.grocerylist.shared.Outcome.Done).state
    store.createList(named, LocalList(token, hex, Base64Text.encodeUrl(nonce), hex, 0, LocalState.NORMAL))
    token
}
