package app.grocerylist.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Modifier
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import app.grocerylist.R
import app.grocerylist.ui.components.ConfirmDialog
import app.grocerylist.ui.components.PillButton
import app.grocerylist.ui.components.PillStyle
import androidx.compose.ui.platform.LocalContext
import app.grocerylist.messages.KeyFile
import app.grocerylist.messages.MoveSlot
import app.grocerylist.sync.MoveIn
import app.grocerylist.sync.MoveOut
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.produceState
import kotlinx.coroutines.Dispatchers

/**
 * What the two move pages need: the move objects, the key file, and the app's scope that runs their work
 * (GroceryApp.inApp), so that a move goes on when its page is closed. The pages keep no rules of their own.
 */
class MoveTools(
    val out: MoveOut,
    val inn: MoveIn,
    val keys: KeyFile,
    private val inApp: (suspend () -> Unit) -> Unit,
) {
    /** One page's work: [busy] while it runs; [message] is the string resource of its last result. */
    class Gate {
        val busy = MutableStateFlow(false)
        val message = MutableStateFlow<Int?>(null)
        /** Counts the finished works: a page that never saw [busy] go true still sees the change. */
        val finished = MutableStateFlow(0)
    }

    val outGate = Gate()
    val inGate = Gate()

    /** The two relay hosts of the new phone's code, as they were in the QR shown here. Not saved to disk. */
    val inHosts = MutableStateFlow<List<String>>(emptyList())

    /** The last move replaced this phone's own membership of a list. Memory only: the hint may be lost with the process. */
    val inOldEntry = MutableStateFlow(false)

    /** The move code typed on the new phone so far. Kept here, in memory, so a rotation keeps it; never saved to disk or to a page's saved state. */
    val typedCode = MutableStateFlow("")

    /** A Move page was left for good (not rebuilt): what was on it does not come back when it is opened again. */
    fun leftOld() { outGate.message.value = null }

    fun leftNew() {
        inGate.message.value = null
        typedCode.value = ""
    }

    /**
     * Runs [work] in the app's scope. [work] returns the string resource of its result, or null for none. Starts nothing
     * and returns false while [gate] is busy, so a second tap does nothing.
     */
    fun run(gate: Gate, work: suspend () -> Int?): Boolean {
        if (!gate.busy.compareAndSet(false, true)) return false
        gate.message.value = null
        inApp {
            try {
                gate.message.value = work()
            } finally {
                gate.busy.value = false
                gate.finished.value += 1
            }
        }
        return true
    }

    /** True after a start or a receive was refused because of the clean-up and a new try failed right now. In memory only: a restart needs a new try. */
    val cleanupStuck = MutableStateFlow(false)

    /** A start result: remembers that the clean-up is stuck when the start was refused because of it (the start tried it just now). */
    fun noteStart(r: MoveOut.Started) {
        if (r is MoveOut.Started.Refused && r.reason == MoveOut.Refusal.CleanupPending) cleanupStuck.value = true
    }

    /** Tries the clean-up now. True when it is still open after the try. */
    suspend fun cleanupStillStuck(): Boolean {
        val stuck = out.cleanupPending() && out.cleanupRound().isNotEmpty()
        cleanupStuck.value = stuck
        return stuck
    }

    /** "Check again" on the notice: one clean-up round now. A round that leaves relays open offers the way out. */
    suspend fun cleanupAgain(): Int? {
        cleanupStuck.value = out.cleanupRound().isNotEmpty()
        return null
    }

    /** True while empty events of a cancelled or finished move are still to be sent (the key file says so). */
    suspend fun cleanupPending(): Boolean = withContext(Dispatchers.IO) { out.cleanupPending() }

    /** Whether a move out of this phone is open (lists locked, waiting or interrupted). Reads the key file off the main thread. */
    suspend fun moveOpen(): Boolean = withContext(Dispatchers.IO) {
        val slot = (keys.load() as? KeyFile.Load.Ok)?.data?.move
        slot !is MoveSlot.Ack && (out.status() != MoveOut.Status.Idle || slot is MoveSlot.Out)
    }

    /**
     * Whether a move to this phone has an open confirmation, which goes on by itself. A phone that only showed its code (the
     * receive key) has nothing to finish: nothing is locked or stored, the Move page makes a new code.
     */
    suspend fun moveInOpen(): Boolean = withContext(Dispatchers.IO) {
        (keys.load() as? KeyFile.Load.Ok)?.data?.move is MoveSlot.Ack
    }
}

/** Keeps the screen out of screenshots and the recent-apps picture while a move code or key is on it (FLAG_SECURE). */
@Composable
fun SecureWhileOpen() {
    val context = LocalContext.current
    DisposableEffect(context) {
        val window = context.findActivity()?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }
}

private fun Context.findActivity(): Activity? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}

/** How often a page reads again whether the clean-up of the last move is finished. */
private const val CLEANUP_POLL_MS = 3_000L

/** Whether the last move's clean-up is still open. Read again every few seconds while it is, so that a notice goes by itself. [key] restarts the reading. */
@Composable
fun rememberCleanupPending(key: Any?, check: suspend () -> Boolean, onDone: () -> Unit = {}): State<Boolean> =
    produceState(false, key) {
        while (true) {
            val open = check()
            value = open
            if (!open) { onDone(); break }
            delay(CLEANUP_POLL_MS)
        }
    }

/** The notice of an open clean-up (every page of a move). With a failed new try it also offers to give the clean-up up, after a question. */
@Composable
fun CleanupNotice(moves: MoveTools, gate: MoveTools.Gate) {
    val outFinished by moves.outGate.finished.collectAsState()
    val inFinished by moves.inGate.finished.collectAsState()
    val pending by rememberCleanupPending(outFinished to inFinished, { moves.cleanupPending() }, onDone = { moves.cleanupStuck.value = false })
    val stuck by moves.cleanupStuck.collectAsState()
    val busy by gate.busy.collectAsState()
    var ask by androidx.compose.runtime.saveable.rememberSaveable { androidx.compose.runtime.mutableStateOf(false) }
    val left by moves.out.cleanupLeft.collectAsState()
    // After a round: the relays that did not answer. Before one in this run: every relay of the stored slot (the answers are not stored).
    val names by produceState(emptyList<String>(), pending, left) { value = if (!pending) emptyList() else left?.takeIf { it.isNotEmpty() } ?: moves.out.cleanupHosts() }
    if (!pending) return
    androidx.compose.foundation.layout.Column {
        CleanupNoticeText()
        if (names.isNotEmpty()) {
            Text(
                pluralStringResource(R.plurals.move_out_cleanup_left, names.size, names.size, names.joinToString(", ")),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        PillButton(stringResource(R.string.move_out_check), onClick = { moves.run(gate) { moves.cleanupAgain() } }, enabled = !busy, style = PillStyle.TONAL, modifier = Modifier.fillMaxWidth())
        if (stuck) {
            PillButton(stringResource(R.string.move_out_giveup), onClick = { ask = true }, enabled = !busy, style = PillStyle.TONAL, modifier = Modifier.fillMaxWidth())
        }
    }
    if (ask && stuck) {
        ConfirmDialog(
            title = stringResource(R.string.move_out_giveup_title),
            text = stringResource(R.string.move_out_giveup_text),
            confirm = stringResource(R.string.move_out_giveup_confirm),
            onConfirm = {
                ask = false
                moves.run(gate) {
                    if (moves.out.giveUpCleanup()) { moves.cleanupStuck.value = false; R.string.move_out_giveup_done } else R.string.move_out_giveup_failed
                }
            },
            onDismiss = { ask = false },
        )
    }
}
