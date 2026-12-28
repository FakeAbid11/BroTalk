package com.fakeabid11.brotalk

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

@Composable
internal fun NoiseSuppressionSwitch(
    modifier: Modifier = Modifier,
    engine: CallEngine? = null,
    enabled: Boolean = true,
) {
    val preferences = LocalContext.current.audioPreferences
    val checked by preferences.noiseSuppression.collectAsState()
    val detail = when (engine?.noiseSuppressionStatus) {
        null -> "Reduce background noise during calls"
        NoiseSuppressionStatus.Active -> "Active on this device"
        NoiseSuppressionStatus.Starting -> if (engine?.muted == true) "Ready when you unmute" else "Starting…"
        NoiseSuppressionStatus.Basic -> "AI unavailable · using basic processing"
        NoiseSuppressionStatus.Disabled -> "AI off · basic processing remains"
    }
    Row(
        modifier.fillMaxWidth().heightIn(min = 56.dp)
            .toggleable(checked, enabled = enabled, role = Role.Switch, onValueChange = preferences::setNoiseSuppression)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (engine != null) Icon(Icons.Default.GraphicEq, null, tint = if (checked) BroTalkColors.Accent else BroTalkColors.Secondary)
        Column(Modifier.weight(1f)) {
            Text("AI noise suppression", style = MaterialTheme.typography.titleSmall, color = BroTalkColors.Text)
            Text(detail, color = BroTalkColors.Secondary, style = MaterialTheme.typography.bodySmall)
        }
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}
