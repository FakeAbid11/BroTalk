package com.fakeabid11.brotalk

import android.Manifest
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.Ringtone
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject

/** One owner for incoming sound and notifications, including when the call UI is minimized. */
object CallAlerts {
    private lateinit var context: Context
    private val main = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val hints = MutableSharedFlow<Unit>(replay = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val refreshHints: Flow<Unit> = hints
    private val state = IncomingCallAlertState()
    private val posted = mutableSetOf<String>()
    private val attributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
    private var foreground = false
    private var owner = ""
    private var revision = -1L
    private var ticker: Job? = null
    private var ringtone: Ringtone? = null
    private var ringtoneUri: String? = null
    private var vibrating = false

    fun init(context: Context) {
        this.context = context.applicationContext
        context.getSystemService(NotificationManager::class.java).activeNotifications
            .mapNotNull { it.tag?.takeIf { tag -> tag.startsWith("incoming:") }?.removePrefix("incoming:") }
            .forEach { posted += it }
    }
    fun hint() { hints.tryEmit(Unit) }
    fun setForeground(value: Boolean) = onMain {
        foreground = value
        render()
    }
    fun reconcile(calls: List<JSONObject>, me: String) = onMain {
        if (Api.session == null || me != Api.me) return@onMain
        ensureOwner(me)
        state.reconcile(calls.map(::incomingCall), me, System.currentTimeMillis())
        render()
    }
    fun actionStarted(id: String) = onMain { state.begin(id); render() }
    fun actionSucceeded(id: String) = onMain { state.finish(id, true); render() }
    fun actionFailed(id: String) = onMain { state.finish(id, false); render() }
    fun clear() = onMain { reset(); owner = ""; revision = -1L }

    // Push validation can finish after a UI snapshot or logout. Never apply it to a new session.
    fun receivePush(call: JSONObject?, callId: String, me: String, sessionRevision: Long) = onMain {
        if (Api.session == null || Api.me != me || Api.sessionRevision != sessionRevision) return@onMain
        ensureOwner(me)
        if (call == null) {
            state.finish(callId, true)
            cancelNotification(callId)
        } else state.receive(incomingCall(call), me, System.currentTimeMillis())
        render()
    }

    private fun incomingCall(call: JSONObject) = IncomingCall(call.text("id"), call.text("caller"), call.text("callee"), call.text("status"), call.text("created_at"))
    private fun ensureOwner(me: String) {
        if (owner != me || revision != Api.sessionRevision) {
            reset()
            owner = me
            revision = Api.sessionRevision
        }
    }
    private fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post { block() }
    }
    private fun reset() {
        state.clear()
        ticker?.cancel()
        ticker = null
        stopSound()
        posted.toList().forEach(::cancelNotification)
    }

    private fun render() {
        if (!::context.isInitialized) return
        if (owner.isNotEmpty() && (Api.session == null || Api.me != owner || Api.sessionRevision != revision)) {
            reset()
            return
        }
        val now = System.currentTimeMillis()
        val call = state.current(now)
        posted.filter { foreground || it != call?.id }.toList().forEach(::cancelNotification)
        if (foreground && call != null) renderSound() else stopSound()
        if (!foreground && call != null) postNotification(call, now)
        if (state.hasCandidate(now)) {
            if (ticker?.isActive != true) ticker = scope.launch {
                while (isActive) {
                    delay(500)
                    render()
                    if (!state.hasCandidate(System.currentTimeMillis())) break
                }
            }
        } else {
            ticker?.cancel()
            ticker = null
        }
    }

    private fun renderSound() {
        val audio = context.getSystemService(AudioManager::class.java)
        val mode = when (audio.ringerMode) {
            AudioManager.RINGER_MODE_NORMAL -> PhoneRingMode.Normal
            AudioManager.RINGER_MODE_VIBRATE -> PhoneRingMode.Vibrate
            else -> PhoneRingMode.Silent
        }
        val manager = context.getSystemService(NotificationManager::class.java)
        val dnd = runCatching { manager.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL }.getOrDefault(true)
        val uri = runCatching { RingtoneManager.getActualDefaultRingtoneUri(context, RingtoneManager.TYPE_RINGTONE) }.getOrNull()
        val output = alertOutput(true, true, mode, dnd, uri != null)
        if (output.sound) {
            if (ringtoneUri != uri.toString()) {
                runCatching { ringtone?.stop() }
                ringtone = runCatching { RingtoneManager.getRingtone(context, uri)?.apply {
                    audioAttributes = attributes
                    if (Build.VERSION.SDK_INT >= 28) isLooping = true
                } }.getOrNull()
                ringtoneUri = uri.toString()
            }
            // On API 26/27 the system Ringtone has no loop switch; restart after completion.
            runCatching { ringtone?.let { if (!it.isPlaying) it.play() } }
        } else {
            runCatching { ringtone?.stop() }
            ringtone = null
            ringtoneUri = null
        }
        val vibrator = context.getSystemService(Vibrator::class.java)
        if (output.vibration && !vibrating) {
            vibrating = runCatching {
                if (vibrator.hasVibrator()) {
                    vibrator.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 400, 600), 0), attributes)
                    true
                } else false
            }.getOrDefault(false)
        } else if (!output.vibration && vibrating) {
            runCatching { vibrator.cancel() }
            vibrating = false
        }
    }
    private fun stopSound() {
        runCatching { ringtone?.stop() }
        ringtone = null
        ringtoneUri = null
        if (vibrating && ::context.isInitialized) runCatching { context.getSystemService(Vibrator::class.java).cancel() }
        vibrating = false
    }

    private fun postNotification(call: IncomingCall, now: Long) {
        if (call.id in posted || foreground || call.remaining(now) <= 0) return
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return
        val generation = Api.sessionSnapshot().loginGeneration
        fun intent(action: String): PendingIntent {
            val target = Intent(action).setClassName(context, "${context.packageName}.IncomingCallAction")
                .setData(Uri.parse("brotalk://incoming/$generation/${call.id}"))
                .putExtra("call_id", call.id).putExtra("actor", owner).putExtra("revision", revision)
                .putExtra("login_generation", generation)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            return PendingIntent.getActivity(context, 0, target, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }
        val notification = NotificationCompat.Builder(context, "calls").setSmallIcon(R.drawable.ic_brotalk)
            .setContentTitle("Incoming call").setContentText("A friend is calling you.")
            .setContentIntent(intent("OPEN")).setAutoCancel(true).setOnlyAlertOnce(true)
            .addAction(R.drawable.ic_overlay_call_end, "Decline", intent("DECLINE"))
            .addAction(NotificationCompat.Action.Builder(R.drawable.ic_brotalk, "Accept", intent("ANSWER"))
                .setAuthenticationRequired(true).build())
            .setCategory(NotificationCompat.CATEGORY_CALL).setPriority(NotificationCompat.PRIORITY_HIGH)
            .setTimeoutAfter(call.remaining(now)).build()
        runCatching { manager.notify("incoming:${call.id}", 11, notification) }.onSuccess { posted += call.id }
    }
    private fun cancelNotification(id: String) {
        if (::context.isInitialized) NotificationManagerCompat.from(context).cancel("incoming:$id", 11)
        posted -= id
    }
}
