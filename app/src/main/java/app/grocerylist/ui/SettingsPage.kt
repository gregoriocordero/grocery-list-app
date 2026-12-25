package app.grocerylist.ui

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import app.grocerylist.GroceryApp
import app.grocerylist.R
import app.grocerylist.data.Lists
import app.grocerylist.data.PhoneSettings
import app.grocerylist.ui.components.ConfirmDialog
import app.grocerylist.ui.components.HelpButton
import app.grocerylist.ui.components.ListRow
import app.grocerylist.ui.components.MessageDialog
import app.grocerylist.ui.components.SectionHeader
import app.grocerylist.ui.components.SwitchRow
import app.grocerylist.ui.components.TopBarBack
import app.grocerylist.ui.tour.TourOverlay
import app.grocerylist.ui.tour.TourStop
import app.grocerylist.ui.tour.rememberTour
import app.grocerylist.ui.tour.tourStop
import app.grocerylist.update.UpdateChecker

/**
 * The Settings page. The relay list, Move to a new phone and Receive my lists are in the Lists group.
 */
@Composable
fun SettingsPage(
    settings: PhoneSettings,
    lists: Lists,
    onBack: () -> Unit,
    onNavigate: (Page) -> Unit,
    onShowTour: () -> Unit,
    onBackup: () -> Unit = {},
    updates: Updates = (LocalContext.current.applicationContext as GroceryApp).updates,
) {
    val context = LocalContext.current
    val tour = rememberTour()
    var inventory by rememberSaveable { mutableStateOf(settings.inventoryOn) }
    var autoUpdate by rememberSaveable { mutableStateOf(settings.autoUpdateOn) }
    var haptics by rememberSaveable { mutableStateOf(settings.tapHapticsOn) }
    var licences by rememberSaveable { mutableStateOf(false) }
    var privacyFull by rememberSaveable { mutableStateOf(false) }
    var backupAsking by rememberSaveable { mutableStateOf(false) }
    var problem by rememberSaveable { mutableStateOf<Int?>(null) }
    val writes = rememberWrites()
    val pickRestore = rememberImportPicker { onNavigate(Page.Import) }
    val version = remember { versionName(context) }
    // Kept here, not in the column, so the scroll position survives the licences and privacy pages.
    val scroll = rememberScrollState()
    BackHandler(enabled = licences) { licences = false }
    BackHandler(enabled = privacyFull) { privacyFull = false }

    Box(Modifier.fillMaxSize()) {
        if (licences) {
            // A full screen of its own: the Settings content is not composed, so TalkBack and taps cannot reach it.
            LicencesScreen(onClose = { licences = false })
        } else if (privacyFull) {
            PrivacyScreen(onClose = { privacyFull = false })
        } else {
            Column(Modifier.fillMaxSize()) {
                TopBarBack(
                    title = stringResource(R.string.settings_title),
                    onBack = onBack,
                    trailing = { HelpButton(onClick = { tour.start() }, modifier = Modifier.tourStop(tour, "help")) },
                )
                Column(Modifier.weight(1f).verticalScroll(scroll).navigationBarsPadding()) {
                    run {
                        SectionHeader(stringResource(R.string.settings_head_lists), top = 8.dp)
                        SwitchRow(
                            label = stringResource(R.string.settings_inventory),
                            supporting = stringResource(R.string.settings_inventory_off),
                            checked = inventory,
                            onChange = { on ->
                                inventory = on
                                // The write runs off the main thread. When it fails, the page shows the stored value again.
                                writes.launch {
                                    if (!settings.setInventoryOn(on)) {
                                        inventory = settings.inventoryOn
                                        problem = R.string.save_failed_setting
                                    }
                                }
                            },
                            modifier = Modifier.tourStop(tour, "inventory"),
                        )
                        ListRow(
                            label = stringResource(R.string.settings_template),
                            chevron = true,
                            onClick = { onNavigate(Page.Template) },
                            modifier = Modifier.tourStop(tour, "template"),
                        )
                        ListRow(
                            label = stringResource(R.string.settings_backup),
                            chevron = true,
                            onClick = { backupAsking = true },
                            modifier = Modifier.tourStop(tour, "backup"),
                        )
                        AutoBackupRows(lists, Modifier.tourStop(tour, "autobackup")) { problem = R.string.auto_no_access }
                        ListRow(
                            label = stringResource(R.string.settings_restore),
                            chevron = true,
                            onClick = { pickRestore() },
                            modifier = Modifier.tourStop(tour, "restore"),
                        )
                        RelaysSection(lists, settings, tour)
                        ListRow(
                            label = stringResource(R.string.settings_move_out),
                            chevron = true,
                            onClick = { onNavigate(Page.MoveOld) },
                            modifier = Modifier.tourStop(tour, "moveout"),
                        )
                        ListRow(
                            label = stringResource(R.string.settings_move_in),
                            chevron = true,
                            onClick = { onNavigate(Page.MoveNew) },
                            modifier = Modifier.tourStop(tour, "movein"),
                        )
                        SectionHeader(stringResource(R.string.settings_head_app))
                        SwitchRow(
                            label = stringResource(R.string.settings_vibration),
                            supporting = stringResource(R.string.settings_vibration_note),
                            checked = haptics,
                            onChange = { on ->
                                haptics = on
                                writes.launch {
                                    if (!settings.setTapHapticsOn(on)) {
                                        haptics = settings.tapHapticsOn
                                        problem = R.string.save_failed_setting
                                    }
                                }
                            },
                            modifier = Modifier.tourStop(tour, "vibration"),
                        )
                        LanguageRow(Modifier.tourStop(tour, "language")) { problem = R.string.save_failed_setting }
                        SectionHeader(stringResource(R.string.settings_head_help))
                        ListRow(
                            label = stringResource(R.string.welcome_tour),
                            chevron = true,
                            onClick = onShowTour,
                            modifier = Modifier.tourStop(tour, "showtour"),
                        )
                        val manual = stringResource(R.string.manual_file)
                        ListRow(
                            label = stringResource(R.string.settings_manual),
                            supporting = stringResource(R.string.settings_manual_note),
                            chevron = true,
                            onClick = { openInBrowser(context, manualUrl(version, manual)) },
                            modifier = Modifier.tourStop(tour, "manual"),
                        )
                        ListRow(
                            label = stringResource(R.string.settings_documentation),
                            supporting = stringResource(R.string.settings_manual_note),
                            chevron = true,
                            onClick = { openInBrowser(context, manualUrl(version, "app-documentation.pdf")) },
                            modifier = Modifier.tourStop(tour, "documentation"),
                        )
                        SectionHeader(stringResource(R.string.settings_head_about))
                        ListRow(label = stringResource(R.string.settings_version), supporting = version)
                        Column(Modifier.tourStop(tour, "update")) {
                            ListRow(
                                label = stringResource(R.string.update_check),
                                supporting = if (updates.checking) stringResource(R.string.update_checking) else null,
                                onClick = updates::checkNow,
                            )
                            SwitchRow(
                                label = stringResource(R.string.update_auto_title),
                                supporting = stringResource(R.string.update_auto_supporting),
                                checked = autoUpdate,
                                onChange = { on ->
                                    autoUpdate = on
                                    writes.launch {
                                        if (!settings.setAutoUpdateOn(on)) {
                                            autoUpdate = settings.autoUpdateOn
                                            problem = R.string.save_failed_setting
                                        }
                                    }
                                },
                            )
                        }
                        ListRow(
                            label = stringResource(R.string.update_releases),
                            supporting = UpdateChecker.RELEASES_PAGE.removePrefix("https://"),
                            chevron = true,
                            onClick = { openInBrowser(context, UpdateChecker.RELEASES_PAGE) },
                        )
                        ListRow(
                            label = stringResource(R.string.settings_licences),
                            chevron = true,
                            onClick = { licences = true },
                            modifier = Modifier.tourStop(tour, "licences"),
                        )
                        SectionHeader(stringResource(R.string.settings_privacy_head))
                        Text(
                            stringResource(R.string.settings_privacy_short),
                            style = MaterialTheme.typography.bodyMedium,
                            color = appColors().textSecondary,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp).tourStop(tour, "privacy"),
                        )
                        ListRow(
                            label = stringResource(R.string.settings_privacy_full),
                            chevron = true,
                            onClick = { privacyFull = true },
                        )
                    }
                }
            }
            TourOverlay(stops = SETTINGS_TOUR, tour = tour)
        }
    }
    problem?.let { MessageDialog(stringResource(it)) { problem = null } }
    if (backupAsking) {
        ConfirmDialog(
            title = stringResource(R.string.backup_warn_title),
            text = stringResource(R.string.backup_warn_text),
            confirm = stringResource(R.string.backup_confirm),
            onConfirm = { backupAsking = false; onBackup() },
            onDismiss = { backupAsking = false },
        )
    }
}

