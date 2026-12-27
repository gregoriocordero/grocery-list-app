package app.grocerylist.ui.components

import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.border
import androidx.compose.ui.text.style.TextOverflow as Overflow
import app.grocerylist.R
import app.grocerylist.ui.appColors
import java.util.Locale

/** Page title with the help button (?) on the right. The title is a heading for TalkBack. */
@Composable
fun ScreenTitle(
    text: String,
    onHelp: (() -> Unit)?,
    modifier: Modifier = Modifier,
    helpModifier: Modifier = Modifier,
    trailing: @Composable (() -> Unit)? = null,
    afterHelp: @Composable (() -> Unit)? = null,
) {
    Row(
        modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp, top = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.headlineMedium,
            color = appColors().textPrimary,
            modifier = Modifier.weight(1f).semantics { heading() },
        )
        trailing?.invoke()
        if (onHelp != null) {
            IconButton(onClick = onHelp, modifier = helpModifier.size(48.dp)) {
                Icon(HelpIcon, contentDescription = stringResource(R.string.help_open), tint = appColors().textPrimary)
            }
        }
        afterHelp?.invoke()
    }
}

/** Top bar of a page with a back arrow (48 dp target) and an optional trailing slot. */
@Composable
fun TopBarBack(title: String, onBack: () -> Unit, trailing: @Composable (() -> Unit)? = null) {
    val t = appColors()
    Row(
        Modifier.fillMaxWidth().statusBarsPadding().heightIn(min = 56.dp).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onBack, modifier = Modifier.size(48.dp)) {
            Icon(BackIcon, contentDescription = stringResource(R.string.back), tint = t.textPrimary)
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = t.textPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(start = 4.dp),
        )
        trailing?.invoke()
    }
}

/** Caption over a group of rows. Category names are shown in sentence case; the stored name is not changed. */
@Composable
fun SectionHeader(text: String, top: androidx.compose.ui.unit.Dp = 28.dp, start: androidx.compose.ui.unit.Dp = 24.dp) {
    Text(
        text = sentenceCase(text),
        style = MaterialTheme.typography.labelMedium,
        color = appColors().textSecondary,
        modifier = Modifier.padding(start = start, top = top, bottom = 4.dp).semantics { heading() },
    )
}

/**
 * "CEREALI E DERIVATI" becomes "Cereali e derivati" (Italian rules for lower case and accents). Only a name that is all
 * capital letters changes: "USB cables" and "iPhone case" stay as typed.
 */
fun sentenceCase(text: String, locale: Locale = Locale.getDefault()): String =
    if (text == text.uppercase(locale) && text != text.lowercase(locale)) {
        text.lowercase(locale).replaceFirstChar { it.titlecase(locale) }
    } else {
        text
    }

/** Row of 56 dp minimum height; the whole row is the target. [chevron] adds the arrow at the end. */
@Composable
fun ListRow(
    label: String,
    modifier: Modifier = Modifier,
    supporting: String? = null,
    chevron: Boolean = false,
    onClick: (() -> Unit)? = null,
    leading: (@Composable () -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    longClickLabel: String = "",
) {
    val t = appColors()
    Row(
        modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .then(
                when {
                    onClick == null -> Modifier
                    onLongClick == null -> Modifier.clickable(role = Role.Button, onClick = onClick).tapHaptics()
                    else -> Modifier.tapOrLongPress(Role.Button, longClickLabel, onLongClick, onClick)
                },
            )
            .padding(horizontal = 24.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        leading?.invoke()
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge, color = t.textPrimary)
            if (supporting != null) {
                Text(supporting, style = MaterialTheme.typography.bodySmall, color = t.textSecondary)
            }
        }
        if (chevron) {
            Icon(ChevronRightIcon, contentDescription = null, tint = t.textSecondary, modifier = Modifier.padding(start = 4.dp).size(20.dp))
        }
    }
}

