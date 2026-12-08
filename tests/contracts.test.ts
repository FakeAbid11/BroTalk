import { test } from "node:test";
import assert from "node:assert/strict";
import {
  mergeMessages,
  otherParty,
  activeCall,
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
  assert.equal(activeCall([c]), undefined);
  assert.equal(otherParty(c, "a"), "b");
});
