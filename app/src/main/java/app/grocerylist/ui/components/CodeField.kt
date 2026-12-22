package app.grocerylist.ui.components

import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.BoxWithConstraints
import android.content.ClipboardManager
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import app.grocerylist.R
import app.grocerylist.crypto.Crockford

/** Longest text the code field keeps: 16 characters plus room for spaces and hyphens. */
private const val CODE_FIELD_MAX = 24

/** A paste is cut to this many characters before it is read: a message with a code is far shorter. */
const val PASTE_MAX = 2000

/** A code in one piece inside a longer text, such as "My join code: K7QM-2XB9-4HNC-6T5W". */
private val codePiece = Regex("(?<![A-Za-z0-9])[A-Za-z0-9]{4}(-?[A-Za-z0-9]{4}){3}(?![A-Za-z0-9])")

/**
 * What the code field keeps: the first complete code in the text when there is one, else letters, digits, spaces and hyphens, at most
 * [CODE_FIELD_MAX]. Case is not changed.
 */
fun filterCode(typed: String): String {
    codePiece.findAll(typed).map { it.value }.firstOrNull { codeIsComplete(it) }?.let { return it }
    return typed.filter { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == ' ' || it == '-' }.take(CODE_FIELD_MAX)
}

/** True when [text] is a code by the sharing rules (case, spaces, hyphens and O, I, L are read as in [Crockford.decode80]). */
fun codeIsComplete(text: String): Boolean = Crockford.decode80(text) != null

/**
 * A field for a 16-character code, with a Paste button. What is typed is filtered by [filterCode];
 * whether it is a code is decided by [codeIsComplete], which the page calls.
 */
@Composable
fun CodeField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    error: String? = null,
) {
    val context = LocalContext.current
    val measurer = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.bodyLarge
    val pasteStyle = MaterialTheme.typography.titleMedium
    val pasteText = stringResource(R.string.code_paste)
    val paste: @Composable () -> Unit = {
        PillButton(
            text = pasteText,
            onClick = {
                val clip = context.getSystemService(ClipboardManager::class.java).primaryClip
                val pasted = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
                onValueChange(filterCode(pasted.take(PASTE_MAX)))
            },
            style = PillStyle.TEXT,
        )
    }
    BoxWithConstraints(modifier.fillMaxWidth()) {
        // Field padding (16 dp each side) and button padding (24 dp each side).
        val needed = label.split(' ').maxOf { measurer.measure(it, labelStyle).size.width } + measurer.measure(pasteText, pasteStyle).size.width
        val beside = needed + with(LocalDensity.current) { 80.dp.roundToPx() } <= constraints.maxWidth
        val field: @Composable (Modifier) -> Unit = {
            FormField(value = value, onValueChange = { onValueChange(filterCode(it)) }, label = label, modifier = it, error = error)
        }
        if (beside) Row(verticalAlignment = Alignment.CenterVertically) { field(Modifier.weight(1f)); paste() }
        else Column { field(Modifier); paste() }
    }
}
