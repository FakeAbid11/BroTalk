BroTalk v0.1.18 improves background calls and message alerts on Windows and Android (version code 20).

- Windows tracks new messages even if you read an older one on your phone. Click a message alert while the Windows toast is visible to return to the conversation.
- Incoming calls appear over open Windows dialogs. Quitting during call setup cancels a delayed start, and receiving a screen share without a camera no longer shows an empty camera tile.
- Android retries push registration after switching apps. In Settings, check registration and retry if it fails. Incoming call alerts offer Accept and Decline after checking that the call is still ringing.
- The Android call notification owns the microphone controls. Relay screen sharing uses a separate status notification. Unanswered outgoing calls now time out locally if the network disappears.

BroTalk v0.1.17 keeps calls and alerts available in the background on Windows and Android (version code 19).

- On Windows, close the window to keep BroTalk in the system tray while signed in. Calls, cameras and screen sharing stay active. Click the tray icon or relaunch BroTalk to return. Right-click the icon to quit. You can turn this off in **Settings → Background activity**.
- Windows pauses conversation downloads while hidden and catches up on return. Incoming call and message alerts stay available.
- On Android, switch apps during a call and use the ongoing notification to return, mute or end the call. Allow notifications to receive incoming call and message alerts.

BroTalk v0.1.16 fixes screen sharing on Windows and Android (version code 18).

- On Windows, stopping a share immediately releases the screen and audio. BroTalk sends the start and stop messages in order, even on a slow connection. A relay call can still share video if its optional audio track has already ended.
- The Windows game overlay tells you whether a failed switch left the previous screen visible or stopped sharing.
- On Android, BroTalk checks that capture has stopped after a failed start, clears old sharing errors after a successful retry and labels the selected quality as a limit.

BroTalk v0.1.15 lets you change the shared screen during a call (version code 17).

- On Windows, select **Change screen** below the call controls or use the two arrows in the game overlay to pick another display or window. Switching to a source without audio also stops the previous source’s audio.
- On Android, tap **Change screen** in the call or the **Share** menu. Android offers the choices supported by your device and keeps your quality and audio preferences.
- Your current screen may stay visible while you choose. Cancel to keep sharing it, or use **Stop sharing** to end capture.

BroTalk v0.1.14 makes its Windows and Android game overlays more useful during calls (version code 16).

- On Windows, larger call controls show clear toggle states and include M for microphone, V for camera and S for sharing. Press Escape to return to BroTalk. Drag the caller name or status row to move the overlay.
- On Android, picture-in-picture shows the caller, direct or relay route, measured call quality and mute or sharing state. Tap the PiP window to reveal Android's mute or unmute and end-call actions. Returning to BroTalk restores the full call screen. Dismissing PiP leaves the call running.
- Both overlays use the app's current measured call state. An unavailable measurement stays labeled as unavailable.

BroTalk v0.1.13 adds chat reactions, copy, link previews, missed calls, connection quality and a game overlay for Windows and Android (version code 15).

- Hover over a message on Windows or tap its text on Android to copy it or choose an emoji. Select the same reaction to remove it.
- Link previews show the first eligible web address and readable path text. BroTalk creates the preview locally without downloading the page or its images.
- Open **Missed calls** to see the latest 50 unanswered incoming calls from current friends. Older calls stored only as ended cannot be recovered as missed.
- Calls show quality and ping when WebRTC provides measurements. A relay reading measures the trip to the relay server and back.
- Choose **Game overlay** during a call. Windows pins a compact window above windowed or borderless games. Escape restores BroTalk. Exclusive fullscreen games may cover it. On Android, select **More → Game overlay** on devices that allow picture-in-picture.
- From v0.1.11 or later, check Settings for updates or wait for the automatic prompt. From v0.1.10 or earlier, install the Windows setup file or signed Android APK manually once.

GitHub Actions builds and tests both apps. [Physical device checks](https://github.com/FakeAbid11/BroTalk/blob/main/docs/verification.md) are still pending for speech quality, mute behavior, live video corners, latency, CPU and battery use, and shared audio.

BroTalk brings invitation-only accounts, friends, private text conversations, voice/video calling, and screen sharing to Windows and Android.

- Windows: React, Rust, Tauri, and WebView2. Install the `-setup.exe` file.
- Android: native Kotlin and Jetpack Compose. Install the signed release APK.
- Registration requires a username, password, and one invitation from the owner. Login uses only username and password.
- Calls try direct WebRTC and fall back to LiveKit when necessary. Free service quotas apply.

Screen capture quality and audio sharing depend on operating-system support, device capabilities, network conditions, and source-app capture permissions. Android requires notification, microphone, camera, and screen-sharing permissions for their respective features.

Android 10+ offers optional device-audio capture during screen sharing. Only apps permitting playback capture can be heard. Device audio is mixed with the microphone channel, so muting also mutes shared audio. Windows microphone mute leaves separately shared screen audio playing. Android 8/9 can share screen video only.

Stored text messages use transport encryption and participant access policies. Stored chat is not end-to-end encrypted. Direct media is encrypted by WebRTC. LiveKit fallback uses standard encrypted transport.

The Windows installer is not Authenticode-signed and may trigger an unknown-publisher prompt. No paid Windows certificate is included. Android updates use the same app signing key.

Automated checks do not replace real Windows-to-Android camera, microphone, and screen-capture testing. Consult the repository's verification record for completed checks and remaining device checks.
