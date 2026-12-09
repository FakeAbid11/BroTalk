BroTalk v0.1.5 polishes the Android and Windows interfaces around the same graphite surfaces, periwinkle accent, and two-line speech-bubble mark. Install the APK over your existing app using the same signing identity.

- Consistent spacing, readable secondary text, restrained typography, and clearer buttons across login, friends, messages, settings, and calls.
- Android forms scroll when space is limited, with native touch targets and clearer call controls.
- Windows improves call-stage proportions, keyboard focus, small-window layout, and microphone status presentation.
- The existing microphone mute, call synchronization, ringtone/vibration, and screen-sharing behavior are retained.

Automated regression checks cover microphone state and transitions with simulated audio adapters. CI interface previews use fixture data and simulated media; they do not establish physical call quality. Real phone/laptop audibility, reconnects, device audio, ringtone, operating-system notification behavior, and Android device layouts still require device verification.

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
