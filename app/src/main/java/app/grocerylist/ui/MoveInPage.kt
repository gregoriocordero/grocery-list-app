package app.grocerylist.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.grocerylist.R
import app.grocerylist.crypto.Schnorr
import app.grocerylist.crypto.SecretKey
import app.grocerylist.data.PhoneSettings
import app.grocerylist.messages.KeyFile
import app.grocerylist.messages.MoveSlot
import app.grocerylist.sync.MoveIn
import app.grocerylist.sync.MoveQr
import app.grocerylist.ui.components.CodeField
import app.grocerylist.ui.components.HelpButton
import app.grocerylist.ui.components.PillButton
import app.grocerylist.ui.components.PillStyle
import app.grocerylist.ui.components.QrCode
import app.grocerylist.ui.components.TopBarBack
import app.grocerylist.ui.components.codeIsComplete
import app.grocerylist.ui.components.filterCode
import app.grocerylist.ui.tour.TourOverlay
import app.grocerylist.ui.tour.TourStop
import app.grocerylist.ui.tour.TourState
import app.grocerylist.ui.tour.rememberTour
import app.grocerylist.ui.tour.tourStop
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** What the new phone's move holds right now, read from the key file. */
private sealed interface InSlot {
    /** No move is open here. */
    data object None : InSlot
    /** This phone moves its own lists out, or is finishing that move: nothing can be received now. */
    data object Busy : InSlot
    /** A cancelled or finished move of this phone is still being closed on the relays: a receive is refused until it is done. */
    data object Cleanup : InSlot
    /** The one-time key E is waiting for the old phone's code. [pub] is its public key. */
    class Code(val pub: ByteArray) : InSlot
    /** Keys are here; the old phone has not confirmed yet. [loading]: lists whose rows are not stored yet; [informing]: stored lists the old phone is not told about yet. */
    class Ack(val loading: Int, val informing: Int) : InSlot
}

private suspend fun slotOf(moves: MoveTools): InSlot = withContext(Dispatchers.IO) {
    when (val slot = (moves.keys.load() as? KeyFile.Load.Ok)?.data?.move) {
        null -> InSlot.None
        is MoveSlot.Ephemeral -> SecretKey.fromBytes(slot.secret)?.let { InSlot.Code(Schnorr.publicKey(it)) } ?: InSlot.None
        is MoveSlot.Ack -> InSlot.Ack(loading = slot.lists.values.count { !it.stored }, informing = slot.lists.values.count { it.stored })
        is MoveSlot.Out -> InSlot.Busy
        is MoveSlot.Retired -> InSlot.Cleanup
    }
}

/**
 * The new phone's move. The page shows what the key file and the move
 * return; it makes no rule of its own. The code is typed or scanned here and is not saved with the page.
 */
