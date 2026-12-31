import assert from "node:assert/strict";
import { test } from "node:test";
import { delivery, pushFailures, roomFailure, resolvesRing } from "../supabase/functions/api/delivery.ts";

test("resolved calls clear incoming alerts on other devices without replaying a ring", () => {
  const call = { id: "id", callee: "friend", status: "active" };
  assert.equal(resolvesRing("call_accept", call), true);
  assert.equal(resolvesRing("call_decline", { ...call, status: "declined" }), true);
  assert.equal(resolvesRing("call_end", { ...call, status: "missed" }), true);
  assert.equal(resolvesRing("call_heartbeat", call), false);
  assert.equal(resolvesRing("call_end", {}), false);
  assert.equal(resolvesRing("call_start", { ...call, status: "ringing" }), false);
});

test("a retried message returns the same row and schedules one notification", () => {
  const message = { id: "message-id", body: "test" };
  const results = [true, false].map((inserted) => delivery("send", { inserted, message }));
  assert.deepEqual(results.map((item) => item.response), [message, message]);
  assert.deepEqual(results.map((item) => item.notify), [true, false]);
  assert.equal(delivery("call_start", { status: "ringing" }).notify, true);
  assert.equal(delivery("call_start", { status: "ended" }).notify, false);
  assert.deepEqual(delivery("lookup", null), { response: null, notify: false });
});

test("Firebase failures are aggregated without provider messages or tokens", async () => {
  const rejection = () => Promise.resolve(Response.json({
    error: { message: "private device token", details: [{ errorCode: "UNREGISTERED" }] },
  }, { status: 404 }));
  const summary = await pushFailures([
    Promise.resolve(new Response(null, { status: 204 })), rejection(), rejection(),
    Promise.resolve(Response.json({ error: { status: "private" } }, { status: 400 })),
    Promise.resolve(new Response("provider error", { status: 503 })),
    Promise.reject(new Error("private endpoint")),
  ]);
  assert.deepEqual(summary, {
    "404:UNREGISTERED": 2, "400:UNKNOWN": 1, "503:UNKNOWN": 1, network: 1,
  });
});

test("a missing LiveKit room is harmless while other failures remain visible", () => {
  assert.equal(roomFailure({ status: 404, code: "not_found" }), null);
  assert.equal(roomFailure({ status: 503, message: "private" }), 503);
  assert.equal(roomFailure(new Error("private")), "unknown");
});
