package com.fakeabid11.brotalk

import android.Manifest
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.compose.runtime.snapshotFlow
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

class BroTalkApplication : Application() {
    internal val audioPreferences by lazy { AudioPreferences(this) }

    override fun onCreate() {
        super.onCreate(); Api.init(this)
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel("messages", "Messages", NotificationManager.IMPORTANCE_DEFAULT))
        manager.createNotificationChannel(NotificationChannel("calls", "Incoming calls", NotificationManager.IMPORTANCE_HIGH))
        manager.createNotificationChannel(NotificationChannel("ongoing", "Active call", NotificationManager.IMPORTANCE_LOW))
        CallAlerts.init(this)
    }
}
class CallService : Service() {
    companion object {
        private var active: CallService? = null
        internal fun promoteCapture(session: CallSession, projection: Boolean? = null, camera: Boolean = false) {
            val service = active ?: throw IllegalStateException("Call service stopped")
            check(session.isCurrent() && service.owned?.session == session && service.owned?.closed == false) { "Call session ended" }
            if(camera) service.cameraType = true
            service.promote(projection)
        }
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var projecting = false
    private var cameraType = false
    private var owned: CallCoordinator? = null
    private var background: Job? = null
    private var callLock: PowerManager.WakeLock? = null

    private fun keepCallRunning(owner: CallCoordinator) {
        // Keep WebRTC and signaling alive with the screen off, even while muted.
        // Each lease expires independently if the service stops making progress.
        val lock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "BroTalk:call")
            .apply { setReferenceCounted(false) }
        callLock = lock
        background = scope.launch {
            launch {
                while (isActive && !owner.closed) {
                    lock.acquire(10 * 60_000L)
                    delay(9 * 60_000L)
                }
            }
            // Only refresh when the caller-visible notification state changes.
            snapshotFlow { owner.notificationState() }.collect { state ->
                if (!owner.closed && owner.session.isCurrent() &&
                    (Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(
                        this@CallService, Manifest.permission.POST_NOTIFICATIONS,
                    ) == PackageManager.PERMISSION_GRANTED)
                ) {
                    getSystemService(NotificationManager::class.java)
                        .notify(10, callNotification(this@CallService, state))
                }
            }
        }
    }
    private fun releaseBackground() {
        background?.cancel()
        background = null
        callLock?.let { if (it.isHeld) it.release() }
        callLock = null
    }
    override fun onCreate() { super.onCreate(); active = this }
    private fun promote(projection: Boolean? = null) {
        if(ContextCompat.checkSelfPermission(this,Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED) throw SecurityException("Microphone permission is required for calls")
        projection?.let { projecting = it }
        var type = if(Build.VERSION.SDK_INT >= 30) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or (if(cameraType) ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA else 0) else 0
        if(projecting && Build.VERSION.SDK_INT >= 29) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        if(Build.VERSION.SDK_INT >= 29) startForeground(10,callNotification(this),type) else startForeground(10,callNotification(this))
        CallRuntime.foregroundObserver?.invoke()
    }
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null) { stopSelf(); return START_NOT_STICKY }
        val session = CallSession(intent.getStringExtra("actor").orEmpty(), intent.getLongExtra("revision", -1))
        if (intent.action in listOf("END", "MUTE", "UNMUTE")) {
            val id = intent.getStringExtra("call_id").orEmpty()
            val owner = owned
            if (id.isNotEmpty() && session.isCurrent() && owner != null && !owner.closed &&
                owner.session == session && owner.ownedId == id) {
                if (intent.action == "END") owner.end(id)
                else owner.media?.engine?.let { engine ->
                    if (engine.id == id && engine.microphoneState.notificationAction() == intent.action) {
                        engine.toggleMute()
                    }
                }
            }
            if (owned == null) stopSelf()
            return START_NOT_STICKY
        }
        val beginning = intent.action == "call_start" || intent.action == "call_accept"
        if (beginning && (!session.isCurrent() || owned != null)) {
            if (owned == null) stopSelf()
            return START_NOT_STICKY
        }
        if (!beginning && owned == null) { stopSelf(); return START_NOT_STICKY }
        try {
            val body = org.json.JSONObject(intent.getStringExtra("body") ?: "{}")
            if(beginning) cameraType = body.text("kind") == "video"
            // Promotion happens synchronously in the visible permission-approved start.
            promote(if(intent.hasExtra("projection"))intent.getBooleanExtra("projection",false) else null)
            if (beginning) {
                var markerId: String? = null
                val owner = CallCoordinator(scope, session,
                    request = { action, requestBody -> Api.callAt(session.revision, action, requestBody) },
                    makeMedia = { call ->
                        if(ContextCompat.checkSelfPermission(this,Manifest.permission.RECORD_AUDIO)!=PackageManager.PERMISSION_GRANTED ||
                            (cameraType && ContextCompat.checkSelfPermission(this,Manifest.permission.CAMERA)!=PackageManager.PERMISSION_GRANTED)) throw SecurityException("Call permission was revoked")
                        CallRuntime.mediaFactory?.invoke(applicationContext, call, session)
                            ?: CallEngine(applicationContext, call.text("id"), call.text("caller") == session.actor,
                                call.text("kind") == "video" && ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED,
                                session) { reason -> CallRuntime.error = reason; owned?.end() }
                    },
                    saveMarker = { id ->
                        if(id!=null){CallRuntime.marker(this,session,id);markerId=id}
                        else markerId?.let {CallRuntime.clearMarker(this,session,it)}
                    },
                    finished = { releaseBackground(); stopForeground(STOP_FOREGROUND_REMOVE); stopSelf() },
                    reportError = { CallRuntime.error = it },
                )
                owned = owner
                CallRuntime.coordinator = owner
                owner.begin(intent.action!!, body)
                if (!owner.closed) keepCallRunning(owner)
            }
        } catch (error: Exception) {
            CallRuntime.error = error.message ?: "Could not start the call service"
            releaseBackground()
            owned?.end()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
        return START_NOT_STICKY
    }
    override fun onDestroy() {
        releaseBackground()
        owned?.end()
        if (active === this) active = null
        if (CallRuntime.coordinator === owned) CallRuntime.coordinator = null
        // Pending Start may return an ID after End; allow its bounded cleanup to finish.
        scope.launch { kotlinx.coroutines.delay(22_000); scope.cancel() }
        super.onDestroy()
    }
}
internal fun clearMessageAlerts(context: Context) {
    val manager = context.getSystemService(NotificationManager::class.java)
    manager.activeNotifications.filter { it.notification.channelId == "messages" }
        .forEach { manager.cancel(it.tag, it.id) }
    context.getSharedPreferences("message_alerts", Context.MODE_PRIVATE).edit().clear().apply()
}

