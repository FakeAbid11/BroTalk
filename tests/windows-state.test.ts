import { test } from "node:test";
import assert from "node:assert/strict";
import { Conversations } from "../apps/windows/src/conversations.ts";
import { previewOf, type Message } from "../packages/contracts/index.ts";

const message = (id: string, body = id, created_at = "2026-12-10T01:00:00.000Z"): Message => ({
  id, sender: "me", recipient: "alice", body, created_at,
});
test("drafts, pending sends and failures stay with their account and peer", () => {
  const state = new Conversations();
  state.draft("me", "alice", "Alice draft");
  state.draft("me", "bob", "Bob draft");
  state.merge("me", "alice", [{ ...message("pending"), pending: true }]);
  state.failed("me", "alice", message("pending"));
  assert.equal(state.get("me", "bob").draft, "Bob draft");
  assert.deepEqual(state.get("me", "bob").messages, []);
  assert.deepEqual(state.get("other-account", "alice").messages, []);
  assert.equal(state.get("other-account", "alice").draft, "");
  assert.equal(state.get("me", "alice").messages[0].failed, true);
  state.clear();
  assert.deepEqual(state.get("me", "alice").messages, []);
  assert.equal(state.get("me", "bob").draft, "");
});

test("a failed send preserves newer typing and retries retain the original id", () => {
  const state = new Conversations(), original = message("original-id", "First message");
  state.draft("me", "alice", "");
  const cleared = state.get("me", "alice").draftRevision;
  state.merge("me", "alice", [{ ...original, pending: true }]);
  state.draft("me", "alice", "New thought");
  state.failed("me", "alice", original, cleared);
  assert.equal(state.get("me", "alice").draft, "New thought");
  state.merge("me", "alice", [{ ...original, pending: true, failed: false }]);
  state.merge("me", "alice", [original]);
  assert.deepEqual(state.get("me", "alice").messages, [original]);
  assert.equal(state.get("me", "alice").draft, "New thought");
});

test("an unchanged empty draft is restored after failure, but a newer cleared draft is respected", () => {
  const state = new Conversations(), original = message("id", "Draft");
  state.draft("me", "alice", "");
  state.failed("me", "alice", original, state.get("me", "alice").draftRevision);
  assert.equal(state.get("me", "alice").draft, "Draft");
  state.draft("me", "alice", "");
  const cleared = state.get("me", "alice").draftRevision;
  state.draft("me", "alice", "changed");
  state.draft("me", "alice", "");
  state.failed("me", "alice", original, cleared);
  assert.equal(state.get("me", "alice").draft, "");
});

test("forward catch-up advances over more than 50 confirmed rows without optimistic or history jumps", () => {
  const state = new Conversations();
  const rows = Array.from({ length: 127 }, (_, index) => ({
    ...message(String(index).padStart(3, "0")), revision: index + 1,
  }));
  state.confirmed("me", "alice", [rows[0]], true);
  state.merge("me", "alice", [{ ...message("future", "pending", "2099-01-01T00:00:00.000Z"), pending: true }]);
  state.history("me", "alice", [{ ...message("old", "history", "2020-01-01T00:00:00.000Z"), revision: 180 }]);
  assert.equal(state.get("me", "alice").syncRevision, 1);
  for (let offset = 1; offset < rows.length; offset += 50) state.confirmed("me", "alice", rows.slice(offset, offset + 50));
  assert.equal(state.get("me", "alice").syncRevision, 127);
  assert.equal(state.get("me", "alice").messages.length, 129);
  assert.equal(state.get("me", "alice").messages.at(-1)?.id, "future");
});

test("an initially empty conversation still has a confirmed forward cursor", () => {
  const state = new Conversations();
  state.confirmed("me", "alice", [], true);
  assert.equal(state.get("me", "alice").syncRevision, 0);
});