/** The PDF in the public repository at the tag of [version], so that the text matches the installed app. */
private fun manualUrl(version: String, file: String) =
    UpdateChecker.RELEASES_PAGE.removeSuffix("releases") + "blob/v$version/docs/$file"

/** Open-source licences: this app's GPL-3.0-only text, the libraries of the release APK, and the texts they need. */
@Composable
private fun LicencesScreen(onClose: () -> Unit) {
    val context = LocalContext.current
    // Read once per opening: the files are small (about 50 KB), so no background load is needed.
    val texts = remember { Licences.read(context) }
    val tour = rememberTour()
    Box(Modifier.fillMaxSize().background(appColors().background)) {
        Column(Modifier.fillMaxSize()) {
            TopBarBack(
                title = stringResource(R.string.licences_title),
                onBack = onClose,
                trailing = { HelpButton(onClick = { tour.start() }, modifier = Modifier.tourStop(tour, "help")) },
            )
            LazyColumn(Modifier.fillMaxWidth().weight(1f).navigationBarsPadding().tourStop(tour, "text")) {
                item { SectionHeader(stringResource(R.string.licences_head_app), top = 8.dp) }
                item { BodyText(stringResource(R.string.licences_app)) }
                item { BodyText(texts.gpl) }
                item { SectionHeader(stringResource(R.string.licences_head_libraries)) }
                item { BodyText(stringResource(R.string.licences_libraries)) }
                items(texts.libraries) { line ->
                    val parts = line.split(" | ")
                    Column(Modifier.padding(horizontal = 24.dp, vertical = 6.dp)) {
                        Text(parts[0], style = MaterialTheme.typography.bodyMedium, color = appColors().textPrimary)
                        Text(parts.getOrElse(1) { "" } + " · " + parts.getOrElse(2) { "" }, style = MaterialTheme.typography.bodySmall, color = appColors().textSecondary)
                    }
                }
                item { SectionHeader(stringResource(R.string.licences_head_apache)) }
                item { BodyText(stringResource(R.string.licences_apache)) }
                item { BodyText(texts.apache) }
                item { SectionHeader(stringResource(R.string.licences_head_bouncy)) }
                item { BodyText(stringResource(R.string.licences_bouncy)) }
                item { BodyText(texts.bouncy) }
                item { Box(Modifier.size(24.dp)) }
            }
        }
        TourOverlay(stops = LICENCES_TOUR, tour = tour)
    }
}

