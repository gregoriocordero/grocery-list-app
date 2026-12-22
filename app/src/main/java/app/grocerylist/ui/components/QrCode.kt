package app.grocerylist.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.MultiFormatReader
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.BitMatrix
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel

/** QR codes with ZXing: the writer and the reader that the scanner and the code pictures use. */
object QrCodes {
    /** Four modules of white around the code, as the QR standard asks. */
    private const val QUIET_ZONE = 4
    private const val BLACK = 0xFF000000.toInt()
    private const val WHITE = 0xFFFFFFFF.toInt()

    /** The code for [text] at error correction M: one module per cell, quiet zone included. True is a black module. */
    fun matrix(text: String): BitMatrix = QRCodeWriter().encode(
        text,
        BarcodeFormat.QR_CODE,
        0,
        0,
        mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M, EncodeHintType.MARGIN to QUIET_ZONE),
    )

    /** The picture of [matrix], one pixel per module, black and white only. Shown larger by the page with no smoothing. */
    fun bitmap(text: String): ImageBitmap {
        val m = matrix(text)
        val pixels = IntArray(m.width * m.height) { if (m.get(it % m.width, it / m.width)) BLACK else WHITE }
        return Bitmap.createBitmap(pixels, m.width, m.height, Bitmap.Config.ARGB_8888).asImageBitmap()
    }

    /** The text of the code in a grey picture (one byte per pixel, rows without gaps), or null when there is none or the sizes do not fit. */
    fun read(luma: ByteArray, width: Int, height: Int): String? {
        if (width <= 0 || height <= 0 || luma.size != width * height) return null
        val source: LuminanceSource = PlanarYUVLuminanceSource(luma, width, height, 0, 0, width, height, false)
        val reader = MultiFormatReader().apply {
            setHints(mapOf(DecodeHintType.TRY_HARDER to true, DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE)))
        }
        return try {
            reader.decode(BinaryBitmap(HybridBinarizer(source))).text
        } catch (e: ReaderException) {
            null
        }
    }
}

/**
 * A QR code for [text]. Black on white in both themes, because a code must read the same everywhere; at least 240 dp,
 * and no taller than the screen leaves room for (landscape).
 * [contentDescription] says what the code is for. The text itself is never read out.
 */
@Composable
fun QrCode(text: String, contentDescription: String, modifier: Modifier = Modifier) {
    val image = remember(text) { QrCodes.bitmap(text) }
    val most = (LocalConfiguration.current.screenHeightDp - 96).coerceAtLeast(240).dp
    Image(
        bitmap = image,
        contentDescription = contentDescription,
        filterQuality = FilterQuality.None,
        modifier = modifier.wrapContentWidth().sizeIn(minWidth = 240.dp, minHeight = 240.dp, maxWidth = most, maxHeight = most).aspectRatio(1f),
    )
}
