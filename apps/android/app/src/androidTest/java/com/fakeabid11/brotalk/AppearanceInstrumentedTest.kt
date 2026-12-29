package com.fakeabid11.brotalk

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Surface
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.core.graphics.ColorUtils
import androidx.compose.ui.graphics.toArgb
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AppearanceInstrumentedTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun bothPalettesHaveReadableTextAndControlOutlines() {
        for (option in Appearance.entries) {
            val palette = option.palette
            for (background in listOf(palette.Background, palette.Panel, palette.Raised, palette.Chat, palette.Selected)) {
                for (text in listOf(palette.Text, palette.Secondary, palette.Muted, palette.Accent, palette.ErrorText)) {
                    assertTrue("$option text $text on $background",
                        ColorUtils.calculateContrast(text.toArgb(), background.toArgb()) >= 4.5)
                }
                assertTrue(ColorUtils.calculateContrast(palette.Muted.toArgb(), background.toArgb()) >= 3.0)
            }
            assertTrue(ColorUtils.calculateContrast(palette.OnAccent.toArgb(), palette.Accent.toArgb()) >= 4.5)
        }
    }

    @Test fun changeScreenIsSeparateFromStopAndBothWaitForThePicker() {
        val busy = mutableStateOf(false)
        var changes = 0
        var stops = 0
        compose.setContent {
            BroTalkTheme {
                Surface(color = BroTalkColors.CallBackground) {
                    Box(Modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.BottomCenter) {
                        Surface(color = BroTalkColors.Panel, contentColor = BroTalkColors.Text) {
                            Column(Modifier.padding(horizontal = 24.dp, vertical = 28.dp)) {
                                ActiveSharePanel(
                                    status = "Sharing screen and device audio",
                                    active = ScreenShare(1080, 30, true),
                                    enabled = !busy.value,
                                    onChange = { changes++; busy.value = true },
                                    onStop = { stops++ },
                                )
                            }
                        }
                    }
                }
            }
        }
        val change = compose.onNodeWithText("Change screen")
        val stop = compose.onNodeWithText("Stop sharing")
        compose.onNodeWithText("Sharing screen and device audio · Up to 1080p · 30 FPS").assertIsDisplayed()
        stop.assertIsDisplayed()
        change.assertIsDisplayed()
        captureDisplay("change-screen")
        change.performClick()
        change.assertIsNotEnabled()
        stop.assertIsNotEnabled()
        compose.runOnIdle {
            assertTrue(changes == 1 && stops == 0)
            busy.value = false
        }
        stop.assertIsDisplayed().performClick()
        compose.runOnIdle { assertTrue(changes == 1 && stops == 1) }
    }

    @Test fun gameOverlayUsesOnlyCallDetailsAndFollowsMuteState() {
        val muted = mutableStateOf(true)
        val route = mutableStateOf("direct")
        val quality = mutableStateOf<String?>(CallQuality(43, 0.0).label)
        val connectionStatus = mutableStateOf("Connected directly")
        compose.setContent {
            BroTalkTheme {
                Box(Modifier.size(200.dp, 100.dp)) {
                    GameOverlayContent(
                        name = "Bob",
                        mic = if (muted.value) MicrophoneState.Muted else MicrophoneState.Live,
                        quality = quality.value,
                        sharing = !muted.value,
                        connectionStatus = connectionStatus.value,
                        transport = route.value,
                    )
                }
            }
        }
        compose.onNodeWithText("Bob").assertIsDisplayed()
        compose.onNodeWithText("Direct · Good · 43 ms").assertIsDisplayed()
        compose.onNodeWithText("Muted").assertIsDisplayed()
        captureDisplay("game-overlay")
        compose.runOnIdle {
            muted.value = false
            route.value = "livekit"
            quality.value = null
            connectionStatus.value = "Reconnecting fallback"
        }
        compose.onNodeWithText("Mic on").assertIsDisplayed()
        compose.onNodeWithText("Sharing screen").assertIsDisplayed()
        compose.onNodeWithText("Relay · Reconnecting fallback").assertIsDisplayed()
    }

    @Test fun updatePromptCanBeDeferredInEitherTheme() {
        val visible = mutableStateOf(true)
        val prefs = compose.activity.getSharedPreferences("brotalk_appearance", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        try {
            compose.setContent {
                BroTalkTheme {
                    Surface { AppearanceSettings() }
                    if (visible.value) UpdatePrompt(BuildConfig.VERSION_NAME, { error("Unexpected install") }, { visible.value = false })
                }
            }
            for (theme in listOf("dark", "onyx")) {
                if (theme == "onyx") {
                    compose.onNodeWithText("Onyx").performClick().assertIsSelected()
                    compose.runOnIdle { visible.value = true }
                }
                compose.onNodeWithText("Install update").assertIsDisplayed()
                compose.waitForIdle()
                captureDisplay("$theme-update-prompt")
                compose.onNodeWithText("Later").performClick()
                compose.onNodeWithText("Install update").assertDoesNotExist()
            }
        } finally {
            prefs.edit().clear().commit()
        }
    }
}
