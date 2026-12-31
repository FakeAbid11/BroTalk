package com.fakeabid11.brotalk

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Outline
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.view.View
import android.view.ViewGroup.LayoutParams
import android.view.ViewOutlineProvider
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.content.ContextCompat
import io.livekit.android.renderer.TextureViewRenderer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import livekit.org.webrtc.RendererCommon.ScalingType
import org.json.JSONObject
import java.time.Instant

private val CallBackground: Color @Composable get() = BroTalkColors.CallBackground
private val CallPanelColor: Color @Composable get() = BroTalkColors.Panel
private val CallSecondary: Color @Composable get() = BroTalkColors.Secondary
private val CallAccent: Color @Composable get() = BroTalkColors.Accent
private val CallDanger: Color @Composable get() = BroTalkColors.Danger
private val CallSharing: Color @Composable get() = BroTalkColors.Positive
private val CallVideoCornerRadius = 16.dp
private val CallPreviewCornerRadius = 12.dp

private enum class CallSheet { More, Share }
private class CallLifetime { var alive = true }

/** Remains mounted for the whole call, including while only the compact bar is visible. */
@OptIn(ExperimentalMaterial3Api::class)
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
    compactComposer: Boolean = false,
    answerRequested: Boolean = false,
    consumeAnswer: () -> Unit = {},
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
    var width by rememberSaveable(id) { mutableIntStateOf(1080) }
    var fps by rememberSaveable(id) { mutableIntStateOf(30) }
    var deviceAudio by rememberSaveable(id) { mutableStateOf(false) }
    var fillCamera by remember(id) { mutableStateOf(false) }
    var ending by remember(id) { mutableStateOf(false) }
    var accepting by remember(id) { mutableStateOf(false) }
    var cameraBusy by remember(id) { mutableStateOf(false) }
    val shareBusy = engine?.screenShare?.busy == true
    var pendingCamera by remember(id) { mutableStateOf<CallEngine?>(null) }
    // Restore the same opaque request ID as the activity result launcher after rotation.
    var selection by rememberSaveable(id) { mutableStateOf<String?>(null) }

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
            val missing = CallPermissions.missingReason(context, call.text("kind"))
            if (missing == null) {
                try { CallRuntime.request(context, session, "call_accept", obj("id" to id, "kind" to call.text("kind"))) }
                catch (error: Exception) { reportError(error.message ?: "Call unavailable"); CallAlerts.actionFailed(id) }
            } else {
                CallAlerts.actionFailed(id)
                reportError(missing)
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
        val request = selection ?: return@rememberLauncherForActivityResult
        selection = null
        val current = engine ?: return@rememberLauncherForActivityResult
        val data = result.data
        when {
            !isCurrent(current) || CallRuntime.coordinator?.media?.engine !== current ||
                result.resultCode != Activity.RESULT_OK -> current.screenShare.cancel(request)
            data == null -> current.screenShare.cancel(request, "Screen selection expired. Choose a screen again.")
            else -> current.share(request, data)
        }
    }

    fun acceptCall() {
        if (accepting || ending || latestStatus != "ringing") return
        accepting = true
        CallAlerts.actionStarted(id)
        try {
            acceptPermission.launch(CallPermissions.required(call.text("kind")))
        } catch (error: Exception) {
            accepting = false
            CallAlerts.actionFailed(id)
            reportError(error.message ?: "Could not request call permissions")
        }
    }

    LaunchedEffect(answerRequested) {
        if (answerRequested) {
            consumeAnswer()
            if (incoming && session.isCurrent() && CallPolicy.canRing(latestStatus, call.text("created_at")) &&
                activity.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) acceptCall()
        }
    }

    fun endCall() {
        if (ending) return
        ending = true
        CallAlerts.actionStarted(id)
        accepting = false
        pendingCamera = null
        selection?.let { engine?.screenShare?.cancel(it) }
        selection = null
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
        val active = current.activeShare ?: return
        if (current.screenShare.busy || !isCurrent(current)) return
        sheet = null
        current.stopShare(active)
    }

    fun chooseScreen() {
        val current = engine ?: return
        if (selection != null || !isCurrent(current)) return
        val request = current.screenShare.choose(width, fps, deviceAudio) ?: return
        selection = request
        sheet = null
        try {
            projection.launch(activity.getSystemService(MediaProjectionManager::class.java).createScreenCaptureIntent())
        } catch (error: Exception) {
            selection = null
            current.screenShare.cancel(request, "Couldn’t open the screen picker. Try again.")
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
            selection = null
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
    val quality = current?.quality
    val status = when {
        ending -> "Ending call…"
        ringing -> if (incoming) "Incoming ${call.text("kind")} call" else "Calling…"
        current?.isStopped == true -> "Call ended"
        quality != null -> quality.label + if (current?.transport == "livekit") " · Relay" else " · Direct"
        else -> current?.status ?: "Connecting…"
    }
    val enabled = current != null && isCurrent(current)

    if (!expanded) {
        CompactCallBar(name, status, current?.takeIf { it.sharing }?.sharingLabel(), ending, { onExpandedChange(true) }, ::endCall, compactComposer)
    } else if (ringing) {
        RingingCall(
            name = name,
            status = status,
            incoming = incoming,
            video = call.text("kind") == "video",
            busy = accepting || ending,
            onMinimize = { onExpandedChange(false) },
            onAccept = ::acceptCall,
            onEnd = ::endCall,
        )
    } else {
        ActiveCallLayout(
            header = { CallHeader(name, status) { onExpandedChange(false) } },
            stage = { modifier ->
                key(current, current?.transport, current?.renderVersion) {
                    val video = current?.takeIf { it.canRenderVideo }
                    CallVideoStage(
                        name = name,
                        showPreview = video?.camera == true,
                        remoteSharing = video?.remoteSharing == true,
                        fillCamera = fillCamera,
                        modifier = modifier,
                        attach = if (video != null) video::attach else null,
                    )
                }
            },
            details = {
                if (current?.sharing == true) {
                    ActiveShareControls(
                        current.sharingLabel(), enabled && !shareBusy, ::chooseScreen, ::stopSharing,
                        Modifier.padding(horizontal = 16.dp),
                    )
                }
                NoiseSuppressionSwitch(Modifier.padding(horizontal = 16.dp), engine = current, enabled = enabled)
                listOfNotNull(current?.screenShare?.error, current?.error).filter { it.isNotEmpty() }.forEach { message ->
                    Text(message, color = BroTalkColors.ErrorText, style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp))
                }
            },
            controls = { compact ->
                val microphoneLabel = when (current?.microphoneState) {
                    MicrophoneState.Muting -> "Muting…"
                    MicrophoneState.Unmuting -> "Unmuting…"
                    MicrophoneState.Muted -> "Unmute"
                    else -> "Mute"
                }
                val muted = current?.muted == true
                val camera = current?.camera == true
                val sharing = current?.sharing == true
                CallActions(compact) { cell, labels ->
                    CallControl(
                        microphoneLabel, if (muted) Icons.Default.MicOff else Icons.Default.Mic,
                        enabled, muted, cell, labels,
                        stateLabel = if (muted) "Microphone muted. Unmute" else microphoneLabel,
                    ) { current?.toggleMute() }
                    CallControl(
                        "Camera", if (camera) Icons.Default.Videocam else Icons.Default.VideocamOff,
                        enabled && !cameraBusy, camera, cell, labels,
                        stateLabel = if (camera) "Camera on" else "Camera off", onClick = ::toggleCamera,
                    )
                    CallControl(
                        "Share", Icons.Default.ScreenShare, enabled && !shareBusy, sharing, cell, labels,
                        stateLabel = if (sharing) "Screen sharing on" else "Share screen",
                    ) { sheet = CallSheet.Share }
                    CallControl("More", Icons.Default.MoreHoriz, enabled, false, cell, labels) { sheet = CallSheet.More }
                    CallControl("End", Icons.Default.CallEnd, !ending, false, cell, labels, danger = true, stateLabel = "End call", onClick = ::endCall)
                }
            },
        )
    }

    if (expanded && sheet != null && current != null && !ending) {
        ModalBottomSheet(
            onDismissRequest = { sheet = null },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            containerColor = CallPanelColor,
            contentColor = BroTalkColors.Text,
        ) {
            // Material 3 picks icons from the device theme for this separate dialog window.
            val sheetWindow = (LocalView.current.parent as? DialogWindowProvider)?.window
            LaunchedEffect(sheetWindow) { sheetWindow?.useLightSystemIcons() }
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, bottom = 28.dp)) {
                if (sheet == CallSheet.More) {
                    Text("Call options", style = MaterialTheme.typography.headlineSmall)
                    Text(
                        (if (current.transport == "livekit") "Ping to relay" else "Ping to friend") +
                            " · " + (current.quality?.label ?: "Unavailable"),
                        color = CallSecondary, style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                    if (activity.packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) {
                        OutlinedButton(
                            enabled = enabled,
                            onClick = {
                                if (isCurrent(current)) {
                                    sheet = null
                                    try {
                                        activity.startActivity(GameOverlayActivity.intent(activity, id, name))
                                    } catch (_: Exception) {
                                        reportError("Couldn’t open picture-in-picture. The call is still active.")
                                    }
                                }
                            },
                            shape = MaterialTheme.shapes.small,
                            modifier = Modifier.fillMaxWidth().padding(top = 12.dp).heightIn(min = 48.dp),
                        ) {
                            Icon(Icons.Default.PictureInPictureAlt, null)
                            Spacer(Modifier.width(8.dp))
                            Text("Game overlay")
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 56.dp)
                            .toggleable(current.speaker, enabled = enabled, role = Role.Switch) {
                                if (isCurrent(current)) current.toggleSpeaker()
                            }.semantics { contentDescription = "Speaker" },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(if (current.speaker) Icons.Default.VolumeUp else Icons.Default.Hearing, null, tint = CallSecondary)
                        Text("Speaker", modifier = Modifier.weight(1f).padding(horizontal = 12.dp))
                        Switch(checked = current.speaker, onCheckedChange = null, enabled = enabled)
                    }
                    Spacer(Modifier.height(8.dp))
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
                        CallChoices(listOf(false, true), fillCamera, enabled = true, label = { if (it) "Fill" else "Fit" }) {
                            fillCamera = it
                        }
                    }
                } else {
                    val active = current.activeShare
                    if (active != null) {
                        ActiveSharePanel(
                            current.sharingLabel(), active,
                            enabled && !shareBusy, ::chooseScreen, ::stopSharing,
                        )
                        return@Column
                    }
                    Text("Share your screen", style = MaterialTheme.typography.headlineSmall)
                    Text("Choose the quality here, then pick what to share in Android", color = CallSecondary, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp))
                    val canEdit = !shareBusy
                    Spacer(Modifier.height(24.dp))
                    Text("Maximum resolution", style = MaterialTheme.typography.titleSmall)
                    CallChoices(listOf(720, 1080, 1440, 0), width, canEdit, label = { if (it == 0) "Source" else "${it}p" }) { width = it }
                    Spacer(Modifier.height(16.dp))
                    Text("Frame rate", style = MaterialTheme.typography.titleSmall)
                    CallChoices(listOf(30, 60), fps, canEdit, label = { "$it FPS" }) { fps = it }
                    Spacer(Modifier.height(16.dp))
                    if (Build.VERSION.SDK_INT >= 29) {
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 56.dp)
                                .toggleable(deviceAudio, enabled = canEdit, role = Role.Switch) { deviceAudio = it }
                                .semantics { contentDescription = "Include device audio" },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                                Text("Include device audio", style = MaterialTheme.typography.bodyLarge)
                                Text("Only supported apps share audio. Muting your mic also mutes shared audio.", color = CallSecondary, style = MaterialTheme.typography.bodySmall)
                            }
                            Switch(deviceAudio, onCheckedChange = null, enabled = canEdit)
                        }
                    } else {
                        Text("Device audio requires Android 10 or later", color = CallSecondary, style = MaterialTheme.typography.bodySmall)
                    }
                    Spacer(Modifier.height(24.dp))
                    Button(
                        onClick = ::chooseScreen,
                        enabled = enabled && !shareBusy,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                        shape = MaterialTheme.shapes.small,
                        colors = ButtonDefaults.buttonColors(containerColor = CallAccent, contentColor = CallBackground),
                    ) {
                        Icon(Icons.Default.ScreenShare, null)
                        Spacer(Modifier.width(8.dp))
                        Text(if (shareBusy) "Please wait…" else "Start sharing")
                    }
                }
            }
        }
    }
}

