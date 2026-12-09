import { after, test } from "node:test";
import assert from "node:assert/strict";
import { api, authenticate, bindSessionApi, currentSession, logout, sessionRevision, setSession, SessionChangedError } from "../apps/windows/src/api.ts";
import { endCallRemotely, newerCall, reconcileCalls } from "../apps/windows/src/call-lifecycle.ts";
import type { Call, Session } from "../packages/contracts/index.ts";

const originals = ["sessionStorage", "window"].map((key) => [key, Object.getOwnPropertyDescriptor(globalThis, key)] as const);
const storage = new Map<string, string>();
Object.defineProperty(globalThis, "sessionStorage", { configurable: true, value: {
  getItem: (key: string) => storage.get(key) || null,
  setItem: (key: string, value: string) => storage.set(key, value),
} });
Object.defineProperty(globalThis, "window", { configurable: true, value: new EventTarget() });
after(async () => {
  await setSession(null);
  for (const [key, descriptor] of originals) {
    if (descriptor) Object.defineProperty(globalThis, key, descriptor);
    else Reflect.deleteProperty(globalThis, key);
  }
});
const session = (id: string, expired = false): Session => ({ user: { id }, access_token: `${id}-access`,
  refresh_token: `${id}-refresh`, expires_at: expired ? 1 : Math.floor(Date.now() / 1000) + 3600 });
function deferred<T>() {
  let resolve!: (value: T) => void;
  const promise = new Promise<T>((done) => { resolve = done; });
  return { resolve, promise };
}

test("delayed refresh cannot replace a newly signed-in account", async (t) => {
  await setSession(session("old", true));
  const response = deferred<Response>(), entered = deferred<void>();
  t.mock.method(globalThis, "fetch", async () => { entered.resolve(); return response.promise; });
  const request = api("snapshot");
  const rejected = assert.rejects(request, SessionChangedError);
  await entered.promise;
  await setSession(session("new"));
  response.resolve(Response.json({ session: session("old") }));
  await rejected;
  assert.equal(currentSession()?.user.id, "new");
  assert.equal(JSON.parse(storage.get("brotalk.session")!).user.id, "new");
});

test("late unauthorized response cannot log out a newer account", async (t) => {
  await setSession(session("old"));
  const response = deferred<Response>(), entered = deferred<void>();
  t.mock.method(globalThis, "fetch", async () => { entered.resolve(); return response.promise; });
  const rejected = assert.rejects(api("snapshot"), SessionChangedError);
  await entered.promise;
  await setSession(session("new"));
  response.resolve(Response.json({ error: "Expired" }, { status: 401 }));
  await rejected;
  assert.equal(currentSession()?.user.id, "new");
});

test("a call-owned request never sends credentials from the next session", async (t) => {
  await setSession(session("old"));
  const request = bindSessionApi();
  await setSession(session("new"));
  const network = t.mock.method(globalThis, "fetch", async () => Response.json({}));
  await assert.rejects(request("call_end", { id: "old-call" }), SessionChangedError);
  assert.equal(network.mock.callCount(), 0);
});

test("offline logout invalidates memory and UI before its network response", async (t) => {
  await setSession(session("old"));
  const network = deferred<Response>();
  t.mock.method(globalThis, "fetch", () => network.promise);
  let cleared = false;
  window.addEventListener("brotalk-session-expired", () => { cleared = true; }, { once: true });
  const previous = sessionRevision(), loggingOut = logout();
  assert.equal(currentSession(), null);
  assert.equal(cleared, true);
  assert.ok(sessionRevision() > previous);
  await loggingOut;
  assert.equal(storage.get("brotalk.session"), "null");
  network.resolve(Response.json({}));
});

