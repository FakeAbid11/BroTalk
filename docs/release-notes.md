BroTalk v0.1.7 reduces microphone background noise on Android and Windows and rounds the corners of Android call video. You can install the signed Android APK (version code 8) over your existing app.

- Android's main call video frame has 12 dp rounded corners and its local preview has 8 dp rounded corners.
- **AI noise suppression** uses RNNoise on your device and is on by default. During a call, open **More** on Android or use the switch beside the call controls on Windows. Each device remembers your choice. Basic microphone processing stays active when you turn the filter off.
- Call status shows filter startup, active processing, basic fallback, or an intentionally disabled filter.
- Windows keeps shared device audio on its separate track. Android filters microphone samples before mixing optional shared device audio.

GitHub Actions builds and tests both apps. [Physical device checks](https://github.com/FakeAbid11/BroTalk/blob/main/docs/verification.md) are still pending for speech quality, mute behavior, live video corners, latency, CPU and battery use, and shared audio.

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
