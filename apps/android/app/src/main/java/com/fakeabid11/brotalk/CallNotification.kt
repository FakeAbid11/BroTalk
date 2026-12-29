package com.fakeabid11.brotalk

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.app.NotificationCompat

internal data class CallNotificationState(
    val session: CallSession,
    val id: String,
    val status: String,
    val microphone: MicrophoneState?,
    val sharing: Boolean,
    val stopUnconfirmed: Boolean,
)

internal fun CallCoordinator.notificationState(): CallNotificationState {
    val engine = media?.engine
    return CallNotificationState(
        session, ownedId, call?.text("status").orEmpty(), engine?.microphoneState,
        engine?.sharing == true, engine?.screenShare?.stopUnconfirmed == true,
    )
}

// A delayed or repeated press cannot toggle the microphone in the wrong direction.
internal fun MicrophoneState.notificationAction() = when (this) {
    MicrophoneState.Live -> "MUTE"
    MicrophoneState.Muted -> "UNMUTE"
    else -> null
}

internal fun callNotification(
    context: Context,
    state: CallNotificationState? = CallRuntime.coordinator?.notificationState(),
): Notification {
    val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    fun target(intent: Intent): Intent = intent.apply {
        if (state != null) {
            data = Uri.parse("brotalk://call/${state.session.revision}/${state.id}")
            putExtra("actor", state.session.actor)
            putExtra("revision", state.session.revision)
            putExtra("call_id", state.id)
        }
    }
    fun action(name: String) = PendingIntent.getService(
        context, 0, target(Intent(context, CallService::class.java).setAction(name)), flags,
    )
    val open = target(Intent(context, MainActivity::class.java))
        .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    val text = when {
        state?.stopUnconfirmed == true -> "Your screen may still be visible"
        state?.sharing == true -> "Sharing your screen"
        state?.status == "ringing" -> "Calling…"
        state?.microphone == MicrophoneState.Muted -> "Microphone muted"
        state?.microphone == MicrophoneState.Live -> "Microphone on"
        else -> "Tap to return to your call"
    }
    val builder = NotificationCompat.Builder(context, "ongoing")
        .setSmallIcon(R.drawable.ic_brotalk).setContentTitle("BroTalk call")
        .setContentText(text).setContentIntent(PendingIntent.getActivity(context, 0, open, flags))
        .setOngoing(true).setOnlyAlertOnce(true).setShowWhen(false)
        .setCategory(NotificationCompat.CATEGORY_CALL)
        .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
    if (state != null && state.id.isNotEmpty()) {
        state.microphone?.notificationAction()?.let { name ->
            val unmute = name == "UNMUTE"
            builder.addAction(NotificationCompat.Action.Builder(
                if (unmute) R.drawable.ic_overlay_mic else R.drawable.ic_overlay_mic_off,
                if (unmute) "Unmute" else "Mute", action(name),
            ).setAuthenticationRequired(unmute).build())
        }
        builder.addAction(R.drawable.ic_overlay_call_end, "End call", action("END"))
    }
    return builder.build()
}
