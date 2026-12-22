package app.grocerylist.ui

import android.text.format.DateUtils
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.grocerylist.R
import app.grocerylist.crypto.Crockford
import app.grocerylist.crypto.Hex
import app.grocerylist.shared.safeText
import app.grocerylist.sync.MemberRow
import app.grocerylist.sync.Members
import app.grocerylist.sync.RemovalPlan
import app.grocerylist.ui.components.CheckRow
import app.grocerylist.ui.components.ConfirmDialog
import app.grocerylist.ui.components.DialogButton
import app.grocerylist.ui.components.PillButton
import app.grocerylist.ui.components.PillStyle
import app.grocerylist.ui.tour.TourState
import app.grocerylist.ui.tour.tourStop

/** Silence of a member after which "last heard" turns amber. */
internal const val SILENCE_S = 3 * 24 * 3600L

/** The short code of a member key: its first 8 Crockford characters, in two groups, as the list code is made from the list id. */
internal fun memberCode(keyHex: String): String {
    val b = Hex.decode(keyHex) ?: return ""
    val c = Crockford.encode80(b.copyOf(10)).substring(0, 8)
    return c.substring(0, 4) + "-" + c.substring(4)
}

/** Heard from this member within the silence limit (or never heard: no warning, nothing to compare). */
internal fun silentTooLong(heardAt: Long?, now: Long): Boolean = heardAt != null && now - heardAt > SILENCE_S

/**
 * The Members section: name, key code, last heard, who added them, the creator mark, phones not switched. Remove for the
 * creator, Leave for the others.
 */
@Composable
internal fun MembersSection(
    listId: String,
    tools: ShareTools,
    members: Members?,
    ownKey: String,
    isCreator: Boolean,
    relayHosts: List<String>,
    now: Long,
    busy: Boolean,
    tour: TourState,
) {
    var removing by rememberSaveable { mutableStateOf<String?>(null) }
    var leaving by rememberSaveable { mutableStateOf(false) }
    SectionTitle(R.string.share_members_title)
    if (members == null) {
        Text(stringResource(R.string.share_members_unreadable))
        return
    }
    val names = members.rows.associate { it.key to displayName(it) }
    val creatorMark = stringResource(R.string.share_creator_mark)
    Text(pluralStringResource(R.plurals.share_members_count, members.rows.size, members.rows.size, members.limit), modifier = Modifier.tourStop(tour, "members"))
    val notSwitched = members.rows.count { it.notSwitched }
    if (isCreator && notSwitched > 0) {
        Text(
            pluralText(R.plurals.share_not_switched, notSwitched),
            color = appColors().amber,
            modifier = Modifier.padding(top = 4.dp).tourStop(tour, "notswitched"),
        )
    }
    for ((i, m) in members.rows.withIndex()) {
        val me = m.key == ownKey
        Column(Modifier.fillMaxWidth().padding(top = 12.dp).then(if (i == 0) Modifier.tourStop(tour, "memberrow") else Modifier)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(names.getValue(m.key), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f, fill = false))
                if (m.creator && names.getValue(m.key) != creatorMark) Text(creatorMark, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(start = 8.dp))
                if (me) Text(stringResource(R.string.share_you_mark), style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(start = 8.dp))
            }
            Text(stringResource(R.string.share_key_code, memberCode(m.key)), style = MaterialTheme.typography.bodySmall, color = appColors().textSecondary)
            m.addedBy?.let { by -> Text(stringResource(R.string.share_added_by, names[by] ?: stringResource(R.string.share_member_unnamed)), style = MaterialTheme.typography.bodySmall, color = appColors().textSecondary) }
            if (!me) {
                val heard = m.heardAt
                if (heard == null) {
                    Text(stringResource(R.string.share_not_heard), style = MaterialTheme.typography.bodySmall, color = appColors().textSecondary)
                } else {
                    val ago = DateUtils.getRelativeTimeSpanString(heard * 1000, now * 1000, DateUtils.MINUTE_IN_MILLIS).toString()
                    if (silentTooLong(heard, now)) {
                        Text(stringResource(R.string.share_heard_amber, ago), style = MaterialTheme.typography.bodySmall, color = appColors().amber)
                        Text(stringResource(R.string.share_no_common_relay, names.getValue(m.key), relayHosts.joinToString(", ") { safeText(it) }), style = MaterialTheme.typography.bodySmall, color = appColors().amber)
                    } else {
                        Text(stringResource(R.string.share_heard, ago), style = MaterialTheme.typography.bodySmall, color = appColors().textSecondary)
                    }
                }
                if (m.notSwitched) Text(stringResource(R.string.share_not_switched_row), style = MaterialTheme.typography.bodySmall, color = appColors().amber)
            }
            if (isCreator && !m.creator) {
                val removeFor = stringResource(R.string.share_remove_for, names.getValue(m.key))
                PillButton(
                    stringResource(R.string.share_remove),
                    onClick = { removing = m.key },
                    style = PillStyle.TEXT,
                    enabled = !busy,
                    modifier = Modifier.semantics { contentDescription = removeFor }
                        .then(if (members.rows.indexOfFirst { !it.creator } == i) Modifier.tourStop(tour, "remove") else Modifier),
                )
            }
        }
    }
    Spacer(Modifier.size(12.dp))
    if (isCreator) {
        Text(stringResource(R.string.share_creator_note), color = appColors().textSecondary)
    } else {
        PillButton(stringResource(R.string.share_leave), onClick = { leaving = true }, style = PillStyle.TONAL, enabled = !busy, modifier = Modifier.tourStop(tour, "leave"))
    }
    removing?.let { key ->
        val row = members.rows.firstOrNull { it.key == key }
        if (row == null) removing = null else RemoveDialog(listId, tools, row, names, onClose = { removing = null })
    }
    if (leaving) {
        ConfirmDialog(
            title = stringResource(R.string.share_leave_title),
            text = stringResource(R.string.share_leave_text),
            confirm = stringResource(R.string.share_leave),
            onConfirm = { leaving = false; tools.leaveList(listId) },
            onDismiss = { leaving = false },
        )
    }
}

