BroTalk v0.1.3 improves Android call updates and incoming-call alerts. Install the APK over your existing app. Windows v0.1.1 and v0.1.2 remain compatible; the Windows package has updated version metadata with no behavior changes.

- The phone checks ringing calls every two seconds, so accepting on the laptop can connect even if a live update was missed. Idle/active foreground call checks run every five seconds; network latency still applies.
- Incoming calls show Accept/Decline and ring/vibrate while BroTalk is open, respecting silent, vibrate, and Do Not Disturb modes. Foreground alerts work even if system notification permission is denied.
- Recover live updates after connection and subscription failures. Call status refreshes independently of slow chat requests.
- Prevent duplicate call alerts and stop them when a call is answered, declined, cancelled, or expired. Notification taps refresh the current call state.
- Retain the full-screen Android call layout, floating self-preview, Fit/Fill, and minimize-to-chat behavior from v0.1.2.

Automated checks cover synchronization, reconnects, alert decisions, and database call transitions. Real phone/laptop audio, ringtone, vibration, and operating-system notification behavior still require device verification.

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
