import { test } from "node:test";
import assert from "node:assert/strict";
import {
  mergeMessages,
  otherParty,
  activeCall,
  type Snapshot,
} from "../packages/contracts/index.ts";
import {
  username,
  password,
  internalEmail,
} from "../supabase/functions/api/validation.ts";
test("username normalization retains a single login identity", () => {
  assert.equal(internalEmail("FakeAbid"), internalEmail("fakeabid"));
  for (const value of ["ab", "ab id", "1ab", "<script>", "a".repeat(25)])
    assert.throws(() => username(value));
  assert.equal(username("Friend_123"), "Friend_123");
});
test("passwords enforce reasonable limits without trimming secrets", () => {
  assert.throws(() => password("short"));
  assert.throws(() => password("a".repeat(129)));
  assert.equal(password("  long password  "), "  long password  ");
});
test("reconnection replaces optimistic messages without duplicating history", () => {
  const a = {
    id: "1",
    sender: "a",
    recipient: "b",
    body: "hello",
    created_at: "2026-01-01",
    pending: true,
  };
  const b = { ...a, id: "2", created_at: "2026-01-02", pending: false };
  const result = mergeMessages([a, b], [{ ...a, pending: false }]);
  assert.equal(result.length, 2);
  assert.equal(result[0].pending, false);
});
test("only live calls appear as active", () => {
  const c = {
    id: "1",
    caller: "a",
    callee: "b",
    kind: "voice",
    status: "ended",
    transport: "direct",
    created_at: "",
    updated_at: "",
  } as const;
  for (const status of ["ended", "declined", "missed"] as const)
    assert.equal(activeCall([{ ...c, status }]), undefined);
  assert.equal(otherParty(c, "a"), "b");
});

test("message timestamp ties keep a stable cursor order across catch-up pages", () => {
  const message = {
    sender: "a",
    recipient: "b",
    body: "hello",
    created_at: "2026-12-10T12:00:00.000Z",
  };
  const first = { ...message, id: "10000000-0000-0000-0000-000000000001" };
  const second = { ...message, id: "10000000-0000-0000-0000-000000000002" };
  const third = { ...message, id: "10000000-0000-0000-0000-000000000003" };
  assert.deepEqual(
    mergeMessages([second, { ...first, pending: true }], [third, first]),
    [first, second, third],
  );
});

test("snapshots accept legacy payloads and optional blocked identities", () => {
  const legacy: Snapshot = {
    me: {
      id: "me",
      username: "Reader",
      disabled: false,
      last_seen: null,
      typing_peer: null,
      typing_at: null,
    },
    people: [],
    friends: [],
    blocks: ["blocked"],
    unread: {},
    calls: [],
  };
  const upgraded: Snapshot = {
    ...legacy,
    blocked_profiles: [{ id: "blocked", username: "Writer" }],
  };
  assert.equal(legacy.blocked_profiles, undefined);
  assert.deepEqual(upgraded.blocks, legacy.blocks);
  assert.deepEqual(upgraded.blocked_profiles, [
    { id: "blocked", username: "Writer" },
  ]);
  assert.deepEqual(upgraded.people, []);
});
