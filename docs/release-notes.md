BroTalk v0.1.10 keeps the same Android signing certificate as v0.1.9. Install the signed APK (version code 12) over your current installation to keep your settings.

- The owner can now replace the initial setup code independently of Android updates. Existing users can keep their passwords.
- Each release verifies the APK signature against the certificate from v0.1.9 before publication.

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
