BroTalk v0.1.2 gives Android calls a dedicated full-screen layout. Install the APK over your existing app. Windows v0.1.1 remains compatible; the Windows package has updated version metadata with no layout changes.

- See a large remote video with your camera preview floating in the corner. Fit shows the entire picture; Fill optionally crops camera video. Shared screens always fit.
- Minimize to chat or friends and return to the same call without reconnecting.
- Keep mute, camera, share, more, and end controls within reach. Camera switching and speaker controls are in More.
- Choose screen-sharing quality, frame rate, and optional device audio only when starting a share.
- Read the installed version correctly in Android Settings.

The v0.1.1 media fixes are retained. Automated builds cannot confirm native video layering or the final layout on a phone; those device checks remain pending.

BroTalk brings invitation-only accounts, friends, private text conversations, voice/video calling, and screen sharing to Windows and Android.

- Windows: React, Rust, Tauri, and WebView2. Install the `-setup.exe` file.
- Android: native Kotlin and Jetpack Compose. Install the signed release APK.
- Registration requires a username, password, and one invitation from the owner. Login uses only username and password.
- Calls try direct WebRTC and fall back to LiveKit when necessary. Free service quotas apply.

Screen capture quality and audio sharing depend on operating-system support, device capabilities, network conditions, and source-app capture permissions. Android requires notification, microphone, camera, and screen-sharing permissions for their respective features.

Android 10+ offers optional device-audio capture during screen sharing. Only apps permitting playback capture can be heard. Device audio is mixed with the microphone channel, so muting also mutes shared audio. Android 8/9 can share screen video only.

Stored text messages use transport encryption and participant access policies; stored chat is not end-to-end encrypted. Direct media is encrypted by WebRTC. LiveKit fallback uses standard encrypted transport.

The Windows installer is not Authenticode-signed and may trigger an unknown-publisher prompt. No paid Windows certificate is included. Android updates use the same app signing key.

Automated checks do not replace real Windows-to-Android camera, microphone, and screen-capture testing. Consult the repository's verification record for completed checks and remaining device checks.
