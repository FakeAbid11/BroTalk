# Running BroTalk

## Owner setup

The first owner is reserved as `FakeAbid`. The one-time owner setup credential is stored privately on the owner's computer and as a GitHub secret. Open **Owner setup**, enter `FakeAbid`, choose your own password, and enter the setup credential. Owner creation works once. The setup credential only authorizes first registration. Changing it never resets a password or reopens registration.

To rotate it, run `node scripts/prepare-owner.mjs <absolute-path-to-new-private-file>` with a new file in a restricted directory outside the checkout. The helper generates 24 random bytes as 48 lowercase hex characters. It never uploads a value or overwrites an existing file. Save a secure backup in a password manager and update the GitHub Actions secret `OWNER_SETUP_CODE` using the repository settings or the GitHub CLI with standard input. Run **Deploy backend** on the verified main commit with service sync disabled. Confirm the job reports publishing only the owner setting and passes its smoke checks. If an update fails, restore the last known working value from your private backup or issue another fresh code and repeat deployment.

Use **Owner controls** to create a single-use invitation valid for seven days. Send that code privately to your friend. Ordinary users cannot create invitations or gain owner status by changing their client.

For a forgotten password, generate a reset code for the intended account and privately give it to that person after checking their identity. The code expires after 30 minutes and works once. Passwords cannot be recovered or displayed.

## Updates and signing

All builds run in GitHub Actions. The encrypted backup in `ci/android-signing.enc.json` contains the original Android identity. Archive it securely and keep both signing secrets in a separate encrypted backup.

- `ANDROID_SIGNING_ENCRYPTION_KEY` protects the file in Git. Use 32 random bytes in lowercase hexadecimal.
- `ANDROID_SIGNING_PASSWORD` unlocks the PKCS12 store and its `brotalk` entry. Use a unique password.
- `ci/android-signer.sha256` pins the public certificate from v0.1.9. GitHub checks it when opening the store, after building the APK and before publishing.

If restoration fails, stop signing. Restore the matching backup and credentials, then verify the original certificate on a hosted runner. Never regenerate the identity or change the pinned fingerprint to silence a failure. For a code rollback retain the new signing configuration and encrypted backup together. Older revisions that used the setup code for signing cannot use the rotated setup code to sign updates.

GitHub cannot reveal secret values after they are stored. Routine deployments update only `OWNER_SETUP_CODE` in Edge Function secrets. For first deployment or a planned service rotation, verify the new credentials in GitHub, then run **Deploy backend** manually on main and enable **Also publish the configured Firebase and LiveKit credentials**. Keep the previous keys until you verify call fallback and notifications. Client builds contain only public project configuration, never administrative credentials.

An expired Supabase deployment token stops future deployments, not the currently deployed app. Replace `SUPABASE_ACCESS_TOKEN` with a renewed token scoped to this project.

The deployment token needs **Database → Connection pooling → Read only** in addition to Project settings (read/write), Auth config (read/write), Edge Functions (read/write), Edge function secrets (read/write), API keys (read), and API key secrets (read). GitHub's IPv4 runners use the free session pooler to reach the database. A missing pooling permission can otherwise appear as an IPv6 connectivity failure after `supabase link` succeeds. CI verifies pooler access before native builds. Keep the token scoped to BroTalk and store any replacement only in `SUPABASE_ACCESS_TOKEN`.

## Free plans

Keep Supabase Free, Firebase Spark, LiveKit Build, and GitHub paid usage blocked. Free tier limits and project inactivity pauses apply. View current usage in each service's dashboard. If GitHub compute is exhausted, cloud builds must wait for reset. If LiveKit is exhausted, calls requiring fallback cannot connect. Direct calls still require the Supabase signaling service.

The app's records and media devices must remain accessible over the Internet. This is not an offline or server-free application; it has no community-server feature.

## Recovery

When the free Supabase project is paused, ordinary pushes report its state and stop the service check. In **Actions → Verify and build → Run workflow**, choose the intended branch and enable **Resume the existing Supabase project if paused for inactivity**. This requests a resume only for an inactive project and waits for healthy status. It does not change the plan. The workflow still checks the primary pooler, Auth, Firebase and LiveKit. If Supabase rejects resuming, check the project dashboard for the reason.

The owner can recover their account from Supabase SQL Editor using their administrative project access. Find the ID of `FakeAbid` in `public.profiles` and generate a reset code with the protected `public.command` function as the database administrator. Never grant clients direct execute access to that function. Re-enable the profile and remove a Supabase Auth ban if needed.

Only apply reviewed migrations. Back up important data before changing schemas. Free Supabase does not include automatic database backups. Keep backups encrypted outside the repository. Short-lived call signals can be purged by the service-only `public.maintenance()` function.

## Private application updates

For a first installation or an upgrade from v0.1.10 or earlier, download the installer from the [latest public GitHub release](https://github.com/FakeAbid11/BroTalk/releases/latest). After that, signed-in clients use the authenticated update endpoint. No GitHub credential goes into either app. Both apps check for newer stable versions, download over HTTPS and verify size and SHA-256. Android checks package identity, version code and the installed signer. Windows verifies a detached P-256 signature over the version and installer hash before saving and again before launch. Windows may still display an unknown publisher warning.

Keep the Windows private signing key in the GitHub Actions secret `WINDOWS_UPDATE_SIGNING_KEY` as base64 PKCS8. The public pin in `ci/windows-update.json` must match. Losing the key requires manually distributing a trusted build with a new pin. Do not replace the pin to work around a failed check.

**Publish release** requires successful build and deployment runs for the same main commit. It uploads each installer in 5 MiB parts to the private Supabase Storage bucket `brotalk-updates`, downloads the parts through 30-minute signed URLs, and verifies both SHA-256 digests. It then verifies the GitHub release assets before updating `latest.json`. If a network error interrupts publication, run the workflow again with the same inputs. Never make this bucket public. Keep its object policies restricted to the backend. Monitor storage and bandwidth quotas. Retain the latest and previous versions and remove only obsolete version folders after all signed links expire.

An install still needs user confirmation. On Android, allow BroTalk to install apps when prompted. Defer or retry in Settings. A failed update does not end chat or calls.
