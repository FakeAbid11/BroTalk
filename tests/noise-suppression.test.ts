import { test, type TestContext } from "node:test";
import assert from "node:assert/strict";
import { createBrowserNoisePipeline } from "../apps/windows/src/noise-suppression-browser.ts";

function deferred() {
  let resolve!: () => void;
  const promise = new Promise<void>((done) => { resolve = done; });
  return { promise, resolve };
}
function track() {
  let ended = false;
  return { enabled: true, get readyState() { return ended ? "ended" : "live"; }, stop() { ended = true; } } as MediaStreamTrack;
}
function browser(t: TestContext, options: { module?: Promise<void>; resume?: Promise<void>; readyOnResume?: boolean } = {}) {
  const output = track(), nodes: Node[] = [], contexts: Context[] = [];
  const resumed = deferred();
  const messages: Array<{ type: string; id?: number; enabled?: boolean; muted?: boolean }> = [];
  let respond = true;
  class Context {
    sampleRate = 48000;
    state = "suspended";
    closed = 0;
    onstatechange: (() => void) | null = null;
    audioWorklet = { addModule: () => options.module || Promise.resolve() };
    constructor() { contexts.push(this); }
    createMediaStreamDestination() { return { stream: { getAudioTracks: () => [output], getTracks: () => [output] } }; }
    createMediaStreamSource() { return { connect() {}, disconnect() {} }; }
    async resume() {
      resumed.resolve(); await options.resume;
      if (this.state !== "closed") {
        this.state = "running";
        if (options.readyOnResume) for (const node of nodes) node.port.onmessage?.({ data: { type: "ready" } });
      }
    }
    async close() { this.closed++; this.state = "closed"; }
  }
  class Node {
    onprocessorerror: (() => void) | null = null;
    port = {
      onmessage: null as ((event: { data: { type: string; id?: number } }) => void) | null,
      postMessage: (data: typeof messages[number]) => {
        messages.push(data);
        if (respond && data.type !== "destroy") queueMicrotask(() => this.port.onmessage?.({ data: { type: "configured", id: data.id } }));
      },
      close() {},
    };
    constructor() {
      nodes.push(this);
      if (!options.readyOnResume) queueMicrotask(() => this.port.onmessage?.({ data: { type: "ready" } }));
    }
    connect() {}
    disconnect() {}
  }
  for (const [key, value] of Object.entries({ AudioContext: Context, AudioWorkletNode: Node, MediaStream: class {} })) {
    const original = Object.getOwnPropertyDescriptor(globalThis, key);
    Object.defineProperty(globalThis, key, { configurable: true, value });
    t.after(() => { if (original) Object.defineProperty(globalThis, key, original); else Reflect.deleteProperty(globalThis, key); });
  }
  return { output, nodes, contexts, messages, resumed, unresponsive() { respond = false; } };
}

test("abort during worklet loading closes the context without waiting for a late module", { timeout: 3000 }, async (t) => {
  const loading = deferred(), fake = browser(t, { module: loading.promise }), raw = track();
  const controller = new AbortController();
  const starting = createBrowserNoisePipeline(raw, true, controller.signal, () => assert.fail("startup abort is not a runtime failure"), "test-worklet.js");
  controller.abort();
  assert.equal(await starting, undefined);
  assert.equal(fake.contexts[0].closed, 1);
  assert.equal(raw.readyState, "live", "the call retains ownership of raw capture");
  loading.resolve();
  await loading.promise;
  assert.equal(fake.nodes.length, 0);
});

test("worklet command acknowledgments fence mute resets and a command timeout releases resources", async (t) => {
  t.mock.timers.enable({ apis: ["setTimeout"] });
  const fake = browser(t), raw = track(), controller = new AbortController();
  let failures = 0;
  const pipeline = await createBrowserNoisePipeline(raw, true, controller.signal, () => { failures++; }, "test-worklet.js");
  assert.ok(pipeline);
  assert.equal(fake.output.enabled, false, "startup output is closed before adoption");
  await pipeline.setMuted(false);
  await pipeline.setMuted(true);
  await pipeline.setEnabled(false);
  assert.deepEqual(fake.messages.slice(0, 3).map(({ type, muted, enabled }) => ({ type, muted, enabled })), [
    { type: "muted", muted: false, enabled: undefined },
    { type: "muted", muted: true, enabled: undefined },
    { type: "enabled", muted: undefined, enabled: false },
  ]);
  fake.unresponsive();
  const changing = pipeline.setEnabled(true);
  const rejected = assert.rejects(changing, /did not respond/);
  t.mock.timers.tick(3000);
  await rejected;
  assert.equal(failures, 1);
  assert.equal(fake.output.readyState, "ended");
  assert.equal(fake.contexts[0].closed, 1);
  assert.equal(raw.readyState, "live");
  controller.abort();
  pipeline.stop();
  assert.equal(fake.contexts[0].closed, 1, "shutdown is idempotent");
});

test("abort while resuming closes the already created processed output", { timeout: 3000 }, async (t) => {
  const resuming = deferred(), fake = browser(t, { resume: resuming.promise }), controller = new AbortController();
  const starting = createBrowserNoisePipeline(track(), true, controller.signal, () => assert.fail("startup abort is not a runtime failure"), "test-worklet.js");
  await fake.resumed.promise;
  controller.abort();
  assert.equal(await starting, undefined);
  assert.equal(fake.nodes.length, 1);
  assert.equal(fake.contexts[0].closed, 1);
  assert.equal(fake.output.readyState, "ended", "the gated output is released if resume is interrupted");
  assert.equal(fake.contexts[0].closed, 1);
  resuming.resolve();
});

test("startup resumes a suspended context before waiting for the worklet constructor", { timeout: 3000 }, async (t) => {
  const fake = browser(t, { readyOnResume: true }), controller = new AbortController();
  const pipeline = await createBrowserNoisePipeline(track(), true, controller.signal, () => assert.fail("startup must succeed"), "test-worklet.js");
  assert.ok(pipeline);
  assert.equal(fake.contexts[0].state, "running");
  assert.equal(fake.output.enabled, false);
  pipeline.stop();
  assert.equal(fake.output.readyState, "ended");
});
