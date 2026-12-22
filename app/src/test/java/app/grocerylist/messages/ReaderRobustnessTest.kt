package app.grocerylist.messages

import app.grocerylist.crypto.Aead
import app.grocerylist.crypto.Base64Text
import app.grocerylist.crypto.Derive
import app.grocerylist.crypto.GROCERY_KIND
import app.grocerylist.crypto.Nip44
import app.grocerylist.crypto.Nostr
import app.grocerylist.crypto.NostrEvent
import app.grocerylist.shared.ListCodec
import app.grocerylist.shared.safeText
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.nio.charset.StandardCharsets.UTF_8
import java.util.Random

/** Every reader takes strangers' text: deep nesting, wrong types and random damage end in a refusal, never an exception. */
@RunWith(RobolectricTestRunner::class)
class ReaderRobustnessTest {
    private val alice = Fixture.key(1)
    private val bob = Fixture.key(2)
    private val eph = Fixture.key(60)
    private val nonce = ByteArray(16) { 7 }
    private val listId = Fixture.listId(alice, nonce)
    private val j = Fixture.joinKey(9)
    private val k0 = ByteArray(32) { 11 }
    private val k1 = ByteArray(32) { 12 }
    private val relays = listOf("nos.lol", "relay.damus.io")
    private val roster = setOf(Fixture.hex(alice), Fixture.hex(bob))
    private val pool = "{}[]\",:0123456789-+.eEtrufalsn\\ \u0000\uD800\u00e9\uD83D\uDE00"

    // ---- readers, each from text a stranger could send

    private fun welcome(plain: String) = Welcome.open(Welcome.forge(alice, bob.publicKey, j, plain, Fixture.NOW, Fixture.rnd()), j, listId, bob)

    private fun joinRequest(plain: String): JoinRequest.Opened {
        val content = Base64Text.encode(Aead.seal(JoinRequest.contentKey(j), Aead.aad(listId, 0, "join"), plain.toByteArray(UTF_8), Fixture.rnd()))
        return JoinRequest.open(signed(bob, listOf(listOf("d", Derive.dJoinRequest(j))), content), listId, j)
    }

    // Nostr.sign refuses lone surrogates: a mutated text is sent with them as U+FFFD, the way a relay would deliver it
    private fun bundle(content: String) = Bundle.open(
        signed(alice, listOf(listOf("d", Derive.dBundle(listId))), safeText(content)), Fixture.hex(alice), listId, 0, bob,
    )

    /** A bundle for epoch 1 whose roster is [rosterText], encrypted under K1. */
    private fun rosterOf(rosterText: String): Bundle.RosterRead {
        val blob = Aead.seal(k1, Aead.aad(listId, 1, "roster"), rosterText.toByteArray(UTF_8), Fixture.rnd())
        val content = JSONObject().put("v", 1).put("epoch", 1).put("roster", Base64Text.encode(blob))
            .put("wraps", JSONArray()).put("cancelled", JSONArray()).toString()
        val event = signed(alice, listOf(listOf("d", Derive.dBundle(listId))), content)
        return Bundle.rosterWithKey(event, Fixture.hex(alice), listId, 1, k1)
    }

    private fun stateBody(body: ByteArray): StateMessage.Opened {
        val content = Base64Text.encode(Aead.seal(k0, Aead.aad(listId, 0, "state"), StateMessage.gzip(body), Fixture.rnd()))
        return StateMessage.open(signed(bob, listOf(listOf("d", Derive.dState(k0))), content), roster, listId, 0, k0)
    }

    private fun move(plain: String): Move.Opened {
        val conv = Nip44.conversationKey(bob.secret, eph.publicKey)!!
        // an empty text cannot be encrypted: it is sent as one space, which is still refused by the reader
        val raw = plain.toByteArray(UTF_8)
        val bytes = if (raw.isEmpty()) byteArrayOf(32) else raw
        val event = signed(bob, listOf(listOf("d", Derive.dMove(eph.publicKey))), Nip44.encrypt(bytes, conv, Fixture.rnd()))
        return Move.open(listOf(event), eph.secret, eph.publicKey, "AAAAAAAAAAAAAAAA")
    }

    private fun keyFile(text: String) = KeyFile({ text.toByteArray(UTF_8) }, {}).load()

    private fun signed(author: app.grocerylist.crypto.KeyPair, tags: List<List<String>>, content: String): NostrEvent =
        Nostr.sign(author.secret, Fixture.NOW, GROCERY_KIND, tags, content, Fixture.rnd())

