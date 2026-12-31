import { strict as assert } from "node:assert";
import { test } from "node:test";
import { MessageAlerts, snapshotDelay } from "../apps/windows/src/background-sync";
import type { Call, Snapshot } from "../packages/contracts";

function snapshot(id: string, unread: Record<string, number>): Snapshot {
  return {
    me: { id, username: id, disabled: false, last_seen: null, typing_peer: null, typing_at: null },
    friends: [], people: [], blocks: [], calls: [], unread,
  };
}

test("background checks slow down only with a healthy subscription and no call", () => {
  const call: Call = { status: "ringing", id: "1", caller: "friend", callee: "me",
    kind: "voice", transport: "direct", created_at: "", updated_at: "" };
  assert.equal(snapshotDelay(true, [], true), 15000);
  assert.equal(snapshotDelay(false, [], true), 5000);
  assert.equal(snapshotDelay(true, [], false), 5000);
  assert.equal(snapshotDelay(true, [call], true), 2000);
  assert.equal(snapshotDelay(true, [{ ...call, status: "active" }], true), 5000);
});

test("message alerts skip history, account switches, read receipts and repeated snapshots", () => {
  const alerts = new MessageAlerts();
  const gainedUnread = (previous: Snapshot | null, next: Snapshot) => alerts.update(previous, next).length > 0;
  const first = snapshot("me", { alice: 3 });
  assert.equal(gainedUnread(null, first), false);
  assert.equal(gainedUnread(first, snapshot("other", { alice: 4 })), false);
  assert.equal(gainedUnread(first, snapshot("me", {})), false);
  assert.equal(gainedUnread(first, snapshot("me", { alice: 4 })), true);
  const next = snapshot("me", { alice: 2, bob: 1 });
  assert.equal(gainedUnread(first, next), true);
  assert.equal(gainedUnread(next, next), false);
});

test("equal counts, offline catch-up and Realtime inserts share one per-account cursor", () => {
  const alerts = new MessageAlerts();
  const inbox = (id: string, time: string) => ({ ...snapshot("me", { alice: 1 }),
    unread_latest: { alice: { id, created_at: `2026-12-31T10:00:00.${time}+00:00` } } });
  const a = inbox("z", "123001"), b = inbox("y", "123002"), c = inbox("x", "123003");
  const insert = { sender: "alice", recipient: "me", ...c.unread_latest.alice };
  assert.deepEqual(alerts.update(null, a), []);
  assert.deepEqual(alerts.update(a, b), ["alice"]);
  assert.equal(alerts.insert({ ...insert, recipient: "other" }), false);
  assert.equal(alerts.insert(insert), true);
  assert.equal(alerts.insert(insert), false);
  assert.deepEqual(alerts.update(b, c), []);
  assert.deepEqual(alerts.update(c, b), []);
  assert.equal(alerts.insert(insert), false);
  assert.deepEqual(alerts.update(b, { ...c, me: snapshot("other", {}).me }), []);
  assert.equal(alerts.insert(insert), false);
  assert.deepEqual(alerts.update(null, c), []);
});
