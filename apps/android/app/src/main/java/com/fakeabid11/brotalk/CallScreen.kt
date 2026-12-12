package com.fakeabid11.brotalk

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.graphics.Outline
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.view.View
import android.view.ViewOutlineProvider
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import io.livekit.android.renderer.SurfaceViewRenderer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.time.Instant

private val CallBackground = BroTalkColors.CallBackground
private val CallPanelColor = BroTalkColors.Panel
private val CallSecondary = BroTalkColors.Secondary
private val CallAccent = BroTalkColors.Accent
private val CallDanger = BroTalkColors.Danger
private val CallSharing = BroTalkColors.Positive
private val CallVideoCornerRadius = 12.dp
private val CallPreviewCornerRadius = 8.dp

private enum class CallSheet { More, Share }
private class CallLifetime { var alive = true }
private class RendererBinding { var release: (() -> Unit)? = null }
private data class ShareRequest(val engine: CallEngine, val width: Int, val fps: Int, val deviceAudio: Boolean)

/** Remains mounted for the whole call, including while only the compact bar is visible. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun CallHost(
    call: JSONObject,
    me: String,
    people: List<JSONObject>,
    activity: MainActivity,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onRefresh: () -> Unit,
    onError: (String) -> Unit,
) {
    val id = call.text("id")
    val incoming = call.text("callee") == me
    val other = if (incoming) call.text("caller") else call.text("callee")
    val name = people.find { it.text("id") == other }?.text("username") ?: "Friend"
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lifetime = remember(id) { CallLifetime() }
    val latestStatus by rememberUpdatedState(call.text("status"))
    val refresh by rememberUpdatedState(onRefresh)
    val reportError by rememberUpdatedState(onError)
    val engine = CallRuntime.coordinator?.takeIf { it.session.isCurrent() && it.call?.text("id") == id }?.media?.engine
    val session = remember(id) { CallSession.capture() }
    var sheet by remember(id) { mutableStateOf<CallSheet?>(null) }
    var width by remember(id) { mutableIntStateOf(1080) }
    var fps by remember(id) { mutableIntStateOf(30) }
    var deviceAudio by remember(id) { mutableStateOf(false) }
    var fillCamera by remember(id) { mutableStateOf(false) }
    var ending by remember(id) { mutableStateOf(false) }
    var accepting by remember(id) { mutableStateOf(false) }
    var cameraBusy by remember(id) { mutableStateOf(false) }
    var shareBusy by remember(id) { mutableStateOf(false) }
    var pendingCamera by remember(id) { mutableStateOf<CallEngine?>(null) }
    var pendingShare by remember(id) { mutableStateOf<ShareRequest?>(null) }

    fun isCurrent(candidate: CallEngine): Boolean = lifetime.alive && !ending &&
        session.isCurrent() && latestStatus == "active" && engine === candidate && !candidate.isStopped

    fun changeCamera(candidate: CallEngine, enabled: Boolean) {
        if (!isCurrent(candidate)) { cameraBusy = false; return }
        cameraBusy = true
        candidate.launch {
            try {
                if (isCurrent(candidate)) candidate.enableCamera(enabled)
            } finally {
                cameraBusy = false
            }
        }
    }

    // These launchers intentionally live outside the full screen and sheet branches.
    val acceptPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (accepting && lifetime.alive && session.isCurrent() && !ending && latestStatus == "ringing" && activity.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) {
            val microphoneGranted = CallPermissions.granted(context, Manifest.permission.RECORD_AUDIO)
            val cameraGranted = call.text("kind") != "video" || CallPermissions.granted(context, Manifest.permission.CAMERA)
            if (microphoneGranted && cameraGranted) {
                try { CallRuntime.request(context, session, "call_accept", obj("id" to id, "kind" to call.text("kind"))) }
                catch (error: Exception) { reportError(error.message ?: "Call unavailable"); CallAlerts.actionFailed(id) }
            } else {
                CallAlerts.actionFailed(id)
                reportError(if (!microphoneGranted) "Microphone permission is required for calls" else "Camera permission is required for video calls")
            }
        } else CallAlerts.actionFailed(id)
        accepting = false
    }
    val cameraPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val requestedEngine = pendingCamera
        pendingCamera = null
        if (requestedEngine != null && isCurrent(requestedEngine)) {
            if (granted) changeCamera(requestedEngine, true)
            else {
                cameraBusy = false
                reportError("Camera permission is required to turn on video")
            }
        } else {
            cameraBusy = false
        }
    }
    val projection = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val request = pendingShare
        pendingShare = null
        val data = result.data
        if (request != null && isCurrent(request.engine) && result.resultCode == Activity.RESULT_OK && data != null) {
            request.engine.launch {
                try {
                    if (isCurrent(request.engine) && !request.engine.sharing) {
                        request.engine.share(data, request.width, request.fps, request.deviceAudio)
                    }
                } finally {
                    shareBusy = false
                }
            }
        } else {
            shareBusy = false
        }
    }

    fun acceptCall() {
        if (accepting || ending || latestStatus != "ringing") return
        accepting = true
        CallAlerts.actionStarted(id)
        try {
            acceptPermission.launch(
                if (call.text("kind") == "video") arrayOf(Manifest.permission.RECORD_AUDIO, Manifest.permission.CAMERA)
                else arrayOf(Manifest.permission.RECORD_AUDIO)
            )
        } catch (error: Exception) {
            accepting = false
            CallAlerts.actionFailed(id)
            reportError(error.message ?: "Could not request call permissions")
        }
    }

    fun endCall() {
        if (ending) return
        ending = true
        CallAlerts.actionStarted(id)
        accepting = false
        pendingCamera = null
        pendingShare = null
        sheet = null
        CallRuntime.end(context, id, session)
        refresh()
    }
    fun toggleCamera() {
        val current = engine ?: return
        if (cameraBusy || !isCurrent(current)) return
        if (!current.camera && ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            pendingCamera = current
            cameraBusy = true
            try {
                cameraPermission.launch(Manifest.permission.CAMERA)
            } catch (error: Exception) {
                pendingCamera = null
                cameraBusy = false
                reportError(error.message ?: "Could not request camera permission")
            }
        } else {
            changeCamera(current, !current.camera)
        }
    }

    fun stopSharing() {
        val current = engine ?: return
        if (shareBusy || !isCurrent(current)) return
        shareBusy = true
        current.launch {
            try {
                current.stopShare()
                sheet = null
            }
            finally { shareBusy = false }
        }
    }

    fun startSharing() {
        val current = engine ?: return
        if (shareBusy || current.sharing || !isCurrent(current)) return
        pendingShare = ShareRequest(current, width, fps, deviceAudio)
        shareBusy = true
        sheet = null
        try {
            projection.launch(activity.getSystemService(MediaProjectionManager::class.java).createScreenCaptureIntent())
        } catch (error: Exception) {
            pendingShare = null
            shareBusy = false
            reportError(error.message ?: "Could not request screen sharing")
        }
    }

    LaunchedEffect(id, call.text("status")) {
        if (latestStatus == "ringing") {
            val remaining = runCatching { Instant.parse(call.text("created_at")).toEpochMilli() + 45100 - System.currentTimeMillis() }.getOrDefault(0)
            delay(remaining.coerceIn(0L, 45100L))
            refresh()
        }
    }
    LaunchedEffect(call.toString()) { CallRuntime.coordinator?.update(call) }
    LaunchedEffect(engine?.error) { engine?.error?.takeIf { it.isNotEmpty() }?.let { reportError(it) } }
    LaunchedEffect(engine, engine?.isStopped) {
        if (engine?.isStopped == true && !ending) {
            pendingCamera = null
            pendingShare = null
            sheet = null
            refresh()
        }
    }
    LaunchedEffect(expanded) { if (!expanded) sheet = null }
    DisposableEffect(id) {
        onDispose {
            lifetime.alive = false
            CallAlerts.actionFailed(id)
        }
    }
    BackHandler(enabled = expanded) {
        if (sheet != null) sheet = null else onExpandedChange(false)
    }

    val current = engine
    val ringing = latestStatus == "ringing"
    val status = when {
        ending -> "Ending call…"
        ringing -> if (incoming) "Incoming ${call.text("kind")} call" else "Calling…"
        current?.isStopped == true -> "Call ended"
        else -> current?.status ?: "Connecting…"
    }
    val enabled = current != null && isCurrent(current)

    if (!expanded) {
        CompactCallBar(name, status, current?.sharing == true, ending, { onExpandedChange(true) }, ::endCall)
    } else {
        Column(Modifier.fillMaxSize().background(CallBackground)) {
            CallHeader(name, status) { onExpandedChange(false) }
            if (ringing) {
                RingingCall(
                    name = name,
                    incoming = incoming,
                    video = call.text("kind") == "video",
                    busy = accepting || ending,
                    modifier = Modifier.weight(1f),
                    onAccept = ::acceptCall,
                    onEnd = ::endCall,
                )
            } else {
                BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                    // Large text may need two rows. Keep them reachable in landscape
                    // without letting controls or errors consume the video stage.
                    val controlsMaxHeight = maxHeight * .6f
                    Column(Modifier.fillMaxSize()) {
                        CallVideoStage(current, name, fillCamera, Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp))
                        Column(Modifier.fillMaxWidth().heightIn(max = controlsMaxHeight).verticalScroll(rememberScrollState())) {
                            if (current?.sharing == true) {
                                Row(
                                    Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Icon(Icons.Default.ScreenShare, null, tint = CallSharing, modifier = Modifier.size(24.dp))
                                    Text(
                                        if (current.sharingAudio) "Sharing screen and device audio" else "Sharing your screen",
                                        color = CallSharing,
                                        style = MaterialTheme.typography.labelMedium,
                                        modifier = Modifier.weight(1f),
                                    )
                                    TextButton(onClick = ::stopSharing, enabled = enabled && !shareBusy) { Text("Stop", color = CallSharing) }
                                }
                            }
                            current?.error?.takeIf { it.isNotEmpty() }?.let { message ->
                                Text(message, color = BroTalkColors.ErrorText, style = MaterialTheme.typography.bodySmall, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp))
                            }
                            BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 16.dp)) {
                                val columns = if (maxWidth / LocalDensity.current.fontScale < 336.dp) 3 else 5
                                val controlWidth = (maxWidth - 8.dp * (columns - 1)) / columns
                                FlowRow(
                                    Modifier.fillMaxWidth(),
                                    maxItemsInEachRow = columns,
                                    horizontalArrangement = Arrangement.SpaceEvenly,
                                    verticalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    val microphoneState=current?.microphoneState
                                    val microphoneLabel=when(microphoneState) {
                                        MicrophoneState.Muting -> "Muting…"
                                        MicrophoneState.Unmuting -> "Unmuting…"
                                        MicrophoneState.Muted -> "Unmute"
                                        else -> "Mute"
                                    }
                                    CallControl(microphoneLabel, if (current?.muted == true) Icons.Default.MicOff else Icons.Default.Mic, enabled, current?.muted == true, Modifier.width(controlWidth), stateLabel=if(current?.muted==true) "Microphone muted. Unmute" else microphoneLabel) { current?.toggleMute() }
                                    CallControl("Camera", if (current?.camera == true) Icons.Default.Videocam else Icons.Default.VideocamOff, enabled && !cameraBusy, current?.camera == true, Modifier.width(controlWidth), stateLabel = if (current?.camera == true) "Camera on" else "Camera off", onClick = ::toggleCamera)
                                    CallControl("Share", Icons.Default.ScreenShare, enabled && !shareBusy, current?.sharing == true, Modifier.width(controlWidth), stateLabel = if (current?.sharing == true) "Screen sharing on" else "Share screen") { sheet = CallSheet.Share }
                                    CallControl("More", Icons.Default.MoreHoriz, enabled, false, Modifier.width(controlWidth)) { sheet = CallSheet.More }
                                    CallControl("End", Icons.Default.CallEnd, !ending, false, Modifier.width(controlWidth), danger = true, onClick = ::endCall)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (expanded && sheet != null && current != null && !ending) {
        ModalBottomSheet(
            onDismissRequest = { sheet = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = CallPanelColor,
            contentColor = BroTalkColors.Text,
        ) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, bottom = 28.dp)) {
                if (sheet == CallSheet.More) {
                    Text("Call options", style = MaterialTheme.typography.headlineSmall)
                    Spacer(Modifier.height(16.dp))
                    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (current.speaker) Icons.Default.VolumeUp else Icons.Default.Hearing, null, tint = CallSecondary)
                        Text("Speaker", modifier = Modifier.weight(1f).padding(horizontal = 16.dp))
                        Switch(checked = current.speaker, onCheckedChange = { if (isCurrent(current)) current.toggleSpeaker() }, enabled = enabled, modifier = Modifier.semantics { contentDescription = "Speaker" })
                    }
                    Row(Modifier.fillMaxWidth().heightIn(min = 72.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.GraphicEq, null, tint = CallSecondary)
                        Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
                            Text("AI noise suppression", style = MaterialTheme.typography.bodyLarge)
                            Text(when (current.noiseSuppressionStatus) {
                                NoiseSuppressionStatus.Active -> "Reducing microphone background noise"
                                NoiseSuppressionStatus.Starting -> if (current.muted) "Ready when your microphone is on" else "Starting…"
                                NoiseSuppressionStatus.Basic -> "AI unavailable · using basic processing"
                                NoiseSuppressionStatus.Disabled -> "AI off · basic processing remains"
                            }, color = CallSecondary, style = MaterialTheme.typography.bodySmall)
                        }
                        Switch(checked = current.noiseCancellationEnabled,
                            onCheckedChange = { if (isCurrent(current)) current.setNoiseCancellation(it) },
                            enabled = enabled, modifier = Modifier.semantics { contentDescription = "AI noise suppression" })
                    }
                    OutlinedButton(
                        onClick = { if (isCurrent(current)) current.flipCamera() },
                        enabled = enabled && current.camera && !cameraBusy,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                        shape = MaterialTheme.shapes.small,
                    ) {
                        Icon(Icons.Default.Cameraswitch, null)
                        Spacer(Modifier.width(8.dp))
                        Text("Switch camera")
                    }
                    if (!current.remoteSharing) {
                        Spacer(Modifier.height(24.dp))
                        Text("Incoming camera view", style = MaterialTheme.typography.titleSmall)
                        Text("Fit shows the whole picture. Fill crops to the frame.", color = CallSecondary, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            FilterChip(selected = !fillCamera, onClick = { fillCamera = false }, label = { Text("Fit") }, modifier = Modifier.heightIn(min = 48.dp))
                            FilterChip(selected = fillCamera, onClick = { fillCamera = true }, label = { Text("Fill") }, modifier = Modifier.heightIn(min = 48.dp))
                        }
                    }
                } else {
                    Text("Share your screen", style = MaterialTheme.typography.headlineSmall)
                    if (current.sharing) {
                        Text(if (current.sharingAudio) "Sharing your screen and device audio" else "Sharing your screen", color = CallSharing, modifier = Modifier.padding(top = 16.dp))
                        Text("Stop sharing to change quality or audio settings", color = CallSecondary, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp))
                    } else {
                        Text("Choose your settings, then select what to share in Android’s screen sharing prompt", color = CallSecondary, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 12.dp))
                    }
                    Spacer(Modifier.height(24.dp))
                    Text("Resolution", style = MaterialTheme.typography.titleSmall)
                    // Two columns remain usable at large font sizes and in narrow windows.
                    listOf(listOf(720, 1080), listOf(1440, 0)).forEach { options ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            options.forEach { option ->
                                FilterChip(selected = width == option, onClick = { width = option }, enabled = !current.sharing && !shareBusy, label = { Text(if (option == 0) "Source" else "${option}p") }, modifier = Modifier.weight(1f).heightIn(min = 48.dp))
                            }
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                    Text("Frame rate", style = MaterialTheme.typography.titleSmall)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        listOf(30, 60).forEach { option ->
                            FilterChip(selected = fps == option, onClick = { fps = option }, enabled = !current.sharing && !shareBusy, label = { Text("$option FPS") }, modifier = Modifier.weight(1f).heightIn(min = 48.dp))
                        }
                    }
                    if (Build.VERSION.SDK_INT >= 29) {
                        Row(Modifier.fillMaxWidth().padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                                Text("Include device audio", style = MaterialTheme.typography.bodyLarge)
                                Text("Audio is shared only from apps that allow capture", color = CallSecondary, style = MaterialTheme.typography.bodySmall)
                            }
                            Switch(deviceAudio, { deviceAudio = it }, enabled = !current.sharing && !shareBusy, modifier = Modifier.semantics { contentDescription = "Include device audio" })
                        }
                    }
                    Spacer(Modifier.height(24.dp))
                    Button(
                        onClick = if (current.sharing) ::stopSharing else ::startSharing,
                        enabled = enabled && !shareBusy,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                        shape = MaterialTheme.shapes.small,
                        colors = ButtonDefaults.buttonColors(containerColor = if (current.sharing) CallDanger else CallAccent, contentColor = if (current.sharing) Color.White else CallBackground),
                    ) {
                        Icon(if (current.sharing) Icons.Default.StopScreenShare else Icons.Default.ScreenShare, null)
                        Spacer(Modifier.width(8.dp))
                        Text(if (shareBusy) "Please wait…" else if (current.sharing) "Stop sharing" else "Start sharing")
                    }
                }
            }
        }
    }
}

@Composable
private fun CallHeader(name: String, status: String, onMinimize: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        CallAvatar(name, 40.dp)
        Column(Modifier.weight(1f)) {
            Text(name, color = BroTalkColors.Text, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(status, color = CallSecondary, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        IconButton(onClick = onMinimize, modifier = Modifier.size(48.dp)) { Icon(Icons.Default.KeyboardArrowDown, "Minimize call", tint = BroTalkColors.Text) }
    }
}

@Composable
private fun CompactCallBar(name: String, status: String, sharing: Boolean, ending: Boolean, onReturn: () -> Unit, onEnd: () -> Unit) {
    Row(Modifier.fillMaxWidth().background(CallPanelColor).padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).heightIn(min = 56.dp).clickable(onClick = onReturn).padding(end = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(if (sharing) Icons.Default.ScreenShare else Icons.Default.Call, null, tint = if (sharing) CallSharing else CallAccent)
            Column {
                Text("Return to call · $name", color = BroTalkColors.Text, style = MaterialTheme.typography.labelLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(if (sharing) "Screen sharing is on" else status, color = if (sharing) CallSharing else CallSecondary, style = MaterialTheme.typography.bodySmall)
            }
        }
        FilledIconButton(onClick = onEnd, enabled = !ending, modifier = Modifier.size(48.dp), shape = MaterialTheme.shapes.small, colors = IconButtonDefaults.filledIconButtonColors(containerColor = CallDanger, contentColor = Color.White)) { Icon(Icons.Default.CallEnd, "End call") }
    }
}

@Composable
private fun RingingCall(name: String, incoming: Boolean, video: Boolean, busy: Boolean, modifier: Modifier, onAccept: () -> Unit, onEnd: () -> Unit) {
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val compact = maxHeight < 340.dp
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                CallAvatar(name, if (compact) 64.dp else 112.dp)
                Spacer(Modifier.height(if (compact) 12.dp else 24.dp))
                Text(name, color = BroTalkColors.Text, style = if (compact) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
                Text(if (incoming) "Incoming ${if (video) "video" else "voice"} call" else "Waiting for an answer…", color = CallSecondary, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp))
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 20.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Button(onClick = onEnd, enabled = !busy, shape = MaterialTheme.shapes.small, colors = ButtonDefaults.buttonColors(containerColor = CallDanger, contentColor = Color.White), modifier = Modifier.weight(1f).heightIn(min = 56.dp)) {
                    Icon(Icons.Default.CallEnd, null)
                    Spacer(Modifier.width(8.dp))
                    Text(if (incoming) "Decline" else "Cancel")
                }
                if (incoming) {
                    Button(onClick = onAccept, enabled = !busy, shape = MaterialTheme.shapes.small, colors = ButtonDefaults.buttonColors(containerColor = CallSharing, contentColor = CallBackground), modifier = Modifier.weight(1f).heightIn(min = 56.dp)) {
                        Icon(if (video) Icons.Default.Videocam else Icons.Default.Call, null)
                        Spacer(Modifier.width(8.dp))
                        Text("Accept")
                    }
                }
            }
        }
    }
}

@Composable
private fun CallVideoStage(engine: CallEngine?, name: String, fillCamera: Boolean, modifier: Modifier) {
    BoxWithConstraints(modifier.clip(RoundedCornerShape(CallVideoCornerRadius)).background(Color.Black)) {
        if (engine != null && !engine.isStopped) {
            key(engine, engine.transport, engine.renderVersion, false, fillCamera, engine.remoteSharing) {
                CallVideoSurface(engine, false, fillCamera && !engine.remoteSharing, Modifier.fillMaxSize(), CallVideoCornerRadius)
            }
            if (engine.remoteSharing) {
                Surface(modifier = Modifier.align(Alignment.TopStart).padding(12.dp), color = CallPanelColor.copy(alpha = .92f), shape = RoundedCornerShape(8.dp)) {
                    Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Default.ScreenShare, null, tint = CallSharing, modifier = Modifier.size(24.dp))
                        Text("Shared screen", color = BroTalkColors.Text, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
            if (engine.camera) {
                val ratio = if (maxHeight < 240.dp) 4f / 3f else 3f / 4f
                val previewWidth = (maxWidth * .28f).coerceIn(88.dp, 144.dp).coerceAtMost(maxHeight * .46f * ratio)
                val previewHeight = previewWidth / ratio
                val previewShape = RoundedCornerShape(CallPreviewCornerRadius)
                Box(Modifier.align(Alignment.TopEnd).padding(12.dp).size(previewWidth, previewHeight).clip(previewShape).background(CallPanelColor).border(1.dp, BroTalkColors.Border, previewShape)) {
                    key(engine, engine.transport, engine.renderVersion, true) {
                        CallVideoSurface(engine, true, false, Modifier.fillMaxSize(), CallPreviewCornerRadius)
                    }
                    Text("You", color = BroTalkColors.Text, style = MaterialTheme.typography.labelSmall, modifier = Modifier.align(Alignment.BottomStart).background(Color.Black.copy(alpha = .6f)).padding(horizontal = 8.dp, vertical = 4.dp))
                }
            }
        }
        Surface(modifier = Modifier.align(Alignment.BottomStart).padding(12.dp), color = CallPanelColor.copy(alpha = .85f), shape = RoundedCornerShape(8.dp)) {
            Text(name, color = BroTalkColors.Text, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
        }
    }
}

@Composable
private fun CallControl(label: String, icon: ImageVector, enabled: Boolean, selected: Boolean, modifier: Modifier, danger: Boolean = false, stateLabel: String = label, onClick: () -> Unit) {
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        FilledIconButton(
            onClick = onClick,
            enabled = enabled,
            modifier = Modifier.size(52.dp),
            shape = MaterialTheme.shapes.small,
            colors = IconButtonDefaults.filledIconButtonColors(
                containerColor = if (danger) CallDanger else if (selected) BroTalkColors.Raised else CallPanelColor,
                contentColor = if (danger) Color.White else if (selected) CallAccent else BroTalkColors.Text,
                disabledContainerColor = if (danger) CallDanger.copy(alpha = .45f) else CallPanelColor,
                disabledContentColor = CallSecondary.copy(alpha = .5f),
            ),
        ) { Icon(icon, stateLabel, modifier = Modifier.size(24.dp)) }
        Text(label, color = if (enabled && selected) CallAccent else if (enabled) BroTalkColors.Text else CallSecondary, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp))
    }
}

@Composable
private fun CallAvatar(name: String, size: Dp) {
    BroTalkAvatar(name, size)
}

@Composable
private fun CallVideoSurface(engine: CallEngine, local: Boolean, fillCamera: Boolean, modifier: Modifier, cornerRadius: Dp) {
    val binding = remember { RendererBinding() }
    val radiusPx = with(LocalDensity.current) { cornerRadius.toPx() }
    val roundedOutline = remember(radiusPx) {
        object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, radiusPx)
            }
        }
    }
    AndroidView(
        factory = { context ->
            SurfaceViewRenderer(context).also { renderer ->
                // The native video surface also needs its own clip, beyond Compose's frame.
                renderer.clipToOutline = true
                // Native SurfaceView ordering must be set before attaching the renderer.
                renderer.setZOrderMediaOverlay(local)
                binding.release = engine.attach(renderer, local, fillCamera)
            }
        },
        update = { renderer -> renderer.outlineProvider = roundedOutline },
        modifier = modifier,
    )
    DisposableEffect(binding) {
        onDispose {
            val release = binding.release
            binding.release = null
            runCatching { release?.invoke() }
        }
    }
}
