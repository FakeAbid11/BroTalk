# BroTalk

Private conversations between friends on Windows and Android.

Windows uses React, TypeScript, Rust, and Tauri. Android uses Kotlin and Jetpack Compose. Supabase provides invitation-only accounts and messaging; calls try direct WebRTC before falling back to LiveKit. Firebase delivers Android notifications.

All verification, compilation, and packaging runs in GitHub Actions. Development takes place on feature branches; `main` contains reviewed release candidates.

## Install

Download the Windows `-setup.exe` or Android `.apk` from the [latest public release](https://github.com/FakeAbid11/BroTalk/releases/latest). Anyone can download the app. A friend needs a single-use invitation to register. If you use v0.1.10 or earlier, install the latest release manually once to enable automatic updates.

Windows requires Windows 10/11 x64 and WebView2. The installer offers the runtime if it is missing. Android requires Android 8 or newer on ARM64, 32-bit ARM or x86-64. Allow installation from your browser or file manager when Android asks.

The Windows installer has no purchased publisher certificate. Android releases are signed with the same protected key so later APKs can update an existing installation.

Starting with v0.1.11, signed-in apps check for newer stable versions at startup and every six hours. BroTalk downloads the update, verifies it and asks when to install. Use **Settings** to retry or install a deferred update. Calls take priority. Android can ask you to allow BroTalk as an installation source.

## Stay connected in the background

**Windows** — When signed in with background activity enabled and a working system tray, close the window to keep calls, screen sharing and message alerts running. If the tray is unavailable, minimize the window instead. Click the BroTalk icon in the tray or launch BroTalk again to return. Right-click the icon and choose **Quit BroTalk** to end your call and exit. To make the close button exit, turn off **Settings → Background activity → Keep running when I close the window**. Enable desktop notifications for alerts. Click a message toast while it is visible to open the chat. Windows may not report clicks from Notification Center.

**Android** — Allow notifications and use Home or switch apps during a call. The ongoing notification lets you return, mute, unmute or end the call. Incoming actions open BroTalk to check that the call is still ringing and request any required permissions. Under **Settings → Background calls and messages**, check notification channels and retry failed Firebase registration. Registration retries can run after you switch apps. Android battery restrictions and connectivity can still delay alerts. After a force stop, reopen BroTalk to receive alerts again.

## Get started

Choose **Settings → Appearance** to switch between Dark and Onyx. Dark is the default. The change applies immediately and stays on that device, including after you log out.

The owner opens **Owner setup**, enters `FakeAbid`, chooses a password, and supplies the privately stored setup code. After signing in, **Owner controls** creates single-use invitations. Friends register using their username, password, and invitation, then sign in with only username and password.

Add friends by username and accept their requests to exchange messages or start calls. Open a message menu on Windows or press and hold a message on Android to reply, edit your own text or delete your own message for both people. Quotes reflect edits and deletions after sync.

During a screen share, select **Change screen** to reopen the system picker. The current screen may stay visible while you choose. On Windows, use the button below the call controls or the two arrows in the game overlay. On Android, use the call screen or **Share** menu. Android keeps your quality and device audio preferences. Available screens, apps and audio depend on the device and operating system.

In a chat, hover or focus a message on Windows, or tap its text on Android, to copy it or react. Pick a different emoji to switch your reaction, or select yours again to remove it. The first eligible HTTP or HTTPS link gets a local card showing the destination and readable text from its path. The site is only contacted when you open it.

**Missed calls** shows up to 50 recent unanswered incoming calls from current friends. Select the message icon to open a chat. Calls you answered or declined are excluded.

During a call, the quality rating uses measured round-trip time and reported audio loss. Direct ping is to your friend. Relay ping is to the media server. Choose **Game overlay** in the Windows call bar for a small always-on-top window. Drag the caller name or status row to move it. Use M for mute, V for camera and S for sharing, or Escape to restore BroTalk. On supported Android devices use **More → Game overlay** for picture-in-picture. Tap its system actions to mute or end the call. Expand it to return to the full call, or dismiss it to keep the call running in the background.

See [operations](docs/operations.md) for account recovery, signing backups, and free quotas, [call audio](docs/call-audio.md) for microphone noise suppression settings, and [verification](docs/verification.md) for automated results and remaining device checks.

## Development

Follow [the project workflow](AGENTS.md). Keep builds, automated tests and emulators on GitHub Actions.

- `apps/windows`: React interface and Tauri/Rust integration.
- `apps/android`: Kotlin and Jetpack Compose application.
- `supabase`: database access policies and authenticated backend functions.
- `packages/contracts`: shared client contracts and message handling.
- `.github/workflows`: verification, native builds, deployment, and releases.

Service credentials belong in GitHub Actions secrets and backend secret storage. Client builds contain public project configuration only. All application builds run in GitHub Actions.