/** The full privacy text, on a page of its own so that the Settings page stays short. */
@Composable
private fun PrivacyScreen(onClose: () -> Unit) {
    val tour = rememberTour()
    Box(Modifier.fillMaxSize().background(appColors().background)) {
        Column(Modifier.fillMaxSize()) {
            TopBarBack(
                title = stringResource(R.string.settings_privacy_head),
                onBack = onClose,
                trailing = { HelpButton(onClick = { tour.start() }, modifier = Modifier.tourStop(tour, "help")) },
            )
            Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).navigationBarsPadding().tourStop(tour, "text")) {
                BodyText(stringResource(R.string.settings_privacy))
                Box(Modifier.size(24.dp))
            }
        }
        TourOverlay(stops = PRIVACY_TOUR, tour = tour)
    }
}

@Composable
private fun BodyText(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = appColors().textPrimary, modifier = Modifier.padding(horizontal = 24.dp, vertical = 6.dp))
}

/**
 * The licence files have fixed line breaks, so a sentence can break in the middle. A line is joined to the one before
 * when it starts with a character that is not a space; blank lines and indented lines stay as they are.
 */
internal fun unwrapLines(text: String): String {
    val out = mutableListOf<String>()
    for (line in text.lines()) {
        val last = out.lastOrNull()
        if (last != null && last.isNotBlank() && line.isNotEmpty() && !line[0].isWhitespace()) {
            out[out.lastIndex] = "$last $line"
        } else {
            out += line
        }
    }
    return out.joinToString("\n")
}

