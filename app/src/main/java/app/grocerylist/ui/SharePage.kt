package app.grocerylist.ui

import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.relocation.BringIntoViewRequester
import app.grocerylist.ui.components.ButtonRow
import android.content.Intent
import android.text.format.DateUtils
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.repeatOnLifecycle
import app.grocerylist.R
import app.grocerylist.crypto.Base64Text
import app.grocerylist.data.Access
import app.grocerylist.messages.InviteLink
import app.grocerylist.messages.JoinRequest
import app.grocerylist.messages.Limits
import app.grocerylist.shared.ListState
import app.grocerylist.shared.safeText
import app.grocerylist.sync.InvitationRequests
import app.grocerylist.sync.Members
import app.grocerylist.sync.PendingRequest
import app.grocerylist.sync.RelayLine
import app.grocerylist.sync.SizeLevel
import app.grocerylist.sync.toStatus
import app.grocerylist.ui.components.CodeField
import app.grocerylist.ui.components.ConfirmDialog
import app.grocerylist.ui.components.FormField
import app.grocerylist.ui.components.HelpButton
import app.grocerylist.ui.components.MessageDialog
import app.grocerylist.ui.components.PillButton
import app.grocerylist.ui.components.PillStyle
import app.grocerylist.ui.components.QrCode
import app.grocerylist.ui.components.SwitchRow
import app.grocerylist.ui.components.TopBarBack
import app.grocerylist.ui.components.codeIsComplete
import app.grocerylist.ui.components.filterCode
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
 * The Share page. Before the first share it asks for the creator's name and says what a lost creator phone
 * means; after it, it shows the invitation, the requests, the members and the relays of the list. All work runs in
 * [ShareTools], in the app's scope. The window is secured while the page is open: the QR code and the names stay out
 * of the recent-apps picture.
 */
