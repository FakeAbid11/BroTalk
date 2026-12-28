package com.fakeabid11.brotalk

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.json.JSONObject
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

private val groupInterval = Duration.ofMinutes(5)
private val messageTime = DateTimeFormatter.ofPattern("HH:mm")
private val messageDay = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)

internal data class ChatHeading(val grouped: Boolean, val day: String?, val time: String)

// Only the confirmed timeline is grouped. Pending sends and retries have their own rows.
internal fun chatHeading(previous: JSONObject?, current: JSONObject, zone: ZoneId): ChatHeading {
    fun timestamp(message: JSONObject) = runCatching {
        Instant.parse(message.text("created_at")).atZone(zone)
    }.getOrNull()
    val at = timestamp(current) ?: return ChatHeading(false, null, "")
    val before = previous?.let { timestamp(it) }
    val sameDay = before?.toLocalDate() == at.toLocalDate()
    val grouped = sameDay && before != null && previous?.text("sender") == current.text("sender") &&
        !at.isBefore(before) && Duration.between(before, at) < groupInterval
    return ChatHeading(grouped, if (sameDay) null else at.format(messageDay), at.format(messageTime))
}

@Composable
internal fun ChatMessage(previous: JSONObject?, message: JSONObject, name: String) {
    val zone = ZoneId.systemDefault()
    val heading = remember(previous, message, zone) { chatHeading(previous, message, zone) }
    Column(Modifier.fillMaxWidth()) {
        heading.day?.let { day ->
            Row(
                Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                HorizontalDivider(Modifier.weight(1f), color = BroTalkColors.Border)
                Text(day, color = BroTalkColors.Muted, style = MaterialTheme.typography.labelSmall)
                HorizontalDivider(Modifier.weight(1f), color = BroTalkColors.Border)
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(top = if (heading.grouped) 4.dp else 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (heading.grouped) Spacer(Modifier.width(32.dp)) else BroTalkAvatar(name, 32.dp)
            Column(Modifier.weight(1f)) {
                if (!heading.grouped) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            name, style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.weight(1f, fill = false), maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            heading.time, color = BroTalkColors.Muted,
                            style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                }
                Text(
                    message.text("body"), style = MaterialTheme.typography.bodyLarge,
                    modifier = if (heading.grouped) Modifier.semantics {
                        contentDescription = "$name, ${heading.time}. ${message.text("body")}"
                    } else Modifier,
                )
            }
        }
    }
}

@Composable
internal fun UnreadCount(count: Int) {
    val label = if (count == 1) "1 unread message" else "$count unread messages"
    Row(
        modifier = Modifier.clearAndSetSemantics { contentDescription = label },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Two strokes from the BroTalk speech bubble, always paired with the actual count.
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            for (width in listOf(16.dp, 12.dp)) {
                Spacer(Modifier.size(width, 2.dp).background(BroTalkColors.Accent, RoundedCornerShape(1.dp)))
            }
        }
        Text(
            count.toString(), color = BroTalkColors.Accent,
            style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
        )
    }
}
