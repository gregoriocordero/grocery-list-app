package app.grocerylist.ui.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.unit.dp
import com.google.zxing.common.BitMatrix
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.random.Random

/** What ZXing writes, ZXing reads: turned, small and damaged codes, and a picture without a code. Invented texts only. */
@RunWith(RobolectricTestRunner::class)
class QrCodeTest {
    @get:Rule val rule = createComposeRule()

    private val code16 = "K7QM-2XB9-4HNC-6T5W"
    private val link = "https://example.org/join#v1." + "A".repeat(22) + "." + "B".repeat(22) + ".AAAAAA.relay-a.example_relay-b.example"

    /** A grey picture of [m]: each module is [scale] pixels, [pad] pixels of white on every side, turned [turns] quarter turns. */
    private fun picture(m: BitMatrix, scale: Int, pad: Int = 0, turns: Int = 0): Triple<ByteArray, Int, Int> {
        val n = m.width
        val side = n * scale + 2 * pad
        val out = ByteArray(side * side) { -1 }
        for (y in 0 until n) for (x in 0 until n) {
            val (sx, sy) = when (turns % 4) {
                1 -> y to (n - 1 - x)
                2 -> (n - 1 - x) to (n - 1 - y)
                3 -> (n - 1 - y) to x
                else -> x to y
            }
            if (!m.get(sx, sy)) continue
            for (dy in 0 until scale) for (dx in 0 until scale) out[(pad + y * scale + dy) * side + pad + x * scale + dx] = 0
        }
        return Triple(out, side, side)
    }

    @Test fun readsTheCodesItWrites() {
        for (text in listOf(code16, link, "Ab 1")) {
            val (luma, w, h) = picture(QrCodes.matrix(text), scale = 3)
            assertEquals(text, QrCodes.read(luma, w, h))
        }
    }

    @Test fun readsTurnedCodes() {
        for (turns in 0..3) {
            val (luma, w, h) = picture(QrCodes.matrix(link), scale = 3, turns = turns)
            assertEquals("turns $turns", link, QrCodes.read(luma, w, h))
        }
    }

    @Test fun readsASmallCodeInABigPicture() {
        val (luma, w, h) = picture(QrCodes.matrix(code16), scale = 2, pad = 300)
        assertTrue(w >= 600)
        assertEquals(code16, QrCodes.read(luma, w, h))
    }

    @Test fun readsADamagedCode() {
        val m = QrCodes.matrix(link)
        val rnd = Random(5)
        // Flip a few modules at random, away from the three finder squares (error correction M repairs the rest).
        repeat(12) {
            val x = rnd.nextInt(m.width)
            val y = rnd.nextInt(m.height)
            if (!(x < 9 && y < 9) && !(x > m.width - 10 && y < 9) && !(x < 9 && y > m.height - 10)) m.flip(x, y)
        }
        val (luma, w, h) = picture(m, scale = 3)
        assertEquals(link, QrCodes.read(luma, w, h))
    }

    @Test fun aPictureWithoutACodeGivesNull() {
        val blank = ByteArray(300 * 200) { -1 }
        assertNull(QrCodes.read(blank, 300, 200))
        val rnd = Random(9)
        assertNull(QrCodes.read(ByteArray(300 * 200) { rnd.nextInt(256).toByte() }, 300, 200))
    }

    @Test fun aWrongSizeIsNotRead() {
        assertNull(QrCodes.read(ByteArray(10), 300, 200))
        assertNull(QrCodes.read(ByteArray(0), 0, 0))
    }

    @Test fun theImageIsBlackAndWhiteWithAQuietZone() {
        val bitmap = QrCodes.bitmap(code16)
        val px = IntArray(bitmap.width * bitmap.height)
        bitmap.readPixels(px)
        assertTrue(px.all { it == 0xFF000000.toInt() || it == 0xFFFFFFFF.toInt() })
        assertEquals(0xFFFFFFFF.toInt(), px[0])
        assertTrue(px.any { it == 0xFF000000.toInt() })
    }

    @Test fun isAtLeast240DpWithItsDescription() {
        rule.setContent {
            MaterialTheme { QrCode(text = link, contentDescription = "Invitation code", modifier = Modifier) }
        }
        rule.onNodeWithContentDescription("Invitation code").assertWidthIsAtLeast(240.dp)
    }
}
