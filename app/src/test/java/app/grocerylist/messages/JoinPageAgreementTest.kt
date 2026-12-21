package app.grocerylist.messages

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * join.html's own check, run in node 22 on the page's HOST and RE lines, on 68 fragments (good, bad, edited).
 * Row: fragment, join's verdict, version digits (null when there is no v prefix).
 * Expected here: for version 1, the app accepts exactly when join accepts AND both tokens are canonical
 * (base64url, last character A, Q, g or w). Two known differences are asserted separately below.
 */
@RunWith(RobolectricTestRunner::class)
class JoinPageAgreementTest {
    private data class Row(val raw: String, val join: Boolean, val version: Int?)

    private val rows = listOf(
        Row("v1.j0t51tKsHjCVN62-N62nHQ.ISIjJCUmJygpKissLS4vMA.BrTHUA.relay.damus.io_nos.lol", true, 1),
        Row("v1.j0t51tKsHjCVN62-N62nHQ.ISIjJCUmJygpKissLS4vMA.BrTHUA.Relay.Damus.IO_NOS.LOL", true, 1),
        Row("v1.j0t51tKsHjCVN62-N62nHQ.ISIjJCUmJygpKissLS4vMA.BrTHUA.-a.example.com_nos.lol", true, 1),
        Row("v1.j0t51tKsHjCVN62-N62nHQ.ISIjJCUmJygpKissLS4vMA.BrTHUA.a.example.com_nos-.lol", true, 1),
        Row("v1.j0t51tKsHjCVN62-N62nHQ.ISIjJCUmJygpKissLS4vMA.BrTHUA.nos.lol", false, 1),
        Row("v1.j0t51tKsHjCVN62-N62nHQ.ISIjJCUmJygpKissLS4vMA.BrTHUA.a.example.com_b.example.com_c.example.com", false, 1),
        Row("v1.j0t51tKsHjCVN62-N62nHQ.ISIjJCUmJygpKissLS4vMA.BrTHUA.1.2.3.4_nos.lol", false, 1),
        Row("v1.j0t51tKsHjCVN62-N62nHQ.ISIjJCUmJygpKissLS4vMA.BrTHUA.nos.lol_1.2.3.4", false, 1),
        Row("v1.j0t51tKsHjCVN62-N62nHQ.ISIjJCUmJygpKissLS4vMA.BrTHUA.nos.lol:443_nos.lol", false, 1),
        Row("v1.j0t51tKsHjCVN62-N62nHQ.ISIjJCUmJygpKissLS4vMA.BrTHUA.nos.lol/x_nos.lol", false, 1),
        Row("v1.j0t51tKsHjCVN62-N62nHQ.ISIjJCUmJygpKissLS4vMA.BrTHUA.nos.lol_nos.l0l", false, 1),
        Row("v1.j0t51tKsHjCVN62-N62nHQ.ISIjJCUmJygpKissLS4vMA.BrTHUA.nos.lol._nos.lol", false, 1),
        Row("v1.j0t51tKsHjCVN62-N62nHQ.ISIjJCUmJygpKissLS4vMA.BrTHUA.nos.lol.", false, 1),
        Row("v1.j0t51tKsHjCVN62-N62nHQ.ISIjJCUmJygpKissLS4vMA.BrTHUA.xn--p1ai.example_nos.lol", true, 1),
        Row("v1.j0t51tKsHjCVN62-N62nHQ.ISIjJCUmJygpKissLS4vMA.BrTHUA.a_b.example.com_nos.lol", false, 1),
        Row("v1.j0t51tKsHjCVN62-N62nHQ.ISIjJCUmJygpKissLS4vMA.BrTHUA.user@nos.lol_nos.lol", false, 1),
        Row("v1.j0t51tKsHjCVN62-N62nHQ.ISIjJCUmJygpKissLS4vMA.BrTHUA.nos.lol_", false, 1),
        Row("v1.j0t51tKsHjCVN62-N62nHQ.ISIjJCUmJygpKissLS4vMA.BrTHUA._nos.lol", false, 1),
        Row("v1.j0t51tKsHjCVN62-N62nHQ.ISIjJCUmJygpKissLS4vMA.BrTHUA.aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa.lol_nos.lol", true, 1),
        Row("v1.j0t51tKsHjCVN62-N62nHQ.ISIjJCUmJygpKissLS4vMA.BrTHUA.nos.lol_nos.lol ", false, 1),
        Row("v1.j0t51tKsHjCVN62-N62nHQ.ISIjJCUmJygpKissLS4vMA.BrTHUA.nos.lol_nos.lol\n", false, 1),
        Row("v1.j0t51tKsHjCVN62-N62nHQ.ISIjJCUmJygpKissLS4vMA.BrTHUA.ñandu.example_nos.lol", false, 1),
        Row("v1.j0t51tKsHjCVN62-N62nHQ.ISIjJCUmJygpKissLS4vMA.BrTHUA.nos.lol_nos.lol#x", false, 1),
        Row("v1.j0t51tKsHjCVN62-N62nHQ.ISIjJCUmJygpKissLS4vMA.BrTHUA.nos.lol_nos.lol?x", false, 1),
        Row("v1.j0t51tKsHjCVN62-N62nHQ.ISIjJCUmJygpKissLS4vMA.BrTHUA.nos.lol_nos.lol/", false, 1),
        Row("v1.j0t51tKsHjCVN62-N62nHB.ISIjJCUmJygpKissLS4vMA.BrTHUA.nos.lol_nos.lol", true, 1),
        Row("v1.j0t51tKsHjCVN62-N62nHQ.ISIjJCUmJygpKissLS4vMB.BrTHUA.nos.lol_nos.lol", true, 1),
        Row("v1.j0t51tKsHjCVN62-N62nH.ISIjJCUmJygpKissLS4vMA.BrTHUA.nos.lol_nos.lol", false, 1),
        Row("v1.j0t51tKsHjCVN62-N62nHQ.ISIjJCUmJygpKissLS4vMA.BrTHU.nos.lol_nos.lol", false, 1),
        Row("v1.j0t51tKsHjCVN62-N62nHQ.ISIjJCUmJygpKissLS4vMA.BrTHU+.nos.lol_nos.lol", false, 1),
        Row("v1.j0t51tKsHjCVN62-N62nHQ.ISIjJCUmJygpKissLS4vMA.BrTHUA+.nos.lol_nos.lol", false, 1),
        Row("v1.j0t51tKsHjCVN62+N62nHQ.ISIjJCUmJygpKissLS4vMA.BrTHUA.nos.lol_nos.lol", false, 1),
        Row("v2.j0t51tKsHjCVN62-N62nHQ.ISIjJCUmJygpKissLS4vMA.BrTHUA.nos.lol_nos.lol", false, 2),
        Row("v0.j0t51tKsHjCVN62-N62nHQ.ISIjJCUmJygpKissLS4vMA.BrTHUA.nos.lol_nos.lol", false, 0),
        Row("v1x.j0t51tKsHjCVN62-N62nHQ.ISIjJCUmJygpKissLS4vMA.BrTHUA.nos.lol_nos.lol", false, null),
        Row("j0t51tKsHjCVN62-N62nHQ.ISIjJCUmJygpKissLS4vMA.BrTHUA.nos.lol_nos.lol", false, null),
        Row("v1.j0t51tKsHjCVN62-N62nHQ.ISIjJCUmJygpKissLS4vMA.BrTHUA.a.a.a.a.a.a.a.a.a.a.a.a.a.a.a.a.a.a.a.a.a.a.a.a.a.a.a.a.a.a.a.a.a.a.a.a.a.a.a.a.a.a.a.a.a.a.a.a.a.a.a.a.a.a.a.a.a.a.a.a.lol_nos.lol", true, 1),
        Row("v1.J0T51TKSHJCVN62-N62NHQ.ISIJJCUMJYGPKISSLS4VMA.BRTHUA.NOS.LOL_NOS.LOL", true, 1),
        Row("v1.j0t51tKsHjCVN62-N62nHQ.ISIjJCUmJygpKissLS4vMA.BrzTHUA.relay.damus.io_nos.lol", false, 1),
        Row("v1.j0t51tKsHjCVN62-N62nHQ.ISIjJCUmJygpKissLS4vMA.BrTHUA.relay.damus.io_nos.lo.l", false, 1),
        Row("v1.j0t51tKsHj@CVN62-N62nHQ.ISIjJCUmJygpKissLS4vMA.BrTHUA.relay.damus.io_nos.lol", false, 1),
        Row("v1.j0t51tKsHjCVN62-N62nHQ.ISIjJCUmJygpKissLS4vMA.BrTHUA.relay.da:us.io_nos.lol", false, 1),
        Row("v1.j0t51tKsHjCVN62-N62nHQ.ISIjJCUmJygpKissLS4vMA.BrTHUA.relaya.damus.io_nos.lol", true, 1),
        Row("v1.j0t51tKsHjCVN62a-N62nHQ.ISIjJCUmJygpKissLS4vMA.BrTHUA.relay.damus.io_nos.lol", false, 1),
        Row("v1.j0t51tKsHjCVN62-N62nHQ.ISIjJCUmJygpKissLS4vMA.BrTHUA.relay.damus/io_nos.lol", false, 1),
        Row("v1.j0t51tKsHjCVN62-N62nHQ.ISIjJCUmJy:pKissLS4vMA.BrTHUA.relay.damus.io_nos.lol", false, 1),
        Row("v1.j0t51tKsHjCVN62-N602nHQ.ISIjJCUmJygpKissLS4vMA.BrTHUA.relay.damus.io_nos.lol", false, 1),
        Row("v1.j0t51tKsHjCVN62-N62nHQ.ISIjJCUmJygpKissLS4vMA.BrTHUA.relay.damus9io_nos.lol", false, 1),
        Row("v1.j0t51tKsHjCVN62-N62nHQ.ISIjJCUmJygpKissLS4vMA.BrTHUA.relay.damus.io_nos.lol", true, 1),
        Row("v1.j0t51tKsHjCVN62-N62nH0Q.ISIjJCUmJygpKissLS4vMA.BrTHUA.relay.damus.io_nos.lol", false, 1),
        Row("v1.j0t51tKsHjCVN62-N62nHQ.ISIjJCUmJygpKissLS4vMA.BrTHUA.relay.damus.io_nos.-lol", false, 1),
        Row("v1.j0t51tKsHjCVN692-N62nHQ.ISIjJCUmJygpKissLS4vMA.BrTHUA.relay.damus.io_nos.lol", false, 1),
        Row("v1.j0t51tKsHjCVN62-N62nHQ.ISIjJCUmJygpKissLS4vMA.BrTHUA.relay.d0amus.io_nos.lol", true, 1),
        Row("v1.j0t51tKsHjCVN62-N62nHQ.ISIjJCUmJygpKissLS4vMA.BrTHUA.relay.damu:.io_nos.lol", false, 1),
        Row("v1.j0t51tKsHjCVN62-N62nHQ.ISIjJCUmJygpKissLS4ZvMA.BrTHUA.relay.damus.io_nos.lol", false, 1),
        Row("v1.j0t51tKsHjCVN62-N62nHQ.ISIjJ:UmJygpKissLS4vMA.BrTHUA.relay.damus.io_nos.lol", false, 1),
        Row("v1.j0t51tKsHjCVN62-N62nHQ.ISI9JCUmJygpKissLS4vMA.BrTHUA.relay.damus.io_nos.lol", true, 1),
        Row("v1.j0t51tKsHjCVN62-N62nHQ.ISIjJCUmJygpKissLS4vMA.BrTHUA.relay.damus.io_no9.lol", true, 1),
        Row("v1.j0t51tKsHjCVN62-ZN62nHQ.ISIjJCUmJygpKissLS4vMA.BrTHUA.relay.damus.io_nos.lol", false, 1),
        Row("z1.j0t51tKsHjCVN62-N62nHQ.ISIjJCUmJygpKissLS4vMA.BrTHUA.relay.damus.io_nos.lol", false, null),
        Row("v1.j0t51tKsHjCVN62-N62nHQ.ISIjJCaUmJygpKissLS4vMA.BrTHUA.relay.damus.io_nos.lol", false, 1),
        Row("v1.j0t51tKsHjCVN62-N62nHQ.ISIjJCUmJyg-pKissLS4vMA.BrTHUA.relay.damus.io_nos.lol", false, 1),
        Row("v1.j0t51tKsHjCVN62-N62nHQ.ISIjJCUmJygpKissLS4vM:.BrTHUA.relay.damus.io_nos.lol", false, 1),
        Row("v1.j0t51tKsHjCVN62-N62nHQ.ISIjJCUmJygpKissL9S4vMA.BrTHUA.relay.damus.io_nos.lol", false, 1),
        Row("v1.j0t51tKsHjCVN62-N62nHQ.ISIjJCUmJygpKissLS4vMA.BrzHUA.relay.damus.io_nos.lol", true, 1),
        Row("v1.j0t51tKsHjCVN62-N62nHQ.ISIjJCUmJygpKissLS4vMA.BrTHUA.relay.damus.io_nosa.lol", true, 1),
        Row("v1.j0t51tKsHjCVN62-N62nHQ.ISIjJCUmJygpKissLS4vMA.BrTHUA.relay.damus.io_nos.lol", true, 1),
        Row("v1.j0t51tKsHjCVN62-N62nHQ.ISIjJCUmJygpKissLS4vMA..rTHUA.relay.damus.io_nos.lol", false, 1),
    )

