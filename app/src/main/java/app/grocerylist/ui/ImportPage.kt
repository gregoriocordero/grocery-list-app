package app.grocerylist.ui

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.grocerylist.R
import app.grocerylist.crypto.Hashing
import app.grocerylist.data.ListData
import app.grocerylist.data.ListFile
import app.grocerylist.data.Lists
import app.grocerylist.data.PendingImport
import app.grocerylist.data.PhoneSettings
import app.grocerylist.data.ReadResult
import app.grocerylist.data.readUpTo
import app.grocerylist.data.CreateAllResult
import app.grocerylist.ui.components.CheckRow
import app.grocerylist.ui.components.DialogButton
import app.grocerylist.ui.components.EmptyState
import app.grocerylist.ui.components.HelpButton
import app.grocerylist.ui.components.MessageDialog
import app.grocerylist.ui.components.PillButton
import app.grocerylist.ui.components.PillStyle
import app.grocerylist.ui.components.SectionHeader
import app.grocerylist.ui.components.TopBarBack
import app.grocerylist.ui.tour.TourOverlay
import app.grocerylist.ui.tour.TourStop
import app.grocerylist.ui.tour.rememberTour
import app.grocerylist.ui.tour.tourStop
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Opens the system file picker. A picked file is read off the main thread and kept: [onOpened] then shows the Import page. A refused file shows its reason here. */
@Composable
fun rememberImportPicker(onOpened: () -> Unit): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val opened by rememberUpdatedState(onOpened)
    var message by rememberSaveable { mutableStateOf<Int?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val taken = withContext(Dispatchers.IO) { PendingImport(context).take(context, uri) }
            when (taken) {
                is PendingImport.Taken.Ok -> opened()
                is PendingImport.Taken.Refused -> message = taken.problem.textRes()
                PendingImport.Taken.Unreadable -> message = R.string.import_unreadable
                PendingImport.Taken.NotKept -> message = R.string.save_failed_setting
            }
        }
    }
    message?.let { textRes -> MessageDialog(stringResource(textRes)) { message = null } }
    return remember(launcher) { { launcher.launch(arrayOf("*/*")) } }
}

@StringRes
internal fun ListFile.Problem.textRes(): Int = when (this) {
    ListFile.Problem.TOO_LARGE -> R.string.problem_too_large
    ListFile.Problem.NOT_TEXT -> R.string.problem_not_text
    ListFile.Problem.NOT_JSON -> R.string.problem_not_json
    ListFile.Problem.NOT_THIS_FORMAT -> R.string.problem_format
    ListFile.Problem.NEWER_VERSION -> R.string.problem_newer
    ListFile.Problem.BAD_VERSION -> R.string.problem_version
    ListFile.Problem.UNKNOWN_KIND -> R.string.problem_kind
    ListFile.Problem.BAD_SHAPE -> R.string.problem_shape
    ListFile.Problem.BAD_TEXT -> R.string.problem_text
    ListFile.Problem.BAD_NUMBER -> R.string.problem_number
}

/** The two calls to the provider of a picked file. Tests replace them; the app uses the defaults. */
internal object PickedFile {
    var flags: (Context, Uri) -> Int? = { context, uri ->
        try {
            context.contentResolver.query(uri, arrayOf(DocumentsContract.Document.COLUMN_FLAGS), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getInt(0) else null
            }
        } catch (e: Exception) {
            null // no permission any more, or the provider is gone: the file cannot be deleted
        }
    }
    /** The file's bytes, at most the size [take] reads; null when they cannot be read. */
    var read: (Context, Uri) -> ByteArray? = { context, uri ->
        try {
            context.contentResolver.openInputStream(uri)?.use { readUpTo(it, ListFile.MAX_BYTES + 1) }?.takeIf { it.size <= ListFile.MAX_BYTES }
        } catch (e: Exception) {
            null
        }
    }
    var delete: (Context, Uri) -> Boolean = { context, uri ->
        try {
            DocumentsContract.deleteDocument(context.contentResolver, uri)
        } catch (e: Exception) {
            false
        }
    }

    fun canDelete(context: Context, uri: Uri): Boolean =
        (flags(context, uri) ?: 0) and DocumentsContract.Document.FLAG_SUPPORTS_DELETE != 0

    /** True when the file at [uri] is the imported one: the same bytes as [digest], and the provider allows deleting it. */
    fun isImported(context: Context, uri: Uri, digest: String): Boolean =
        canDelete(context, uri) && read(context, uri)?.let { fingerprint(it) } == digest
}

/** SHA-256 of the bytes, in hex: what is kept of an imported file instead of its bytes. */
internal fun fingerprint(bytes: ByteArray): String = Hashing.sha256(bytes).joinToString("") { "%02x".format(it) }