@Composable
internal fun ActiveSharePanel(
    status: String,
    active: ScreenShare,
    enabled: Boolean,
    onChange: () -> Unit,
    onStop: () -> Unit,
) {
    val resolution = if (active.width == 0) "Source" else "Up to ${active.width}p"
    Text("Share your screen", style = MaterialTheme.typography.headlineSmall)
    Text(
        "Choose what to share in Android. Your current screen may stay visible while you choose.",
        color = CallSecondary, style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.padding(vertical = 12.dp),
    )
    ActiveShareControls("$status · $resolution · ${active.fps} FPS", enabled, onChange, onStop)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ActiveShareControls(
    status: String,
    enabled: Boolean,
    onChange: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Default.ScreenShare, null, tint = CallSharing, modifier = Modifier.size(20.dp))
            Text(status, color = CallSharing, style = MaterialTheme.typography.labelMedium)
        }
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(
                onClick = onChange, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp),
                colors = ButtonDefaults.textButtonColors(contentColor = CallAccent),
            ) { Text("Change screen") }
            TextButton(
                onClick = onStop, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp),
                colors = ButtonDefaults.textButtonColors(contentColor = BroTalkColors.ErrorText),
            ) { Text("Stop sharing") }
        }
    }
}

private fun CallEngine.sharingLabel(): String = when {
    screenShare.stopUnconfirmed -> "Screen sharing may still be active"
    !sharingAudio -> "Sharing your screen"
    muted -> "Sharing screen · device audio muted"
    else -> "Sharing screen and device audio"
}

