package app.grocerylist.ui

import android.content.Intent
import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.repeatOnLifecycle
import app.grocerylist.R
import app.grocerylist.messages.InviteLink
import app.grocerylist.messages.LinkResult
import app.grocerylist.sync.JoinState
import app.grocerylist.ui.components.DialogButton
import app.grocerylist.ui.components.FormField
import app.grocerylist.ui.components.PillButton
import app.grocerylist.ui.components.PASTE_MAX
import app.grocerylist.ui.components.PillStyle
import app.grocerylist.ui.components.QrCode
import app.grocerylist.ui.components.HelpButton
import app.grocerylist.ui.components.TopBarBack
import app.grocerylist.ui.tour.TourOverlay
import app.grocerylist.ui.tour.TourStop
import app.grocerylist.ui.tour.rememberTour
import app.grocerylist.ui.tour.tourStop
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/**
 * The Join page. Without a request it shows the invitation; after one, the waiting card of that list, which
 * checks the relays on opening, on resume and every [CHECK_EVERY_MS] (JoinRuns allows one check per 10 s). The invitation
 * text lives in [JoinRuns] only. The window is secured while the page is open: it stays out of the recent-apps picture.
 */
@Composable
fun JoinPage(
    listId: String?,
    joins: JoinRuns,
    onBack: () -> Unit,
    onOpenList: (String) -> Unit,
) {
    val window = LocalActivity.current?.window
    DisposableEffect(window) {
        window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }
    var waitingFor by rememberSaveable { mutableStateOf(listId) }
    var scanning by remember { mutableStateOf(false) }
    val text by joins.incoming.collectAsState()
    val arrival by joins.arrivals.collectAsState()
    var seenArrival by remember { mutableStateOf(arrival) }
    var askFor by remember { mutableStateOf<String?>(null) }
    // A second invitation while a request waits: the page asks before it changes what is shown.
    LaunchedEffect(arrival) {
        if (arrival != seenArrival) {
            seenArrival = arrival
            val waiting = waitingFor
            val other = joins.listIdOf(joins.incoming.value)
            if (waiting != null && other != null && other != waiting) askFor = joins.incoming.value
        }
    }

    val target = waitingFor
    if (target != null) {
        WaitingView(target, joins, onBack = onBack, onOpenList = onOpenList, onLeave = { waitingFor = null })
    } else {
        InvitationView(
            text = text,
            joins = joins,
            onBack = onBack,
            onScan = { scanning = true },
            onRequested = { token -> waitingFor = token },
        )
    }
    if (scanning) {
        ScannerDialog(onResult = { scanning = false; joins.arrive(it) }, onCancel = { scanning = false })
    }
    askFor?.let { newText ->
        AlertDialog(
            onDismissRequest = { askFor = null },
            title = { Text(stringResource(R.string.join_ask_title)) },
            text = { Text(stringResource(R.string.join_ask_text)) },
            confirmButton = {
                DialogButton(stringResource(R.string.join_ask_yes)) {
                    askFor = null
                    joins.draft(newText)
                    waitingFor = null
                }
            },
            dismissButton = { DialogButton(stringResource(R.string.join_ask_no)) { askFor = null } },
        )
    }
}

