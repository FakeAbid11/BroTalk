package com.fakeabid11.brotalk

import android.app.PictureInPictureParams
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.util.Rational
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** A dedicated, private PiP surface. The foreground service remains the sole media owner. */
class GameOverlayActivity : ComponentActivity() {
    companion object {
        internal fun intent(context: Context, id: String, name: String) =
            Intent(context, GameOverlayActivity::class.java)
                .putExtra("call_id", id).putExtra("friend", name)
    }

    private var requested = false
    private fun activeEngine(): CallEngine? {
        val owner = CallRuntime.coordinator ?: return null
        if (owner.closed || !owner.session.isCurrent() || owner.call?.text("status") != "active") return null
        return owner.media?.engine?.takeIf { !it.isStopped && it.id == intent.getStringExtra("call_id") }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            BroTalkTheme {
                val engine = activeEngine()
                if (engine == null) {
                    LaunchedEffect(Unit) { finish() }
                } else {
                    GameOverlayContent(
                        intent.getStringExtra("friend") ?: "Friend",
                        engine.microphoneState,
                        engine.quality?.label ?: engine.status,
                        engine.sharing,
                    )
                }
            }
        }
    }

    override fun onPostResume() {
        super.onPostResume()
        if (requested || isInPictureInPictureMode || isFinishing) return
        if (activeEngine() == null) { finish(); return }
        requested = true
        val entered = try {
            enterPictureInPictureMode(PictureInPictureParams.Builder().setAspectRatio(Rational(2, 1)).build())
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

@Composable
internal fun GameOverlayContent(name: String, mic: MicrophoneState, quality: String, sharing: Boolean) {
    val live = mic == MicrophoneState.Live
    val micText = when (mic) {
        MicrophoneState.Live -> "Mic on"
        MicrophoneState.Muted -> "Muted"
        MicrophoneState.Muting -> "Muting…"
        MicrophoneState.Unmuting -> "Starting mic…"
    }
    Column(
        Modifier.fillMaxSize().background(BroTalkColors.CallBackground).padding(horizontal = 12.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(name, color = BroTalkColors.Text, style = MaterialTheme.typography.titleSmall,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(quality, color = BroTalkColors.Secondary, style = MaterialTheme.typography.bodySmall,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            val tint = if (live) BroTalkColors.Positive else BroTalkColors.Accent
            Icon(if (live) Icons.Default.Mic else Icons.Default.MicOff, null, Modifier.size(16.dp), tint = tint)
            Text(if (sharing) "$micText · Sharing" else micText, color = tint,
                style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
