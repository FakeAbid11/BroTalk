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
    val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    val end = PendingIntent.getService(context, 1, Intent(context, CallService::class.java).setAction("END"), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    return NotificationCompat.Builder(context, "ongoing").setSmallIcon(R.drawable.ic_brotalk).setContentTitle("BroTalk call")
        .setContentText("Tap to return to your call").setContentIntent(open).setOngoing(true).addAction(0,"End call",end).build()
}
class CallService : Service() {
    private var projecting = false
    override fun onBind(intent: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "END") { CallEngine.current?.hangup(); stopSelf(); return START_NOT_STICKY }
        if(intent?.hasExtra("projection")==true)projecting=intent.getBooleanExtra("projection",false)
        var type = if(Build.VERSION.SDK_INT>=30)ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or (if(ContextCompat.checkSelfPermission(this,Manifest.permission.CAMERA)==PackageManager.PERMISSION_GRANTED) ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA else 0)else 0
        if(projecting&&Build.VERSION.SDK_INT>=29)type=type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
        if (Build.VERSION.SDK_INT >= 29) startForeground(10, callNotification(this), type) else startForeground(10, callNotification(this))
        return START_NOT_STICKY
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
                    val state=Api.call("snapshot") as org.json.JSONObject
                    val call = state.getJSONArray("calls").objects().find { it.text("id") == data["id"] && it.text("callee") == actor }
                    withContext(Dispatchers.Main.immediate) {
                        CallAlerts.receivePush(call, data["id"] ?: "", actor, sessionRevision)
                    }
                    return@runCatching
                }
                if(Api.session == null || Api.me != actor || Api.sessionRevision != sessionRevision) return@runCatching
                val open = Intent(this@PushService, MainActivity::class.java).putExtra("peer", data["peer"]).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP)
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