/** Before a request: the invitation with its name field, or the paste field when the text is no invitation. */
@Composable
private fun InvitationView(
    text: String?,
    joins: JoinRuns,
    onBack: () -> Unit,
    onScan: () -> Unit,
    onRequested: (String) -> Unit,
) {
    val parsed = joins.parse(text)
    val token = joins.listIdOf(text)
    val results by joins.results.collectAsState()
    val running by joins.running.collectAsState()
    val starting = JoinRuns.START_KEY in running
    val result = token?.let { results[it] }
    var name by rememberSaveable { mutableStateOf("") }
    val ok = parsed as? LinkResult.Ok
    // A request that left a pending join, or that already has the Welcome, opens the waiting card.
    LaunchedEffect(result) {
        if (token != null && (result is JoinState.Waiting || result == JoinState.NoRelay || result is JoinState.Joined)) onRequested(token)
    }

    val tour = rememberTour()
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState())) {
            TopBarBack(stringResource(R.string.join_title), onBack, trailing = { HelpButton({ tour.start() }, Modifier.tourStop(tour, "help")) })
            Column(Modifier.padding(horizontal = 24.dp).navigationBarsPadding()) {
                if (ok != null) {
                    Text(
                        stringResource(R.string.join_invitation),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.semantics { heading() }.tourStop(tour, "invitation"),
                    )
                    Spacer(Modifier.size(8.dp))
                    Text(stringResource(R.string.join_list_code, InviteLink.listCode(ok.link.listId16)), modifier = Modifier.tourStop(tour, "code"))
                    Text(stringResource(R.string.join_valid_until, formatTime(ok.link.expiry)), modifier = Modifier.tourStop(tour, "expiry"))
                    // A closed invitation, or a list this phone is in: no form, the text below says why.
                    if (result != JoinState.NoLongerValid && result != JoinState.AlreadyMember) {
                        Spacer(Modifier.size(8.dp))
                        Text(stringResource(R.string.join_intro))
                        Text(stringResource(R.string.join_expiry_note))
                        Spacer(Modifier.size(12.dp))
                        FormField(
                            value = name,
                            onValueChange = { name = it },
                            label = stringResource(R.string.join_name),
                            error = if (result == JoinState.BadName) stringResource(R.string.join_name_error) else null,
                            modifier = Modifier.tourStop(tour, "name"),
                        )
                        Spacer(Modifier.size(12.dp))
                        PillButton(
                            stringResource(if (starting) R.string.join_sending else R.string.join_request),
                            onClick = { joins.start(text.orEmpty(), name) },
                            enabled = !starting,
                            modifier = Modifier.tourStop(tour, "request"),
                        )
                    }
                } else {
                    Text(stringResource(problemText(parsed)))
                    Spacer(Modifier.size(12.dp))
                    FormField(
                        value = text.orEmpty(),
                        onValueChange = { joins.draft(it.take(PASTE_MAX).ifEmpty { null }) },
                        label = stringResource(R.string.join_paste),
                    )
                }
                result?.let { state -> stateText(state)?.let { Text(stringResource(it), modifier = Modifier.padding(top = 12.dp)) } }
                Spacer(Modifier.size(12.dp))
                PillButton(stringResource(R.string.join_scan), onClick = onScan, style = PillStyle.TONAL, modifier = Modifier.tourStop(tour, "scan"))
                Spacer(Modifier.size(8.dp))
                PillButton(stringResource(R.string.cancel), onClick = { joins.draft(null); onBack() }, style = PillStyle.TEXT, modifier = Modifier.widthIn(min = 48.dp).tourStop(tour, "cancel"))
            }
        }
        TourOverlay(stops = INVITATION_TOUR, tour = tour)
    }
}

/** After a request: the waiting card, or the end state of the list. Checks the relays on open, on resume and while open. */
@Composable
private fun WaitingView(
    listId: String,
    joins: JoinRuns,
    onBack: () -> Unit,
    onOpenList: (String) -> Unit,
    onLeave: () -> Unit,
) {
    val results by joins.results.collectAsState()
    val running by joins.running.collectAsState()
    val state by produceState<JoinState?>(null, results) { value = joins.stateOf(listId) }
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var showQr by remember { mutableStateOf(false) }

    // Asks the relays only while the app is started: a background page does not ask.
    LaunchedEffect(listId) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            joins.check(listId)
            while (true) {
                delay(CHECK_EVERY_MS)
                joins.check(listId)
            }
        }
    }
    DisposableEffect(lifecycle, listId) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) joins.check(listId) }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val joined = state as? JoinState.Joined
    LaunchedEffect(joined) { if (joined != null) onOpenList(joined.listId) }
    // No request for this list here: the invitation form, or the paste field.
    LaunchedEffect(state) { if (state == JoinState.NoRequest) onLeave() }

    val busy = listId in running
    val tour = rememberTour()
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState())) {
            TopBarBack(stringResource(R.string.join_title), onBack, trailing = { HelpButton({ tour.start() }, Modifier.tourStop(tour, "help")) })
            Column(Modifier.padding(horizontal = 24.dp).navigationBarsPadding()) {
                val s = state
                if (s is JoinState.Waiting) {
                    Text(
                        stringResource(R.string.join_wait_title),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.semantics { heading() }.tourStop(tour, "wait"),
                    )
                    Spacer(Modifier.size(8.dp))
                    Text(stringResource(R.string.join_wait_text), modifier = Modifier.tourStop(tour, "why"))
                    Spacer(Modifier.size(12.dp))
                    Text(stringResource(R.string.join_code_label))
                    Text(s.code, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.semantics { heading() }.tourStop(tour, "code"))
                    Text(stringResource(R.string.join_valid_until, formatTime(s.expiry)), modifier = Modifier.tourStop(tour, "expiry"))
                    Spacer(Modifier.size(12.dp))
                    val sendText = stringResource(R.string.join_send_text, s.code)
                    PillButton(stringResource(R.string.join_send_code), onClick = {
                        val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                            .putExtra(Intent.EXTRA_TEXT, sendText)
                        context.startActivity(Intent.createChooser(send, null))
                    }, style = PillStyle.TONAL, modifier = Modifier.tourStop(tour, "sendcode"))
                    Spacer(Modifier.size(8.dp))
                    PillButton(stringResource(R.string.join_show_qr), onClick = { showQr = true }, style = PillStyle.TONAL, modifier = Modifier.tourStop(tour, "showqr"))
                } else if (s == null) {
                    Text(stringResource(R.string.join_sending))
                } else {
                    stateText(s)?.let { Text(stringResource(it)) }
                }
                Spacer(Modifier.size(12.dp))
                if (busy) Text(stringResource(R.string.join_sending))
                Spacer(Modifier.size(12.dp))
                when (s) {
                    is JoinState.Waiting, JoinState.NoRelay, JoinState.NotSaved -> {
                        PillButton(stringResource(R.string.join_check), onClick = { joins.check(listId) }, style = PillStyle.TONAL)
                        Spacer(Modifier.size(8.dp))
                        PillButton(
                            stringResource(R.string.join_cancel_request),
                            onClick = { joins.cancel(listId); onLeave() },
                            style = PillStyle.TEXT,
                            modifier = Modifier.widthIn(min = 48.dp).tourStop(tour, "cancelreq"),
                        )
                    }
                    JoinState.AlreadyMember -> PillButton(stringResource(R.string.join_open_list), onClick = { onOpenList(listId) })
                    null, is JoinState.Joined, JoinState.NoRequest -> Unit
                    JoinState.Expired, JoinState.NoLongerValid, JoinState.Cancelled, JoinState.KeyFileDamaged,
                    JoinState.BrokenLink, JoinState.NewerVersion, JoinState.BadName, JoinState.ListMoving,
                    -> PillButton(stringResource(R.string.join_close), onClick = { joins.cancel(listId); onLeave() }, style = PillStyle.TONAL)
                }
            }
        }
    }
    TourOverlay(stops = WAITING_TOUR, tour = tour)
    if (showQr && state is JoinState.Waiting) {
        val code = (state as JoinState.Waiting).code
        AlertDialog(
            onDismissRequest = { showQr = false },
            title = { Text(stringResource(R.string.join_qr_title)) },
            text = { QrCode(text = code, contentDescription = code, modifier = Modifier.fillMaxWidth()) },
            confirmButton = { DialogButton(stringResource(R.string.join_close)) { showQr = false } },
        )
    }
}

