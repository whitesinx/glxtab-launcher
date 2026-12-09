package com.afdalah.headunit.ui.lyrics

import android.Manifest
import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.provider.MediaStore
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.MediaStoreOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import com.afdalah.headunit.Log
import com.afdalah.headunit.R
import com.afdalah.headunit.ui.components.CircleButton
import com.afdalah.headunit.ui.components.HuText
import com.afdalah.headunit.ui.components.huClickable
import com.afdalah.headunit.ui.theme.HuShapes
import com.afdalah.headunit.ui.theme.HuTheme
import kotlinx.coroutines.suspendCancellableCoroutine
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.coroutines.resume

private val PERMISSIONS = arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)

private fun Context.granted(p: String) = ContextCompat.checkSelfPermission(this, p) == PackageManager.PERMISSION_GRANTED

/**
 * Karaoke's mini camera: a live view (front camera first) with record, switch camera and hide.
 * Records video with sound from the tablet's microphone (the singer and the car speakers) to Movies/Karaoke,
 * so it shows in the Gallery. Leaving karaoke or hiding the camera stops and saves a running recording.
 */
@Composable
fun KaraokeCamera(songTitle: String?, onHide: () -> Unit, onMessage: (String) -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var allowed by remember { mutableStateOf(context.granted(Manifest.permission.CAMERA)) }
    // The overlay window (karaoke over Google Maps) has no activity to ask from; then point to Settings.
    val launcher = if (LocalActivityResultRegistryOwner.current != null) {
        rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
            allowed = result[Manifest.permission.CAMERA] == true
            if (!allowed) onMessage("Camera not allowed: Settings › Apps › Head Unit › Permissions")
        }
    } else null
    LaunchedEffect(Unit) { if (!allowed) launcher?.launch(PERMISSIONS) }

    Box(
        modifier
            .size(width = 400.dp, height = 225.dp)
            .clip(HuShapes.card)
            .background(Color.Black)
            .border(1.dp, HuTheme.colors.glassBorder, HuShapes.card),
    ) {
        if (allowed) {
            CameraView(songTitle, onHide, onMessage)
        } else {
            Column(
                Modifier.fillMaxSize().padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
            ) {
                HuText("Allow the camera and microphone to record", HuTheme.type.callout, color = Color.White, textAlign = TextAlign.Center)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    CircleButton(R.drawable.ic_video, "Allow camera", size = 64.dp) {
                        if (launcher != null) launcher.launch(PERMISSIONS)
                        else onMessage("Allow the camera in Settings › Apps › Head Unit › Permissions")
                    }
                    CircleButton(R.drawable.ic_x, "Hide camera", size = 64.dp, onClick = onHide)
                }
            }
        }
    }
}

