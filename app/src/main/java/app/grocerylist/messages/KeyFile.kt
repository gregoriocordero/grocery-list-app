package app.grocerylist.messages

import android.util.AtomicFile
import app.grocerylist.crypto.Base64Text
import app.grocerylist.crypto.Hex
import app.grocerylist.crypto.SecretKey
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.nio.charset.StandardCharsets.UTF_8

/** Per list: the member secret, the list keys by epoch (the current one, and a drawn one not yet published). */
class ListKeys(val member: ByteArray, val current: Long, val keys: Map<Long, ByteArray>) {
    override fun toString(): String = "ListKeys(redacted)"
}

/** One list of an open confirmation: what the old phone sent, and whether its rows are in the database ([stored]). */
class Received(val entry: Move.Entry, val stored: Boolean) {
    override fun toString(): String = "Received(redacted)"
}

/**
 * A move in progress (B4). New phone: the one-time secret E, then the confirmation until it is sent. Old phone: [Out]
 * while the lists are locked for the move, and [Retired] after a cancel or a finish, until the move events on the relays
 * are replaced by empty ones. [Out.signers] are the throwaway secrets of the move events (one per event, B4.2);
 * [Out.relays] are the relays the events went to; [Out.hosts] are the two hosts of the new phone's QR code.
 */
sealed interface MoveSlot {
    class Ephemeral(val secret: ByteArray) : MoveSlot { override fun toString(): String = "Ephemeral(redacted)" }
    /**
     * The confirmation is open (B4.4): [ack] is sent for every list in [lists] until a relay takes it. It holds the whole move
     * (the old phone's member key, the list key, the creator and the nonce of each list, read from the relays named in
     * [relays]), so that the next start can store the rows and send the confirmation without the typed code. A list leaves
     * [lists] when its rows are stored and its acknowledgement is accepted; the slot goes with the last one.
     */
    class Ack(val ack: ByteArray, val relays: List<String> = emptyList(), val lists: Map<String, Received> = emptyMap()) : MoveSlot {
        override fun toString(): String = "Ack(redacted)"
    }
    class Out(val ephemeralPub: ByteArray, val hosts: List<String>, val relays: List<String>, val signers: List<ByteArray>) : MoveSlot {
        override fun toString(): String = "Out(redacted)"
    }
    class Retired(val ephemeralPub: ByteArray, val relays: List<String>, val signers: List<ByteArray>) : MoveSlot {
        override fun toString(): String = "Retired(redacted)"
    }
}

/**
 * A join this phone started and the Welcome has not come yet (B2.2, B2.3): the invitation link's data, the member key
 * made for it, the name, the time of the request and the signed request event (JSON), so that a retry sends the same bytes.
 */
class PendingJoin(
    val joinKey: ByteArray,
    val expiry: Long,
    val hosts: List<String>,
    val member: ByteArray,
    val name: String,
    val requestedAt: Long,
    val request: String,
) {
    override fun toString(): String = "PendingJoin(redacted)"
}

/**
 * Everything this phone keeps secret. Keys by list token (22 characters). [joins]: pending joins by list token.
 * Change it with `copy`, so that a change of one part never drops another.
 */
data class KeyData(val lists: Map<String, ListKeys>, val move: MoveSlot?, val joins: Map<String, PendingJoin>) {
    override fun toString(): String = "KeyData(redacted)"
    companion object {
        val EMPTY = KeyData(emptyMap(), null, emptyMap())
    }
}

/**
 * The key file (B1, B4.4): one JSON document in noBackupFilesDir, written with android.util.AtomicFile, so one write
 * changes everything or nothing. A missing or damaged file is reported, never replaced by an empty one.
 * [read] returns null when there is no file; [write] replaces the file atomically. Reads and writes share one lock.
 */
class KeyFile(private val read: () -> ByteArray?, private val write: (ByteArray) -> Unit) {
    sealed interface Load {
        data class Ok(val data: KeyData) : Load
        data object Missing : Load
        data class Damaged(val reason: String) : Load
    }