@Composable
fun MoveInPage(settings: PhoneSettings, moves: MoveTools, onBack: () -> Unit) {
    SecureWhileOpen()
    val tour = rememberTour()
    val gate = moves.inGate
    val busy by gate.busy.collectAsState()
    val message by gate.message.collectAsState()
    val hosts by moves.inHosts.collectAsState()
    val finished by gate.finished.collectAsState()
    // Reads the slot again every 2 s while the move is being finished, so that the page updates by itself.
    val slot by produceState<InSlot?>(null, finished) {
        while (true) {
            val s = slotOf(moves)
            value = s
            if (s !is InSlot.Ack) break
            delay(2_000)
        }
    }
    val typed by moves.typedCode.collectAsState()
    val oldEntry by moves.inOldEntry.collectAsState()
    var scanning by rememberSaveable { mutableStateOf(false) }

    // The two relays of the code: the first two of this phone's own relays.
    fun makeCode() {
        val picked = settings.relays().distinct().take(2)
        if (picked.size < 2) {
            gate.message.value = R.string.move_in_need_relays
            return
        }
        moves.run(gate) {
            when (moves.inn.receive(picked)) {
                is MoveIn.Receive.Ready -> {
                    moves.inHosts.value = picked
                    moves.typedCode.value = ""
                    null
                }
                // Refused while a clean-up is open: try it once more now; when that fails the page offers the way out.
                MoveIn.Receive.Refused -> if (moves.cleanupStillStuck()) R.string.move_in_cleanup else R.string.move_in_refused
                MoveIn.Receive.WaitingForAck -> R.string.move_in_waiting_ack
                MoveIn.Receive.NotSaved -> R.string.save_failed_setting
                MoveIn.Receive.KeyFileDamaged -> R.string.keyfile_damaged
            }
        }
    }

    fun stopReceiving() {
        moves.run(gate) {
            if (moves.inn.stopReceiving()) {
                moves.typedCode.value = ""
                moves.inHosts.value = emptyList()
                R.string.move_in_stopped_receiving
            } else R.string.move_in_stop_failed
        }
    }

    fun submit(code: String) {
        moves.typedCode.value = ""
        moves.run(gate) {
            val result = moves.inn.confirm(code, moves.inHosts.value, settings.relays())
            moves.inOldEntry.value = result is MoveIn.Confirmed.Moved && result.oldEntryStays
            result.text()
        }
    }

    if (scanning) {
        ScannerDialog(
            onResult = { text ->
                scanning = false
                val code = filterCode(text)
                if (codeIsComplete(code)) submit(code) else moves.typedCode.value = code
            },
            onCancel = { scanning = false },
        )
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            TopBarBack(
                title = stringResource(R.string.move_in_title),
                onBack = onBack,
                trailing = { HelpButton(onClick = { tour.start() }, modifier = Modifier.tourStop(tour, "help")) },
            )
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).navigationBarsPadding().padding(start = 24.dp, end = 24.dp, bottom = 12.dp)) {
                message?.let {
                    Text(stringResource(it), style = MaterialTheme.typography.bodyLarge)
                    Spacer(Modifier.height(12.dp))
                }
                if (oldEntry && (message == R.string.move_in_moved || message == R.string.move_in_moved_unconfirmed)) {
                    Text(stringResource(R.string.move_in_old_entry), style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(12.dp))
                }
                CleanupNotice(moves, gate)
                if (busy) {
                    Text(stringResource(R.string.move_in_busy), style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(12.dp))
                }
                when (val s = slot) {
                    null -> Unit
                    InSlot.None -> {
                        Text(stringResource(R.string.move_in_intro), style = MaterialTheme.typography.bodyLarge)
                        Spacer(Modifier.height(20.dp))
                        PillButton(
                            stringResource(R.string.move_in_show),
                            onClick = { makeCode() },
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    InSlot.Cleanup -> {
                        Spacer(Modifier.height(12.dp))
                        PillButton(stringResource(R.string.move_in_show), onClick = { makeCode() }, enabled = !busy, modifier = Modifier.fillMaxWidth())
                    }
                    InSlot.Busy -> Text(stringResource(R.string.move_in_refused), style = MaterialTheme.typography.bodyLarge)
                    is InSlot.Code -> if (hosts.size == 2) {
                        CodeContent(
                            qr = MoveQr.make(s.pub, hosts),
                            busy = busy,
                            tour = tour,
                            typed = typed,
                            onTyped = { moves.typedCode.value = filterCode(it) },
                            onScan = { scanning = true },
                            onSubmit = { submit(typed) },
                            onNewCode = { makeCode() },
                            onStop = { stopReceiving() },
                        )
                    } else {
                        // The hosts of the code are not kept across a restart: the old code cannot be shown again.
                        Text(stringResource(R.string.move_in_gone), style = MaterialTheme.typography.bodyLarge)
                        Spacer(Modifier.height(16.dp))
                        PillButton(stringResource(R.string.move_in_new_code), onClick = { makeCode() }, enabled = !busy, style = PillStyle.TONAL)
                        Spacer(Modifier.height(8.dp))
                        PillButton(stringResource(R.string.move_in_stop), onClick = { stopReceiving() }, enabled = !busy, style = PillStyle.TONAL)
                    }
                    is InSlot.Ack -> {
                        Text(
                            stringResource(R.string.move_in_finishing),
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.tourStop(tour, "result"),
                        )
                        if (s.loading > 0) {
                            Spacer(Modifier.height(12.dp))
                            Text(stringResource(R.string.move_in_ack_loading, s.loading), style = MaterialTheme.typography.bodyMedium)
                        }
                        if (s.informing > 0) {
                            Spacer(Modifier.height(12.dp))
                            Text(stringResource(R.string.move_in_ack_informing, s.informing), style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        }
        TourOverlay(stops = MOVE_IN_TOUR, tour = tour)
    }
}

@Composable
private fun CodeContent(
    qr: String,
    busy: Boolean,
    tour: TourState,
    typed: String,
    onTyped: (String) -> Unit,
    onScan: () -> Unit,
    onSubmit: () -> Unit,
    onNewCode: () -> Unit,
    onStop: () -> Unit,
) {
    Text(stringResource(R.string.move_in_qr_text), style = MaterialTheme.typography.bodyLarge)
    Spacer(Modifier.height(16.dp))
    QrCode(
        text = qr,
        contentDescription = stringResource(R.string.move_in_qr_desc),
        modifier = Modifier.fillMaxWidth().tourStop(tour, "qr"),
    )
    Spacer(Modifier.height(16.dp))
    PillButton(
        stringResource(R.string.move_in_scan),
        onClick = onScan,
        enabled = !busy,
        modifier = Modifier.fillMaxWidth().tourStop(tour, "scan"),
    )
    Spacer(Modifier.height(12.dp))
    CodeField(
        value = typed,
        onValueChange = onTyped,
        label = stringResource(R.string.move_in_type_label),
        modifier = Modifier.tourStop(tour, "code"),
    )
    Spacer(Modifier.height(8.dp))
    PillButton(
        stringResource(R.string.move_in_confirm),
        onClick = onSubmit,
        enabled = !busy && codeIsComplete(typed),
        modifier = Modifier.fillMaxWidth().tourStop(tour, "confirm"),
    )
    Spacer(Modifier.height(16.dp))
    PillButton(
        stringResource(R.string.move_in_new_code),
        onClick = onNewCode,
        enabled = !busy,
        style = PillStyle.TONAL,
    )
    Spacer(Modifier.height(8.dp))
    PillButton(
        stringResource(R.string.move_in_stop),
        onClick = onStop,
        enabled = !busy,
        style = PillStyle.TONAL,
        modifier = Modifier.tourStop(tour, "stop"),
    )
}

/** The text of a confirm result. Every value has its own text. */
internal fun MoveIn.Confirmed.text(): Int = when (this) {
    MoveIn.Confirmed.NoEventYet -> R.string.move_in_no_event
    MoveIn.Confirmed.Unreachable -> R.string.move_in_unreachable
    MoveIn.Confirmed.NothingMoved -> R.string.move_in_nothing_moved
    MoveIn.Confirmed.NoReceive -> R.string.move_in_no_receive
    is MoveIn.Confirmed.Stopped -> R.string.move_in_stopped
    is MoveIn.Confirmed.Moved -> if (acknowledged) R.string.move_in_moved else R.string.move_in_moved_unconfirmed
}

private val MOVE_IN_TOUR = listOf(
    TourStop("help", R.string.tour_move_in_help_title, R.string.tour_move_in_help),
    TourStop("qr", R.string.tour_move_in_qr_title, R.string.tour_move_in_qr),
    TourStop("scan", R.string.tour_move_in_scan_title, R.string.tour_move_in_scan),
    TourStop("code", R.string.tour_move_in_code_title, R.string.tour_move_in_code),
    TourStop("confirm", R.string.tour_move_in_confirm_title, R.string.tour_move_in_confirm),
    TourStop("stop", R.string.tour_move_in_stop_title, R.string.tour_move_in_stop),
    TourStop("result", R.string.tour_move_in_result_title, R.string.tour_move_in_result),
)
