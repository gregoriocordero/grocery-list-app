package app.grocerylist.ui

import android.content.pm.PackageManager
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.grocerylist.R
import app.grocerylist.data.Lists
import app.grocerylist.data.PhoneSettings
import app.grocerylist.shared.safeText
import app.grocerylist.sync.MoveOut
import app.grocerylist.ui.components.ConfirmDialog
import app.grocerylist.ui.components.HelpButton
import app.grocerylist.ui.components.PillButton
import app.grocerylist.ui.components.PillStyle
import app.grocerylist.ui.components.SectionHeader
import app.grocerylist.ui.components.TopBarBack
import app.grocerylist.ui.components.QrCode
import app.grocerylist.ui.tour.TourOverlay
import app.grocerylist.ui.tour.TourStop
import app.grocerylist.ui.tour.rememberTour
import app.grocerylist.ui.tour.tourStop

/**
 * The old phone's move. The page shows the state that package sync reports
 * and makes no rule of its own. Work runs in the app's scope through [MoveTools]; its result is shown from [MoveTools.outGate].
 */
@Composable
fun MoveOutPage(lists: Lists, settings: PhoneSettings, moves: MoveTools, onBack: () -> Unit, onBackup: () -> Unit = {}) {
    SecureWhileOpen()
    val tour = rememberTour()
    val hasCamera = LocalContext.current.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)
    val status by produceState<MoveOut.Status?>(null, moves) { moves.out.observe().collect { value = it } }
    val plan by produceState<MoveOut.Plan?>(null, status) { value = moves.out.plan() }
    val rows by lists.observeOverview().collectAsState(initial = emptyList())
    val names = rows.associate { it.id to safeText(it.name) }
    val gate = moves.outGate
    val busy by gate.busy.collectAsState()
    val message by gate.message.collectAsState()
    var scanning by rememberSaveable { mutableStateOf(false) }
    var askDelete by rememberSaveable { mutableStateOf(false) }
    var askCancel by rememberSaveable { mutableStateOf(false) }
    var askBackup by rememberSaveable { mutableStateOf(false) }
    var askAnyway by rememberSaveable { mutableStateOf(false) }

    if (scanning) {
        // Only the camera reads this code: typing is not offered on the old phone.
        ScannerDialog(
            onResult = { text ->
                scanning = false
                moves.run(gate) { val r = moves.out.start(text, settings.relays()); moves.noteStart(r); r.text() }
            },
            onCancel = { scanning = false },
            allowTyping = false,
        )
    }
    if (askDelete) {
        ConfirmDialog(
            title = stringResource(R.string.move_out_delete_title),
            text = stringResource(R.string.move_out_delete_text),
            confirm = stringResource(R.string.move_out_delete_confirm),
            onConfirm = {
                askDelete = false
                moves.run(gate) { if (moves.out.deleteHere()) R.string.move_out_deleted else R.string.move_out_delete_failed }
            },
            onDismiss = { askDelete = false },
        )
    }
    if (askBackup) {
        ConfirmDialog(
            title = stringResource(R.string.backup_warn_title),
            text = stringResource(R.string.backup_warn_text),
            confirm = stringResource(R.string.backup_confirm),
            onConfirm = { askBackup = false; onBackup() },
            onDismiss = { askBackup = false },
        )
    }
    if (askCancel) {
        ConfirmDialog(
            title = stringResource(R.string.move_out_cancel_title),
            text = stringResource(R.string.move_out_cancel_text),
            confirm = stringResource(R.string.move_out_cancel_confirm),
            onConfirm = {
                askCancel = false
                moves.run(gate) { moves.out.cancelResult(settings.relays()).text() }
            },
            onDismiss = { askCancel = false },
        )
    }
    if (askAnyway) {
        ConfirmDialog(
            title = stringResource(R.string.move_out_cancel_anyway_title),
            text = stringResource(R.string.move_out_cancel_anyway_text),
            confirm = stringResource(R.string.move_out_cancel_confirm),
            onConfirm = {
                askAnyway = false
                moves.run(gate) { moves.out.cancelResult(settings.relays(), anyway = true).text() }
            },
            onDismiss = { askAnyway = false },
        )
    }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            TopBarBack(
                title = stringResource(R.string.move_out_title),
                onBack = onBack,
                trailing = { HelpButton(onClick = { tour.start() }, modifier = Modifier.tourStop(tour, "help")) },
            )
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).navigationBarsPadding().padding(start = 24.dp, end = 24.dp, bottom = 12.dp)) {
                message?.let {
                    Text(stringResource(it), style = MaterialTheme.typography.bodyLarge)
                    Spacer(Modifier.height(12.dp))
                }
                CleanupNotice(moves, gate)
                if (busy) {
                    Text(stringResource(R.string.move_out_working), style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(12.dp))
                }
                when (val s = status) {
                    null -> Unit
                    MoveOut.Status.Idle -> plan?.let { p ->
                        IdleContent(p, names, hasCamera, busy, tour, onScan = { scanning = true }, onBackup = { askBackup = true })
                    }
                    is MoveOut.Status.Waiting -> WaitingContent(s.code, busy, tour, gate, moves, settings, onDeleteHere = { askDelete = true }, onCancel = { askCancel = true },
                        onCancelAnyway = { askAnyway = true }.takeIf { message == R.string.move_out_cancel_finishing || message == R.string.move_out_cancel_unknown })
                    is MoveOut.Status.Interrupted -> {
                        Text(stringResource(R.string.move_out_interrupted), style = MaterialTheme.typography.bodyLarge)
                        Spacer(Modifier.height(16.dp))
                        PillButton(
                            stringResource(R.string.move_out_cancel),
                            onClick = { askCancel = true },
                            enabled = !busy,
                            style = PillStyle.TONAL,
                            modifier = Modifier.tourStop(tour, "cancel"),
                        )
                    }
                }
            }
        }
        TourOverlay(stops = MOVE_OUT_TOUR, tour = tour)
    }
}