/** What the page shows: loading, nothing kept, or a file that reads. */
private sealed interface Shown {
    data object Loading : Shown
    data object Missing : Shown
    data class Ready(val name: String, val file: ListFile) : Shown
}

/**
 * The Import page. Shows the kept file. Any kind of file is shown as it is; the buttons follow its kind.
 * Nothing is written before a button is tapped. The file is read again after rotation or process death.
 */
@Composable
fun ImportPage(lists: Lists, settings: PhoneSettings, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val pending = remember { PendingImport(context) }
    val tour = rememberTour()
    val writes = rememberWrites()
    // Closing twice (a Keep and a Back tap in one moment) must not close a second page.
    var left by remember { mutableStateOf(false) }
    fun leave() {
        if (!left) {
            left = true
            onBack()
        }
    }
    // A delete that ends after the page is gone (system Back too) must not close the page shown then.
    DisposableEffect(Unit) { onDispose { left = true } }
    val shown by produceState<Shown>(Shown.Loading, pending) {
        value = withContext(Dispatchers.IO) {
            when (val kept = pending.load()) {
                null -> Shown.Missing
                else -> when (val r = kept.second) {
                    is ReadResult.Ok -> Shown.Ready(kept.first, r.file)
                    is ReadResult.Refused -> Shown.Missing
                }
            }
        }
    }
    // A file taken out whose putting back failed: the next tap uses it, so a full disk loses nothing.
    var held by remember { mutableStateOf<PendingImport.Claimed?>(null) }
    var failed by rememberSaveable { mutableStateOf(false) }
    var replaceTemplate by rememberSaveable { mutableStateOf(false) }
    // The picked file that may be deleted now: its name and address. Set only after a list or template was imported.
    var askName by rememberSaveable { mutableStateOf("") }
    var askUri by rememberSaveable { mutableStateOf<String?>(null) }
    var askDigest by rememberSaveable { mutableStateOf("") }
    var deleteFailed by rememberSaveable { mutableStateOf(false) }

    fun cancel() {
        pending.clear()
        leave()
    }

    /**
     * Applies the kept file by its kind. The file is claimed first, so a second tap, a rotation or a restart finds
     * nothing to apply. Once started, the steps run to their end even when the page is left. A failure puts the file back.
     */
    fun apply(alsoTemplate: Boolean) {
        scope.launch {
            withContext(NonCancellable) {
                val claimed = held ?: withContext(Dispatchers.IO) { pending.claim() } ?: return@withContext
                held = null
                // The template goes first and is put back when the lists fail, so nothing stays half done.
                val before = settings.savedTemplate()
                val done = when (val file = claimed.file) {
                    is ListFile.One -> lists.createAll(listOf(file.list)) is CreateAllResult.Created
                    is ListFile.Template -> settings.setTemplate(file.names)
                    is ListFile.Backup -> {
                        val templateOk = !alsoTemplate || settings.setTemplate(file.template)
                        templateOk && (lists.createAll(file.lists) is CreateAllResult.Created).also {
                            if (!it && alsoTemplate) settings.setTemplate(before)
                        }
                    }
                }
                if (done) {
                    val uri = claimed.uri
                    if (uri != null && claimed.file !is ListFile.Backup) {
                        askName = claimed.name
                        askDigest = fingerprint(claimed.bytes)
                        askUri = uri
                    } else {
                        leave()
                    }
                } else {
                    // The kept file goes back; when even that fails the page still holds it for the next tap.
                    if (!withContext(Dispatchers.IO) { pending.restore(claimed) }) held = claimed
                    failed = true
                }
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        TopBarBack(
            title = stringResource(R.string.import_title),
            onBack = ::leave,
            trailing = { HelpButton(onClick = { tour.start() }, modifier = Modifier.tourStop(tour, "help")) },
        )
        when (val s = shown) {
            Shown.Loading -> Unit
            Shown.Missing -> EmptyState(stringResource(R.string.import_unreadable))
            is Shown.Ready -> LazyColumn(Modifier.fillMaxWidth().weight(1f).navigationBarsPadding()) {
                item {
                    Text(
                        stringResource(R.string.import_file, s.name),
                        style = MaterialTheme.typography.bodyMedium,
                        color = appColors().textSecondary,
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp).tourStop(tour, "read"),
                    )
                }
                when (val file = s.file) {
                    is ListFile.One -> item { CountsLine(file.list) }
                    is ListFile.Template -> item { CategoryCount(file.names.size) }
                    is ListFile.Backup -> {
                        items(file.lists) { list -> SectionHeader(list.name, top = 12.dp); CountsLine(list) }
                        item {
                            CheckRow(
                                label = stringResource(R.string.import_also_template),
                                checked = replaceTemplate,
                                onChange = { replaceTemplate = it },
                                modifier = Modifier.tourStop(tour, "template"),
                            )
                        }
                    }
                }
                item {
                    Text(
                        stringResource(R.string.import_none_yet),
                        style = MaterialTheme.typography.bodySmall,
                        color = appColors().textSecondary,
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp).tourStop(tour, "none"),
                    )
                }
                item {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp)) {
                        when (val file = s.file) {
                            is ListFile.One -> PillButton(
                                stringResource(R.string.import_create),
                                onClick = { apply(false) },
                                modifier = Modifier.fillMaxWidth().tourStop(tour, "buttons"),
                            )
                            is ListFile.Template -> PillButton(
                                stringResource(R.string.import_replace_template),
                                onClick = { apply(false) },
                                modifier = Modifier.fillMaxWidth().tourStop(tour, "buttons"),
                            )
                            is ListFile.Backup -> PillButton(
                                stringResource(R.string.import_create_all),
                                onClick = { apply(replaceTemplate) },
                                modifier = Modifier.fillMaxWidth().tourStop(tour, "buttons"),
                            )
                        }
                        PillButton(
                            stringResource(R.string.import_cancel),
                            onClick = { cancel() },
                            modifier = Modifier.fillMaxWidth(),
                            style = PillStyle.TEXT,
                        )
                    }
                }
            }
        }
    }
    if (failed) MessageDialog(stringResource(R.string.import_nothing_created)) { failed = false }
    // shortcut: a rotation during a delete may show the question again, keep this in a ViewModel if that ever matters.
    var deleting by remember { mutableStateOf(false) }
    if (!deleting) askUri?.let { uri -> DeleteQuestion(context, uri, askName, askDigest, onKeep = ::leave, onDelete = {
        // Set at once, so a second tap before the recomposition does nothing.
        if (!deleting) {
            deleting = true
            // Not the page's scope: leaving the page does not stop the delete.
            writes.launch {
                // The file is checked again right before it goes: a file changed since the pick is not deleted.
                val deleted = withContext(Dispatchers.IO) {
                    PickedFile.isImported(context, Uri.parse(uri), askDigest) && PickedFile.delete(context, Uri.parse(uri))
                }
                if (deleted) {
                    leave()
                } else {
                    askUri = null
                    deleteFailed = true
                }
            }
        }
    }) }
    if (deleteFailed) MessageDialog(stringResource(R.string.import_delete_failed)) { deleteFailed = false; leave() }
    TourOverlay(stops = IMPORT_TOUR, tour = tour)
}

