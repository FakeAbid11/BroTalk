package com.fakeabid11.brotalk

import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.drawable.Icon as SystemIcon
import android.os.Build
import android.os.Bundle
import android.util.Rational
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.ScreenShare
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** A dedicated, private PiP surface. The foreground service remains the sole media owner. */
class GameOverlayActivity : ComponentActivity() {
    companion object {
        internal const val ACTION_TOGGLE_MIC = "com.fakeabid11.brotalk.PIP_TOGGLE_MIC"
        internal const val ACTION_END_CALL = "com.fakeabid11.brotalk.PIP_END_CALL"
        internal const val EXTRA_CALL_ID = "call_id"
        internal const val EXTRA_FRIEND = "friend"

        internal fun intent(context: Context, id: String, name: String) =
            Intent(context, GameOverlayActivity::class.java)
                .putExtra(EXTRA_CALL_ID, id).putExtra(EXTRA_FRIEND, name)
    }

    private var requested = false

    private fun activeEngine(): CallEngine? {
        val owner = CallRuntime.coordinator ?: return null
        if (owner.closed || !owner.session.isCurrent() || owner.call?.text("status") != "active") return null
        return owner.media?.engine?.takeIf { !it.isStopped && it.id == intent.getStringExtra(EXTRA_CALL_ID) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            BroTalkTheme {
                val engine = activeEngine()
                if (engine == null) {
                    LaunchedEffect(Unit) { finish() }
                } else {
                    val name = intent.getStringExtra(EXTRA_FRIEND) ?: "Friend"
                    GameOverlayContent(
                        name = name,
                        mic = engine.microphoneState,
                        quality = engine.quality?.label,
                        connectionStatus = engine.status,
                        transport = engine.transport,
                        sharing = engine.sharing,
                        sharingAudio = engine.sharingAudio,
                    )
                    // PiP action labels and microphone icons stay in sync with live call state.
                    SideEffect { updatePictureInPictureParams(name, engine) }
                }
            }
        }
    }

    private fun pictureInPictureParams(name: String, engine: CallEngine): PictureInPictureParams {
        val transitioning = engine.microphoneState == MicrophoneState.Muting ||
            engine.microphoneState == MicrophoneState.Unmuting
        val muted = engine.microphoneState == MicrophoneState.Muted
        val micIntent = actionIntent(ACTION_TOGGLE_MIC, engine.id, requestCode = 51)
        val endIntent = actionIntent(ACTION_END_CALL, engine.id, requestCode = 52)
        val actions = listOf(
            RemoteAction(
                SystemIcon.createWithResource(this, if (muted) R.drawable.ic_overlay_mic else R.drawable.ic_overlay_mic_off),
                if (muted) "Unmute" else "Mute",
                if (muted) "Turn your microphone on" else "Turn your microphone off",
                micIntent,
            ).apply { isEnabled = !transitioning && !engine.isStopped },
            RemoteAction(
                SystemIcon.createWithResource(this, R.drawable.ic_overlay_call_end),
                "End call",
                "End the call with $name",
                endIntent,
            ).apply { isEnabled = !engine.isStopped },
        )
        val params = PictureInPictureParams.Builder()
            .setAspectRatio(Rational(2, 1))
            .setActions(actions)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            params.setTitle("BroTalk call with $name")
        }
        return params.build()
    }

    private fun updatePictureInPictureParams(name: String, engine: CallEngine) {
        runCatching { setPictureInPictureParams(pictureInPictureParams(name, engine)) }
    }

    private fun actionIntent(action: String, id: String, requestCode: Int): PendingIntent {
        val value = Intent(this, GameOverlayActionReceiver::class.java)
            .setAction(action)
            .putExtra(EXTRA_CALL_ID, id)
        return PendingIntent.getBroadcast(
            this,
            requestCode,
            value,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    override fun onPostResume() {
        super.onPostResume()
        if (requested || isInPictureInPictureMode || isFinishing) return
        val engine = activeEngine()
        if (engine == null) { finish(); return }
        val params = pictureInPictureParams(intent.getStringExtra(EXTRA_FRIEND) ?: "Friend", engine)
        requested = true
        val entered = try {
            enterPictureInPictureMode(params)
        } catch (_: RuntimeException) { false }
        if (!entered) {
            Toast.makeText(this, "Allow picture-in-picture for BroTalk to use the game overlay.", Toast.LENGTH_LONG).show()
            finish()
        }
    }

    override fun onPictureInPictureModeChanged(inPip: Boolean, config: Configuration) {
        super.onPictureInPictureModeChanged(inPip, config)
        // Expanding goes back to the existing call controls. Dismissing leaves audio running.
        if (!inPip) finish()
    }
}

/** PiP actions are scoped to the current call and cannot control a later session. */
class GameOverlayActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra(GameOverlayActivity.EXTRA_CALL_ID).orEmpty()
        if (id.isEmpty()) return
        val owner = CallRuntime.coordinator ?: return
        if (owner.closed || !owner.session.isCurrent() || owner.call?.text("id") != id ||
            owner.call?.text("status") != "active") return
        val engine = owner.media?.engine?.takeIf { it.id == id && !it.isStopped } ?: return
        when (intent.action) {
            GameOverlayActivity.ACTION_TOGGLE_MIC -> {
                if (engine.microphoneState == MicrophoneState.Live || engine.microphoneState == MicrophoneState.Muted) {
                    engine.toggleMute()
                }
            }
            GameOverlayActivity.ACTION_END_CALL -> owner.end(id)
        }
    }
}

