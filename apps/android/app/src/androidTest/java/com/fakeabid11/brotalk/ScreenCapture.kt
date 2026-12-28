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
    val bootTimeout = By.text(java.util.regex.Pattern.compile("(System UI|Pixel Launcher) isn['’]t responding.*"))
    for (attempt in 1..3) {
        if (!device.hasObject(waitButton) || !device.hasObject(bootTimeout)) break
        device.findObject(waitButton)?.click()
        device.wait(Until.gone(waitButton), 5_000)
        device.waitForIdle(1_000)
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
