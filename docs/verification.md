# Verification record

## v0.1.18

Hosted checks cover Windows message cursors, tray quit during pending and active calls, modal focus restoration and screen sharing without a remote camera. Database cases exercise delayed starts and caller-specific cancellation. Android fixtures cover task removal, notification actions, projection status and offline ringing expiry. The registration unit tests simulate a changed login or token during a retry.

Physical checks: sign in and immediately switch apps on Android, interrupt connectivity and then restore it. Confirm registration and a real message and call push, including lock screen, notification permissions, remote cancellation, answering elsewhere and a fresh login. During a relay share, mute and unmute in both directions and check actual audio. Remove the task, use the ongoing controls and compare battery use after losing connectivity during a ring. Check landscape chat with the keyboard open while a call is minimized.

On Windows, hide an active call for ten minutes, restore it and verify both participants still hear each other. Test the tray, opt-out and missing-tray fallback. Click an on-screen message toast, read a message on Android as another arrives, quit during a slow outgoing call and confirm there is no lingering ring. Check each dialog and the active overlay. These native and physical checks are separate from the hosted fixtures.

## v0.1.17

Windows Rust tests cover closing with and without a tray, opting out, signing out and quitting. Browser fixtures check the background switch in both themes, preference restoration and the missing-tray fallback. The sync tests cover polling intervals and unread alerts after reconnecting or changing accounts.

On Windows, close a signed-in window during a call, confirm the peer still receives audio, and restore via both the tray and the Start menu. Check that only one call is open. Verify incoming alerts with the window hidden for at least ten minutes and unread messages on return. Try **Quit BroTalk** during a call, closing when signed out, closing with the setting off and installing a staged update.

On Android, switch apps, lock the screen and dismiss the task during a call. Check ongoing notification actions, including after changing accounts. Test incoming calls and messages on a phone with Google Play services, with notifications enabled and disabled. Reopen after a force stop and verify delivery resumes.

## v0.1.16

Windows media tests delay a start announcement and stop the share before it returns. Check that capture ends immediately and the last message received by the server reports sharing off. The relay test puts an ended audio track ahead of live video. Browser previews simulate failed changes that either preserve the old source or stop sharing.

On physical devices, repeat quick starts and stops during direct and relayed calls. Verify that the remote camera returns, the system capture indicator clears, and the game overlay reports which screen is visible after a failed switch. On Android, retry a failed change and compare the quality limit with a lower-resolution source. Check the system picker after the activity is recreated.

## v0.1.15

The Windows browser fixture uses synthetic displays in the full call and game overlay. It switches from a monitor with sound to a window without sound, cancels a second change and stops sharing. Android instrumentation checks separate Change screen and Stop sharing controls and their busy state.

On physical devices, repeat the switch in direct and relayed calls. Check the receiving device for the new picture, no old audio, unchanged microphone mute and uninterrupted call. Cancel the picker, then try ending the call with the picker open. Verify the system capture indicator goes away after stopping. Check Android app-only capture where supported and the Windows game overlay with a real system picker.

## v0.1.13

Check the hosted screenshots for the message picker, reaction chips, link cards, missed calls and compact overlay. The browser fixture simulates native window commands. The Android fixture checks the content inside a picture-in-picture-sized frame.

On two physical devices, exchange reactions and change a message with a reaction. Confirm removal, copying and reconnect sync. Open a link and check the destination. Let a call ring out, then try hanging up before an answer, declining and answering. Only the first two should appear as missed.

During a direct and a relayed call, compare the displayed ping with the active WebRTC route. Check a mute and a network change. On Windows, move the overlay over a borderless game and restore the window with Escape, then repeat and hang up. On Android, open the overlay, switch to a game, expand and dismiss it, then confirm an ended call removes the overlay. Check picture-in-picture permission denial and a phone without that feature.

## v0.1.12

Review the Dark and Onyx screenshots from **Verify and build** at all three desktop window sizes and on Android 14 and 15. Check the password error beside its field, the landscape retry preview with a new draft, the screen sharing status icons and the focus outlines. Confirm that switching themes applies immediately and survives a restart on each device.

Windows browser previews and Android emulator fixtures use sample data. Check the v0.1.11 upgrade prompt, native system bars, keyboard behavior, and an actual call with screen sharing on physical devices.

## v0.1.11

Verify replies, edited markers, deletion and quote refresh across two devices, including reconnecting after an older message changed. Confirm that a second account cannot change the first account’s messages. GitHub Actions runs database, client state, Windows interface and Android emulator checks. Release publication verifies the private downloads and GitHub digests.