/** The tour of the invitation view. A stop whose part is not on screen is skipped. */
private val INVITATION_TOUR = listOf(
    TourStop("help", R.string.tour_join_help_title, R.string.tour_join_help),
    TourStop("invitation", R.string.tour_join_invitation_title, R.string.tour_join_invitation),
    TourStop("code", R.string.tour_join_code_title, R.string.tour_join_code),
    TourStop("expiry", R.string.tour_join_expiry_title, R.string.tour_join_expiry),
    TourStop("name", R.string.tour_join_name_title, R.string.tour_join_name),
    TourStop("request", R.string.tour_join_request_title, R.string.tour_join_request),
    TourStop("scan", R.string.tour_join_scan_title, R.string.tour_join_scan),
    TourStop("cancel", R.string.tour_join_cancel_title, R.string.tour_join_cancel),
)

/** The tour of the waiting card. */
private val WAITING_TOUR = listOf(
    TourStop("help", R.string.tour_join_help_title, R.string.tour_join_help),
    TourStop("wait", R.string.tour_join_wait_title, R.string.tour_join_wait),
    TourStop("why", R.string.tour_join_why_title, R.string.tour_join_why),
    TourStop("code", R.string.tour_join_owncode_title, R.string.tour_join_owncode),
    TourStop("expiry", R.string.tour_join_expiry_title, R.string.tour_join_expiry),
    TourStop("sendcode", R.string.tour_join_send_title, R.string.tour_join_send),
    TourStop("showqr", R.string.tour_join_qr_title, R.string.tour_join_qr),
    TourStop("cancelreq", R.string.tour_join_cancelreq_title, R.string.tour_join_cancelreq),
)

/** Why the text is not an invitation: the text for a missing, cut, expired or newer link. */
@StringRes
private fun problemText(parsed: LinkResult?): Int = when (parsed) {
    LinkResult.Expired -> R.string.join_expired
    is LinkResult.NewerVersion -> R.string.join_newer
    LinkResult.Broken -> R.string.join_broken
    null, is LinkResult.Ok -> R.string.join_none
}

/** The text of an answer that the invitation view shows under its buttons; null when the answer needs no text. */
@StringRes
private fun stateText(state: JoinState): Int? = when (state) {
    JoinState.Cancelled -> R.string.join_cancelled
    JoinState.AlreadyMember -> R.string.join_already
    JoinState.Expired -> R.string.join_expired
    JoinState.NoLongerValid -> R.string.join_no_longer
    JoinState.NoRelay -> R.string.join_no_relay
    JoinState.BrokenLink -> R.string.join_broken
    JoinState.NewerVersion -> R.string.join_newer
    JoinState.KeyFileDamaged -> R.string.keyfile_damaged
    JoinState.NotSaved -> R.string.save_failed_setting
    JoinState.ListMoving -> R.string.join_list_moving
    JoinState.BadName, JoinState.NoRequest, is JoinState.Waiting, is JoinState.Joined -> null
}

private const val CHECK_EVERY_MS = 10_000L

private fun formatTime(seconds: Long): String =
    DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
        .withZone(ZoneId.systemDefault())
        .format(Instant.ofEpochSecond(seconds))
