import type { MessagePosition, Snapshot } from "../../../packages/contracts";

// Realtime events trigger an immediate snapshot. A slower fallback while idle
// keeps incoming calls discoverable even if the socket silently disconnects.
export function snapshotDelay(hidden: boolean, calls: Snapshot["calls"], subscribed: boolean) {
  if (calls.some(call => call.status === "ringing")) return 2000;
  if (!hidden || !subscribed || calls.some(call => call.status === "active")) return 5000;
  return 15000;
}

// Realtime and Postgres JSON can format the same timestamp differently.
// Preserve microseconds: two consecutive sends can share a millisecond.
function position(message: MessagePosition) {
  const micros = (message.created_at.match(/\.(\d+)/)?.[1] ?? "").padEnd(6, "0").slice(3, 6);
  return `${new Date(message.created_at).toISOString()}${micros}:${message.id}`;
}

export class MessageAlerts {
  private actor?: string;
  private latest = new Map<string, string>();

  private advance(peer: string, message: MessagePosition) {
    const cursor = position(message);
    if (cursor <= (this.latest.get(peer) ?? "")) return false;
    this.latest.set(peer, cursor);
    return true;
  }

  insert(row: Partial<MessagePosition> & { sender?: string; recipient?: string }) {
    if (!this.actor || row.recipient !== this.actor || !row.sender || !row.id ||
        !row.created_at || !Number.isFinite(Date.parse(row.created_at))) return false;
    return this.advance(row.sender, { id: row.id, created_at: row.created_at });
  }

  // Ignore the initial history. Keep the high-water mark after reads and
  // deletions so an older message becoming the newest cannot ring again.
  update(previous: Snapshot | null, next: Snapshot): string[] {
    const initial = !previous || previous.me.id !== next.me.id || this.actor !== next.me.id;
    if (initial) {
      this.latest.clear();
      this.actor = next.me.id;
    }
    if (!next.unread_latest) {
      // Older deployments only return counts. Use just snapshots in that case.
      this.actor = undefined;
      return previous?.me.id === next.me.id ? Object.keys(next.unread).filter(
        peer => next.unread[peer] > (previous.unread[peer] ?? 0)) : [];
    }
    return Object.entries(next.unread_latest).filter(([peer, message]) =>
      this.advance(peer, message) && !initial).map(([peer]) => peer);
  }
}
