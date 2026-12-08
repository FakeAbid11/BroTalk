BroTalk v0.1.4 improves microphone mute on Android and Windows. Update both apps to receive each platform's fixes. Install the APK over your existing app using the same signing identity.

- Android silences microphone capture and checks the outgoing audio track when muting. Incoming audio remains audible.
- Windows preserves mute when microphone access completes, the call switches to fallback, or the microphone device changes.
- Microphone changes are serialized and checked across connection changes. Controls show pending changes and report failures; a failed unmute keeps the microphone silent.
- If the app cannot safely silence outgoing microphone audio, it stops local call media before requesting that the call end.
- Retain the Android call synchronization, foreground ringtone/vibration, and full-screen layout from previous updates.

Automated regression checks cover microphone state and transitions with simulated audio adapters. Real phone/laptop audibility, reconnects, device audio, ringtone, and operating-system notification behavior still require device verification. The reported Android direct-call mute failure has not been reproduced on a physical device by the developer.

BroTalk brings invitation-only accounts, friends, private text conversations, voice/video calling, and screen sharing to Windows and Android.

- Windows: React, Rust, Tauri, and WebView2. Install the `-setup.exe` file.
- Android: native Kotlin and Jetpack Compose. Install the signed release APK.
- Registration requires a username, password, and one invitation from the owner. Login uses only username and password.
- Calls try direct WebRTC and fall back to LiveKit when necessary. Free service quotas apply.

Screen capture quality and audio sharing depend on operating-system support, device capabilities, network conditions, and source-app capture permissions. Android requires notification, microphone, camera, and screen-sharing permissions for their respective features.

Android 10+ offers optional device-audio capture during screen sharing. Only apps permitting playback capture can be heard. Device audio is mixed with the microphone channel, so muting also mutes shared audio. Windows microphone mute leaves separately shared screen audio playing. Android 8/9 can share screen video only.

Stored text messages use transport encryption and participant access policies; stored chat is not end-to-end encrypted. Direct media is encrypted by WebRTC. LiveKit fallback uses standard encrypted transport.

The Windows installer is not Authenticode-signed and may trigger an unknown-publisher prompt. No paid Windows certificate is included. Android updates use the same app signing key.

Automated checks do not replace real Windows-to-Android camera, microphone, and screen-capture testing. Consult the repository's verification record for completed checks and remaining device checks.
