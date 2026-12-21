package app.grocerylist.crypto

import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** B1a values against gen_grocery.py, a separate Python implementation (hashlib, own BIP-340 checked on the official vectors). */
@RunWith(RobolectricTestRunner::class)
class DeriveTest {
    private fun hex(s: String): ByteArray = Hex.decode(s)!!

    @Test fun derivedValuesMatchIndependentPython() {
        val cases = JSONObject(Vectors.text("grocery-vectors.json")).getJSONArray("cases")
        assertEquals(2, cases.length())
        for (i in 0 until cases.length()) {
            val c = cases.getJSONObject(i)
            val creator = hex(c.getString("creatorPub"))
            val lid = Derive.listId(creator, hex(c.getString("listNonce")))
            assertEquals("listId $i", c.getString("listId16"), Hex.encode(lid))
            assertEquals("token $i", c.getString("listIdToken"), Derive.listIdToken(lid))
            assertEquals("check $i", c.getString("checkCode"), Derive.checkCode(lid, hex(c.getString("joinerPub"))))
            assertEquals("digest $i", c.getString("addDigest"), Hex.encode(Derive.addDigest(
                lid, c.getLong("addEpoch"), hex(c.getString("addMember")), c.getString("addInvitationId"), c.getString("addName"))))
            val approver = SecretKey.fromBytes(hex(c.getString("addApproverSecret")))!!
            val sig = Schnorr.signWithAux(hex(c.getString("addDigest")), approver, hex(c.getString("addAux")))
            assertEquals("add signature $i", c.getString("addSignature"), Hex.encode(sig))
            assertTrue(Derive.verifyAddSignature(hex(c.getString("addApproverPub")), sig, lid, c.getLong("addEpoch"),
                hex(c.getString("addMember")), c.getString("addInvitationId"), c.getString("addName")))
            if (c.has("joinKeyJ")) {
                val j = hex(c.getString("joinKeyJ"))
                val e = hex(c.getString("moveKeyE"))
                assertEquals("state d tag", c.getString("dState"), Derive.dState(hex(c.getString("epochKeyKe"))))
                assertEquals("bundle d tag", c.getString("dBundle"), Derive.dBundle(lid))
                assertEquals("join request d tag", c.getString("dJoinRequest"), Derive.dJoinRequest(j))
                assertEquals("welcome d tag", c.getString("dWelcome"), Derive.dWelcome(j, hex(c.getString("joinerPub"))))
                assertEquals("move d tag", c.getString("dMove"), Derive.dMove(e))
                val lists = c.getJSONArray("moveLists")
                val ml = (0 until lists.length()).map {
                    val l = lists.getJSONObject(it)
                    MoveList(hex(l.getString("listId16")), hex(l.getString("memberPub")))
                }
                assertEquals("move code", c.getString("moveCode"), Derive.moveCode(e, ml))
                assertEquals("move code, lists in another order", c.getString("moveCode"), Derive.moveCode(e, ml.reversed()))
            }
        }
    }

    @Test fun checkCodeTypedAgainAndGroupedForm() {
        val c = JSONObject(Vectors.text("grocery-vectors.json")).getJSONArray("cases").getJSONObject(0)
        val code = c.getString("checkCode")
        assertEquals(19, code.length)
        assertEquals(3, code.count { it == '-' })
        val typed = code.lowercase().replace('0', 'o').replace('-', ' ')
        assertArrayEquals(Crockford.decode80(code.replace("-", "")), Crockford.decode80(typed))
    }

    @Test fun epochAndAddFormatRules() {
        assertEquals("0000000000000000", Hex.encode(Derive.epochBytes(0)))
        assertEquals("00000000000001ff", Hex.encode(Derive.epochBytes(511)))
        assertThrows(IllegalArgumentException::class.java) { Derive.epochBytes(-1) }
        assertThrows(IllegalArgumentException::class.java) { Derive.addDigest(ByteArray(16), 0, ByteArray(32), "1234567", "a") }
        assertThrows(IllegalArgumentException::class.java) { Derive.addDigest(ByteArray(16), 0, ByteArray(32), "12345678", "a\uD800") }
        assertFalse(Derive.verifyAddSignature(ByteArray(32), ByteArray(64), ByteArray(16), 0, ByteArray(32), "12345678", "a"))
    }
}
