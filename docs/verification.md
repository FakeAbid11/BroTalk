# Verification record

GitHub Actions [run 48054060483](https://github.com/FakeAbid11/BroTalk/actions/runs/48054060483) passed for v0.1.1 on main commit `6275d1f0378994dc38c1ac90461bd693b4414fd8`: contract and media tests, hosted-service configuration checks, frontend compilation, database permission tests, backend type checking, Windows Rust checks and installer packaging, and Android unit tests, lint, and signed APK packaging.

Backend deployment is verified separately by its workflow, including anonymous-access rejection, invalid-invitation rejection, and disabled public signup. The release workflow requires successful build and deployment runs for the exact release commit.

The owner installed v0.1.0 on Windows and Android, created accounts, and connected a direct call. Audio worked in both directions, but Android remote video stayed black and Windows showed a small camera thumbnail. After v0.1.1, the owner's Android screenshot shows both remote and local camera images during a direct call. It also shows the cramped inline call layout addressed by v0.1.2. That screenshot does not establish all call directions, fallback, or screen-sharing behavior.

Required device checks:

- Install Android v0.1.2 over the existing app and check the full-screen call in portrait and landscape, including larger system text and safe areas.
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