    // ---- valid messages, to vary

    private fun welcomePlain(): String {
        val conv = Nip44.conversationKey(alice.secret, bob.publicKey)!!
        val made = Welcome.approve(alice, bob.publicKey, "Bob", j, Fixture.inv(1), listId, 0, k0, alice.publicKey, nonce,
            Roster.compute(listId, 0, Fixture.hex(alice), "Ana", null, emptyList()), null, relays, Fixture.NOW, Fixture.rnd()) as Welcome.Made.Ok
        return String(Nip44.decrypt(made.event.content, conv)!!, UTF_8)
    }

    private fun joinPlain() = JSONObject().put("name", "Bob").put("b", Fixture.hex(bob)).toString()

    private fun bundleContent(): String = Bundle.make(alice, listId, 1, k1,
        listOf(Roster.Member(Fixture.hex(alice), "Ana", null), Roster.Member(Fixture.hex(bob), "Bob", Fixture.hex(alice))),
        listOf(Fixture.inv(1)), Fixture.NOW, Fixture.rnd()).content

    private fun rosterPlain(): String = JSONArray(listOf(
        JSONArray(listOf(Fixture.hex(alice), "Ana", JSONObject.NULL)),
        JSONArray(listOf(Fixture.hex(bob), "Bob", Fixture.hex(alice))),
    )).toString()

    private fun movePlain(): String = JSONObject().put("purpose", "move").put("part", 1).put("parts", 1)
        .put("relays", JSONArray(relays)).put("lists", JSONArray()).toString()

    private fun keyFileText(): String = String(
        KeyFile.encode(KeyData(mapOf(Derive.listIdToken(listId) to ListKeys(bob.secret.bytes(), 1, mapOf(0L to k0, 1L to k1))), null, emptyMap())), UTF_8,
    )

    private val linkText = InviteLink.make(listId, j, 2_000_000_000L, listOf("nos.lol"))

    // ---- wrong types and missing fields at every place of a valid message