@Composable
private fun IdleContent(
    plan: MoveOut.Plan,
    names: Map<String, String>,
    hasCamera: Boolean,
    busy: Boolean,
    tour: app.grocerylist.ui.tour.TourState,
    onScan: () -> Unit,
    onBackup: () -> Unit,
) {
    if (plan.moving.isEmpty()) {
        Text(stringResource(R.string.move_out_nothing), style = MaterialTheme.typography.bodyLarge)
    } else {
        Text(stringResource(R.string.move_out_intro), style = MaterialTheme.typography.bodyLarge)
        Spacer(Modifier.height(12.dp))
        Text(
            stringResource(if (hasCamera) R.string.move_out_camera else R.string.move_out_no_camera),
            style = MaterialTheme.typography.bodyMedium,
            color = appColors().textSecondary,
        )
        SectionHeader(stringResource(R.string.move_out_move_head), start = 0.dp)
        Column(Modifier.tourStop(tour, "move")) { NameLines(plan.moving, names) }
    }
    if (plan.notShared.isNotEmpty()) {
        SectionHeader(stringResource(R.string.move_out_stay_head), top = 24.dp, start = 0.dp)
        Column(Modifier.tourStop(tour, "stay")) {
            NameLines(plan.notShared, names)
            Text(
                stringResource(R.string.move_out_stay_text),
                style = MaterialTheme.typography.bodyMedium,
                color = appColors().textSecondary,
            )
            PillButton(
                stringResource(R.string.settings_backup),
                onClick = onBackup,
                style = PillStyle.TONAL,
                modifier = Modifier.fillMaxWidth().tourStop(tour, "backup"),
            )
        }
    }
    if (plan.moving.isNotEmpty()) {
        Spacer(Modifier.height(20.dp))
        PillButton(
            stringResource(R.string.move_out_scan),
            onClick = onScan,
            enabled = hasCamera && !busy,
            modifier = Modifier.fillMaxWidth().tourStop(tour, "scan"),
        )
    }
}