/** Circle that shows a tick: a 56 dp target around a 28 dp circle. Filled with a check when [checked]. */
@Composable
fun TickCircle(checked: Boolean, label: String, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier, onLongPress: (() -> Unit)? = null) {
    val t = appColors()
    val press = if (onLongPress == null) {
        Modifier.toggleable(value = checked, role = Role.Checkbox, onValueChange = onChange).tapHaptics()
    } else {
        Modifier.tapOrLongPress(Role.Checkbox, stringResource(R.string.list_tick_other_number), onLongPress) { onChange(!checked) }
            .semantics { toggleableState = ToggleableState(checked) }
    }
    Box(
        modifier
            .size(56.dp)
            .then(press)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(28.dp).clip(CircleShape)
                .background(if (checked) t.textPrimary else Color.Transparent)
                .border(1.6.dp, t.textPrimary, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (checked) Icon(CheckIcon, contentDescription = null, tint = t.background, modifier = Modifier.size(18.dp))
        }
    }
}

/** A row with a switch: the whole row toggles, and TalkBack hears one switch. */
@Composable
fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier, supporting: String? = null) {
    val t = appColors()
    Row(
        modifier.fillMaxWidth().heightIn(min = 56.dp)
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange)
            .tapHaptics()
            .padding(horizontal = 24.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyLarge, color = t.textPrimary)
            if (supporting != null) Text(supporting, style = MaterialTheme.typography.bodySmall, color = t.textSecondary)
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}

/** A row with a checkbox, for "to buy". The whole row toggles. */
@Composable
fun CheckRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    val t = appColors()
    Row(
        modifier.fillMaxWidth().heightIn(min = 56.dp)
            .toggleable(value = checked, role = Role.Checkbox, onValueChange = onChange)
            .tapHaptics()
            .padding(horizontal = 24.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge, color = t.textPrimary, modifier = Modifier.weight(1f))
        Checkbox(checked = checked, onCheckedChange = null)
    }
}

enum class PillStyle { PRIMARY, TONAL, TEXT }

/** Pill button: primary is ink-filled (56 dp), tonal has the fill (52 dp), text has no fill (48 dp). */
@Composable
fun PillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: PillStyle = PillStyle.PRIMARY,
    enabled: Boolean = true,
) {
    val t = appColors()
    val fill = when (style) {
        PillStyle.PRIMARY -> t.textPrimary
        PillStyle.TONAL -> t.fill
        PillStyle.TEXT -> Color.Transparent
    }
    Box(
        modifier
            .alpha(if (enabled) 1f else 0.4f)
            .clip(RoundedCornerShape(50))
            .background(fill)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .tapHaptics()
            .heightIn(min = when (style) { PillStyle.PRIMARY -> 56.dp; PillStyle.TONAL -> 52.dp; PillStyle.TEXT -> 48.dp })
            // Vertical room for two lines at large font scales; one line keeps the minimum height.
            .padding(horizontal = if (style == PillStyle.TEXT) 8.dp else 24.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.titleMedium,
            color = if (style == PillStyle.PRIMARY) t.background else t.textPrimary,
            textAlign = TextAlign.Center,
        )
    }
}

/**
 * Buttons side by side while each gets at least its longest word; otherwise one below the other in full width.
 * [equal] gives them the same width; without it each keeps its own, and the last (or only) one stands at the end.
 */
@Composable
fun ButtonRow(modifier: Modifier = Modifier, equal: Boolean = true, content: @Composable () -> Unit) {
    Layout(content, modifier) { buttons, constraints ->
        val gap = 8.dp.roundToPx()
        val width = constraints.maxWidth
        val share = (width - gap * (buttons.size - 1)) / buttons.size.coerceAtLeast(1)
        val own = if (equal) emptyList() else buttons.map { it.maxIntrinsicWidth(constraints.maxHeight) }
        val fits = if (equal) buttons.all { it.minIntrinsicWidth(constraints.maxHeight) <= share }
        else own.sum() + gap * (buttons.size - 1) <= width
        val placeables = buttons.mapIndexed { i, button ->
            val w = if (!fits) width else if (equal) share else own[i]
            button.measure(Constraints(minWidth = w, maxWidth = w))
        }
        val height = if (fits) placeables.maxOfOrNull { it.height } ?: 0
        else placeables.sumOf { it.height } + gap * (placeables.size - 1)
        layout(width, height) {
            var x = 0
            var y = 0
            placeables.forEachIndexed { i, p ->
                if (!fits) {
                    p.placeRelative(0, y)
                    y += p.height + gap
                } else {
                    if (!equal && i == placeables.lastIndex) x = width - p.width
                    p.placeRelative(x, (height - p.height) / 2)
                    x += p.width + gap
                }
            }
        }
    }
}

