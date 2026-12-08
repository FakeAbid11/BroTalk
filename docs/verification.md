# Verification record

GitHub Actions [run 48063085180](https://github.com/FakeAbid11/BroTalk/actions/runs/48063085180) passed for v0.1.2 on main commit `0916a717fd0c5bbaf49a237476ea6c7283e7ba5f`: contract and media tests, hosted-service configuration checks, frontend compilation, database permission tests, backend type checking, Windows Rust checks and installer packaging, and Android unit tests, lint, and signed APK packaging.

Backend deployment is verified separately by its workflow, including anonymous-access rejection, invalid-invitation rejection, and disabled public signup. The release workflow requires successful build and deployment runs for the exact release commit.

The owner installed v0.1.0 on Windows and Android, created accounts, and connected a direct call. Audio worked in both directions, but Android remote video stayed black and Windows showed a small camera thumbnail. After v0.1.1, the owner's Android screenshot shows both remote and local camera images during a direct call. It also shows the cramped inline call layout addressed by v0.1.2. That screenshot does not establish all call directions, fallback, or screen-sharing behavior.

Required device checks:

- The owner reported v0.1.2 staying on "Waiting for an answer" after a phone-originated call was accepted on the laptop, with no audio, and no incoming call alert while the phone app was open. v0.1.3 addresses the confirmed synchronization gaps; the exact device-side realtime failure was not logged.
- Install Android v0.1.3 over the existing app. Call from phone to laptop and verify acceptance moves to connecting and then working audio/video; reverse the direction and verify the incoming Accept/Decline screen, ringtone, and vibration.
- Repeat with missed/reconnecting live updates and Wi-Fi/mobile-data transitions. Check ringing updates within one two-second poll plus request latency and idle incoming-call discovery within one five-second poll plus request latency on a healthy API connection.
- Check ringtone/vibration in normal, vibrate, silent, and Do Not Disturb modes, changing the mode during ringing. Test with Android notification permission denied.
- Accept, decline, cancel from the caller, expire unanswered, minimize, background/return, and tap a notification while already open. Check sound stops, does not duplicate/restart after successful actions, and background notifications expire at the call deadline.
- Deny microphone permission or interrupt acceptance with network failure; a still-valid incoming call must remain retryable. Verify logout and account changes cannot restore an earlier call or alert.
- Check the full-screen call in portrait and landscape, including larger system text and safe areas.
- Confirm Fit preserves the whole camera image, Fill crops without stretching, and incoming screen shares always fit.
- Check the floating preview stays above remote video and below sharing/options sheets.
- Minimize and return repeatedly while audio/video and screen capture remain connected; dismiss sheets with Back before minimizing; end from either view.
- Cancel or deny camera/screen permissions, including ending the call while a permission prompt is open; capture must not restart afterward.
- Complete owner setup; create and redeem an invitation; reject invitation reuse.
- Add friends, exchange Bangla and English messages, restart and reconnect.
- Call Windows to Android and Android to Windows on separate networks.
- Test voice, video, mute, camera switching, speaker routing, and hang-up.
- Test fallback with direct UDP connectivity unavailable.
- Share and receive each platform's screen, stop sharing, and confirm capture stops.
- Check Android rotation, screen lock, notification permission denial, delayed push, and app backgrounding.
- Measure total Windows process-tree memory and CPU at idle, in a call, and during screen sharing.
- Install a later APK signed with the same key without losing the account session.

No performance comparison with Discord or guarantee of real media quality is made before these measurements.