@Composable
internal fun GameOverlayContent(
    name: String,
    mic: MicrophoneState,
    quality: String?,
    sharing: Boolean,
    connectionStatus: String = "Connected",
    transport: String = "direct",
    sharingAudio: Boolean = false,
) {
    val live = mic == MicrophoneState.Live
    val micText = when (mic) {
        MicrophoneState.Live -> "Mic on"
        MicrophoneState.Muted -> "Muted"
        MicrophoneState.Muting -> "Muting"
        MicrophoneState.Unmuting -> "Starting mic"
    }
    val route = if (transport == "livekit") "Relay" else "Direct"
    val status = quality?.let { "$route · $it" } ?: "$route · $connectionStatus"
    val sharingText = when {
        !sharingAudio -> "Sharing screen"
        mic == MicrophoneState.Muted || mic == MicrophoneState.Muting -> "Screen audio muted"
        mic == MicrophoneState.Unmuting -> "Starting screen audio"
        else -> "Screen + audio"
    }
    Column(
        Modifier.fillMaxSize().background(BroTalkColors.CallBackground).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Surface(
                modifier = Modifier.size(36.dp),
                shape = RoundedCornerShape(10.dp),
                color = BroTalkColors.Raised,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(name.take(1).uppercase(), color = BroTalkColors.Accent, style = MaterialTheme.typography.titleSmall)
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(name, color = BroTalkColors.Text, style = MaterialTheme.typography.titleSmall,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(status, color = BroTalkColors.Secondary, style = MaterialTheme.typography.bodySmall,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.semantics { contentDescription = "Connection: $status" })
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                Modifier.weight(1f).semantics { contentDescription = "Microphone: $micText" },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    if (live) Icons.Default.Mic else Icons.Default.MicOff,
                    null,
                    Modifier.size(16.dp),
                    tint = if (live) BroTalkColors.Positive else BroTalkColors.Accent,
                )
                Text(micText, color = BroTalkColors.Text, style = MaterialTheme.typography.labelMedium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (sharing) {
                Row(
                    Modifier.weight(1f).semantics {
                        contentDescription = sharingText
                    },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(Icons.Default.ScreenShare, null, Modifier.size(16.dp), tint = BroTalkColors.Positive)
                    Text(sharingText, color = BroTalkColors.Text,
                        style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}
