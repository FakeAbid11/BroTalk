import { test } from "node:test";
import assert from "node:assert/strict";
import { acceptOwnedCall, callCleanupKey, OwnedCalls } from "../apps/windows/src/call-lifecycle.ts";
import type { Call } from "../packages/contracts/index.ts";

function storage() {
  const values = new Map<string, string>();
  return {
    getItem: (key: string) => values.get(key) ?? null,
    setItem: (key: string, value: string) => { values.set(key, value); },
    removeItem: (key: string) => { values.delete(key); },
  };
}
const active: Call = { id: "call-id", caller: "me", callee: "friend", kind: "video", status: "active",
  transport: "direct", created_at: "2026-12-10T00:00:00Z", updated_at: "2026-12-10T00:00:00Z" };

test("fresh processes never adopt account calls, including a persisted interrupted call", () => {
  const disk = storage(), original = new OwnedCalls(disk);
  assert.equal(original.visible("me", active), false);
  original.claim("me", active.id);
  assert.equal(original.visible("me", active), true);
  assert.deepEqual(JSON.parse(disk.getItem(callCleanupKey)!), [{ actor: "me", callId: active.id }]);
  const restarted = new OwnedCalls(disk);
  assert.equal(restarted.owns("me", active.id), false);
  assert.equal(restarted.visible("me", active), false, "cleanup marker must never authorize media");
  assert.deepEqual(restarted.recovery("me"), [{ actor: "me", callId: active.id }]);
  assert.deepEqual(restarted.recovery("different-account"), []);
  assert.equal(restarted.visible("me", { ...active, id: "another-device-call" }), false);
});

test("an incoming ring can be accepted explicitly but an outgoing ring is not adopted", () => {
  const owned = new OwnedCalls(storage());
  assert.equal(owned.visible("me", { ...active, status: "ringing" }), false);
  const incoming: Call = { ...active, caller: "friend", callee: "me", status: "ringing" };
  assert.equal(owned.visible("me", incoming), true);
  assert.equal(owned.visible("me", { ...incoming, status: "active" }), false);
  owned.claim("me", incoming.id);
  assert.equal(owned.visible("me", { ...incoming, status: "active" }), true);
  owned.confirmed("me", incoming.id);
  assert.equal(owned.visible("me", { ...incoming, status: "active" }), false);
});

test("a competing device's successful acceptance rejection never grants ownership or cleanup authority", async () => {
  const disk = storage(), owned = new OwnedCalls(disk), requests: string[] = [], cleanup: string[] = [];
  const request = (async (action: string, body: Record<string, unknown>) => {
    requests.push(`${action}:${body.id}`);
    if (action === "call_accept") throw new Error("Call already accepted");
    cleanup.push(String(body.id));
    return {};
  }) as Parameters<typeof acceptOwnedCall>[2];
  await assert.rejects(acceptOwnedCall("me", active.id, request, (actor, id) => owned.claim(actor, id)), /already accepted/);
  assert.equal(owned.owns("me", active.id), false);
  assert.deepEqual(owned.identities("me"), []);
  assert.deepEqual(requests, [`call_accept:${active.id}`]);
  assert.deepEqual(cleanup, [], "uncertain accept never sends call_end");
});

test("only a confirmed active response claims media ownership", async () => {
  const owned = new OwnedCalls(storage());
  const request = (async () => ({ ...active, status: "active" })) as Parameters<typeof acceptOwnedCall>[2];
  const accepted = await acceptOwnedCall("me", active.id, request, (actor, id) => owned.claim(actor, id));
  assert.equal(accepted.status, "active");
  assert.equal(owned.owns("me", active.id), true);
  assert.equal(owned.visible("me", accepted), true);
});

