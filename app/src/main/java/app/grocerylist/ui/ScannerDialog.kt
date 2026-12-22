package app.grocerylist.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import app.grocerylist.R
import app.grocerylist.ui.appColors
import app.grocerylist.ui.components.FormField
import app.grocerylist.ui.components.HelpButton
import app.grocerylist.ui.components.PillButton
import app.grocerylist.ui.components.PillStyle
import app.grocerylist.ui.components.QrCodes

import app.grocerylist.ui.tour.TourOverlay
import app.grocerylist.ui.tour.TourStop
import app.grocerylist.ui.tour.rememberTour
import app.grocerylist.ui.tour.tourStop
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

private val SCANNER_TOUR = listOf(
    TourStop("help", R.string.tour_scanner_help_title, R.string.tour_scanner_help),
    TourStop("frame", R.string.tour_scanner_frame_title, R.string.tour_scanner_frame),
    TourStop("cancel", R.string.tour_scanner_cancel_title, R.string.tour_scanner_cancel),
    TourStop("type", R.string.tour_scanner_type_title, R.string.tour_scanner_type),
    TourStop("camera", R.string.tour_scanner_camera_title, R.string.tour_scanner_camera),
)

/**
 * The QR scanner: one full-screen dialog. It asks for the camera once. Without the camera, and after
 * "Type or paste instead", it shows a text field. [onResult] gets the first code read, or the text typed, exactly once.
 * [allowTyping] is false on the old phone in Move: only the camera can read that code.
 */
@Composable
fun ScannerDialog(onResult: (String) -> Unit, onCancel: () -> Unit, allowTyping: Boolean = true) {
    val context = LocalContext.current
    val tour = rememberTour()
    val latestResult by rememberUpdatedState(onResult)
    val delivered = remember { AtomicBoolean(false) }
    val mainExecutor = remember { ContextCompat.getMainExecutor(context) }
    val deliver: (String) -> Unit = { text ->
        if (delivered.compareAndSet(false, true)) mainExecutor.execute { latestResult(text) }
    }

    var granted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    var asked by rememberSaveable { mutableStateOf(false) }
    val askCamera = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    LaunchedEffect(Unit) {
        if (!granted && !asked) {
            asked = true
            askCamera.launch(Manifest.permission.CAMERA)
        }
    }

    var typing by rememberSaveable { mutableStateOf(false) }
    var typed by remember { mutableStateOf("") }
    val showCamera = granted && !typing
    val bar = appColors().background.copy(alpha = 0.9f)

    Dialog(
        onDismissRequest = onCancel,
        properties = DialogProperties(usePlatformDefaultWidth = false, securePolicy = SecureFlagPolicy.SecureOn),
    ) {
        Box(Modifier.fillMaxSize().background(if (showCamera) Color.Black else appColors().background)) {
            if (showCamera) {
                CameraPreview(onText = deliver, modifier = Modifier.fillMaxSize())
                Column(
                    Modifier.fillMaxSize().padding(horizontal = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    val frameText = stringResource(R.string.scanner_frame_description)
                    Box(
                        Modifier
                            .size(260.dp)
                            .border(3.dp, Color.White, RoundedCornerShape(16.dp))
                            .tourStop(tour, "frame")
                            .semantics { contentDescription = frameText },
                    )
                    Spacer(Modifier.height(16.dp))
                    // Fixed white on a dark scrim: the camera picture is dark whatever the theme.
                    Text(
                        stringResource(R.string.scanner_line),
                        color = Color.White,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.background(Color.Black.copy(alpha = 0.6f), RoundedCornerShape(8.dp)).padding(12.dp),
                    )
                }
            } else {
                Column(Modifier.fillMaxSize().padding(start = 24.dp, end = 24.dp, top = 80.dp)) {
                    if (!granted) {
                        Text(
                            stringResource(if (allowTyping) R.string.scanner_camera_off else R.string.scanner_camera_off_no_typing),
                            modifier = Modifier.fillMaxWidth().tourStop(tour, "camera"),
                        )
                    }
                    if (allowTyping) {
                        FormField(
                            value = typed,
                            onValueChange = { typed = it },
                            label = stringResource(R.string.scanner_text_label),
                            modifier = Modifier.padding(top = 16.dp),
                        )
                        PillButton(
                            text = stringResource(R.string.scanner_use_text),
                            onClick = { deliver(typed.trim()) },
                            enabled = typed.isNotBlank(),
                            modifier = Modifier.padding(top = 16.dp),
                        )
                    }
                }
            }

            Row(Modifier.align(Alignment.TopEnd).background(bar)) {
                HelpButton(onClick = { tour.start() }, modifier = Modifier.tourStop(tour, "help"))
            }
            Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(bar).padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (showCamera && allowTyping) {
                    PillButton(
                        text = stringResource(R.string.scanner_type_instead),
                        onClick = { typing = true },
                        style = PillStyle.TEXT,
                        modifier = Modifier.tourStop(tour, "type"),
                    )
                }
                PillButton(
                    text = stringResource(R.string.cancel),
                    onClick = onCancel,
                    style = PillStyle.TONAL,
                    modifier = Modifier.padding(top = 8.dp).tourStop(tour, "cancel"),
                )
            }
            TourOverlay(stops = SCANNER_TOUR, tour = tour)
        }
    }
}

/** The back camera, bound to the screen's lifecycle: it stops in the background and closes when this part leaves. */
@Composable
private fun CameraPreview(onText: (String) -> Unit, modifier: Modifier) {
    val owner = LocalLifecycleOwner.current
    val analysis = remember { Executors.newSingleThreadExecutor() }
    var provider by remember { mutableStateOf<ProcessCameraProvider?>(null) }
    DisposableEffect(Unit) {
        onDispose {
            provider?.unbindAll()
            analysis.shutdown()
        }
    }
    AndroidView(
        modifier = modifier,
        factory = { context ->
            PreviewView(context).also { view ->
                val future = ProcessCameraProvider.getInstance(context)
                future.addListener({
                    // No camera here: the picture stays black and the typing button still works.
                    val p = try { future.get() } catch (e: Exception) { return@addListener }
                    val preview = Preview.Builder().build().also { it.surfaceProvider = view.surfaceProvider }
                    val frames = ImageAnalysis.Builder()
                        .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                        .build()
                    frames.setAnalyzer(analysis) { image -> readFrame(image)?.let(onText) }
                    try {
                        p.unbindAll()
                        p.bindToLifecycle(owner, CameraSelector.DEFAULT_BACK_CAMERA, preview, frames)
                        provider = p
                    } catch (e: IllegalArgumentException) {
                        // The back camera is missing; see above.
                    }
                }, ContextCompat.getMainExecutor(context))
            }
        },
    )
}

/** The code in the newest picture, read on the analysis thread. The picture is closed either way. */
private fun readFrame(image: ImageProxy): String? = try {
    val plane = image.planes[0]
    QrCodes.read(packRows(plane.buffer, plane.rowStride, image.width, image.height), image.width, image.height)
} finally {
    image.close()
}

/**
 * Copies the rows of a brightness plane into one array, without the padding the camera adds to each row.
 * shortcut: assumes pixel stride 1 (the Y plane of YUV_420_888), upgrade if a device shows no codes at all.
 */
internal fun packRows(buffer: ByteBuffer, rowStride: Int, width: Int, height: Int): ByteArray {
    val out = ByteArray(width * height)
    for (row in 0 until height) {
        buffer.position(row * rowStride)
        buffer.get(out, row * width, width)
    }
    return out
}
