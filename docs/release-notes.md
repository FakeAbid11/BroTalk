BroTalk v0.1.6 fixes call recovery, camera cleanup, account isolation, message synchronization, read receipts, and dialog feedback on Android and Windows. The graphite/periwinkle appearance and navigation stay familiar. Android version code is 7; install this APK over your existing app using the same signing identity.

- Android calls belong to the foreground service so normal backgrounding and screen recreation retain the call and its media settings. A full process restart cleans up only that device's interrupted call without reopening capture.
- Windows camera changes release provisional tracks on failure or hang-up. Selecting a camera while it is off keeps capture closed. Restarting never reopens capture or adopts a call on another device.
- Temporary fallback failures retry at most three times within 30 seconds. Hang-up stops local media immediately and retries server cleanup within ten seconds.
- Logout clears account-owned state immediately, including offline. Delayed requests cannot update a different account or conversation; failed sends keep their original IDs and newer drafts.
- Message catch-up walks ascending pages without skipping long reconnect gaps. Read receipts acknowledge displayed incoming messages and advance monotonically, including timestamp ties.
- Blocked lists show usernames. Dialog errors stay in the active dialog, friend search rejects stale results, and Windows dialogs use native modal keyboard focus.

Verification runs in GitHub Actions, including isolated Windows interface checks, database migration/receipt tests, and Android API 34/35 instrumentation with fake media adapters. CI results and remaining physical checks are recorded separately in the [verification record](https://github.com/FakeAbid11/BroTalk/blob/main/docs/verification.md). Actual microphone silence, camera release, locked-screen acceptance, and screen-sharing consent still need a real phone/laptop check.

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