test("logout ends only captured owned identities with old credentials before revoking the old session", async (t) => {
  await setSession(session("old"));
  const ending = deferred<Response>(), revoked = deferred<void>();
  const requests: Array<{ action: string; id?: string; token: string | null }> = [];
  const confirmed: string[] = [];
  t.mock.method(globalThis, "fetch", async (_url: unknown, init?: RequestInit) => {
    const { action, body } = JSON.parse(init!.body as string);
    requests.push({ action, id: body.id, token: new Headers(init!.headers).get("Authorization") });
    if (action === "call_end") return ending.promise;
    revoked.resolve();
    return Response.json({});
  });
  const loggingOut = logout({ actor: "old", callIds: ["owned-call"], onEnded: (id) => confirmed.push(id) });
  assert.equal(currentSession(), null);
  await loggingOut;
  assert.deepEqual(requests.map((item) => item.action), ["call_end"]);
  await setSession(session("new"));
  ending.resolve(Response.json({ status: "ended" }));
  await revoked.promise;
  assert.deepEqual(confirmed, ["owned-call"]);
  assert.deepEqual(requests, [
    { action: "call_end", id: "owned-call", token: "Bearer old-access" },
    { action: "logout", id: undefined, token: "Bearer old-access" },
  ]);
  assert.equal(currentSession()?.user.id, "new");
});

test("logout ignores cleanup identities from another account", async (t) => {
  await setSession(session("old"));
  const actions: string[] = [];
  t.mock.method(globalThis, "fetch", async (_url: unknown, init?: RequestInit) => {
    actions.push(JSON.parse(init!.body as string).action);
    return Response.json({});
  });
  await logout({ actor: "other", callIds: ["unrelated-call"], onEnded: () => assert.fail("Foreign marker must not be cleared") });
  assert.deepEqual(actions, ["logout"]);
});

test("delayed start and accept responses after logout cannot restore call ownership through the old session", async (t) => {
  for (const action of ["call_start", "call_accept"]) {
    await setSession(session("old"));
    const response = deferred<Response>(), entered = deferred<void>();
    const fetch = t.mock.method(globalThis, "fetch", async (_url: unknown, init?: RequestInit) => {
      const request = JSON.parse(init!.body as string);
      if (request.action === action) { entered.resolve(); return response.promise; }
      return Response.json({});
    });
    const rejected = assert.rejects(api(action, { id: "owned-call" }), SessionChangedError);
    await entered.promise;
    await logout();
    await setSession(session("new"));
    response.resolve(Response.json({ id: "owned-call", status: "active" }));
    await rejected;
    assert.equal(currentSession()?.user.id, "new");
    fetch.mock.restore();
  }
});

test("a stale authentication response cannot replace a newer login", async (t) => {
  await setSession(null);
  const first = deferred<Response>(), entered = deferred<void>();
  let count = 0;
  t.mock.method(globalThis, "fetch", async () => {
    if (++count === 1) { entered.resolve(); return first.promise; }
    return Response.json({ session: session("new") });
  });
  const rejected = assert.rejects(authenticate("login", { username: "old" }), SessionChangedError);
  await entered.promise;
  await authenticate("login", { username: "new" });
  first.resolve(Response.json({ session: session("old") }));
  await rejected;
  assert.equal(currentSession()?.user.id, "new");
});

test("remote end cleanup is bounded to three attempts while retaining the original call id", async (t) => {
  t.mock.timers.enable({ apis: ["setTimeout"] });
  const attempts: string[] = [];
  const request = (async (_action: string, body: Record<string, unknown>) => {
    attempts.push(String(body.id));
    throw new Error("Offline");
  }) as typeof api;
  const ending = endCallRemotely("ended-call", "call_end", request);
  for (let index = 0; index < 12; index++) { await Promise.resolve(); t.mock.timers.tick(1000); }
  await ending;
  assert.deepEqual(attempts, ["ended-call", "ended-call", "ended-call"]);
});

test("late call creation and heartbeat responses cannot regress accepted or ended calls", () => {
  const ringing: Call = { id: "call", caller: "me", callee: "peer", kind: "voice", transport: "direct", status: "ringing",
    created_at: "2026-12-10T00:00:00Z", updated_at: "2026-12-10T00:00:00Z" };
  const active: Call = { ...ringing, status: "active" }, ended: Call = { ...active, status: "ended" };
  assert.equal(newerCall(active, ringing).status, "active");
  assert.equal(newerCall(ended, active).status, "ended");
  assert.equal(newerCall(active, ended).status, "ended");
  assert.deepEqual(reconcileCalls([active], []), [active], "snapshot begun before creation must not hide the live call");
  assert.deepEqual(reconcileCalls([active], [ended]), [ended], "later terminal snapshot still ends the preserved call");
  assert.deepEqual(reconcileCalls([ended], [ringing]), [ended], "delayed creation cannot revive terminal state");
});