test("sync wins even when the original send times out after confirmation", () => {
  const state = new Conversations(), saved = { ...message("same-id", "Delivered"), revision: 1 };
  const pending = { ...saved, pending: true };
  state.merge("me", "alice", [pending]);
  const conversation = state.get("me", "alice");
  state.confirmed("me", "alice", [saved]);
  assert.equal(state.failed("me", "alice", pending, conversation.draftRevision), false);
  assert.deepEqual(conversation.messages, [saved]);
  assert.equal(conversation.draft, "");
  assert.equal(conversation.syncRevision, saved.revision);
});

test("old changes refresh quotes without skipping earlier history or advancing sync on local actions", () => {
  const state = new Conversations();
  const old = { ...message("001", "Before"), revision: 1 };
  const initial = Array.from({ length: 50 }, (_, i): Message => ({
    ...message(String(i + 51).padStart(3, "0")), revision: i + 51, sync_revision: 120,
  }));
  initial[0].reply_to = old.id;
  initial[0].reply = previewOf(old);
  state.confirmed("me", "alice", initial, true);
  const thread = state.get("me", "alice");
  assert.equal(thread.syncRevision, 120);
  const edited = { ...old, revision: 121, body: "After", edited_at: "now" };
  state.confirmed("me", "alice", [edited]);
  assert.equal(thread.oldestPageRow?.id, "051");
  assert.equal(state.visible("me", "alice").length, 50);
  assert.equal(state.visible("me", "alice")[0].reply?.body, "After");
  state.merge("me", "alice", [{ ...edited, revision: 125, body: "Message deleted", deleted_at: "now" }]);
  assert.equal(thread.syncRevision, 121);
  // Delayed history, a duplicate send response and a stale edit must all
  // preserve the tombstone and the current version of its quote.
  state.history("me", "alice", [old]);
  state.merge("me", "alice", [initial[0], edited]);
  const [source, reply] = state.visible("me", "alice");
  assert.equal(source.body, "Message deleted");
  assert.equal(reply.reply?.body, "Message deleted");
  assert.equal(reply.reply?.revision, 125);
  assert.equal(thread.syncRevision, 121);
});

test("reply quotes keep the newest revision when the original is outside the loaded pages", () => {
  const state = new Conversations();
  const source = { ...message("source", "🪴".repeat(161)), revision: 1 };
  const row = { ...message("reply"), revision: 2, reply_to: source.id, reply: previewOf(source) };
  assert.equal(row.reply.body, "🪴".repeat(160));
  state.merge("me", "alice", [{ ...row, reply: previewOf({ ...source, body: "Updated", revision: 3 }) }]);
  state.merge("me", "alice", [row]);
  assert.equal(state.get("me", "alice").messages[0].reply?.body, "Updated");
});

test("failed replies keep their target, restore only untouched drafts and clear on confirmation", () => {
  const state = new Conversations();
  const row = { ...message("reply"), reply_to: "original" };
  const thread = state.get("me", "alice");
  state.failed("me", "alice", row, thread.draftRevision);
  assert.equal(thread.replyId, row.reply_to);
  assert.equal(thread.restoredDraftId, row.id);
  assert.equal(state.get("me", "bob").replyId, undefined);
  state.merge("me", "alice", [{ ...row, revision: 2 }]);
  assert.equal(thread.replyId, undefined);
  assert.equal(thread.draft, "");
  const cleared = thread.draftRevision;
  state.reply("me", "alice", "new-target");
  state.failed("me", "alice", { ...row, id: "another" }, cleared);
  assert.equal(thread.replyId, "new-target");
  assert.equal(thread.draft, "");
});

test("late sync clears only an untouched draft restored by failure", () => {
  for (const edited of [false, true]) {
    const state = new Conversations(), saved = message("same-id", "Delivered");
    const conversation = state.get("me", "alice");
    state.merge("me", "alice", [{ ...saved, pending: true }]);
    assert.equal(state.failed("me", "alice", saved, conversation.draftRevision), true);
    assert.equal(conversation.draft, saved.body);
    if (edited) state.draft("me", "alice", "New thought");
    state.confirmed("me", "alice", [saved]);
    assert.deepEqual(conversation.messages, [saved]);
    assert.equal(conversation.draft, edited ? "New thought" : "");
  }
});
