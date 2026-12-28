package com.fakeabid11.brotalk

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal object BroTalkColors {
    val Background = Color(0xff24262b)
    val Panel = Color(0xff202227)
    val Raised = Color(0xff2b2d33)
    val Text = Color(0xffe6e7eb)
    val Secondary = Color(0xffb8bcc6)
    val Muted = Color(0xff9da4b1)
    val Accent = Color(0xffa8b3ff)
    val OnAccent = Color(0xff171c36)
    val Danger = Color(0xffb83d50)
    val ErrorText = Color(0xffffb4be)
    val Positive = Color(0xff93cbb1)
    val Border = Text.copy(alpha = .10f)
    val CallBackground = Color(0xff17181c)
}

private fun type(size: Int, line: Int, weight: FontWeight = FontWeight.Normal) = TextStyle(
    fontFamily = FontFamily.SansSerif,
    fontWeight = weight,
    fontSize = size.sp,
    lineHeight = line.sp,
    letterSpacing = 0.sp,
)

private val BroTalkTypography = Typography(
    displayLarge = type(40, 48, FontWeight.Medium),
    displayMedium = type(36, 44, FontWeight.Medium),
    displaySmall = type(32, 40, FontWeight.Medium),
    headlineLarge = type(32, 40, FontWeight.Medium),
    headlineMedium = type(28, 36, FontWeight.Medium),
    headlineSmall = type(24, 32, FontWeight.Medium),
    titleLarge = type(20, 28, FontWeight.Medium),
    titleMedium = type(16, 24, FontWeight.Medium),
    titleSmall = type(14, 20, FontWeight.Medium),
    bodyLarge = type(16, 24),
    bodyMedium = type(14, 20),
    bodySmall = type(12, 16),
    labelLarge = type(14, 20, FontWeight.Medium),
    labelMedium = type(12, 16, FontWeight.Medium),
    labelSmall = type(12, 16),
)

@Composable
internal fun BroTalkTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = BroTalkColors.Accent,
            onPrimary = BroTalkColors.OnAccent,
            primaryContainer = BroTalkColors.Raised,
            onPrimaryContainer = BroTalkColors.Accent,
            secondary = BroTalkColors.Secondary,
            onSecondary = BroTalkColors.Panel,
            secondaryContainer = BroTalkColors.Raised,
            onSecondaryContainer = BroTalkColors.Text,
            tertiary = BroTalkColors.Positive,
            onTertiary = BroTalkColors.Panel,
            background = BroTalkColors.Background,
            onBackground = BroTalkColors.Text,
            surface = BroTalkColors.Panel,
            onSurface = BroTalkColors.Text,
            surfaceVariant = BroTalkColors.Raised,
            onSurfaceVariant = BroTalkColors.Secondary,
            surfaceTint = Color.Transparent,
            surfaceDim = BroTalkColors.Panel,
            surfaceBright = BroTalkColors.Raised,
            surfaceContainerLowest = BroTalkColors.CallBackground,
            surfaceContainerLow = BroTalkColors.Panel,
            surfaceContainer = BroTalkColors.Background,
            surfaceContainerHigh = BroTalkColors.Raised,
            surfaceContainerHighest = BroTalkColors.Raised,
            outline = BroTalkColors.Muted,
            outlineVariant = BroTalkColors.Border,
            error = BroTalkColors.ErrorText,
            onError = BroTalkColors.Panel,
            errorContainer = BroTalkColors.Danger,
            onErrorContainer = Color.White,
        ),
        typography = BroTalkTypography,
        shapes = Shapes(
            extraSmall = RoundedCornerShape(8.dp),
            small = RoundedCornerShape(8.dp),
            medium = RoundedCornerShape(12.dp),
            large = RoundedCornerShape(16.dp),
            extraLarge = RoundedCornerShape(20.dp),
        ),
        content = content,
    )
}

private val avatarPalette = listOf(Color(0xff45495e), Color(0xff3d514b), Color(0xff57494b), Color(0xff504b3e))

@Composable
internal fun BroTalkAvatar(name: String, size: Dp = 40.dp) {
    val color = avatarPalette[Math.floorMod(name.sumOf { it.code }, avatarPalette.size)]
    val radius = when {
        size >= 64.dp -> 16.dp
        size >= 40.dp -> 12.dp
        else -> 8.dp
    }
    // Initials are decoration next to a fully scalable, accessible username.
    val initialsSize = with(LocalDensity.current) { (size * .36f).toSp() }
    Box(
        Modifier.size(size).background(color, RoundedCornerShape(radius)).clearAndSetSemantics {},
        contentAlignment = Alignment.Center,
    ) {
        Text(
            name.take(2).uppercase(),
            color = BroTalkColors.Text,
            fontSize = initialsSize,
            lineHeight = initialsSize,
            maxLines = 1,
            fontWeight = FontWeight.Medium,
        )
    }
}