Physical checks still needed include a later signed update from this version, cancellation of the Android installer, resuming from the unknown-source permission screen, and postponement during a real call. Check the Windows installer on a real machine. The detached signature is separate from Windows Authenticode.

## v0.1.10

Android version code 12 must use the same certificate as the published v0.1.9 APK. The signing job checks the saved identity. Both the build and release jobs verify the APK signature, package, version and certificate. The Windows installer must report 0.1.10.

The database transaction checks first registration and rejects a second owner. The Edge Function fixture exercises a bad code, a valid code, rotation and existing account login. Production checks leave existing users alone. Verify an in-place Android update on a physical device before relying on preserved local settings.

## v0.1.9

Android version code 11 updates the signed v0.1.8 APK. Windows and Android should report 0.1.9. The published release links the exact build and deployment.

For visual review, open the matching **Verify and build** run on GitHub and download **interface-previews** and **android-instrumentation-api-34** or **android-instrumentation-api-35** within three days. The previews use fixture accounts and synthetic media. The browser captures cover 760 × 560, 1120 × 760 and 1440 × 900. The Android jobs exercise full screens, landscape, large text, and video scaling. API 35 uses a compact display density.

Compare the sign-in, friends, grouped chat, settings and call screens. Check that a failed message has its own Retry action, unread counts remain readable and blocking requires confirmation. In a compact Windows call, open Call options with the keyboard, then close it with Escape and check that focus returns to the trigger. On Android, minimize a call, change noise suppression in Settings and return to the call. Confirm mute is unchanged.

Physical checks still needed include TalkBack and Windows Narrator, real microphones and cameras, shared audio, speech quality, latency and battery use.

## v0.1.8

The signed Android release uses version code 10 and can update v0.1.7 (code 8) and 0.1.8-preview.1 (code 9). Windows and Android should both report 0.1.8. Each published release links the matching GitHub Actions build and backend deployment.

For a preview or a branch build, open **Actions → Verify and build**, select the matching branch and commit, and download the **brotalk-android** artifact within three days of the run. Extract the APK and confirm its version in Android app information. Published installers are on **Releases**.

On a phone and Windows computer, retry an incoming call after briefly disconnecting, hang up during outgoing startup, and confirm the other device stops ringing. Check moving camera video and screen sharing on both direct and LiveKit calls. Plug in a headset while connected and check the input after a failed change. Send messages from both devices during a reconnect and check that each arrives once without a stale retry prompt. Verify the audio and video checks below on physical devices.

## Android call preview after v0.1.7

The preview APK uses version code 9 and the existing signing identity. Install it over v0.1.7 to keep the saved noise suppression preference. The next published Android build should use a higher version code.

Android instrumentation exercises the Settings and in-call switches and renders synthetic video through the same WebRTC texture views used by calls. Window pixel checks cover the main picture (16 dp corners) and local preview (12 dp), including Fit, Fill, rotated video, preview replacement, reconnection and screen sharing. The GitHub Actions instrumentation artifacts include emulator screenshots.

On a physical phone, check both camera directions in portrait and landscape, switch cameras, toggle Fit and Fill, and start and end a screen share. Check that the visible picture stays rounded when there are black bars. Minimize the call, change **Settings → Audio → AI noise suppression**, then return to the call and confirm the switch changed without unmuting. Restart the app and confirm the saved choice. Repeat with direct and fallback calls.

## v0.1.7 call video and audio changes

