package net.ultraremote.app.ui.connect

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Image
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.google.zxing.BarcodeFormat
import com.journeyapps.barcodescanner.BarcodeView
import com.journeyapps.barcodescanner.CameraPreview
import com.journeyapps.barcodescanner.DefaultDecoderFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.ultraremote.app.connection.PictureCode
import net.ultraremote.app.connection.SetupCode
import net.ultraremote.app.ui.theme.mainButton

/**
 * The camera, looking for the code that the PC program shows; or a picture of the code that the user chooses.
 * Pictures are only looked at in memory; nothing is saved or sent.
 */
@Composable
fun ScanScreen(onCode: (SetupCode) -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    fun allowed() = context.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    var camera by remember { mutableStateOf(allowed()) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { camera = it }
    LaunchedEffect(Unit) { if (!camera) ask.launch(Manifest.permission.CAMERA) }
    // The user may have allowed it in Android's settings meanwhile.
    LifecycleResumeEffect(Unit) { camera = allowed(); onPauseOrDispose { } }
    var broken by remember { mutableStateOf(false) }
    var wrong by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val pick = rememberLauncherForActivityResult(PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            val code = withContext(Dispatchers.Default) { PictureCode.read(context, uri) }?.let(SetupCode::read)
            if (code != null) onCode(code) else wrong = "No code from Ultra Remote was found in that picture."
        }
    }
    ScanView(
        problem = when {
            broken -> "The camera can't be used now. Close other apps that use it, or type the server and ID instead."
            !camera -> "Ultra Remote needs the camera to scan the code. Nothing is saved or sent."
            else -> null
        },
        wrong = wrong,
        onPicture = { pick.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) },
        onAllow = if (broken) null else ({
            context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
        }),
        onClose = onClose,
    ) {
        Camera(onText = { text -> SetupCode.read(text)?.let(onCode) ?: run { wrong = "That isn't a code from Ultra Remote on a PC." } }, onBroken = { broken = true })
    }
}

@Composable
private fun Camera(onText: (String) -> Unit, onBroken: () -> Unit) {
    val context = LocalContext.current
    val read by rememberUpdatedState(onText)
    val view = remember {
        BarcodeView(context).apply {
            decoderFactory = DefaultDecoderFactory(listOf(BarcodeFormat.QR_CODE))
            addStateListener(object : CameraPreview.StateListener {
                override fun previewSized() = Unit
                override fun previewStarted() = Unit
                override fun previewStopped() = Unit
                override fun cameraClosed() = Unit
                override fun cameraError(error: Exception) = onBroken()
            })
            decodeContinuous { read(it.text) }
        }
    }
    LifecycleResumeEffect(view) {
        view.resume()
        onPauseOrDispose { view.pause() }
    }
    AndroidView({ view }, Modifier.fillMaxSize())
}

/** @param problem shown instead of the [camera]. @param wrong what was wrong with the last code or picture. */
@Composable
fun ScanView(problem: String?, wrong: String?, onPicture: () -> Unit, onAllow: (() -> Unit)?, onClose: () -> Unit, camera: @Composable () -> Unit) {
    BackHandler(onBack = onClose)
    BoxWithConstraints(Modifier.fillMaxSize().background(Color.Black)) {
        val side = minOf(maxWidth, maxHeight) * 0.6f
        if (problem == null) {
            camera()
            Box(Modifier.align(Alignment.Center).size(side).border(3.dp, Color.White, MaterialTheme.shapes.large))
        }
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(20.dp)) {
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                FilledIconButton(
                    onClick = onClose,
                    colors = IconButtonDefaults.filledIconButtonColors(containerColor = Color.Black.copy(alpha = 0.7f), contentColor = Color.White),
                ) { Icon(Icons.Filled.Close, contentDescription = "Stop scanning") }
                FilledTonalButton(onClick = onPicture, shape = MaterialTheme.shapes.medium) {
                    Icon(Icons.Filled.Image, contentDescription = null, Modifier.size(20.dp))
                    Text("Use a picture", Modifier.padding(start = 8.dp))
                }
            }
            if (problem != null) {
                Column(
                    Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(wrong ?: problem, color = Color.White, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center, modifier = Modifier.widthIn(max = 420.dp))
                    if (onAllow != null) {
                        Spacer(Modifier.height(20.dp))
                        Button(onClick = onAllow, colors = mainButton(), shape = MaterialTheme.shapes.medium) { Text("Open Android's settings") }
                    }
                }
            } else {
                Spacer(Modifier.weight(1f))
                Text(
                    wrong ?: "On the PC, open Ultra Remote and click the code symbol beside the ID.",
                    color = Color.White, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center,
                    modifier = Modifier.align(Alignment.CenterHorizontally).widthIn(max = 420.dp).semantics { liveRegion = LiveRegionMode.Polite }
                        .background(Color.Black.copy(alpha = 0.7f), MaterialTheme.shapes.medium).padding(horizontal = 16.dp, vertical = 12.dp),
                )
            }
        }
    }
}
