BroTalk v0.1.9 makes conversations easier to scan and gives calls more room on smaller screens. Install the signed Android APK (version code 11) over v0.1.8 to keep your settings.

- **Chat** groups consecutive messages from the same person within five minutes. A new day starts a new group, and failed messages keep their own Retry action.
- **Friends** shows unread counts beside BroTalk’s two-line mark. Open a conversation’s options to block someone, away from the call buttons.
- **Windows calls** keep mute, camera, share, noise suppression and hang-up controls in reach. In smaller windows, open **Call options** to choose a microphone, camera, sharing resolution or frame rate.
- **Android** has clearer error text, easier-to-reach call controls and more room for larger text. Change noise suppression during a call or in **Settings → Audio**.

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
