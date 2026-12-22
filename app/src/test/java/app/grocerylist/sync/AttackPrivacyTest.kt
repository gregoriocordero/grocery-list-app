package app.grocerylist.sync

import app.grocerylist.crypto.Hex
import app.grocerylist.messages.Bundle
import app.grocerylist.messages.Roster
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.random.Random

/** What a reader of the relay learns, with no link and no key. */
@RunWith(RobolectricTestRunner::class)
class AttackPrivacyTest {
    @get:Rule val tmp = TemporaryFolder()

    /** Pinned: the bundle's epoch, wrap count and author are plain JSON. Only a link holder can see when the key last changed. */
    @Test
    fun theBundleShowsEpochAndMemberCountToAnyReaderOfTheRelay() {
        val c = Cluster(tmp.root, Cluster.ctx(), FakeRelays(Random(501)), 501) { ATTACK_NOW }
        val members = c.phones.mapIndexed { i, p -> Roster.Member(p.hex, if (i == 0) null else "Member$i", if (i == 0) null else Hex.encode(c.creator.publicKey)) }
        val ev = Bundle.make(c.creator, c.listId16, 7, ByteArray(32) { 9 }, members, ATTACK_NOW, c.rnd)
        val body = JSONObject(ev.content) // no key, no list id
        assertEquals(7, body.getInt("epoch"))
        assertEquals(3, body.getJSONArray("wraps").length())
        assertEquals(Hex.encode(c.creator.publicKey), ev.pubkey)
        assertFalse("names are not in the clear", ev.content.contains("Member1"))
    }
}