@Composable
private fun <T> CallChoices(options: List<T>, selected: T, enabled: Boolean, label: (T) -> String, choose: (T) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        val columns = if (maxWidth / LocalDensity.current.fontScale < 248.dp) 1 else 2
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            options.chunked(columns).forEach { row ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { option ->
                        FilterChip(
                            selected = selected == option,
                            onClick = { choose(option) },
                            enabled = enabled,
                            label = { Text(label(option)) },
                            leadingIcon = if (selected == option) {
                                { Icon(Icons.Default.Check, null, tint = CallAccent, modifier = Modifier.size(20.dp)) }
                            } else null,
                            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                        )
                    }
                }
            }
        }
    }
}

// Keep the actions outside the scrolling status area, even during a long error.
@Composable
private fun ActiveCallLayout(
    header: @Composable () -> Unit,
    stage: @Composable (Modifier) -> Unit,
    details: @Composable () -> Unit,
    controls: @Composable (compact: Boolean) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize().background(CallBackground)) {
        val short = maxHeight < 520.dp
        if (short && maxWidth >= 560.dp && maxWidth > maxHeight) {
            val panelWidth = (maxWidth * .44f).coerceIn(296.dp, 352.dp)
            Row(Modifier.fillMaxSize()) {
                stage(Modifier.weight(1f).fillMaxHeight().padding(start = 12.dp, top = 12.dp, bottom = 12.dp))
                Column(Modifier.width(panelWidth).fillMaxHeight()) {
                    header()
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.BottomStart) {
                        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) { details() }
                    }
                    controls(true)
                }
            }
        } else {
            val detailsHeight = maxHeight * .32f
            val compactActions = short || maxHeight / LocalDensity.current.fontScale < 376.dp
            Column(Modifier.fillMaxSize()) {
                header()
                stage(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp))
                Column(Modifier.fillMaxWidth().heightIn(max = detailsHeight).verticalScroll(rememberScrollState()).padding(top = 8.dp)) {
                    details()
                }
                controls(compactActions)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CallActions(compact: Boolean, actions: @Composable (cell: Modifier, labels: Boolean) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 12.dp)) {
        val scaledWidth = maxWidth / LocalDensity.current.fontScale
        val columns = if (maxWidth < 256.dp || (!compact && scaledWidth < 312.dp)) 3 else 5
        val cell = Modifier.width((maxWidth - 4.dp * (columns - 1)) / columns)
        FlowRow(
            Modifier.fillMaxWidth(),
            maxItemsInEachRow = columns,
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            actions(cell, !compact || scaledWidth >= 312.dp)
        }
    }
}

