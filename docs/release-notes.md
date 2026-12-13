BroTalk v0.1.7 adds rounded Android call video and local RNNoise microphone noise suppression on Android and Windows. Android version code is 8. Install the signed APK over your existing Android app using the same signing identity.

- Android's main call video frame has 12 dp rounded corners and its local preview has 8 dp rounded corners.
- RNNoise runs locally on the microphone stream, is enabled by default, and remembers each device's setting. The in-call switch can disable the neural filter while retaining basic microphone processing.
- Call status shows filter startup, active processing, basic fallback, or an intentionally disabled filter.
- Windows keeps shared device audio on its separate track. Android filters microphone samples before mixing optional shared device audio.

GitHub Actions verifies both builds and automated tests. Real-device speech quality, mute silence, live video corners, latency, CPU and battery use, and screen audio are recorded separately in the [verification record](https://github.com/FakeAbid11/BroTalk/blob/main/docs/verification.md).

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