@Composable
fun SharePage(listId: String, tools: ShareTools, onBack: () -> Unit) {
    SecureWhileOpen()
    val state by produceState<ListState?>(null, listId) { tools.store.observe(listId).collect { value = it } }
    val local by tools.store.observeLocal(listId).collectAsState(initial = null)
    val access by produceState<Access?>(null, local) { value = tools.lists.access(listId) }
    val work = tools.work(listId)
    val busy by work.busy.collectAsState()
    val notice by work.notice.collectAsState()
    val open by work.open.collectAsState()
    val checking by work.checking.collectAsState()
    val code by work.typedCode.collectAsState()
    val s = state
    val l = local
    val members by produceState<Members?>(null, s, l, access) { value = if (s == null || access != Access.WRITABLE) null else tools.remove.members(listId) }
    val lines by produceState<List<RelayLine>>(emptyList(), s, l) { value = tools.relays.relays(listId).orEmpty() }

    var now by remember { mutableLongStateOf(tools.clock()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(TICK_MS)
            now = tools.clock()
        }
    }
    val shared = s != null && s.relays.isNotEmpty()
    val writable = access == Access.WRITABLE && l?.notInList != true
    val invitation = s?.let { currentInvitation(it.invitations.values, now) }
    val isCreator = l != null && l.ownMemberPub == l.creatorPub

    // The requests are read on opening, on resume and every 30 seconds while an invitation is open and the app is started.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(invitation?.id, writable) {
        if (shared && writable && invitation != null) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                tools.check(listId)
                while (true) {
                    delay(CHECK_MS)
                    tools.check(listId)
                }
            }
        }
    }
    DisposableEffect(lifecycle, invitation?.id, writable) {
        val observer = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME && shared && writable && invitation != null) tools.check(listId) }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }

    var creatorName by rememberSaveable { mutableStateOf("") }
    var single by rememberSaveable { mutableStateOf(false) }
    var scanning by rememberSaveable { mutableStateOf(false) }
    var closing by rememberSaveable { mutableStateOf(false) }
    var showHidden by rememberSaveable { mutableStateOf(false) }
    var approveJoiner by rememberSaveable { mutableStateOf<String?>(null) }
    var approveName by rememberSaveable { mutableStateOf("") }
    var approveInvitation by rememberSaveable { mutableStateOf("") }
    var deletingCopy by rememberSaveable { mutableStateOf(false) }
    var deleteProblem by rememberSaveable { mutableStateOf<Int?>(null) }
    val tour = rememberTour()
    val writes = rememberWrites()
    val context = LocalContext.current
    val resources = androidx.compose.ui.platform.LocalResources.current
    val listId16 = remember(listId) { Base64Text.decodeUrl(listId) }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState())) {
            TopBarBack(
                stringResource(R.string.share_title),
                onBack,
                trailing = { HelpButton({ tour.start() }, Modifier.tourStop(tour, "help")) },
            )
            Column(Modifier.padding(horizontal = 24.dp).navigationBarsPadding()) {
                if (s == null || l == null || access == null) {
                    Text(stringResource(R.string.share_loading))
                } else if (!shared) {
                    FirstShare(
                        name = creatorName,
                        onName = { creatorName = it },
                        busy = busy,
                        writable = access == Access.WRITABLE,
                        readOnlyText = access?.readOnlyTextRes(),
                        tour = tour,
                        onShare = { tools.shareList(listId, creatorName) },
                    )
                } else {
                    val status = l.toStatus()
                    Banners(status, members, s, writable = access == Access.WRITABLE, refusedClock = clockLooksWrong(status.relays.values.filter { it.status == "REFUSED" }.map { it.message }))
                    if (!writable) {
                        Spacer(Modifier.size(8.dp))
                        val readOnly = access?.readOnlyTextRes()
                        if (readOnly != null) Text(stringResource(readOnly), color = appColors().textSecondary)
                        Spacer(Modifier.size(12.dp))
                        PillButton(
                            stringResource(R.string.share_delete_copy),
                            onClick = { deletingCopy = true },
                            style = PillStyle.TONAL,
                            enabled = !busy,
                            modifier = Modifier.tourStop(tour, "deletecopy"),
                        )
                    } else {
                        InvitationSection(
                            listId = listId,
                            tools = tools,
                            invitation = invitation,
                            isCreator = isCreator,
                            single = single,
                            onSingle = { single = it },
                            busy = busy,
                            listId16 = listId16,
                            relayKey = l.relayReport,
                            now = now,
                            tour = tour,
                            onNew = { tools.newInvitation(listId, single) },
                            onClose = { closing = true },
                            onSend = { link ->
                                val send = Intent(Intent.ACTION_SEND).setType("text/plain")
                                    .putExtra(Intent.EXTRA_TEXT, resources.getString(R.string.share_send_text, link))
                                context.startActivity(Intent.createChooser(send, null))
                            },
                        )
                        if (invitation != null) {
                            RequestsSection(
                                open = open?.invitations.orEmpty(),
                                reached = open?.reached ?: true,
                                loaded = open != null,
                                checking = checking,
                                code = code,
                                busy = busy,
                                showHidden = showHidden,
                                full = (members?.rows?.size ?: 0) >= Limits.MAX_MEMBERS,
                                listId16 = listId16,
                                isCreator = isCreator,
                                tour = tour,
                                onShowHidden = { showHidden = it },
                                onCode = { work.typedCode.value = filterCode(it) },
                                onScan = { scanning = true },
                                onCheck = { tools.check(listId) },
                                onHide = { tools.hide(listId, it, true) },
                                onUnhide = { tools.hide(listId, it, false) },
                                onApprove = { r ->
                                    approveJoiner = r.joiner
                                    approveName = safeText(r.name)
                                    approveInvitation = r.invitationId
                                },
                            )
                        }
                        MembersSection(
                            listId = listId,
                            tools = tools,
                            members = members,
                            ownKey = l.ownMemberPub,
                            isCreator = isCreator,
                            relayHosts = s.relays.sorted(),
                            now = now,
                            busy = busy,
                            tour = tour,
                        )
                        RelaysSection(
                            listId = listId,
                            tools = tools,
                            accepted = status.acceptedRelays,
                            total = s.relays.size,
                            amber = status.amber,
                            lines = lines,
                            busy = busy,
                            tour = tour,
                        )
                    }
                }
                if (busy) {
                    Spacer(Modifier.size(12.dp))
                    Text(stringResource(R.string.share_working), color = appColors().textSecondary)
                }
                notice?.let {
                    Spacer(Modifier.size(12.dp))
                    // It stands under the whole page: scrolled into view, so that it is seen where the person tapped.
                    val inView = remember { BringIntoViewRequester() }
                    LaunchedEffect(it) { inView.bringIntoView() }
                    Text(noticeText(it), modifier = Modifier.bringIntoViewRequester(inView).semantics { heading(); liveRegion = LiveRegionMode.Polite })
                }
                Spacer(Modifier.size(24.dp))
            }
        }
        TourOverlay(stops = SHARE_TOUR, tour = tour)
    }

    if (scanning) {
        ScannerDialog(onResult = { scanning = false; work.typedCode.value = filterCode(it) }, onCancel = { scanning = false })
    }
    approveJoiner?.let { joiner ->
        ConfirmDialog(
            title = stringResource(R.string.share_approve_title, screenName(approveName)),
            text = stringResource(R.string.share_approve_text),
            confirm = stringResource(R.string.share_approve),
            onConfirm = {
                approveJoiner = null
                tools.approve(listId, approveInvitation, joiner, approveName)
            },
            onDismiss = { approveJoiner = null },
        )
    }
    if (closing) {
        ConfirmDialog(
            title = stringResource(R.string.share_close_title),
            text = stringResource(R.string.share_close_text),
            confirm = stringResource(R.string.share_close),
            onConfirm = { closing = false; invitation?.let { tools.closeInvitation(listId, it.id) } },
            onDismiss = { closing = false },
        )
    }
    if (deletingCopy) {
        ConfirmDialog(
            title = stringResource(R.string.share_delete_copy_title),
            text = stringResource(R.string.share_delete_copy_text),
            confirm = stringResource(R.string.share_delete_copy_confirm),
            onConfirm = {
                deletingCopy = false
                writes.launch { val r = tools.deleteShared(listId); if (r == null) onBack() else deleteProblem = r }
            },
            onDismiss = { deletingCopy = false },
        )
    }
    deleteProblem?.let { MessageDialog(stringResource(it)) { deleteProblem = null } }
}

