# Reliability changes, v0.1.6

The release preserves BroTalk's existing appearance while fixing the 17 issues found in the Android, Windows, and backend review.

## Ownership and recovery

Android's foreground service owns the call coordinator, synchronization, engine, and media choices. The visible, permission-approved start/accept flow promotes the service before waiting for the backend. Ringing does not acquire capture. Compose attaches rendering surfaces without owning call lifetime. Notification and permission actions must match the owning account and call.

Windows requests capture a session revision. Logout invalidates outstanding work before waiting for remote cleanup. Camera replacement owns every provisional capture immediately and serializes publication changes. Camera-off and hang-up stop capture before waiting on the SDK.

Fallback recovery allows three attempts within 30 seconds, separated by one- and three-second delays. Failed resources are released, media intent remains, and permission/session/unsafe-microphone failures terminate immediately. Local ending is independent of the server; termination retries are bounded to three attempts within ten seconds.

Only owned-call cleanup identities persist after process death on either platform. Reopening reconciles identities for the signed-in account without restoring microphone, camera, or projection capture. Calls active on another device are never automatically adopted or ended. Screen sharing continues to require fresh Android consent.

## Messages and compatibility

Conversation data is scoped by account and peer. Pending sends retain their original IDs. A failed send cannot replace text typed afterward. Confirmed history advances a synchronization cursor independently from optimistic sends, with ascending pages of 50 and a 250 ms continuation for full pages.

The optional `messages.after` and `messages.after_id` fields are paired. Existing initial/before requests and array responses retain their format. Optional `read.message_id` identifies a displayed incoming message and advances the `(created_at, id)` receipt monotonically. Legacy read requests retain timestamp behavior; the new migration backfills their UUID tie-breaker without resurrecting previously read messages.

`snapshot.blocked_profiles` exposes only the IDs and usernames of accounts blocked by the requester. Existing `blocks` and profile visibility rules remain in place.

## Verification boundaries

All compilation and tests run in GitHub Actions. Automated checks cover deterministic races, API contracts, migration upgrades, isolated Windows dialogs and layouts, and Android instrumentation on API 34 and 35. Test doubles do not establish real microphone silence, device release, locked-screen behavior, or operating-system screen-sharing consent. Those checks remain explicit physical verification items.
