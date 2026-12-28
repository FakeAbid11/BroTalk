BroTalk v0.1.8 improves calling and message delivery on Windows and Android. Install the signed Android APK (version code 10) over v0.1.7 or the preview to keep your settings.

- **Android calls** can be answered again after a temporary network failure if the caller is still ringing. Ending a call during startup also cleans up a delayed connection.
- **Android video** keeps the visible picture rounded in Fit and Fill. You can change **AI noise suppression** from **Settings → Audio** or directly above the in-call controls. The filter runs on your device and remembers your choice.
- **Windows calls** handle incoming video over LiveKit and wait for a usable connection before sharing a screen. The microphone menu refreshes when you connect a headset and reflects the working input after a failed switch.
- **Messages** keep their order when both friends send at once. Confirmation from the server clears pending retries, and retrying a saved message no longer triggers an extra push notification.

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
