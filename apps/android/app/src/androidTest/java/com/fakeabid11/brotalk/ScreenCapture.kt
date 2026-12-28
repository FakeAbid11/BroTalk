package com.fakeabid11.brotalk

import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until

/** Capture the complete display, including the keyboard or an app dialog. */
internal fun captureDisplay(name: String) {
    val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
    // Slow emulator boots can leave a system timeout above the app. Match only
    // known system dialog titles. A BroTalk timeout must still fail the test.
    val waitButton = By.res("android", "aerr_wait")
    val errorDialog = By.res("android", "aerr_close")
    val permissions = By.pkg("com.android.permissioncontroller")
    val launcherTimeout = By.textStartsWith("Pixel Launcher isn")
    val systemTimeout = By.text(java.util.regex.Pattern.compile("(System UI|Process system) isn['’]t responding.*"))
    fun covered() = device.hasObject(waitButton) || device.hasObject(errorDialog) ||
        device.hasObject(permissions) || device.hasObject(launcherTimeout) || device.hasObject(systemTimeout)
    for (attempt in 1..3) {
        if (device.hasObject(waitButton)) {
            when {
                device.hasObject(launcherTimeout) -> device.findObject(errorDialog)?.click()
                device.hasObject(systemTimeout) -> device.findObject(waitButton)?.click()
                else -> break
            }
            device.wait(Until.gone(waitButton), 5_000)
            device.waitForIdle(1_000)
        }
        // A launcher timeout can appear between the accessibility check and screencap.
        val obstructed = covered()
        val result = device.executeShellCommand("screencap -p /sdcard/Download/brotalk-ci/$name.png")
        check(result.isBlank()) { "Could not capture $name ($result)" }
        if (!obstructed && !covered()) return
        if (!device.hasObject(launcherTimeout) && !device.hasObject(systemTimeout)) break
    }
    error("A system dialog covers $name. Inspect the emulator screenshot.")
}
