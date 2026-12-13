package com.fakeabid11.brotalk

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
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
fun callNotification(context: android.content.Context): Notification {
    val owner = CallRuntime.coordinator
    val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    val endIntent = Intent(context, CallService::class.java).setAction("END")
        .putExtra("actor", owner?.session?.actor).putExtra("revision", owner?.session?.revision ?: -1L)
        .putExtra("call_id", owner?.ownedId.orEmpty())
        .setData(android.net.Uri.parse("brotalk://end/${owner?.session?.revision}/${owner?.ownedId.orEmpty()}"))
    val end = PendingIntent.getService(context, owner?.ownedId.hashCode(), endIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    return NotificationCompat.Builder(context, "ongoing").setSmallIcon(R.drawable.ic_brotalk).setContentTitle("BroTalk call")
        .setContentText("Tap to return to your call").setContentIntent(open).setOngoing(true).addAction(0,"End call",end).build()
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
        if (intent.action == "END") {
            val id = intent.getStringExtra("call_id").orEmpty()
            if (session.isCurrent() && owned?.session == session && owned?.ownedId == id) owned?.end(id)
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
                    finished = { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf() },
                    reportError = { CallRuntime.error = it },
                )
                owned = owner
                CallRuntime.coordinator = owner
                owner.begin(intent.action!!, body)
                scope.launch {
                    while (!owner.closed) {
                        getSystemService(NotificationManager::class.java).notify(10, callNotification(this@CallService))
                        kotlinx.coroutines.delay(500)
                    }
                }
            }
        } catch (error: Exception) {
            CallRuntime.error = error.message ?: "Could not start the call service"
            owned?.end()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
        return START_NOT_STICKY
    }
    override fun onDestroy() {
        owned?.end()
        if (active === this) active = null
        if (CallRuntime.coordinator === owned) CallRuntime.coordinator = null
        // Pending Start may return an ID after End; allow its bounded cleanup to finish.
        scope.launch { kotlinx.coroutines.delay(22_000); scope.cancel() }
        super.onDestroy()
    }
}
class PushService : FirebaseMessagingService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    override fun onNewToken(token: String) { if (Api.session != null) scope.launch { runCatching { Api.call("device", obj("token" to token)) } } }
    override fun onMessageReceived(message: RemoteMessage) {
        val session = Api.sessionSnapshot()
        val credentials = session.value ?: return
        val data = message.data
        val isCall = data["type"] == "call"
        if(isCall) CallAlerts.hint()
        val actor = credentials.optJSONObject("user")?.text("id") ?: return
        val sessionRevision = session.revision
        runBlocking {withTimeoutOrNull(8000) {
            runCatching {
                if(isCall) {
                    val state=Api.callAt(sessionRevision,"snapshot") as org.json.JSONObject
                    val call = state.getJSONArray("calls").objects().find { it.text("id") == data["id"] && it.text("callee") == actor }
                    withContext(Dispatchers.Main.immediate) {
                        CallAlerts.receivePush(call, data["id"] ?: "", actor, sessionRevision)
                    }
                    return@runCatching
                }
                if(Api.session == null || Api.me != actor || Api.sessionRevision != sessionRevision) return@runCatching
                val open = Intent(this@PushService, MainActivity::class.java).putExtra("peer", data["peer"]).putExtra("actor",actor)
                    .putExtra("revision",sessionRevision).putExtra("login_generation",session.loginGeneration).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
                val pending = PendingIntent.getActivity(this@PushService, (data["id"] ?: "").hashCode(), open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
                val notification = NotificationCompat.Builder(this@PushService, "messages")
                    .setSmallIcon(R.drawable.ic_brotalk).setContentTitle(data["title"] ?: "BroTalk").setContentText(data["body"] ?: "Open BroTalk")
                    .setContentIntent(pending).setAutoCancel(true).setCategory(NotificationCompat.CATEGORY_MESSAGE)
                    .setPriority(NotificationCompat.PRIORITY_DEFAULT).build()
                if(Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(this@PushService, Manifest.permission.POST_NOTIFICATIONS)==PackageManager.PERMISSION_GRANTED)
                    NotificationManagerCompat.from(this@PushService).notify((data["id"] ?: "").hashCode(),notification)
            }
        }}
    }
    override fun onDestroy() { scope.cancel(); super.onDestroy() }
}