@Composable
private fun noticeText(n: Notice): String = if (n.arg != null) stringResource(n.res, n.arg) else stringResource(n.res)

/** The creator's name field, the sentence about a lost creator phone, and Share. */
@Composable
private fun FirstShare(
    name: String,
    onName: (String) -> Unit,
    busy: Boolean,
    writable: Boolean,
    readOnlyText: Int?,
    tour: app.grocerylist.ui.tour.TourState,
    onShare: () -> Unit,
) {
    Text(stringResource(R.string.share_first_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.semantics { heading() })
    Spacer(Modifier.size(8.dp))
    if (!writable) {
        Text(stringResource(readOnlyText ?: R.string.share_r_no_keys))
        return
    }
    Text(stringResource(R.string.share_first_text))
    Spacer(Modifier.size(12.dp))
    FormField(name, onName, stringResource(R.string.share_creator_name), modifier = Modifier.tourStop(tour, "creator"))
    Spacer(Modifier.size(12.dp))
    Text(stringResource(R.string.share_lost_phone), modifier = Modifier.tourStop(tour, "lostphone"), color = appColors().amber)
    Spacer(Modifier.size(12.dp))
    PillButton(
        stringResource(if (busy) R.string.share_sharing else R.string.share_start),
        onClick = onShare,
        enabled = !busy,
        modifier = Modifier.tourStop(tour, "start"),
    )
}

/** The four full states and the size notices, each in words. Amber text also names the problem. */
@Composable
private fun Banners(status: app.grocerylist.sync.ListSyncStatus, members: Members?, s: ListState, writable: Boolean, refusedClock: Boolean) {
    val t = appColors()
    if (status.notInList) {
        Text(stringResource(R.string.share_not_in_list), color = t.amber, modifier = Modifier.padding(top = 8.dp))
    }
    if (members != null && members.rows.size >= members.limit) {
        Text(stringResource(R.string.share_full, members.limit), color = t.amber, modifier = Modifier.padding(top = 8.dp))
    }
    val percent = status.sizeBytes * 100 / Limits.RELAY_BYTES
    when (status.sizeLevel) {
        SizeLevel.OK -> Unit
        SizeLevel.WARN -> Text(stringResource(R.string.share_size_warn, percent), color = t.amber, modifier = Modifier.padding(top = 8.dp))
        SizeLevel.REFUSE -> Text(stringResource(R.string.share_size_refuse, percent), color = t.amber, modifier = Modifier.padding(top = 8.dp))
        SizeLevel.OVER -> Text(stringResource(R.string.share_size_over), color = t.amber, modifier = Modifier.padding(top = 8.dp))
    }
    if (refusedClock) Text(stringResource(R.string.share_clock), color = t.amber, modifier = Modifier.padding(top = 8.dp))
}

/** The QR code and link of the newest open invitation, its expiry, New invitation and Close invitation. */
@Composable
private fun InvitationSection(
    listId: String,
    tools: ShareTools,
    invitation: app.grocerylist.shared.Invitation?,
    isCreator: Boolean,
    single: Boolean,
    onSingle: (Boolean) -> Unit,
    busy: Boolean,
    listId16: ByteArray?,
    relayKey: String,
    now: Long,
    tour: app.grocerylist.ui.tour.TourState,
    onNew: () -> Unit,
    onClose: () -> Unit,
    onSend: (String) -> Unit,
) {
    SectionTitle(R.string.share_invitation_title)
    val link by produceState<String?>(null, invitation, relayKey) { value = invitation?.let { tools.linkOf(listId, it) } }
    val shown = link
    if (invitation != null && shown != null) {
        QrCode(shown, stringResource(R.string.share_qr_description), Modifier.fillMaxWidth().tourStop(tour, "qr"))
        Spacer(Modifier.size(8.dp))
        if (listId16 != null) Text(stringResource(R.string.share_list_code, InviteLink.listCode(listId16)), modifier = Modifier.tourStop(tour, "listcode"))
        Text(stringResource(R.string.share_valid_until, formatTime(invitation.created + app.grocerylist.sync.Invitations.EXPIRY_S)), modifier = Modifier.tourStop(tour, "expiry"))
        if (invitation.single) Text(stringResource(R.string.share_single_note))
        Spacer(Modifier.size(8.dp))
        PillButton(stringResource(R.string.share_send_link), onClick = { onSend(shown) }, style = PillStyle.TONAL, modifier = Modifier.tourStop(tour, "send"))
    } else {
        Text(stringResource(R.string.share_no_invitation), modifier = Modifier.tourStop(tour, "expiry"))
    }
    Spacer(Modifier.size(8.dp))
    SwitchRow(stringResource(R.string.share_single), single, onSingle, modifier = Modifier.tourStop(tour, "single"))
    PillButton(
        stringResource(R.string.share_new_invitation),
        onClick = onNew,
        enabled = !busy,
        modifier = Modifier.tourStop(tour, "new"),
    )
    Spacer(Modifier.size(8.dp))
    if (isCreator) {
        if (invitation != null) {
            PillButton(stringResource(R.string.share_close), onClick = onClose, style = PillStyle.TEXT, enabled = !busy, modifier = Modifier.tourStop(tour, "close"))
        }
    } else {
        Text(stringResource(R.string.share_only_creator_closes), color = appColors().textSecondary, modifier = Modifier.tourStop(tour, "close"))
    }
}

@Composable
internal fun SectionTitle(res: Int, modifier: Modifier = Modifier) {
    Text(
        stringResource(res),
        style = MaterialTheme.typography.titleMedium,
        modifier = modifier.padding(top = 24.dp, bottom = 8.dp).semantics { heading() },
    )
}

/** Requests with their ages, the code field, Approve and Hide. The code is never printed beside a request. */
@Composable
private fun RequestsSection(
    open: List<InvitationRequests>,
    reached: Boolean,
    loaded: Boolean,
    checking: Boolean,
    code: String,
    busy: Boolean,
    showHidden: Boolean,
    full: Boolean,
    listId16: ByteArray?,
    isCreator: Boolean,
    tour: app.grocerylist.ui.tour.TourState,
    onShowHidden: (Boolean) -> Unit,
    onCode: (String) -> Unit,
    onScan: () -> Unit,
    onCheck: () -> Unit,
    onHide: (String) -> Unit,
    onUnhide: (String) -> Unit,
    onApprove: (PendingRequest) -> Unit,
) {
    SectionTitle(R.string.share_requests_title)
    val all = open.flatMap { it.requests }
    val hidden = open.flatMap { it.hidden }
    val complete = codeIsComplete(code)
    fun matches(r: PendingRequest) = listId16 != null && complete && JoinRequest.matches(JoinRequest.Request(r.joiner, r.name, 0L), listId16, code)
    val anyMatch = (all + hidden).any { matches(it) }
    if (full) Text(stringResource(R.string.share_requests_full), color = appColors().amber)
    CodeField(
        value = code,
        onValueChange = onCode,
        label = stringResource(R.string.share_code_label),
        modifier = Modifier.tourStop(tour, "code"),
        error = if (complete && !anyMatch && all.isNotEmpty()) stringResource(R.string.share_code_no_match) else null,
    )
    PillButton(stringResource(R.string.share_scan), onClick = onScan, style = PillStyle.TONAL, modifier = Modifier.tourStop(tour, "scan"))
    Text(stringResource(R.string.share_code_why), color = appColors().textSecondary, modifier = Modifier.padding(top = 8.dp).tourStop(tour, "why"))
    Spacer(Modifier.size(8.dp))
    PillButton(
        stringResource(if (checking) R.string.share_checking else R.string.share_check),
        onClick = onCheck,
        style = PillStyle.TEXT,
        enabled = !checking,
    )
    if (!reached) Text(stringResource(R.string.share_requests_partial), color = appColors().amber)
    if (loaded && all.isEmpty() && hidden.isEmpty()) Text(stringResource(R.string.share_requests_none))
    for (inv in open) {
        if (inv.flood) Text(stringResource(R.string.share_flood), color = appColors().amber, modifier = Modifier.padding(top = 8.dp).tourStop(tour, "flood"))
    }
    val usedBy = open.associate { it.invitationId to it.usedBy }
    for (r in all) {
        RequestRow(r, matches(r), usedBy[r.invitationId].orEmpty(), busy, onApprove = { onApprove(r) }, onHide = { onHide(r.joiner) }, tour = tour, first = r === all.first())
    }
    if (hidden.isNotEmpty()) {
        PillButton(
            stringResource(if (showHidden) R.string.share_hide_hidden else R.string.share_show_hidden, hidden.size),
            onClick = { onShowHidden(!showHidden) },
            style = PillStyle.TEXT,
            modifier = Modifier.tourStop(tour, "hidden"),
        )
        if (showHidden) for (r in hidden) {
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(screenName(r.name), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(ageText(r.ageSeconds), style = MaterialTheme.typography.bodySmall, color = appColors().textSecondary)
                    UsedByNote(usedBy[r.invitationId].orEmpty())
                }
                PillButton(stringResource(R.string.share_unhide), onClick = { onUnhide(r.joiner) }, style = PillStyle.TEXT, enabled = !busy)
            }
        }
    }
}

