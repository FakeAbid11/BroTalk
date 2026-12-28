package com.fakeabid11.brotalk

import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until

/** Capture the complete display, including the keyboard or an app dialog. */
internal fun captureDisplay(name: String) {
    val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
    // Slow emulator boots can leave a System UI timeout dialog above the app.
    // Only wait for System UI. An ANR belonging to BroTalk must fail the test.
    val waitButton = By.res("android", "aerr_wait")
    if (device.hasObject(By.textContains("System UI")) && device.hasObject(waitButton)) {
        device.findObject(waitButton)?.click()
        device.wait(Until.gone(waitButton), 5_000)
    }
    val errorDialog = By.res("android", "aerr_close")
    val permissions = By.pkg("com.android.permissioncontroller")
    val obstructed = device.hasObject(waitButton) || device.hasObject(errorDialog) ||
        device.hasObject(permissions)
    // UiAutomation executes a single command, without a shell to interpret &&.
    val result = device.executeShellCommand("screencap -p /sdcard/Download/brotalk-ci/$name.png")
    check(result.isBlank()) { "Could not capture $name ($result)" }
    check(!obstructed) { "A system dialog covers $name. Inspect the emulator screenshot." }
}