PR [#12](https://github.com/FakeAbid11/BroTalk/pull/12) adds Android video frame rounding and default-on, device-persisted RNNoise microphone suppression on Android and Windows, described in [call-audio.md](call-audio.md). The release uses Android version code 8 so it updates existing installations signed with the current key.

GitHub Actions [run 49080182505](https://github.com/FakeAbid11/BroTalk/actions/runs/49080182505) passed for PR source commit `c0287e9`. It covers web and backend checks, Windows tests and installer build, Android unit tests, lint and release APK, and native instrumentation on API 34 and 35. No builds or tests ran on the development laptop. Windows checks exercise microphone startup, mute, replacement and cleanup, plus the bundled WebAssembly model under the application CSP at both existing window sizes. The Android read-retry test uses an explicit focus transition for the headless emulator, while a separate focus-gating test verifies that read receipts wait until focus returns.

Physical checks remain separate: live video corner rendering; speech clarity and fan/keyboard suppression on each microphone; actual silence while muted; microphone release after hang-up; speakerphone echo; direct and fallback calls; screen audio; and CPU, latency, and Android battery impact. Synthetic attenuation does not establish parity with Discord or voice quality on real devices.

## v0.1.6 reliability work

GitHub Actions [run 48492589173](https://github.com/FakeAbid11/BroTalk/actions/runs/48492589173) passed for PR #11 source commit `53ff6a0fbb001eeb26fe45f9b0fd308767c21a66`: web compilation and tests, hosted-service configuration, isolated Windows previews at 1120×760 and 760×560, database migrations and transaction tests, backend type checking, Windows Rust tests and installer packaging, and Android unit tests, lint, and signed APK packaging. Android instrumentation passed all 20 tests on both API 34 and API 35. The main-branch build and backend deployment will run after merge and are required before release publication. The release changes and compatibility rules are recorded in [reliability-v016.md](reliability-v016.md).

The workflow now applies every migration in order and checks a seeded upgrade from the initial schema. JavaScript regressions cover media capture races, account changes, remote termination, and conversation state. Isolated Windows checks exercise the actual built interface at 1120×760 and 760×560. Android instrumentation uses fake network/media adapters with the real activity and foreground service on API 34 and 35.

Physical checks still required for v0.1.6: actual microphone silence before/after recreation and recovery; camera release after switching/off/hang-up; acceptance after Home and screen lock in both directions; and fresh screen-sharing consent after interruption. Installers must update existing installations using the same application identity and Android signing key. Automated fixtures do not certify these device behaviors.

## Previous release evidence

GitHub Actions [run 48095784359](https://github.com/FakeAbid11/BroTalk/actions/runs/48095784359) passed for v0.1.4 on main commit `f9333570b289c979dfbc81e12e994a327cbbfd61`: all 29 JavaScript tests, hosted-service configuration checks, frontend compilation, database permission tests, backend type checking, Windows Rust checks and installer packaging, and Android unit tests, lint, and signed APK packaging. [Backend deployment 48096926665](https://github.com/FakeAbid11/BroTalk/actions/runs/48096926665) and [release publication 48097081260](https://github.com/FakeAbid11/BroTalk/actions/runs/48097081260) passed for the same commit. Each release's published notes link its own final build and deployment evidence.

v0.1.5 applies the approved interface polish described in [the design record](interface-polish.md). All compilation and automated verification run in GitHub Actions. Windows interface captures use the actual built frontend with fixture data and simulated media; no fixture account or message belongs to the production service. Android device rendering, large system text, keyboard behavior, and native call video require physical verification in addition to compilation and lint.

Backend deployment is verified separately by its workflow, including anonymous-access rejection, invalid-invitation rejection, and disabled public signup. The release workflow requires successful build and deployment runs for the exact release commit.

The owner installed v0.1.0 on Windows and Android, created accounts, and connected a direct call. Audio worked in both directions, but Android remote video stayed black and Windows showed a small camera thumbnail. After v0.1.1, the owner's Android screenshot shows both remote and local camera images during a direct call. It also shows the cramped inline call layout addressed by v0.1.2. That screenshot does not establish all call directions, fallback, or screen-sharing behavior.

Required device checks:

- Install v0.1.5 over both existing apps and verify login, invitations, friends/requests, messages, settings, and owner controls remain available. Check keyboard focus and narrow Windows windows, plus Android portrait/landscape, keyboard-open forms, and large system text. Confirm mute/pending/sharing/end states remain distinct and controls remain reachable.
- The owner reports Android v0.1.3 showing the muted icon/Unmute button while the laptop still hears speech during an established direct call without screen sharing. v0.1.4 adds capture-level mute and verified track state; the exact cause on the owner's phone has not been independently reproduced.
- Install v0.1.5 on both platforms. Use headphones or separate rooms to distinguish transmitted speech from sound picked up by the other device. In both call directions, mute after connecting and verify the other device cannot hear speech while incoming audio still plays. Unmute and verify speech returns. Repeat with direct and fallback calls.
- Mute while connecting or granting microphone access, change the Windows microphone while muted, and force connection recovery/direct-to-fallback. Audio must remain silent until an explicit successful unmute. Check repeated toggles and hang-up during a pending microphone change.
- Check pending labels, retryable unmute failures, and immediate local shutdown if outgoing audio cannot safely be muted. Automated tests simulate failures; physical tests must establish actual audibility.
- Test screen sharing while muted and after unmute: Android's combined microphone/device-audio channel mutes together; Windows separately shared audio continues while its microphone is muted.
- The owner reported v0.1.2 staying on "Waiting for an answer" after a phone-originated call was accepted on the laptop, with no audio, and no incoming call alert while the phone app was open. v0.1.3 addresses the confirmed synchronization gaps; the exact device-side realtime failure was not logged.
- Install Android v0.1.5 over the existing app. Call from phone to laptop and verify acceptance moves to connecting and then working audio/video; reverse the direction and verify the incoming Accept/Decline screen, ringtone, and vibration.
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