/** Asks whether the imported file goes. Asked only when the provider allows deleting it; otherwise the page just closes. */
@Composable
private fun DeleteQuestion(context: Context, uri: String, name: String, digest: String, onKeep: () -> Unit, onDelete: () -> Unit) {
    val imported by produceState<Boolean?>(null, uri, digest) {
        value = withContext(Dispatchers.IO) { PickedFile.isImported(context, Uri.parse(uri), digest) }
    }
    LaunchedEffect(imported) { if (imported == false) onKeep() }
    if (imported != true) return
    AlertDialog(
        onDismissRequest = onKeep,
        title = { Text(stringResource(R.string.import_delete_title, shortFileName(name))) },
        text = { Text(stringResource(R.string.import_delete_done)) },
        confirmButton = { DialogButton(stringResource(R.string.import_delete_yes), onDelete) },
        dismissButton = { DialogButton(stringResource(R.string.import_delete_no), onKeep) },
    )
}

/** A long name cut in the middle, the start and the extension kept, so that the question and its buttons fit on a small screen. */
internal fun shortFileName(name: String, max: Int = 40): String {
    if (name.length <= max) return name
    val dot = name.lastIndexOf('.').takeIf { it > 0 && name.length - it <= 8 } ?: name.length
    val ext = name.substring(dot)
    return cutWhole(name, max - ext.length - 1) + "…" + ext
}

@Composable
private fun CountsLine(list: ListData) {
    val items = list.categories.sumOf { it.items.size }
    Text(
        listOf(pluralStringResource(R.plurals.import_categories, list.categories.size, list.categories.size),
            pluralStringResource(R.plurals.import_items, items, items)).joinToString(", "),
        style = MaterialTheme.typography.bodyMedium,
        color = appColors().textSecondary,
        modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
    )
}

@Composable
private fun CategoryCount(count: Int) {
    Text(
        pluralStringResource(R.plurals.import_categories, count, count),
        style = MaterialTheme.typography.bodyMedium,
        color = appColors().textSecondary,
        modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
    )
}

private val IMPORT_TOUR = listOf(
    TourStop("help", R.string.tour_import_help_title, R.string.tour_import_help),
    TourStop("read", R.string.tour_import_read_title, R.string.tour_import_read),
    TourStop("template", R.string.tour_import_template_title, R.string.tour_import_template),
    TourStop("none", R.string.tour_import_none_title, R.string.tour_import_none),
    TourStop("buttons", R.string.tour_import_buttons_title, R.string.tour_import_buttons),
)