    sealed interface Outcome {
        data class Written(val data: KeyData) : Outcome
        /** Nothing was written: the file is damaged and stays as it is. */
        data class Damaged(val reason: String) : Outcome
        /** Nothing was written: the old file is still the file. */
        data object IoFailed : Outcome
    }

    fun load(): Load = synchronized(LOCK) { loadLocked() }

    /** Drops the keys of [token] older than [epoch]; the file no longer holds them. Called by the sync engine. */
    fun dropEpochsBefore(token: String, epoch: Long): Outcome = update { d ->
        val l = d.lists[token] ?: return@update d
        require(l.current >= epoch) { "the current epoch stays" }
        d.copy(lists = d.lists + (token to ListKeys(l.member, l.current, l.keys.filterKeys { it >= epoch })))
    }

    /** Removes the list [token] and all its keys from the file. */
    fun remove(token: String): Outcome = update { d -> d.copy(lists = d.lists - token) }

    /** Reads the file, applies [change], and writes the result in one step. */
    fun update(change: (KeyData) -> KeyData): Outcome = synchronized(LOCK) {
        val current = when (val l = loadLocked()) {
            is Load.Ok -> l.data
            Load.Missing -> KeyData.EMPTY
            is Load.Damaged -> return Outcome.Damaged(l.reason)
        }
        val next = change(current)
        try {
            write(encode(next))
            Outcome.Written(next)
        } catch (e: IOException) {
            Outcome.IoFailed
        }
    }

    private fun loadLocked(): Load {
        val bytes = try {
            read() ?: return Load.Missing
        } catch (e: IOException) {
            return Load.Damaged("unreadable")
        }
        return when (val d = decode(bytes)) {
            is Parsed.Ok -> Load.Ok(d.data)
            is Parsed.Bad -> Load.Damaged(d.reason)
        }
    }

