package com.fakeabid11.brotalk

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.Edit
import androidx.compose.runtime.*
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontStyle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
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

internal data class MessageChange(val id: String, val revision: Long, val delete: Boolean)

@Composable
internal fun QuotePreview(
    quote: Quote, account: String, friend: String,
    modifier: Modifier = Modifier, compact: Boolean = false, onCancel: (() -> Unit)? = null,
) {
    val name = if (quote.sender == account) "You" else friend
    val label = if (onCancel == null) name else if (quote.sender == account) "Replying to yourself" else "Replying to $friend"
    Row(
        modifier.fillMaxWidth().background(BroTalkColors.Raised, MaterialTheme.shapes.small)
            .padding(start = 10.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Spacer(Modifier.size(3.dp, if (compact) 20.dp else 32.dp).background(BroTalkColors.Accent, RoundedCornerShape(2.dp)))
        Column(Modifier.weight(1f).padding(horizontal = 8.dp, vertical = 4.dp)) {
            if (!compact) Text(
                label, style = MaterialTheme.typography.labelMedium, color = BroTalkColors.Accent,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(
                if (compact) "$name · ${quote.body}" else quote.body,
                style = MaterialTheme.typography.bodySmall, color = BroTalkColors.Secondary,
                maxLines = if (onCancel != null) 1 else 2, overflow = TextOverflow.Ellipsis,
            )
        }
        if (onCancel != null) IconButton(onClick = onCancel) { Icon(Icons.Default.Close, "Cancel reply") }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ChatMessage(
    previous: JSONObject?, message: JSONObject, name: String,
    account: String, friend: String, quote: Quote?,
    onReply: () -> Unit, onChange: (MessageChange) -> Unit,
    reacting: Boolean, onReact: (String) -> Unit, onCopy: (String) -> Unit,
) {
    val deleted = message.isDeleted
    val body = if (deleted) "Message deleted" else message.getString("body")
    val own = message.text("sender") == account
    val keyboard = LocalSoftwareKeyboardController.current
    val reactions = remember(message, account) { message.reactionSummary(account) }
    var menu by remember(message.text("id"), message.optLong("revision")) { mutableStateOf(false) }
    fun showMenu() {
        keyboard?.hide()
        menu = true
    }
    val actions = if (deleted) Modifier else Modifier.combinedClickable(
        onClickLabel = "Message actions", onLongClickLabel = "Message actions",
        onLongClick = { showMenu() }, onClick = { showMenu() },
    )
    fun change(delete: Boolean) {
        menu = false
        onChange(MessageChange(message.text("id"), message.getLong("revision"), delete))
    }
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
            Modifier.fillMaxWidth().padding(top = if (heading.grouped) 4.dp else 16.dp).then(actions),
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
                if (!deleted && quote != null) {
                    QuotePreview(quote, account, friend, Modifier.padding(vertical = 4.dp))
                }
                Text(
                    body,
                    style = MaterialTheme.typography.bodyLarge,
                    fontStyle = if (deleted) FontStyle.Italic else FontStyle.Normal,
                    color = if (deleted) BroTalkColors.Muted else BroTalkColors.Text,
                    modifier = if (heading.grouped) Modifier.semantics {
                        contentDescription = "$name, ${heading.time}. $body"
                    } else Modifier,
                )
                if (!deleted && !message.isNull("edited_at")) {
                    Text("Edited", style = MaterialTheme.typography.labelSmall, color = BroTalkColors.Muted)
                }
                if (!deleted) {
                    MessageLink(body)
                    if (reactions.isNotEmpty()) ReactionChips(reactions, !reacting, onReact)
                }
                if (menu && !deleted) {
                    DropdownMenu(expanded = true, onDismissRequest = { menu = false }) {
                        ReactionPicker(reactions, !reacting) { emoji ->
                            menu = false
                            onReact(emoji)
                        }
                        HorizontalDivider(color = BroTalkColors.Border)
                        DropdownMenuItem(
                            text = { Text("Reply") }, leadingIcon = { Icon(Icons.AutoMirrored.Filled.Reply, null) },
                            onClick = { menu = false; onReply() },
                        )
                        DropdownMenuItem(
                            text = { Text("Copy message") }, leadingIcon = { Icon(Icons.Default.ContentCopy, null) },
                            onClick = { menu = false; onCopy(body) },
                        )
                        if (own) {
                            DropdownMenuItem(
                                text = { Text("Edit") }, leadingIcon = { Icon(Icons.Default.Edit, null) },
                                onClick = { change(false) },
                            )
                            DropdownMenuItem(
                                text = { Text("Delete", color = BroTalkColors.ErrorText) },
                                leadingIcon = { Icon(Icons.Default.DeleteOutline, null, tint = BroTalkColors.ErrorText) },
                                onClick = { change(true) },
                            )
                        }
                    }
                }
            }
        }
    }
}

// Keep edits separate from the draft and its reply target. Never silently submit against
// a newer revision if another device changes the message while this dialog is open.
@Composable
internal fun MessageChangeDialog(
    change: MessageChange, message: JSONObject, onClose: () -> Unit, onSubmit: suspend (String) -> Unit,
) {
    var value by remember(change) { mutableStateOf(message.getString("body")) }
    var busy by remember(change) { mutableStateOf(false) }
    var failure by remember(change) { mutableStateOf("") }
    val stale = message.getLong("revision") != change.revision
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    AlertDialog(
        onDismissRequest = { if (!busy) onClose() },
        title = { Text(if (change.delete) "Delete message?" else "Edit message") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (change.delete) {
                    Text("This removes the message for both of you, including its text in replies.")
                    Text(value, color = BroTalkColors.Secondary, maxLines = 3, overflow = TextOverflow.Ellipsis)
                } else {
                    OutlinedTextField(
                        value, { value = it.take(4000) }, readOnly = busy || stale,
                        label = { Text("Message") }, maxLines = 5,
                        modifier = Modifier.fillMaxWidth().focusRequester(focus),
                    )
                    LaunchedEffect(change) { focus.requestFocus() }
                }
                val problem = if (stale) "This message changed. Close and reopen it to use the latest version." else failure
                if (problem.isNotEmpty()) Text(problem, color = BroTalkColors.ErrorText)
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy && !stale && (change.delete || (value.isNotBlank() && value != message.getString("body"))),
                onClick = {
                    busy = true
                    failure = ""
                    scope.launch {
                        try {
                            onSubmit(value)
                            onClose()
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (error: Exception) {
                            failure = error.message ?: "Could not update this message."
                        } finally {
                            busy = false
                        }
                    }
                },
                colors = ButtonDefaults.textButtonColors(
                    contentColor = if (change.delete) BroTalkColors.ErrorText else BroTalkColors.Accent,
                ),
            ) {
                Text(if (busy) "Please wait…" else if (change.delete) "Delete" else "Save")
            }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onClose) { Text("Cancel") } },
    )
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
