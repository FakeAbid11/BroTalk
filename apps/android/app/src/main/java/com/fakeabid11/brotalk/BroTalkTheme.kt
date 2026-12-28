package com.fakeabid11.brotalk

import android.app.Activity
import android.content.Context
import android.os.Build
import android.view.Window
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat

@Immutable
internal data class BroTalkPalette(
    val Background: Color,
    val Panel: Color,
    val Raised: Color,
    val Text: Color,
    val Secondary: Color,
    val Muted: Color,
    val Accent: Color,
    val OnAccent: Color,
    val Danger: Color,
    val ErrorText: Color,
    val Positive: Color,
    val CallBackground: Color,
    val Chat: Color = Background,
    val Selected: Color = Raised,
) {
    val Border = Text.copy(alpha = .12f)
}

internal enum class Appearance(val palette: BroTalkPalette) {
    Dark(
        BroTalkPalette(
            Background = Color(0xff24262b),
            Panel = Color(0xff202227),
            Raised = Color(0xff2b2d33),
            Text = Color(0xffe6e7eb),
            Secondary = Color(0xffb8bcc6),
            Muted = Color(0xff9da4b1),
            Accent = Color(0xffa8b3ff),
            OnAccent = Color(0xff171c36),
            Danger = Color(0xffb83d50),
            ErrorText = Color(0xffffb4be),
            Positive = Color(0xff93cbb1),
            CallBackground = Color(0xff17181c),
        ),
    ),
    Onyx(
        BroTalkPalette(
            Background = Color.Black,
            Panel = Color(0xff070709),
            Raised = Color(0xff19191f),
            Text = Color(0xfff2f3f5),
            Secondary = Color(0xffb5bac1),
            Muted = Color(0xffa1a3b2),
            Accent = Color(0xff9da8ff),
            OnAccent = Color(0xff12132a),
            Danger = Color(0xffbd394e),
            ErrorText = Color(0xffff858a),
            Positive = Color(0xff43b581),
            CallBackground = Color.Black,
            Chat = Color(0xff0b0b0f),
            Selected = Color(0xff292934),
        ),
    ),
}

internal val LocalAppearance = staticCompositionLocalOf { Appearance.Dark }
internal val LocalChooseAppearance = staticCompositionLocalOf<(Appearance) -> Unit> { {} }
internal val BroTalkColors: BroTalkPalette
    @Composable get() = LocalAppearance.current.palette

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

private fun BroTalkPalette.scheme() = darkColorScheme(
    primary = Accent,
    onPrimary = OnAccent,
    primaryContainer = Selected,
    onPrimaryContainer = Accent,
    secondary = Secondary,
    onSecondary = Panel,
    secondaryContainer = Selected,
    onSecondaryContainer = Text,
    tertiary = Positive,
    onTertiary = Panel,
    background = Background,
    onBackground = Text,
    surface = Panel,
    onSurface = Text,
    surfaceVariant = Raised,
    onSurfaceVariant = Secondary,
    surfaceTint = Color.Transparent,
    surfaceDim = Panel,
    surfaceBright = Raised,
    surfaceContainerLowest = CallBackground,
    surfaceContainerLow = Panel,
    surfaceContainer = Background,
    surfaceContainerHigh = Raised,
    surfaceContainerHighest = Selected,
    outline = Muted,
    outlineVariant = Border,
    error = ErrorText,
    onError = Panel,
    errorContainer = Danger,
    onErrorContainer = Color.White,
    inverseSurface = Text,
    inverseOnSurface = Panel,
    inversePrimary = OnAccent,
)

@Composable
internal fun BroTalkTheme(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val preferences = remember(context) {
        context.getSharedPreferences("brotalk_appearance", Context.MODE_PRIVATE)
    }
    var appearance by remember(preferences) {
        val stored = preferences.getString("theme", null)
        mutableStateOf(Appearance.entries.find { it.name == stored } ?: Appearance.Dark)
    }
    val choose: (Appearance) -> Unit = remember(preferences) {
        { next: Appearance ->
            if (next != appearance) {
                appearance = next
                preferences.edit().putString("theme", next.name).apply()
            }
        }
    }
    val scheme = remember(appearance) { appearance.palette.scheme() }
    val window = (context as? Activity)?.window
    LaunchedEffect(window, appearance) { window?.applySystemBars(appearance.palette) }
    CompositionLocalProvider(LocalAppearance provides appearance, LocalChooseAppearance provides choose) {
        MaterialTheme(
            colorScheme = scheme,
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
}

@Suppress("DEPRECATION")
private fun Window.applySystemBars(palette: BroTalkPalette) {
    useLightSystemIcons()
    // Android 15 draws the app's surfaces behind transparent system bars.
    if (Build.VERSION.SDK_INT < 35) {
        statusBarColor = palette.Panel.toArgb()
        navigationBarColor = palette.Panel.toArgb()
    }
}

internal fun Window.useLightSystemIcons() {
    WindowCompat.getInsetsController(this, decorView).apply {
        isAppearanceLightStatusBars = false
        isAppearanceLightNavigationBars = false
    }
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