/** Chips in a row that wraps. The selected chip has the fill and a 1.5 dp border, so it is not told by colour alone. */
@Composable
fun Segmented(options: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    val t = appColors()
    FlowRow(modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        options.forEachIndexed { index, label ->
            val isSelected = index == selected
            Box(
                Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp).selectable(selected = isSelected, role = Role.Tab, onClick = { onSelect(index) }),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier.heightIn(min = 32.dp)
                        .clip(CircleShape)
                        .background(if (isSelected) t.fill else Color.Transparent)
                        .border(if (isSelected) 1.5.dp else 0.dp, t.textPrimary, CircleShape)
                        .padding(horizontal = 14.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = if (isSelected) FontWeight.Medium else FontWeight.Normal),
                        color = if (isSelected) t.textPrimary else t.textSecondary,
                        maxLines = 1,
                        overflow = Overflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/** Single-line text field on the fill colour. [error] is shown under it. */
@Composable
fun FormField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    error: String? = null,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
) {
    val t = appColors()
    TextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.fillMaxWidth(),
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = keyboardOptions,
        isError = error != null,
        supportingText = if (error == null) null else ({ Text(error) }),
        shape = RoundedCornerShape(14.dp),
        colors = TextFieldDefaults.colors(
            focusedContainerColor = t.fill,
            unfocusedContainerColor = t.fill,
            disabledContainerColor = t.fill,
            errorContainerColor = t.fill,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
            errorIndicatorColor = Color.Transparent,
        ),
    )
}

/** One centred secondary line for an empty list. */
@Composable
fun EmptyState(text: String, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 48.dp), contentAlignment = Alignment.Center) {
        Text(text, style = MaterialTheme.typography.bodyLarge, color = appColors().textSecondary, textAlign = TextAlign.Center)
    }
}

/** A dialog with a text, a confirm and a dismiss button (48 dp targets). */
@Composable
fun ConfirmDialog(title: String, text: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        modifier = Modifier.tapHaptics(),
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = { DialogButton(confirm, onConfirm) },
        dismissButton = { DialogButton(stringResource(R.string.cancel), onDismiss) },
    )
}

/** A dialog with one line of text and one button. */
@Composable
fun MessageDialog(text: String, onClose: () -> Unit) {
    AlertDialog(
        modifier = Modifier.tapHaptics(),
        onDismissRequest = onClose,
        text = { Text(text) },
        confirmButton = { DialogButton(stringResource(R.string.ok), onClose) },
    )
}

/** Help button (?) of a page, 48 dp, with the tap feedback. */
@Composable
fun HelpButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    IconButton(onClick = onClick, modifier = modifier.size(48.dp).tapHaptics()) {
        Icon(HelpIcon, contentDescription = stringResource(R.string.help_open), tint = appColors().textPrimary)
    }
}

/**
 * A dialog with a name field. [validate] returns the message to show, or null when the text may be used.
 * The message appears after the first tap on the confirm button. [extra] is content under the field.
 */
@Composable
fun TextInputDialog(
    title: String,
    label: String,
    confirm: String,
    validate: (String) -> String?,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
    extra: (@Composable () -> Unit)? = null,
    start: String = "",
) {
    var text by rememberSaveable { mutableStateOf(start) }
    var tried by rememberSaveable { mutableStateOf(false) }
    val error = if (tried) validate(text) else null
    AlertDialog(
        modifier = Modifier.tapHaptics(),
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                FormField(value = text, onValueChange = { text = it }, label = label, error = error)
                if (extra != null) {
                    Spacer(Modifier.size(12.dp))
                    extra()
                }
            }
        },
        confirmButton = {
            DialogButton(confirm) {
                tried = true
                if (validate(text) == null) onConfirm(text)
            }
        },
        dismissButton = { DialogButton(stringResource(R.string.cancel), onDismiss) },
    )
}

/** Text button for dialogs, at least 48 dp high. */
@Composable
fun DialogButton(text: String, onClick: () -> Unit) {
    TextButton(onClick = onClick, modifier = Modifier.heightIn(min = 48.dp).tapHaptics()) {
        Text(text)
    }
}
