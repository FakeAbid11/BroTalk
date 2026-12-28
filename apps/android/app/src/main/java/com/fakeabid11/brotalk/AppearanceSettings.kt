package com.fakeabid11.brotalk

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

@Composable
internal fun AppearanceSettings() {
    val selected = LocalAppearance.current
    val choose = LocalChooseAppearance.current
    Column(Modifier.fillMaxWidth().padding(top = 20.dp)) {
        Text("Appearance", style = MaterialTheme.typography.titleMedium)
        Text(
            "Theme", style = MaterialTheme.typography.bodyMedium, color = BroTalkColors.Secondary,
            modifier = Modifier.padding(top = 4.dp, bottom = 10.dp),
        )
        BoxWithConstraints(Modifier.fillMaxWidth().selectableGroup()) {
            if (maxWidth / LocalDensity.current.fontScale < 216.dp) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Appearance.entries.forEach { option ->
                        ThemeChoice(option, selected == option, choose, Modifier.fillMaxWidth())
                    }
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Appearance.entries.forEach { option ->
                        ThemeChoice(option, selected == option, choose, Modifier.weight(1f))
                    }
                }
            }
        }
        HorizontalDivider(color = BroTalkColors.Border, modifier = Modifier.padding(top = 20.dp))
    }
}

@Composable
private fun ThemeChoice(
    option: Appearance, selected: Boolean, choose: (Appearance) -> Unit, modifier: Modifier,
) {
    val palette = option.palette
    val shape = MaterialTheme.shapes.medium
    Column(
        modifier.clip(shape)
            .background(palette.Background)
            .border(if (selected) 2.dp else 1.dp, if (selected) BroTalkColors.Accent else BroTalkColors.Muted, shape)
            .selectable(selected = selected, role = Role.RadioButton, onClick = { choose(option) }),
    ) {
        Canvas(Modifier.fillMaxWidth().height(48.dp)) {
            drawRect(palette.Chat)
            val rail = size.width * .23f
            drawRect(palette.Panel, size = Size(rail, size.height))
            val start = rail + 10.dp.toPx()
            val space = (size.width - start - 10.dp.toPx()).coerceAtLeast(0f)
            drawCircle(palette.Accent, 5.dp.toPx(), Offset(rail / 2, 15.dp.toPx()))
            drawCircle(palette.Muted, 5.dp.toPx(), Offset(rail / 2, 32.dp.toPx()))
            drawRect(palette.Accent, Offset(start, 12.dp.toPx()), Size(space * .53f, 4.dp.toPx()))
            drawRect(palette.Secondary, Offset(start, 21.dp.toPx()), Size(space, 3.dp.toPx()))
            drawRect(palette.Secondary, Offset(start, 29.dp.toPx()), Size(space * .74f, 3.dp.toPx()))
        }
        Row(
            Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(option.name, Modifier.weight(1f), color = palette.Text, style = MaterialTheme.typography.labelLarge)
            RadioButton(selected = selected, onClick = null)
        }
    }
}