@Composable
private fun WaitingContent(
    code: String,
    busy: Boolean,
    tour: app.grocerylist.ui.tour.TourState,
    gate: MoveTools.Gate,
    moves: MoveTools,
    settings: PhoneSettings,
    onDeleteHere: () -> Unit,
    onCancel: () -> Unit,
    /** Set only after a cancel that changed nothing. */
    onCancelAnyway: (() -> Unit)?,
) {
    Text(stringResource(R.string.move_out_waiting), style = MaterialTheme.typography.bodyLarge)
    Spacer(Modifier.height(16.dp))
    QrCode(
        text = code,
        contentDescription = stringResource(R.string.move_out_code_qr),
        modifier = Modifier.fillMaxWidth().tourStop(tour, "code"),
    )
    Text(stringResource(R.string.move_out_code_label), style = MaterialTheme.typography.labelLarge)
    Text(code, style = MaterialTheme.typography.titleLarge)
    Spacer(Modifier.height(20.dp))
    PillButton(
        stringResource(R.string.move_out_check),
        onClick = {
            moves.run(gate) {
                when (moves.out.checkAgain(settings.relays())) {
                    MoveOut.Check.Done -> R.string.move_out_done
                    is MoveOut.Check.Waiting -> R.string.move_out_still_waiting
                    MoveOut.Check.NotSaved -> R.string.save_failed_setting
                }
            }
        },
        enabled = !busy,
        modifier = Modifier.fillMaxWidth().tourStop(tour, "check"),
    )
    Spacer(Modifier.height(8.dp))
    PillButton(
        stringResource(R.string.move_out_delete_here),
        onClick = onDeleteHere,
        enabled = !busy,
        style = PillStyle.TONAL,
        modifier = Modifier.fillMaxWidth().tourStop(tour, "delete"),
    )
    Spacer(Modifier.height(8.dp))
    PillButton(
        stringResource(R.string.move_out_cancel),
        onClick = onCancel,
        enabled = !busy,
        style = PillStyle.TONAL,
        modifier = Modifier.fillMaxWidth().tourStop(tour, "cancel"),
    )
    if (onCancelAnyway != null) {
        Spacer(Modifier.height(8.dp))
        PillButton(
            stringResource(R.string.move_out_cancel_anyway),
            onClick = onCancelAnyway,
            enabled = !busy,
            style = PillStyle.TONAL,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun NameLines(ids: List<String>, names: Map<String, String>) {
    ids.forEach { id ->
        names[id]?.let {
            Text(it, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** The text of a cancel result. Every value has its own text. */
internal fun MoveOut.Cancelled.text(): Int = when (this) {
    MoveOut.Cancelled.Final -> R.string.move_out_cancelled
    MoveOut.Cancelled.RelaysNotInformed -> R.string.move_out_cancel_not_informed
    MoveOut.Cancelled.Failed -> R.string.move_out_cancel_failed
    MoveOut.Cancelled.NewPhoneFinished -> R.string.move_out_cancel_finished
    MoveOut.Cancelled.NewPhoneFinishing -> R.string.move_out_cancel_finishing
    MoveOut.Cancelled.Unknown -> R.string.move_out_cancel_unknown
}

@Composable
fun CleanupNoticeText(modifier: Modifier = Modifier) {
    Text(
        stringResource(R.string.move_out_cleanup_notice),
        style = MaterialTheme.typography.bodyMedium,
        color = appColors().textSecondary,
        modifier = modifier.padding(vertical = 8.dp),
    )
}

/** The text of a start result, or null when the code is shown and every event was sent. */
internal fun MoveOut.Started.text(): Int? = when (this) {
    is MoveOut.Started.Shown -> if (sent) null else R.string.move_out_not_sent
    MoveOut.Started.LatestNotSaved -> R.string.move_out_latest_not_saved
    is MoveOut.Started.Refused -> when (reason) {
        MoveOut.Refusal.BadQr -> R.string.move_out_bad_qr
        MoveOut.Refusal.AlreadyMoving -> R.string.move_out_already
        MoveOut.Refusal.ReceiveOpen -> R.string.move_out_receive_open
        MoveOut.Refusal.NothingToMove -> R.string.move_out_nothing_now
        MoveOut.Refusal.TooManyRelays -> R.string.move_out_too_many_relays
        MoveOut.Refusal.KeyFileUnavailable -> R.string.move_out_key_file
        MoveOut.Refusal.CleanupPending -> R.string.move_out_cleanup
        MoveOut.Refusal.NoList -> R.string.move_out_no_list
        MoveOut.Refusal.NotSaved -> R.string.save_failed_setting
        MoveOut.Refusal.Cancelled -> R.string.move_out_start_cancelled
    }
}

private val MOVE_OUT_TOUR = listOf(
    TourStop("help", R.string.tour_move_out_help_title, R.string.tour_move_out_help),
    TourStop("move", R.string.tour_move_out_move_title, R.string.tour_move_out_move),
    TourStop("stay", R.string.tour_move_out_stay_title, R.string.tour_move_out_stay),
    TourStop("backup", R.string.tour_move_out_backup_title, R.string.tour_move_out_backup),
    TourStop("scan", R.string.tour_move_out_scan_title, R.string.tour_move_out_scan),
    TourStop("code", R.string.tour_move_out_code_title, R.string.tour_move_out_code),
    TourStop("check", R.string.tour_move_out_check_title, R.string.tour_move_out_check),
    TourStop("delete", R.string.tour_move_out_delete_title, R.string.tour_move_out_delete),
    TourStop("cancel", R.string.tour_move_out_cancel_title, R.string.tour_move_out_cancel),
)