@Composable
private fun RequestRow(
    r: PendingRequest,
    matches: Boolean,
    usedBy: List<String>,
    busy: Boolean,
    onApprove: () -> Unit,
    onHide: () -> Unit,
    tour: app.grocerylist.ui.tour.TourState,
    first: Boolean,
) {
    Column(Modifier.fillMaxWidth().padding(top = 4.dp)) {
        Column {
            Text(screenName(r.name), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
            Text(ageText(r.ageSeconds), style = MaterialTheme.typography.bodySmall, color = appColors().textSecondary)
            UsedByNote(usedBy)
        }
        // The spoken label names the person, so that TalkBack does not leave it to the order of the rows.
        val who = screenName(r.name)
        val hideFor = stringResource(R.string.share_hide_for, who)
        val approveFor = stringResource(R.string.share_approve_for, who)
        ButtonRow(Modifier.fillMaxWidth(), equal = false) {
            PillButton(
                stringResource(R.string.share_hide),
                onClick = onHide,
                style = PillStyle.TEXT,
                enabled = !busy,
                modifier = Modifier.semantics { contentDescription = hideFor }.then(if (first) Modifier.tourStop(tour, "hide") else Modifier),
            )
            PillButton(
                stringResource(R.string.share_approve),
                onClick = onApprove,
                enabled = matches && !busy,
                modifier = Modifier.semantics { contentDescription = approveFor }.then(if (first) Modifier.tourStop(tour, "approve") else Modifier),
            )
        }
    }
}

/** Under a request: the people already approved with the invitation of that request. Nothing when none. */
@Composable
private fun UsedByNote(names: List<String>) {
    if (names.isEmpty()) return
    Text(
        stringResource(R.string.share_used_by, names.joinToString(", ") { screenName(it) }),
        style = MaterialTheme.typography.bodySmall,
        color = appColors().textSecondary,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun ageText(seconds: Long): String {
    val now = System.currentTimeMillis()
    return DateUtils.getRelativeTimeSpanString(now - seconds * 1000, now, DateUtils.MINUTE_IN_MILLIS).toString()
}

/** The relay line, "Relays of this list" and Stop using on this phone. */
@Composable
private fun RelaysSection(
    listId: String,
    tools: ShareTools,
    accepted: Int,
    total: Int,
    amber: Boolean,
    lines: List<RelayLine>,
    busy: Boolean,
    tour: app.grocerylist.ui.tour.TourState,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    var stopHost by rememberSaveable { mutableStateOf<String?>(null) }
    SectionTitle(R.string.share_relays_title)
    Text(
        stringResource(R.string.share_relay_line, accepted, total),
        color = if (amber) appColors().amber else appColors().textPrimary,
        modifier = Modifier.tourStop(tour, "relayline"),
    )
    if (amber) Text(stringResource(R.string.share_relay_amber), color = appColors().amber)
    PillButton(
        stringResource(if (expanded) R.string.share_relays_hide else R.string.share_relays_open),
        onClick = { expanded = !expanded },
        style = PillStyle.TONAL,
        modifier = Modifier.tourStop(tour, "relays"),
    )
    if (expanded) {
        for ((i, line) in lines.withIndex()) {
            Column(Modifier.padding(top = 8.dp)) {
                Text(safeText(line.host), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
                Text(
                    if (line.stopped) stringResource(R.string.share_p_stopped)
                    else stringResource(line.status.textRes()) + line.message.takeIf { it.isNotBlank() && line.status != null }?.let { " (${safeText(it).lineSequence().first().take(80)})" }.orEmpty(),
                    style = MaterialTheme.typography.bodySmall,
                    color = appColors().textSecondary,
                )
                val spoken = stringResource(if (line.stopped) R.string.share_use_again_for else R.string.share_stop_for, safeText(line.host))
                PillButton(
                    stringResource(if (line.stopped) R.string.share_use_again else R.string.share_stop_using),
                    onClick = { if (line.stopped) tools.useAgain(listId, line.host) else stopHost = line.host },
                    style = PillStyle.TEXT,
                    enabled = !busy,
                    modifier = Modifier.semantics { contentDescription = spoken }.then(if (i == 0) Modifier.tourStop(tour, "stop") else Modifier),
                )
            }
        }
    }
    stopHost?.let { host ->
        ConfirmDialog(
            title = stringResource(R.string.share_stop_title, safeText(host)),
            text = stringResource(R.string.share_stop_text),
            confirm = stringResource(R.string.share_stop_using),
            onConfirm = { stopHost = null; tools.stopUsing(listId, host) },
            onDismiss = { stopHost = null },
        )
    }
}

private const val TICK_MS = 30_000L
private const val CHECK_MS = 30_000L

private fun formatTime(seconds: Long): String =
    DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
        .withZone(ZoneId.systemDefault())
        .format(Instant.ofEpochSecond(seconds))

/** The tour of the Share page. A stop whose part is not on screen is skipped. */
private val SHARE_TOUR = listOf(
    TourStop("help", R.string.tour_share_help_title, R.string.tour_share_help),
    TourStop("creator", R.string.tour_share_creator_title, R.string.tour_share_creator),
    TourStop("lostphone", R.string.tour_share_lost_title, R.string.tour_share_lost),
    TourStop("start", R.string.tour_share_start_title, R.string.tour_share_start),
    TourStop("qr", R.string.tour_share_qr_title, R.string.tour_share_qr),
    TourStop("send", R.string.tour_share_send_title, R.string.tour_share_send),
    TourStop("expiry", R.string.tour_share_expiry_title, R.string.tour_share_expiry),
    TourStop("single", R.string.tour_share_single_title, R.string.tour_share_single),
    TourStop("new", R.string.tour_share_new_title, R.string.tour_share_new),
    TourStop("listcode", R.string.tour_share_listcode_title, R.string.tour_share_listcode),
    TourStop("code", R.string.tour_share_code_title, R.string.tour_share_code),
    TourStop("scan", R.string.tour_share_scan_title, R.string.tour_share_scan),
    TourStop("why", R.string.tour_share_why_title, R.string.tour_share_why),
    TourStop("approve", R.string.tour_share_approve_title, R.string.tour_share_approve),
    TourStop("hide", R.string.tour_share_hide_title, R.string.tour_share_hide),
    TourStop("hidden", R.string.tour_share_hidden_title, R.string.tour_share_hidden),
    TourStop("flood", R.string.tour_share_flood_title, R.string.tour_share_flood),
    TourStop("close", R.string.tour_share_close_title, R.string.tour_share_close),
    TourStop("members", R.string.tour_share_members_title, R.string.tour_share_members),
    TourStop("memberrow", R.string.tour_share_memberrow_title, R.string.tour_share_memberrow),
    TourStop("notswitched", R.string.tour_share_notswitched_title, R.string.tour_share_notswitched),
    TourStop("remove", R.string.tour_share_remove_title, R.string.tour_share_remove),
    TourStop("leave", R.string.tour_share_leave_title, R.string.tour_share_leave),
    TourStop("relayline", R.string.tour_share_relayline_title, R.string.tour_share_relayline),
    TourStop("relays", R.string.tour_share_relays_title, R.string.tour_share_relays),
    TourStop("stop", R.string.tour_share_stop_title, R.string.tour_share_stop),
    TourStop("deletecopy", R.string.tour_share_deletecopy_title, R.string.tour_share_deletecopy),
)
