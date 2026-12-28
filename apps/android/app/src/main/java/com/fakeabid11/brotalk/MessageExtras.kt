package com.fakeabid11.brotalk

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.OpenInNew
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONObject

private val emojiOptions = listOf("👍", "❤️", "😂", "😮", "😢", "🔥")

internal data class Reaction(val emoji: String, val count: Int, val mine: Boolean)

internal fun JSONObject.reactionSummary(account: String): List<Reaction> {
    if (isDeleted) return emptyList()
    val reactions = optJSONArray("reactions")?.objects() ?: return emptyList()
    return reactions.filter { it.text("emoji") in emojiOptions && it.text("user_id").isNotBlank() }
        .distinctBy { it.text("user_id") }
        .groupBy { it.text("emoji") }
        .map { (emoji, users) -> Reaction(emoji, users.size, users.any { it.text("user_id") == account }) }
}

@Composable
internal fun ReactionPicker(reactions: List<Reaction>, enabled: Boolean, onReact: (String) -> Unit) {
    Row(Modifier.width(288.dp)) {
        for (emoji in emojiOptions) {
            val mine = reactions.any { it.emoji == emoji && it.mine }
            IconToggleButton(
                checked = mine,
                enabled = enabled,
                onCheckedChange = { onReact(emoji) },
                colors = IconButtonDefaults.iconToggleButtonColors(checkedContainerColor = BroTalkColors.Selected),
                modifier = Modifier.weight(1f).height(48.dp).semantics {
                    contentDescription = if (mine) "Remove $emoji reaction" else "React with $emoji"
                },
            ) {
                Text(emoji, style = MaterialTheme.typography.titleMedium, maxLines = 1)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ReactionChips(reactions: List<Reaction>, enabled: Boolean, onReact: (String) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((emoji, count, mine) in reactions) {
            val label = if (mine) "Remove $emoji reaction" else "React with $emoji"
            FilterChip(
                selected = mine,
                enabled = enabled,
                onClick = { onReact(emoji) },
                label = { Text("$emoji  $count", maxLines = 1) },
                border = BorderStroke(1.dp, if (mine) BroTalkColors.Accent else BroTalkColors.Border),
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = BroTalkColors.Selected,
                    selectedLabelColor = BroTalkColors.Accent,
                ),
                modifier = Modifier.semantics { contentDescription = "$label, $count total" },
            )
        }
    }
}

internal data class LinkPreview(val url: String, val origin: String, val title: String)

private val webLink = Regex("""(?i)(?<![\p{L}\p{N}_/])https?://[^\s<>"\p{Z}]+""")
private val unsafeText = Regex("""[\p{Cc}\p{Cf}]""")
private val wordBreak = Regex("""[-_\s]+""")

// No network request, DNS lookup or remote thumbnail. Parse and open the same canonical URL.
// Never let a private query, fragment or username become part of the title.
internal fun linkPreview(text: String): LinkPreview? {
    for (match in webLink.findAll(text)) {
        var raw = match.value.trimEnd('.', ',', '!', '?', ';', ':', '\'', '”', '’')
        for ((left, right) in listOf('(' to ')', '[' to ']', '{' to '}')) {
            val extra = raw.count { it == right } - raw.count { it == left }
            if (extra > 0) raw = raw.dropLastWhileLimited(right, extra)
        }
        val authority = raw.substringAfter("://").takeWhile { it !in "/?#" }
        if (authority.isEmpty() || '@' in authority || '\\' in raw || unsafeText.containsMatchIn(raw)) continue
        val url = raw.toHttpUrlOrNull() ?: continue
        val origin = url.scheme + "://" + url.toString().substringAfter("://").substringBefore('/')
        val title = url.pathSegments.filter { it.isNotBlank() }.takeLast(2).joinToString(" / ")
            .replace(unsafeText, " ").replace(wordBreak, " ").trim().ifEmpty { "Open website" }
        return LinkPreview(url.toString(), origin, title)
    }
    return null
}

private fun String.dropLastWhileLimited(delimiter: Char, limit: Int): String {
    var end = length
    while (end > length - limit && this[end - 1] == delimiter) end--
    return substring(0, end)
}

@Composable
internal fun MessageLink(body: String) {
    val link = remember(body) { linkPreview(body) } ?: return
    val handler = LocalUriHandler.current
    val context = LocalContext.current
    Surface(
        onClick = {
            try {
                handler.openUri(link.url)
            } catch (_: Exception) {
                Toast.makeText(context, "Couldn’t open this link", Toast.LENGTH_SHORT).show()
            }
        },
        color = BroTalkColors.Raised,
        shape = MaterialTheme.shapes.small,
        modifier = Modifier.padding(top = 6.dp).widthIn(max = 400.dp).fillMaxWidth(),
    ) {
        Row(
            Modifier.heightIn(min = 52.dp).padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    link.origin, color = BroTalkColors.Accent, style = MaterialTheme.typography.titleSmall,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    link.title, color = BroTalkColors.Secondary, style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(Icons.Default.OpenInNew, "Open link", tint = BroTalkColors.Accent, modifier = Modifier.size(18.dp))
        }
    }
}