    companion object {
        private val LOCK = Any()
        const val FILE_NAME = "keys.json"
        private const val VERSION = 1

        /** The key file in [dir] (the app passes noBackupFilesDir), with the platform's AtomicFile. */
        fun inDirectory(dir: File): KeyFile {
            val atomic = AtomicFile(File(dir, FILE_NAME))
            return KeyFile(
                read = {
                    try {
                        atomic.readFully()
                    } catch (e: FileNotFoundException) {
                        null
                    }
                },
                write = { bytes ->
                    val out = atomic.startWrite()
                    try {
                        out.write(bytes)
                        atomic.finishWrite(out)
                    } catch (e: IOException) {
                        atomic.failWrite(out)
                        throw e
                    }
                },
            )
        }

        /** Canonical text: keys in a fixed order, no spaces. Public so that tests can check the bytes. */
        fun encode(data: KeyData): ByteArray {
            val lists = data.lists.keys.sorted().joinToString(",") { token ->
                val l = data.lists.getValue(token)
                val keys = l.keys.keys.sorted().joinToString(",") { "\"${it}\":\"${Hex.encode(l.keys.getValue(it))}\"" }
                "\"$token\":{\"member\":\"${Hex.encode(l.member)}\",\"current\":${l.current},\"keys\":{$keys}}"
            }
            val move = when (val m = data.move) {
                null -> "null"
                is MoveSlot.Ephemeral -> "{\"ephemeral\":\"${Hex.encode(m.secret)}\"}"
                is MoveSlot.Ack -> {
                    val lists = m.lists.keys.sorted().joinToString(",") { token ->
                        val r = m.lists.getValue(token)
                        val e = r.entry
                        "\"$token\":{\"member\":\"${Hex.encode(e.member.bytes())}\",\"key\":\"${Hex.encode(e.key)}\",\"epoch\":${e.epoch}," +
                            "\"creator\":\"${Hex.encode(e.creatorPub)}\",\"nonce\":\"${Hex.encode(e.nonce16)}\",\"stored\":${r.stored}}"
                    }
                    "{\"ack\":\"${Hex.encode(m.ack)}\",\"relays\":${m.relays.joinToString(",", "[", "]") { "\"$it\"" }},\"lists\":{$lists}}"
                }
                is MoveSlot.Out -> "{\"out\":${slotBody(m.ephemeralPub, m.hosts, m.relays, m.signers)}}"
                is MoveSlot.Retired -> "{\"retired\":${slotBody(m.ephemeralPub, null, m.relays, m.signers)}}"
            }
            val joins = data.joins.keys.sorted().joinToString(",") { token ->
                val j = data.joins.getValue(token)
                val hosts = j.hosts.joinToString(",") { "\"$it\"" }
                "\"$token\":{\"key\":\"${Hex.encode(j.joinKey)}\",\"expiry\":${j.expiry},\"hosts\":[$hosts]," +
                    "\"member\":\"${Hex.encode(j.member)}\",\"name\":\"${Base64Text.encode(j.name.toByteArray(UTF_8))}\"," +
                    "\"at\":${j.requestedAt},\"request\":\"${Base64Text.encode(j.request.toByteArray(UTF_8))}\"}"
            }
            return "{\"v\":$VERSION,\"lists\":{$lists},\"move\":$move,\"joins\":{$joins}}".toByteArray(UTF_8)
        }

        /** The body of an Out or Retired slot; hosts are relay host names (checked by the move code), so no escaping. */
        private fun slotBody(e: ByteArray, hosts: List<String>?, relays: List<String>, signers: List<ByteArray>): String {
            fun list(xs: List<String>) = xs.joinToString(",", "[", "]") { "\"$it\"" }
            val parts = ArrayList<String>()
            parts += "\"e\":\"${Hex.encode(e)}\""
            if (hosts != null) parts += "\"hosts\":${list(hosts)}"
            parts += "\"relays\":${list(relays)}"
            parts += "\"signers\":${signers.joinToString(",", "[", "]") { "\"${Hex.encode(it)}\"" }}"
            return parts.joinToString(",", "{", "}")
        }

        private fun slotOf(m: JSONObject): MoveSlot? = when {
            Wire.exactKeys(m, setOf("ephemeral")) -> MoveSlot.Ephemeral(Wire.key(m, "ephemeral") ?: return null)
            Wire.exactKeys(m, setOf("ack", "relays", "lists")) -> {
                val lo = m.opt("lists") as? JSONObject ?: return null
                val lists = HashMap<String, Received>()
                for (token in lo.keys()) {
                    val listId16 = Wire.token16(token) ?: return null
                    val o = lo.opt(token) as? JSONObject ?: return null
                    if (!Wire.exactKeys(o, setOf("member", "key", "epoch", "creator", "nonce", "stored"))) return null
                    val member = SecretKey.fromBytes(Wire.key(o, "member") ?: return null) ?: return null
                    val epoch = Wire.number(o, "epoch") ?: return null
                    val entry = Move.Entry(listId16, member, Wire.key(o, "key") ?: return null, epoch,
                        Wire.key(o, "creator") ?: return null, Wire.hex(o.opt("nonce"), 32) ?: return null)
                    lists[token] = Received(entry, o.opt("stored") as? Boolean ?: return null)
                }
                MoveSlot.Ack(Wire.hex(m.opt("ack"), 16) ?: return null, strings(m, "relays") ?: return null, lists)
            }
            Wire.exactKeys(m, setOf("out")) -> {
                val o = m.opt("out") as? JSONObject ?: return null
                if (!Wire.exactKeys(o, setOf("e", "hosts", "relays", "signers"))) return null
                MoveSlot.Out(Wire.key(o, "e") ?: return null, strings(o, "hosts") ?: return null,
                    strings(o, "relays") ?: return null, secrets(o) ?: return null)
            }
            Wire.exactKeys(m, setOf("retired")) -> {
                val o = m.opt("retired") as? JSONObject ?: return null
                if (!Wire.exactKeys(o, setOf("e", "relays", "signers"))) return null
                MoveSlot.Retired(Wire.key(o, "e") ?: return null, strings(o, "relays") ?: return null, secrets(o) ?: return null)
            }
            else -> null
        }

        private fun strings(o: JSONObject, name: String): List<String>? = Wire.array(o, name)?.let { Wire.strings(it) }

        private fun secrets(o: JSONObject): List<ByteArray>? {
            val a = Wire.array(o, "signers") ?: return null
            if (a.length() == 0) return null
            return (0 until a.length()).map { i -> Wire.hex(a.opt(i), 64)?.takeIf { SecretKey.fromBytes(it) != null } ?: return null }
        }

        private sealed interface Parsed {
            class Ok(val data: KeyData) : Parsed
            class Bad(val reason: String) : Parsed
        }

        private fun decode(bytes: ByteArray): Parsed {
            val data = try {
                parse(String(bytes, UTF_8))
            } catch (e: Exception) {
                null
            } ?: return Parsed.Bad("wrong content")
            if (!encode(data).contentEquals(bytes)) return Parsed.Bad("not canonical")
            return Parsed.Ok(data)
        }

        private fun parse(text: String): KeyData? {
            val root = Wire.parse(text, setOf("v", "lists", "move", "joins")) ?: return null
            if (root.opt("v") != VERSION) return null
            val lists = root.opt("lists") as? JSONObject ?: return null
            val out = HashMap<String, ListKeys>()
            for (token in lists.keys()) {
                if (Wire.token16(token) == null) return null
                val o = lists.opt(token) as? JSONObject ?: return null
                if (!Wire.exactKeys(o, setOf("member", "current", "keys"))) return null
                val member = Wire.key(o, "member") ?: return null
                if (SecretKey.fromBytes(member) == null) return null
                val current = Wire.number(o, "current") ?: return null
                val keyMap = o.opt("keys") as? JSONObject ?: return null
                val keys = HashMap<Long, ByteArray>()
                for (k in keyMap.keys()) {
                    val epoch = k.toLongOrNull()?.takeIf { it.toString() == k && it in 0..Limits.MAX_INTEGER } ?: return null
                    keys[epoch] = Wire.key(keyMap, k) ?: return null
                }
                if (!keys.containsKey(current)) return null
                out[token] = ListKeys(member, current, keys)
            }
            val move = when (val m = root.opt("move")) {
                JSONObject.NULL -> null
                is JSONObject -> slotOf(m) ?: return null
                else -> return null
            }
            val joinsObj = root.opt("joins") as? JSONObject ?: return null
            val joins = HashMap<String, PendingJoin>()
            for (token in joinsObj.keys()) {
                if (Wire.token16(token) == null) return null
                val o = joinsObj.opt(token) as? JSONObject ?: return null
                if (!Wire.exactKeys(o, setOf("key", "expiry", "hosts", "member", "name", "at", "request"))) return null
                val member = Wire.key(o, "member") ?: return null
                if (SecretKey.fromBytes(member) == null) return null
                val hosts = Wire.array(o, "hosts")?.let { Wire.strings(it) } ?: return null
                joins[token] = PendingJoin(
                    joinKey = Wire.hex(o.opt("key"), 32) ?: return null,
                    expiry = Wire.number(o, "expiry") ?: return null,
                    hosts = hosts,
                    member = member,
                    name = String(Base64Text.decode(Wire.text(o, "name") ?: return null) ?: return null, UTF_8),
                    requestedAt = Wire.number(o, "at") ?: return null,
                    request = String(Base64Text.decode(Wire.text(o, "request") ?: return null) ?: return null, UTF_8),
                )
            }
            return KeyData(out, move, joins)
        }
    }
}
