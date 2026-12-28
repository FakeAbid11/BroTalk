package com.fakeabid11.brotalk

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.ChatBubbleOutline
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

@Composable
internal fun MissedCallsDialog(
    calls: List<JSONObject>?,
    friends: List<JSONObject>,
    busy: Boolean,
    error: String,
    onRefresh: () -> Unit,
    onMessage: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val zone = ZoneId.systemDefault()
    val time = remember(zone) { DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT).withZone(zone) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Missed calls") },
        text = {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 448.dp)) {
                if (busy) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                if (error.isNotEmpty()) item { DialogError(error) }
                if (!busy && error.isEmpty() && calls != null && calls.isEmpty()) {
                    item { Text("No missed calls", color = BroTalkColors.Secondary) }
                }
                items(calls.orEmpty(), key = { it.text("id") }) { call ->
                    val name = call.text("username").ifEmpty { "Unknown caller" }
                    val caller = call.text("caller")
                    val video = call.text("kind") == "video"
                    val at = remember(call, time) {
                        runCatching { time.format(Instant.parse(call.text("created_at"))) }.getOrNull()
                    }
                    val canMessage = friends.any {
                        it.text("status") == "accepted" && caller.isNotEmpty() &&
                            (it.text("requester") == caller || it.text("recipient") == caller)
                    }
                    Row(
                        Modifier.fillMaxWidth().padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(
                            if (video) Icons.Default.Videocam else Icons.Default.Call, null,
                            tint = BroTalkColors.ErrorText, modifier = Modifier.size(20.dp),
                        )
                        Column(Modifier.weight(1f)) {
                            Text(name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                if (video) "Video call" else "Voice call",
                                color = BroTalkColors.Secondary, style = MaterialTheme.typography.bodyMedium,
                            )
                            if (at != null) Text(at, color = BroTalkColors.Muted, style = MaterialTheme.typography.bodySmall)
                        }
                        if (canMessage) IconButton(onClick = { onMessage(caller) }) {
                            Icon(Icons.Default.ChatBubbleOutline, "Message $name", tint = BroTalkColors.Accent)
                        }
                    }
                    HorizontalDivider(color = BroTalkColors.Border)
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
        dismissButton = {
            TextButton(enabled = !busy, onClick = onRefresh) { Text(if (error.isEmpty()) "Refresh" else "Retry") }
        },
    )
}
