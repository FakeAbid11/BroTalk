# Verification record

GitHub Actions [run 48007085930](https://github.com/FakeAbid11/BroTalk/actions/runs/48007085930) passed on main commit `b49e95778bacc3c8dbb535d0b1736c3e56324dfd`: contract and media cleanup tests, hosted-service configuration checks, frontend compilation, database permission tests, backend type checking, Windows Rust checks and installer packaging, and Android unit tests, lint, and signed APK packaging.

Backend deployment is verified separately by its workflow, including anonymous-access rejection, invalid-invitation rejection, and disabled public signup. The release workflow requires successful build and deployment runs for the exact release commit.

The owner installed v0.1.0 on Windows and Android, created accounts, and connected a direct call. Audio worked in both directions. During that call Android's remote-video area stayed black, while Windows showed the remote camera as a small thumbnail. Version 0.1.1 corrects media negotiation and screen selection; physical-device confirmation of that fix is pending.

Required device checks:

- Update both installed apps to v0.1.1 and confirm remote video fills the main call area when nobody is sharing a screen.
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
