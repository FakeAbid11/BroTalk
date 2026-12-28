# Running BroTalk

## Owner setup

The first owner is reserved as `FakeAbid`. The one-time owner setup credential is stored privately on the owner's computer and as a GitHub secret. Open **Owner setup**, enter `FakeAbid`, choose your own password, and enter the setup credential. Owner creation works once. Do not share the setup credential: it also protects the encrypted Android signing backup.

Use **Owner controls** to create a single-use invitation valid for seven days. Send that code privately to your friend. Ordinary users cannot create invitations or gain owner status by changing their client.

For a forgotten password, generate a reset code for the intended account and privately give it to that person after checking their identity. The code expires after 30 minutes and works once. Passwords cannot be recovered or displayed.

## Updates and signing

All builds run in GitHub Actions. Keep `ci/android-signing.enc.json` and an offline backup of `OWNER_SETUP_CODE`. The encrypted signing file is safe to commit; its decryption credential is not. Losing either may prevent Android users from installing updates over the existing application. Never regenerate the signing key for an existing release.

GitHub cannot reveal secret values after they are stored. Supabase deployment copies Firebase and LiveKit credentials into Supabase Edge Function secrets. Client builds contain only public project configuration, never administrative credentials.

An expired Supabase deployment token stops future deployments, not the currently deployed app. Replace `SUPABASE_ACCESS_TOKEN` with a renewed token scoped to this project.

The deployment token needs **Database → Connection pooling → Read only** in addition to Project settings (read/write), Auth config (read/write), Edge Functions (read/write), Edge function secrets (read/write), API keys (read), and API key secrets (read). GitHub's IPv4 runners use the free session pooler to reach the database. A missing pooling permission can otherwise appear as an IPv6 connectivity failure after `supabase link` succeeds. CI verifies pooler access before native builds. Keep the token scoped to BroTalk and store any replacement only in `SUPABASE_ACCESS_TOKEN`.

## Free plans

Keep Supabase Free, Firebase Spark, LiveKit Build, and GitHub paid usage blocked. Free tier limits and project inactivity pauses apply. View current usage in each service's dashboard. If GitHub compute is exhausted, cloud builds must wait for reset. If LiveKit is exhausted, calls requiring fallback cannot connect. Direct calls still require the Supabase signaling service.

The app's records and media devices must remain accessible over the Internet. This is not an offline or server-free application; it has no community-server feature.

## Recovery

When the free Supabase project is paused, ordinary pushes report its state and stop the service check. In **Actions → Verify and build → Run workflow**, choose the intended branch and enable **Resume the existing Supabase project if paused for inactivity**. This requests a resume only for an inactive project and waits for healthy status. It does not change the plan. The workflow still checks the primary pooler, Auth, Firebase and LiveKit. If Supabase rejects resuming, check the project dashboard for the reason.

The owner can recover their account from Supabase SQL Editor using their administrative project access. Find the ID of `FakeAbid` in `public.profiles` and generate a reset code with the protected `public.command` function as the database administrator. Never grant clients direct execute access to that function. Re-enable the profile and remove a Supabase Auth ban if needed.

Only apply reviewed migrations. Back up important data before changing schemas. Free Supabase does not include automatic database backups. Keep backups encrypted outside the repository. Short-lived call signals can be purged by the service-only `public.maintenance()` function.

Friends need repository access to download private GitHub releases, or the owner can share installers directly. Do not embed a GitHub access token into clients for automatic updates. Initial updates are manual installer/APK replacements.
