# Verification record

GitHub Actions [run 48007085930](https://github.com/FakeAbid11/BroTalk/actions/runs/48007085930) passed on main commit `b49e95778bacc3c8dbb535d0b1736c3e56324dfd`: contract and media cleanup tests, hosted-service configuration checks, frontend compilation, database permission tests, backend type checking, Windows Rust checks and installer packaging, and Android unit tests, lint, and signed APK packaging.

Backend deployment is verified separately by its workflow, including anonymous-access rejection, invalid-invitation rejection, and disabled public signup. The release workflow requires successful build and deployment runs for the exact release commit.

The applications have not yet been installed or tested on the owner's physical devices.

Required device checks:

- Install and launch on Windows 10/11 and Android 8+.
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
