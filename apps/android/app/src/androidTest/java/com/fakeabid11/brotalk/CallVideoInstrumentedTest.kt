package com.fakeabid11.brotalk

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import io.livekit.android.LiveKit
import io.livekit.android.renderer.TextureViewRenderer
import livekit.org.webrtc.EglBase
import livekit.org.webrtc.JavaI420Buffer
import livekit.org.webrtc.VideoFrame
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/** Render through WebRTC and sample the composited window, including the area outside each clip. */
@RunWith(AndroidJUnit4::class)
class CallVideoInstrumentedTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val renderers = mutableMapOf<TextureViewRenderer, Boolean>()
    private val density get() = compose.activity.resources.displayMetrics.density
    private data class Scene(val fill: Boolean = false, val preview: Boolean = false,
                             val sharing: Boolean = false, val connection: Int = 0)

    @Test fun roundedVideoSurvivesRotationModeChangesAndReconnection() {
        val scene = mutableStateOf<Scene?>(Scene())
        val context = compose.activity.applicationContext
        val egl = compose.runOnUiThread {
            LiveKit.init(context)
            EglBase.create()
        }
        val attach: (TextureViewRenderer, Boolean) -> (() -> Unit) = { view, local ->
            view.init(egl.eglBaseContext, null)
            renderers[view] = local
            val detach: () -> Unit = { renderers.remove(view) }
            detach
        }
        try {
            compose.setContent {
                Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.DarkGray), Alignment.Center) {
                    scene.value?.let {
                        key(it.connection) {
                            CallVideoStage("Ada", it.preview, it.sharing, it.fill, Modifier.size(272.dp), attach)
                        }
                    }
                }
            }
            checkPicture("fit")
            checkPicture("rotated", rotation = 90)
            scene.value = Scene(fill = true, preview = true)
            checkPicture("fill", fill = true, preview = true)
            val firstPreview = compose.runOnIdle { renderers.keys.single { renderers[it] == true } }
            scene.value = Scene(fill = true)
            checkPicture("hidden", fill = true)
            compose.runOnIdle { assertFalse(renderers.containsKey(firstPreview)) }
            scene.value = Scene(fill = true, preview = true)
            checkPicture("reshown", fill = true, preview = true)
            val before = compose.runOnIdle { renderers.keys.toSet() }
            scene.value = Scene(fill = true, preview = true, connection = 1)
            checkPicture("reconnected", fill = true, preview = true)
            compose.runOnIdle { assertTrue(renderers.keys.intersect(before).isEmpty()) }
            // Screen sharing must keep fitting the whole picture even with camera Fill selected.
            scene.value = Scene(fill = true, sharing = true, connection = 1)
            checkPicture("sharing")
        } finally {
            scene.value = null
            compose.waitForIdle()
            compose.runOnIdle { egl.release() }
        }
        assertTrue(renderers.isEmpty())
    }

    private fun sendFrame(view: TextureViewRenderer, local: Boolean, rotation: Int) {
        // Two dark markers on white remote video. A square center crop loses
        // the outer marker and moves the inner one left. Local preview stays green.
        val buffer = JavaI420Buffer.allocate(320, 180)
        val luma = ByteArray(320 * 180) { (if (local) 145 else 235).toByte() }
        if (!local) for (row in 78 until 102) {
            luma.fill(16, row * 320 + 20, row * 320 + 44)
            luma.fill(16, row * 320 + 113, row * 320 + 137)
        }
        buffer.dataY.put(luma)
        buffer.dataU.put(ByteArray(160 * 90) { (if (local) 54 else 128).toByte() })
        buffer.dataV.put(ByteArray(160 * 90) { (if (local) 34 else 128).toByte() })
        val frame = VideoFrame(buffer, rotation, System.nanoTime())
        try { view.onFrame(frame) } finally { frame.release() }
    }

    private fun checkPicture(name: String, rotation: Int = 0, fill: Boolean = false, preview: Boolean = false) {
        val side = (272 * density).roundToInt()
        val short = (side * 9f / 16).roundToInt()
        val width = if (!fill && rotation == 90) short else side
        val height = if (!fill && rotation == 0) short else side
        val inset = density.roundToInt()
        compose.waitForIdle()
        try {
            compose.waitUntil(12_000) {
                val bounds = compose.runOnIdle {
                    renderers.entries.associate { (view, local) ->
                        sendFrame(view, local, if (local) 0 else rotation)
                        val pos = IntArray(2)
                        view.getLocationInWindow(pos)
                        local to Rect(pos[0], pos[1], pos[0] + view.width, pos[1] + view.height)
                    }
                }
                val main = bounds[false] ?: return@waitUntil false
                if (main.width() !in (width - 2)..(width + 2) || main.height() !in (height - 2)..(height + 2) ||
                    bounds.containsKey(true) != preview) return@waitUntil false
                bounds.all { (local, rect) ->
                    if (rect.width() <= 6 * inset || rect.height() <= 6 * inset) return@all false
                    val image = copyWindow(rect) ?: return@all false
                    try {
                        val x = image.width - 1
                        val y = image.height - 1
                        fun white(c: Int) = Color.red(c) > 200 && Color.green(c) > 200 && Color.blue(c) > 200
                        fun video(c: Int) = if (local) Color.green(c) > 175 && Color.red(c) < 80 else white(c)
                        fun dark(px: Int, py: Int) = Color.red(image.getPixel(px, py)) < 70
                        val markers = when {
                            local -> true
                            rotation == 90 -> dark(x / 2, y / 10) && dark(x / 2, y * 125 / 320) &&
                                white(image.getPixel(x / 2, y * 9 / 10))
                            fill -> white(image.getPixel(x / 10, y / 2)) && dark(x * 55 / 180, y / 2)
                            else -> dark(x / 10, y / 2) && dark(x * 125 / 320, y / 2)
                        }
                        markers && video(image.getPixel(x / 2, y / 2)) &&
                            video(image.getPixel(3 * inset, y / 2)) &&
                            video(image.getPixel(x / 2, 3 * inset)) &&
                            listOf(inset, x - inset).all { px ->
                                listOf(inset, y - inset).all { py ->
                                    val corner = image.getPixel(px, py)
                                    if (local) white(corner) else !white(corner)
                                }
                            }
                    } finally { image.recycle() }
                }
            }
        } finally {
            // Retain the full composition for diagnosis, even on a failed pixel check.
            runCatching {
                UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
                    .executeShellCommand("screencap -p /sdcard/Download/brotalk-ci/video-$name.png")
            }
        }
    }

    private fun copyWindow(bounds: Rect): Bitmap? {
        val window = compose.activity.window ?: return null
        val image = Bitmap.createBitmap(bounds.width(), bounds.height(), Bitmap.Config.ARGB_8888)
        val done = CountDownLatch(1)
        var result = PixelCopy.ERROR_UNKNOWN
        PixelCopy.request(window, bounds, image, {
            result = it
            done.countDown()
        }, Handler(Looper.getMainLooper()))
        if (!done.await(2, TimeUnit.SECONDS)) return null
        if (result == PixelCopy.SUCCESS) return image
        image.recycle()
        return null
    }
}
