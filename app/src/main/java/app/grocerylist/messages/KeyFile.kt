package app.grocerylist.messages

import android.util.AtomicFile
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

/** A move in progress: the new phone's ephemeral secret, or the old phone's waiting ack (8 bytes). */
sealed interface MoveSlot {
    class Ephemeral(val secret: ByteArray) : MoveSlot { override fun toString(): String = "Ephemeral(redacted)" }
    class Ack(val ack: ByteArray) : MoveSlot { override fun toString(): String = "Ack(redacted)" }
}

/** Everything this phone keeps secret. Keys by list token (22 characters). */
class KeyData(val lists: Map<String, ListKeys>, val move: MoveSlot?) {
    override fun toString(): String = "KeyData(redacted)"
    companion object {
        val EMPTY = KeyData(emptyMap(), null)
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
        KeyData(d.lists + (token to ListKeys(l.member, l.current, l.keys.filterKeys { it >= epoch })), d.move)
    }

    /** Removes the list [token] and all its keys from the file. */
    fun remove(token: String): Outcome = update { d -> KeyData(d.lists - token, d.move) }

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
                is MoveSlot.Ack -> "{\"ack\":\"${Hex.encode(m.ack)}\"}"
            }
            return "{\"v\":$VERSION,\"lists\":{$lists},\"move\":$move}".toByteArray(UTF_8)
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
            val root = Wire.parse(text, setOf("v", "lists", "move")) ?: return null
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
                is JSONObject -> when {
                    Wire.exactKeys(m, setOf("ephemeral")) -> MoveSlot.Ephemeral(Wire.key(m, "ephemeral") ?: return null)
                    Wire.exactKeys(m, setOf("ack")) -> MoveSlot.Ack(Wire.hex(m.opt("ack"), 16) ?: return null)
                    else -> return null
                }
                else -> return null
            }
            return KeyData(out, move)
        }
    }
}