    private fun canonicalTokens(raw: String): Boolean {
        val parts = raw.split('.')
        return parts.size >= 3 && parts[1].length == 22 && parts[2].length == 22 &&
            parts[1].last() in "AQgw" && parts[2].last() in "AQgw"
    }

    @Test
    fun appAgreesWithJoinPageOnEveryRow() {
        var divergent = 0
        for (r in rows) {
            // the clock is 0: join.html does not look at the expiry, so only the shape is compared here
            val got = InviteLink.parse(InviteLink.PREFIX + r.raw, 0L)
            when {
                r.version == 1 -> {
                    val expectOk = r.join && canonicalTokens(r.raw)
                    if (r.join != expectOk) divergent++
                    assertEquals(r.raw, expectOk, got is LinkResult.Ok)
                }
                r.version != null && r.version > 1 -> assertEquals(r.raw, LinkResult.NewerVersion(r.version.toLong()), got)
                else -> {
                    assertTrue(r.raw, !r.join)
                    assertEquals(r.raw, LinkResult.Broken, got)
                }
            }
        }
        println("JOIN_AGREEMENT rows=${rows.size} join_valid=${rows.count { it.join }} known_differences=$divergent")
    }

    @Test
    fun expiryIsTheOnlyOtherDifference() {
        // join.html never reads the expiry; the app reports an expired link as Expired
        val good = rows.first { it.version == 1 && it.join && canonicalTokens(it.raw) }
        assertEquals(LinkResult.Expired, InviteLink.parse(InviteLink.PREFIX + good.raw, Long.MAX_VALUE))
    }

    @Test
    fun knownDifferencesAreTheOnlyOnes() {
        // join.html accepts a last character outside A, Q, g, w; the app refuses it (the 16 bytes would not re-encode to the same text).
        val nonCanonical = rows.filter { it.version == 1 && it.join && !canonicalTokens(it.raw) }
        assertEquals(nonCanonical.size, nonCanonical.count { InviteLink.parse(InviteLink.PREFIX + it.raw, 0L) == LinkResult.Broken })
        // join.html shows "broken" for version 2; the app reports the newer version.
        val newer = rows.filter { it.version != null && it.version > 1 }
        assertTrue(newer.isNotEmpty())
    }
}