/** The name of a member, as [screenName] shows it. The creator without a name is "Creator", anyone else without one "Member". */
@Composable
private fun displayName(m: MemberRow): String =
    m.name?.let { screenName(it).ifBlank { null } } ?: stringResource(if (m.creator) R.string.share_creator_unnamed else R.string.share_member_unnamed)

@Composable
private fun pluralText(res: Int, n: Int): String = androidx.compose.ui.res.pluralStringResource(res, n, n)

/**
 * Remove: the people this member added are listed, each removed too unless the creator keeps them. What the creator
 * saw is what is sent as [RemovalPlan]: if the people changed meanwhile, nothing is removed and the dialog asks again.
 */
@Composable
private fun RemoveDialog(listId: String, tools: ShareTools, row: MemberRow, names: Map<String, String>, onClose: () -> Unit) {
    val plan by produceState<RemovalPlan?>(null, row.key) { value = tools.remove.removalPlan(listId, row.key) }
    var keep by rememberSaveable { mutableStateOf(emptyList<String>()) }
    val p = plan
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.share_remove_title, names.getValue(row.key))) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.share_remove_text))
                if (p != null && p.addedBelow.isNotEmpty()) {
                    Spacer(Modifier.size(12.dp))
                    Text(stringResource(R.string.share_remove_added, names.getValue(row.key)))
                    for (k in p.addedBelow) {
                        CheckRow(
                            label = stringResource(R.string.share_remove_keep, names[k] ?: stringResource(R.string.share_member_unnamed)),
                            checked = k in keep,
                            onChange = { on -> keep = if (on) keep + k else keep - k },
                        )
                    }
                }
                if (p == null) Text(stringResource(R.string.share_remove_loading), modifier = Modifier.padding(top = 8.dp))
            }
        },
        confirmButton = {
            DialogButton(stringResource(R.string.share_remove_confirm)) {
                if (p != null) {
                    onClose()
                    tools.remove(listId, row.key, keep.toSet(), p.addedBelow.toSet())
                }
            }
        },
        dismissButton = { DialogButton(stringResource(R.string.cancel), onClose) },
    )
}