class PushService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        PushRegistration.schedule(this, replace = true)
    }
    override fun onMessageReceived(message: RemoteMessage) {
        val session = Api.sessionSnapshot()
        val credentials = session.value ?: return
        val data = message.data
        val actor = credentials.optJSONObject("user")?.text("id") ?: return
        if (data["recipient"]?.let { it != actor } == true) return
        val id = data["id"]?.takeIf { it.isNotBlank() } ?: return
        if (data["type"] !in listOf("message", "call")) return
        val isCall = data["type"] == "call"
        if(isCall) CallAlerts.hint()
        val sessionRevision = session.revision
        if (isCall && data["resolved"] == "true") {
            CallAlerts.receivePush(null, id, actor, sessionRevision)
            return
        }
        if (isCall) {
            runCatching {
                runBlocking {
                    val state = boundedRetry(2, 8_000, longArrayOf(400)) {
                        kotlinx.coroutines.withTimeout(3_700) { Api.callAt(sessionRevision, "snapshot") as org.json.JSONObject }
                    }
                    val call = state.getJSONArray("calls").objects().find { it.text("id") == id && it.text("callee") == actor }
                    withContext(Dispatchers.Main.immediate) { CallAlerts.receivePush(call, id, actor, sessionRevision) }
                }
            }.onFailure { android.util.Log.w("BroTalk", "Incoming call validation unavailable") }
            return
        }
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val open = Intent(this, MainActivity::class.java).putExtra("peer", data["peer"]).putExtra("actor", actor)
            .putExtra("revision", sessionRevision).putExtra("login_generation", session.loginGeneration)
            .setData(Uri.parse("brotalk://message/${session.loginGeneration}/$id")).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val pending = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(this, "messages")
            .setSmallIcon(R.drawable.ic_brotalk).setContentTitle(data["title"] ?: "BroTalk").setContentText(data["body"] ?: "Open BroTalk")
            .setContentIntent(pending).setAutoCancel(true).setOnlyAlertOnce(true).setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT).build()
        // Serialize posting with account invalidation. Keep a bounded history
        // across process restarts, including notifications already dismissed.
        synchronized(Api) {
            if (Api.sessionRevision != sessionRevision || Api.me != actor) return
            val prefs = getSharedPreferences("message_alerts", Context.MODE_PRIVATE)
            val key = session.loginGeneration.toString()
            val recent = prefs.getString(key, "").orEmpty().split(',').filter(String::isNotEmpty)
            if (id in recent) return
            runCatching {
                NotificationManagerCompat.from(this).notify("message:$id", 1, notification)
                prefs.edit().putString(key, (recent + id).takeLast(64).joinToString(",")).apply()
            }.onFailure { android.util.Log.w("BroTalk", "Message notification unavailable") }
        }
    }
}
