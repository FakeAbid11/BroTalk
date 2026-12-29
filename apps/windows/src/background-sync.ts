import type { Snapshot } from "../../../packages/contracts";

// Realtime events trigger an immediate snapshot. A slower fallback while idle
// keeps incoming calls discoverable even if the socket silently disconnects.
export function snapshotDelay(hidden: boolean, calls: Snapshot["calls"], subscribed: boolean) {
  if (calls.some(call => call.status === "ringing")) return 2000;
  if (!hidden || !subscribed || calls.some(call => call.status === "active")) return 5000;
  return 15000;
}

// Use confirmed counts for both Realtime and polling so a reconnect cannot
// miss messages or notify twice for the same insert. Skip existing history.
export function gainedUnread(previous: Snapshot | null, next: Snapshot) {
  return previous?.me.id === next.me.id && Object.entries(next.unread).some(
    ([peer, count]) => count > (previous.unread[peer] ?? 0),
  );
}