@SuppressLint("MissingPermission") // Audio only when RECORD_AUDIO is granted (checked below).
@Composable
private fun CameraView(songTitle: String?, onHide: () -> Unit, onMessage: (String) -> Unit) {
    val context = LocalContext.current
    var front by remember { mutableStateOf(true) }
    var capture by remember { mutableStateOf<VideoCapture<Recorder>?>(null) }
    var recording by remember { mutableStateOf<Recording?>(null) }
    var elapsedNs by remember { mutableLongStateOf(0L) }
    val preview = remember {
        PreviewView(context).apply {
            // TextureView: also draws correctly inside karaoke's overlay window.
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
            scaleType = PreviewView.ScaleType.FILL_CENTER
        }
    }
    // Its own lifecycle: the camera runs exactly while this view is shown, in the activity or the overlay window.
    val owner = remember { CameraOwner() }
    DisposableEffect(Unit) {
        owner.registry.currentState = Lifecycle.State.RESUMED
        onDispose {
            recording?.stop() // Saved by its Finalize event.
            owner.registry.currentState = Lifecycle.State.DESTROYED
        }
    }

    LaunchedEffect(front) {
        val provider = runCatching { cameraProvider(context) }.getOrElse {
            Log.w("Karaoke camera: no camera provider", it)
            onMessage("Camera unavailable")
            return@LaunchedEffect
        }
        val selector = if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
        if (!provider.hasCamera(selector)) {
            if (front) front = false else onMessage("No camera found")
            return@LaunchedEffect
        }
        val previewUse = Preview.Builder().build().also { it.setSurfaceProvider(preview.surfaceProvider) }
        val recorder = Recorder.Builder()
            .setQualitySelector(QualitySelector.from(Quality.FHD, FallbackStrategy.lowerQualityOrHigherThan(Quality.SD)))
            .build()
        val videoUse = VideoCapture.withOutput(recorder)
        runCatching {
            provider.unbindAll()
            provider.bindToLifecycle(owner, selector, previewUse, videoUse)
            capture = videoUse
            Log.i("Karaoke camera: ${if (front) "front" else "back"} camera on")
        }.onFailure {
            Log.w("Karaoke camera: bind failed", it)
            onMessage("Camera busy or unavailable")
        }
    }

    val startStop: () -> Unit = {
        val r = recording
        if (r != null) {
            r.stop()
        } else {
            capture?.let { vc ->
                val name = "Karaoke " + SimpleDateFormat("yyyy-MM-dd HH-mm-ss", Locale.US).format(Date()) +
                    (songTitle?.takeIf { it.isNotBlank() }?.let { " - " + it.replace(Regex("[\\\\/:*?\"<>|]"), "") } ?: "")
                val values = ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, name)
                    put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                    put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/Karaoke")
                }
                val output = MediaStoreOutputOptions.Builder(context.contentResolver, MediaStore.Video.Media.EXTERNAL_CONTENT_URI)
                    .setContentValues(values).build()
                var pending = vc.output.prepareRecording(context, output)
                if (context.granted(Manifest.permission.RECORD_AUDIO)) pending = pending.withAudioEnabled()
                else onMessage("Recording without sound: microphone not allowed")
                elapsedNs = 0
                recording = pending.start(ContextCompat.getMainExecutor(context)) { e ->
                    when (e) {
                        is VideoRecordEvent.Status -> elapsedNs = e.recordingStats.recordedDurationNanos
                        is VideoRecordEvent.Finalize -> {
                            recording = null
                            if (e.hasError() && e.error != VideoRecordEvent.Finalize.ERROR_SOURCE_INACTIVE) {
                                Log.w("Karaoke recording failed: error ${e.error}", e.cause)
                                onMessage("Recording failed")
                            } else {
                                Log.i("Karaoke recording saved: $name")
                                onMessage("Saved to Gallery › Karaoke")
                            }
                        }
                        else -> Unit
                    }
                }
                Log.i("Karaoke recording started")
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
        AndroidView(factory = { preview }, modifier = Modifier.fillMaxSize())
        if (recording != null) {
            val s = elapsedNs / 1_000_000_000
            Row(
                Modifier.align(Alignment.TopStart).padding(12.dp).clip(HuShapes.pill).background(Color.Black.copy(alpha = 0.6f))
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(Modifier.size(16.dp).clip(HuShapes.pill).background(Color(0xFFFF3B30)))
                HuText("REC %d:%02d".format(s / 60, s % 60), HuTheme.type.caption, color = Color.White, maxLines = 1)
            }
        }
        Row(
            Modifier.align(Alignment.BottomCenter).padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircleButton(R.drawable.ic_switch_camera, "Switch camera", size = 56.dp, enabled = recording == null) { front = !front }
            RecordButton(recording != null, enabled = capture != null, onClick = startStop)
            CircleButton(R.drawable.ic_video_off, "Hide camera", size = 56.dp, onClick = onHide)
        }
    }
}

/** Red dot to record, red square to stop. */
@Composable
private fun RecordButton(recording: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .size(72.dp)
            .clip(HuShapes.pill)
            .border(4.dp, Color.White, HuShapes.pill)
            .huClickable(label = if (recording) "Stop recording" else "Record video", enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .size(if (recording) 28.dp else 54.dp)
                .clip(if (recording) HuShapes.artwork else HuShapes.pill)
                .background(Color(0xFFFF3B30).copy(alpha = if (enabled) 1f else 0.4f)),
        )
    }
}

private class CameraOwner : LifecycleOwner {
    val registry = LifecycleRegistry(this)
    override val lifecycle: Lifecycle get() = registry
}

private suspend fun cameraProvider(context: Context): ProcessCameraProvider = suspendCancellableCoroutine { cont ->
    val future = ProcessCameraProvider.getInstance(context)
    future.addListener({ cont.resume(future.get()) }, ContextCompat.getMainExecutor(context))
}
