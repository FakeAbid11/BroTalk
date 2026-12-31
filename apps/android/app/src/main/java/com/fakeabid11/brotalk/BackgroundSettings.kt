package com.fakeabid11.brotalk

import android.app.ActivityManager
import android.app.NotificationManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver

@Composable
internal fun BackgroundSettings(activity: MainActivity) {
    fun blockedChannels(): List<String> {
        val manager = activity.getSystemService(NotificationManager::class.java)
        val channels = mapOf("calls" to "incoming calls", "messages" to "messages", "ongoing" to "call controls")
        if (!manager.areNotificationsEnabled()) return channels.values.toList()
        return channels.filterKeys { id ->
            manager.getNotificationChannel(id)?.importance == NotificationManager.IMPORTANCE_NONE
        }.values.toList()
    }
    fun restricted() = Build.VERSION.SDK_INT >= 28 &&
        activity.getSystemService(ActivityManager::class.java).isBackgroundRestricted
    var blocked by remember { mutableStateOf(emptyList<String>()) }
    var limited by remember { mutableStateOf(false) }
    val registration by PushRegistration.status.collectAsState()
    val push = registration.takeIf { it.first == Api.sessionSnapshot().loginGeneration }?.second ?: PushState.Pending
    DisposableEffect(activity) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                blocked = blockedChannels()
                limited = restricted()
            }
        }
        activity.lifecycle.addObserver(observer)
        onDispose { activity.lifecycle.removeObserver(observer) }
    }
    fun open(intent: Intent) {
        runCatching { activity.startActivity(intent) }.onFailure {
            Toast.makeText(activity, "Open BroTalk in Android app settings.", Toast.LENGTH_LONG).show()
        }
    }
    Column(Modifier.fillMaxWidth().padding(top = 16.dp)) {
        HorizontalDivider(color = BroTalkColors.Border)
        Text("Background calls and messages", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 16.dp))
        Text(
            if (blocked.isEmpty()) "Switch apps or lock your phone during a call. Tap the call notification to return."
            else "Android has disabled notifications for ${blocked.joinToString()}.",
            style = MaterialTheme.typography.bodyMedium,
            color = if (blocked.isEmpty()) BroTalkColors.Secondary else BroTalkColors.ErrorText,
        )
        OutlinedButton(
            onClick = { open(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, activity.packageName)) },
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp), shape = MaterialTheme.shapes.small,
        ) { Text("Notification settings") }
        Text(when (push) {
            PushState.Registered -> "Push notifications registered on this device."
            PushState.Pending -> "Waiting to register for incoming alerts…"
            PushState.Retrying -> "Couldn’t register for incoming alerts. Retrying automatically."
            PushState.Failed -> "Incoming alerts may be delayed. Check your connection and Google Play services."
        }, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 8.dp),
            color = if (push == PushState.Failed) BroTalkColors.ErrorText else BroTalkColors.Secondary)
        if (push == PushState.Failed || push == PushState.Retrying) {
            OutlinedButton(onClick = { PushRegistration.schedule(activity, replace = true) },
                modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.small) { Text("Retry registration") }
        }
        if (limited) {
            Text("Android restricts BroTalk in the background. Check battery usage if alerts arrive late.",
                color = BroTalkColors.ErrorText, style = MaterialTheme.typography.bodyMedium)
            OutlinedButton(
                onClick = { open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${activity.packageName}"))) },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp), shape = MaterialTheme.shapes.small,
            ) { Text("Open app settings") }
        }
    }
}