test("late confirmed acceptance after local cancellation cleans only that accepted call", async () => {
  const disk = storage(), owned = new OwnedCalls(disk);
  let cancelled = false;
  let resolve!: (call: Call) => void;
  const waiting = new Promise<Call>((done) => { resolve = done; });
  const cleaned: string[] = [];
  const request = (async (action: string) => {
    if (action === "call_accept") return waiting;
    cleaned.push("the-call-accepted-here");
    return {};
  }) as Parameters<typeof acceptOwnedCall>[2];
  const accepting = acceptOwnedCall("me", "the-call-accepted-here", request,
    (actor, id) => owned.claim(actor, id), () => cancelled,
    async (_actor, id) => { cleaned.push(id); owned.confirmed("me", id); });
  cancelled = true;
  resolve({ ...active, id: "the-call-accepted-here", status: "active" });
  await accepting;
  assert.deepEqual(cleaned, ["the-call-accepted-here"]);
  assert.equal(owned.owns("me", "the-call-accepted-here"), false);
  assert.deepEqual(owned.identities("me"), []);
});

test("logout removes capture ownership while retaining only exact-id cleanup metadata", () => {
  const disk = storage(), owned = new OwnedCalls(disk);
  owned.claim("me", active.id);
  owned.reset();
  assert.equal(owned.visible("me", active), false);
  assert.deepEqual(owned.recovery("me"), [{ actor: "me", callId: active.id }]);
  assert.deepEqual(owned.recovery("other"), []);
  owned.confirmed("other", active.id);
  assert.notEqual(disk.getItem(callCleanupKey), null, "unrelated account must not erase interrupted cleanup");
  owned.confirmed("me", active.id);
  assert.equal(disk.getItem(callCleanupKey), null);
});

test("late cleanup cannot remove a newer call marker or its current ownership", () => {
  const disk = storage(), owned = new OwnedCalls(disk);
  owned.claim("me", "old-call");
  owned.release("me", "old-call");
  owned.claim("me", "new-call");
  owned.confirmed("me", "old-call");
  assert.deepEqual(JSON.parse(disk.getItem(callCleanupKey)!), [{ actor: "me", callId: "new-call" }]);
  assert.equal(owned.owns("me", "new-call"), true);
  owned.confirmed("another-account", "new-call");
  assert.equal(owned.owns("me", "new-call"), true);
});

test("marker persistence failure prevents claiming a call for capture", () => {
  const disk = storage();
  disk.setItem = () => { throw new Error("Storage unavailable"); };
  const owned = new OwnedCalls(disk);
  assert.throws(() => owned.claim("me", active.id), /Storage unavailable/);
  assert.equal(owned.owns("me", active.id), false);
});

test("failed cleanup identities survive later starts and account changes without granting capture", () => {
  const disk = storage(), owned = new OwnedCalls(disk);
  owned.claim("me", "old-call");
  owned.release("me", "old-call");
  owned.claim("me", "new-failed-start");
  owned.release("me", "new-failed-start");
  owned.claim("other", "other-account-call");
  const restarted = new OwnedCalls(disk);
  assert.deepEqual(restarted.recovery("me"), [
    { actor: "me", callId: "old-call" }, { actor: "me", callId: "new-failed-start" },
  ]);
  restarted.confirmed("me", "new-failed-start");
  assert.deepEqual(restarted.recovery("me"), [{ actor: "me", callId: "old-call" }]);
  assert.deepEqual(restarted.recovery("other"), [{ actor: "other", callId: "other-account-call" }]);
  assert.equal(restarted.current("me"), undefined);
});

test("legacy single-object cleanup marker is retained when recording a new identity", () => {
  const disk = storage();
  disk.setItem(callCleanupKey, JSON.stringify({ actor: "me", callId: "legacy-call" }));
  const owned = new OwnedCalls(disk);
  assert.deepEqual(owned.recovery("me"), [{ actor: "me", callId: "legacy-call" }]);
  owned.claim("me", "new-call");
  assert.equal(JSON.parse(disk.getItem(callCleanupKey)!).length, 2);
  owned.confirmed("me", "legacy-call");
  assert.deepEqual(JSON.parse(disk.getItem(callCleanupKey)!), [{ actor: "me", callId: "new-call" }]);
});