    private fun paths(node: Any?, prefix: List<Any>, out: MutableList<List<Any>>) {
        when (node) {
            is JSONObject -> {
                val keys = node.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    out.add(prefix + k)
                    paths(node.opt(k), prefix + k, out)
                }
            }
            is JSONArray -> for (i in 0 until node.length()) {
                out.add(prefix + i)
                paths(node.opt(i), prefix + i, out)
            }
        }
    }

    private fun parentOf(root: Any, path: List<Any>): Any {
        var node: Any = root
        for (p in path.dropLast(1)) node = if (p is String) (node as JSONObject).get(p) else (node as JSONArray).get(p as Int)
        return node
    }

    /** Every valid text with one place replaced by a wrong value, or removed. */
    private fun variants(json: String): List<String> {
        val where = ArrayList<List<Any>>()
        paths(JSONTokener(json).nextValue(), emptyList(), where)
        val wrong = { listOf<Any>(1, -1, 1.5, 9007199254740993L, "x", true, JSONObject.NULL, JSONArray(), JSONObject(), JSONArray(listOf(1))) }
        val out = ArrayList<String>()
        for (p in where) {
            for (v in wrong()) {
                val root = JSONTokener(json).nextValue()
                val parent = parentOf(root, p)
                val last = p.last()
                if (last is String) (parent as JSONObject).put(last, v) else (parent as JSONArray).put(last as Int, v)
                out.add(root.toString())
            }
            val root = JSONTokener(json).nextValue()
            val parent = parentOf(root, p)
            if (parent is JSONObject) parent.remove(p.last() as String) else (parent as JSONArray).remove(p.last() as Int)
            out.add(root.toString())
        }
        return out
    }

    private fun mutate(s: String, r: Random): String {
        var t = s
        repeat(1 + r.nextInt(3)) {
            val pos = if (t.isEmpty()) 0 else r.nextInt(t.length + 1)
            t = when (r.nextInt(12)) {
                0 -> if (t.isEmpty()) t else t.substring(0, pos.coerceAtMost(t.length - 1)) + pool[r.nextInt(pool.length)] + t.substring((pos + 1).coerceAtMost(t.length))
                1 -> t.substring(0, pos) + pool[r.nextInt(pool.length)] + t.substring(pos)
                2 -> if (t.isEmpty()) t else t.substring(0, pos.coerceAtMost(t.length - 1)) + t.substring((pos + 1).coerceAtMost(t.length))
                3 -> t.replaceFirst(Regex("\\d+"), "9007199254740993")
                4 -> t.replaceFirst(Regex("\\d+"), "1e400")
                5 -> t.replaceFirst(Regex("\\d+"), "-" + r.nextInt(100))
                6 -> t.replaceFirst(Regex("\\d+"), "99999999999999999999999999")
                7 -> t.substring(0, pos) + "[".repeat(1 + r.nextInt(40)) + t.substring(pos)
                8 -> t.substring(0, pos) + "{\"a\":".repeat(1 + r.nextInt(12)) + "1" + "}".repeat(1 + r.nextInt(12)) + t.substring(pos)
                9 -> t.substring(0, pos) + "\"\"" + t.substring(pos)
                10 -> t.substring(0, pos)
                else -> t.substring(0, pos) + t.substring(pos).let { if (it.isEmpty()) it else it.substring(0, r.nextInt(it.length)) }
            }
        }
        return t
    }

    /** Runs [read] on [text]; returns the exception it threw, or null. */
    private fun thrown(read: () -> Any?): Throwable? = try {
        read()
        null
    } catch (e: Throwable) {
        e
    }

    // ---- tests

    @Test
    fun tenThousandLevelsAreRefusedByEveryReader() {
        val deep = "{\"a\":".repeat(10_000) + "1" + "}".repeat(10_000)
        val deepArray = "[".repeat(10_000) + "]".repeat(10_000)
        for (text in listOf(deep, deepArray)) {
            assertTrue("welcome", welcome(text) is Welcome.Opened.Ignored)
            assertTrue("join request", joinRequest(text) is JoinRequest.Opened.Ignored)
            assertTrue("bundle", bundle(text) is Bundle.Opened.Ignored)
            assertTrue("bundle roster", rosterOf(text) is Bundle.RosterRead.Ignored)
            assertTrue("state", stateBody(byteArrayOf(0) + text.toByteArray(UTF_8)) is StateMessage.Opened.Ignored)
            assertTrue("state event json", StateMessage.openJson(text, roster, listId, 0, k0) is StateMessage.Opened.Ignored)
            assertTrue("move", move(text) is Move.Opened.Ignored)
            assertTrue("key file", keyFile(text) is KeyFile.Load.Damaged)
            assertTrue("invite link", InviteLink.parse(InviteLink.PREFIX + text, 0) is LinkResult.Broken)
        }
    }

    @Test
    fun wrongTypeAtEveryPlaceNeverThrows() {
        val failures = ArrayList<String>()
        fun check(label: String, texts: List<String>, read: (String) -> Any?) {
            for (t in texts) thrown { read(t) }?.let { failures.add("$label: ${it.javaClass.name}") }
        }
        check("welcome", variants(welcomePlain())) { welcome(it) }
        check("join", variants(joinPlain())) { joinRequest(it) }
        check("bundle", variants(bundleContent())) { bundle(it) }
        check("roster", variants(rosterPlain())) { rosterOf(it) }
        check("move", variants(movePlain())) { move(it) }
        check("key file", variants(keyFileText())) { keyFile(it) }
        assertEquals("exceptions: $failures", emptyList<String>(), failures)
    }

    @Test
    fun fiveHundredSeededMutationsNeverThrow() {
        val r = Random(20261221L)
        val failures = ArrayList<String>()
        val welcomeBase = welcomePlain()
        val bundleBase = bundleContent()
        val rosterBase = rosterPlain()
        val moveBase = movePlain()
        val keyBase = keyFileText()
        val stateBase = String(ListCodec.encode(Fixture.state(listId, alice)), UTF_8)
        repeat(500) {
            val cases = listOf<Pair<String, () -> Any?>>(
                "welcome" to { welcome(mutate(welcomeBase, r)) },
                "join" to { joinRequest(mutate(joinPlain(), r)) },
                "bundle" to { bundle(mutate(bundleBase, r)) },
                "roster" to { rosterOf(mutate(rosterBase, r)) },
                "state" to { stateBody(byteArrayOf(0) + mutate(stateBase, r).toByteArray(UTF_8)) },
                "move" to { move(mutate(moveBase, r)) },
                "key file" to { keyFile(mutate(keyBase, r)) },
                "link" to { InviteLink.parse(mutate(linkText, r), 0) },
            )
            for ((label, read) in cases) thrown(read)?.let { failures.add("$label: ${it.javaClass.name}") }
        }
        assertEquals("exceptions: $failures", emptyList<String>(), failures)
    }
}