/** The texts of the licence dialog, read from assets/licences (see libraries.txt there). */
private class Licences(val gpl: String, val libraries: List<String>, val apache: String, val bouncy: String) {
    companion object {
        fun read(context: Context): Licences = Licences(
            gpl = unwrapLines(asset(context, "gpl-3.0.txt")),
            libraries = asset(context, "libraries.txt").lines().filter { it.isNotBlank() },
            apache = unwrapLines(asset(context, "apache-2.0.txt")),
            bouncy = unwrapLines(asset(context, "bouncycastle.txt")),
        )

        private fun asset(context: Context, name: String): String =
            context.assets.open("licences/$name").bufferedReader().use { it.readText() }
    }
}

@Suppress("DEPRECATION")
private fun versionName(context: Context): String {
    val info = if (Build.VERSION.SDK_INT >= 33) {
        context.packageManager.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0))
    } else {
        context.packageManager.getPackageInfo(context.packageName, 0)
    }
    return info.versionName.orEmpty()
}

private val LICENCES_TOUR = listOf(
    TourStop("help", R.string.tour_settings_help_title, R.string.tour_settings_help),
    TourStop("text", R.string.tour_settings_licences_title, R.string.tour_settings_licences),
)

private val PRIVACY_TOUR = listOf(
    TourStop("help", R.string.tour_settings_help_title, R.string.tour_settings_help),
    TourStop("text", R.string.tour_settings_privacy_title, R.string.tour_settings_privacy),
)

/** The Settings tour. Every stop is a part of this page. */
private val SETTINGS_TOUR = listOf(
    TourStop("help", R.string.tour_settings_help_title, R.string.tour_settings_help),
    TourStop("inventory", R.string.tour_settings_inventory_title, R.string.tour_settings_inventory),
    TourStop("template", R.string.tour_settings_template_title, R.string.tour_settings_template),
    TourStop("backup", R.string.tour_settings_backup_title, R.string.tour_settings_backup),
    TourStop("autobackup", R.string.tour_settings_autobackup_title, R.string.tour_settings_autobackup),
    TourStop("restore", R.string.tour_settings_restore_title, R.string.tour_settings_restore),
    TourStop("relays", R.string.tour_relays_title, R.string.tour_relays),
    TourStop("relayadd", R.string.tour_relayadd_title, R.string.tour_relayadd),
    TourStop("relayshared", R.string.tour_relayshared_title, R.string.tour_relayshared),
    TourStop("moveout", R.string.tour_settings_moveout_title, R.string.tour_settings_moveout),
    TourStop("movein", R.string.tour_settings_movein_title, R.string.tour_settings_movein),
    TourStop("vibration", R.string.tour_settings_vibration_title, R.string.tour_settings_vibration),
    TourStop("language", R.string.tour_settings_language_title, R.string.tour_settings_language),
    TourStop("showtour", R.string.tour_settings_showtour_title, R.string.tour_settings_showtour),
    TourStop("manual", R.string.tour_settings_manual_title, R.string.tour_settings_manual),
    TourStop("documentation", R.string.tour_settings_documentation_title, R.string.tour_settings_documentation),
    TourStop("update", R.string.tour_settings_update_title, R.string.tour_settings_update),
    TourStop("licences", R.string.tour_settings_licences_title, R.string.tour_settings_licences),
    TourStop("privacy", R.string.tour_settings_privacy_title, R.string.tour_settings_privacy_short),
)