@Composable
private fun MinimizeCallButton(onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(48.dp)) {
        Icon(Icons.Default.KeyboardArrowDown, "Minimize call", tint = BroTalkColors.Text)
    }
}

@Composable
private fun CallHeader(name: String, status: String, onMinimize: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(name, color = BroTalkColors.Text, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(status, color = CallSecondary, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        MinimizeCallButton(onMinimize)
    }
}

@Composable
private fun CompactCallBar(name: String, status: String, sharing: String?, ending: Boolean, onReturn: () -> Unit, onEnd: () -> Unit, compact: Boolean) {
    Row(
        Modifier.fillMaxWidth().background(CallPanelColor).padding(horizontal = 12.dp, vertical = if (compact) 0.dp else 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            Modifier.weight(1f).heightIn(min = 48.dp).clip(MaterialTheme.shapes.small)
                .clickable(role = Role.Button, onClick = onReturn).padding(start = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(if (sharing != null) Icons.Default.ScreenShare else Icons.Default.Call, null, tint = if (sharing != null) CallSharing else CallAccent)
            Column(Modifier.weight(1f)) {
                Text("Return to call · $name", color = BroTalkColors.Text, style = MaterialTheme.typography.labelLarge, maxLines = if (compact) 1 else 2, overflow = TextOverflow.Ellipsis)
                if (!compact) Text(if (ending) status else sharing ?: status, color = if (!ending && sharing != null) CallSharing else CallSecondary,
                    style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        FilledIconButton(
            onClick = onEnd,
            enabled = !ending,
            modifier = Modifier.size(48.dp),
            shape = MaterialTheme.shapes.small,
            colors = IconButtonDefaults.filledIconButtonColors(containerColor = CallDanger, contentColor = Color.White),
        ) { Icon(Icons.Default.CallEnd, "End call") }
    }
}

@Composable
private fun RingingCall(
    name: String, status: String, incoming: Boolean, video: Boolean, busy: Boolean,
    onMinimize: () -> Unit, onAccept: () -> Unit, onEnd: () -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize().background(CallBackground)) {
        val compact = maxHeight < 420.dp
        val iconsFit = !incoming || maxWidth / LocalDensity.current.fontScale >= 336.dp
        Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(status, color = CallSecondary, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                MinimizeCallButton(onMinimize)
            }
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                BroTalkAvatar(name, if (compact) 64.dp else 112.dp)
                Spacer(Modifier.height(if (compact) 12.dp else 24.dp))
                Text(name, color = BroTalkColors.Text, style = if (compact) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
            }
            Row(Modifier.widthIn(max = 480.dp).fillMaxWidth().padding(horizontal = 16.dp, vertical = 16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Button(
                    onClick = onEnd, enabled = !busy, shape = MaterialTheme.shapes.small,
                    colors = ButtonDefaults.buttonColors(containerColor = CallDanger, contentColor = Color.White),
                    modifier = Modifier.weight(1f).heightIn(min = 56.dp), contentPadding = PaddingValues(8.dp),
                ) {
                    if (iconsFit) {
                        Icon(Icons.Default.CallEnd, null)
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(if (incoming) "Decline" else "Cancel")
                }
                if (incoming) {
                    Button(
                        onClick = onAccept, enabled = !busy, shape = MaterialTheme.shapes.small,
                        colors = ButtonDefaults.buttonColors(containerColor = CallSharing, contentColor = CallBackground),
                        modifier = Modifier.weight(1f).heightIn(min = 56.dp), contentPadding = PaddingValues(8.dp),
                    ) {
                        if (iconsFit) {
                            Icon(if (video) Icons.Default.Videocam else Icons.Default.Call, null)
                            Spacer(Modifier.width(8.dp))
                        }
                        Text("Accept")
                    }
                }
            }
        }
    }
}

@Composable
internal fun CallVideoStage(
    name: String,
    showPreview: Boolean,
    remoteSharing: Boolean,
    fillCamera: Boolean,
    modifier: Modifier,
    attach: ((TextureViewRenderer, Boolean) -> (() -> Unit))?,
) {
    BoxWithConstraints(modifier.clip(RoundedCornerShape(CallVideoCornerRadius)).background(Color.Black)) {
        if (attach == null) {
            val avatarSize = if (maxHeight < 160.dp) 64.dp else 96.dp
            Box(Modifier.fillMaxSize().background(CallPanelColor), contentAlignment = Alignment.Center) {
                BroTalkAvatar(name, avatarSize)
            }
        } else {
            val fill = fillCamera && !remoteSharing
            key(fill) {
                CallVideoSurface(attach, local = false, fill = fill, modifier = Modifier.align(Alignment.Center))
            }
            if (remoteSharing) {
                Surface(modifier = Modifier.align(Alignment.TopStart).padding(12.dp), color = CallPanelColor.copy(alpha = .92f), shape = RoundedCornerShape(8.dp)) {
                    Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Default.ScreenShare, null, tint = CallSharing, modifier = Modifier.size(24.dp))
                        Text("Shared screen", color = BroTalkColors.Text, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
            if (showPreview) {
                val ratio = if (maxHeight < 240.dp) 4f / 3f else 3f / 4f
                val previewWidth = (maxWidth * .28f).coerceIn(88.dp, 144.dp).coerceAtMost(maxHeight * .46f * ratio)
                val previewHeight = previewWidth / ratio
                val previewShape = RoundedCornerShape(CallPreviewCornerRadius)
                Box(Modifier.align(Alignment.TopEnd).padding(12.dp).size(previewWidth, previewHeight).clip(previewShape).background(CallPanelColor).border(1.dp, BroTalkColors.Border, previewShape)) {
                    CallVideoSurface(attach, local = true, fill = true, modifier = Modifier)
                    Text("You", color = BroTalkColors.Text, style = MaterialTheme.typography.labelSmall, modifier = Modifier.align(Alignment.BottomStart).background(Color.Black.copy(alpha = .6f)).padding(horizontal = 8.dp, vertical = 4.dp))
                }
            }
        }
    }
}

@Composable
private fun CallControl(
    label: String, icon: ImageVector, enabled: Boolean, selected: Boolean,
    modifier: Modifier, showLabel: Boolean, danger: Boolean = false,
    stateLabel: String = label, onClick: () -> Unit,
) {
    val color = when {
        !enabled -> CallSecondary
        selected -> CallAccent
        else -> BroTalkColors.Text
    }
    val surface = when {
        danger -> CallDanger
        selected -> BroTalkColors.Selected
        else -> CallPanelColor
    }
    Column(
        modifier.clip(MaterialTheme.shapes.small).clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(48.dp).background(if (enabled) surface else surface.copy(alpha = .45f), MaterialTheme.shapes.medium),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, stateLabel, tint = if (danger && enabled) Color.White else color, modifier = Modifier.size(24.dp))
        }
        if (showLabel) {
            Text(label, color = color, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp))
        }
    }
}

private class CallTexture(context: Context) : TextureViewRenderer(context) {
    var detach: (() -> Unit)? = null
}

@Composable
private fun CallVideoSurface(
    attach: (TextureViewRenderer, Boolean) -> (() -> Unit),
    local: Boolean,
    fill: Boolean,
    modifier: Modifier,
) {
    val cornerRadius = if (local) CallPreviewCornerRadius else CallVideoCornerRadius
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
            CallTexture(context).also { renderer ->
                // Let LiveKit measure Fit against the rotated frame. The outline must follow
                // the picture itself, including when there are bars above or beside it.
                renderer.layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
                renderer.clipToOutline = true
                renderer.detach = attach(renderer, local)
                renderer.setScalingType(if (fill) ScalingType.SCALE_ASPECT_FILL else ScalingType.SCALE_ASPECT_FIT)
            }
        },
        onReset = null,
        onRelease = { renderer ->
            // The transport may already have disposed the old track.
            runCatching { renderer.detach?.invoke() }
            renderer.detach = null
            renderer.release()
        },
        update = { renderer -> renderer.outlineProvider = roundedOutline },
        modifier = if (fill) modifier.fillMaxSize() else modifier,
    )
}
