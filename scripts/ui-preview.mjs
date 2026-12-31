// CI-only fixtures exercise the real built interface. They never reach a service
// or device and are not imported by the application bundle.
import assert from "node:assert/strict";
import { createServer } from "node:http";
import { mkdir, readFile, stat, writeFile } from "node:fs/promises";
import { resolve, extname, sep } from "node:path";
import { pathToFileURL } from "node:url";

assert.equal(process.env.CI, "true", "UI previews run in CI, not on the development laptop");
assert.ok(process.env.UI_PLAYWRIGHT_ROOT, "Temporary Playwright installation is required");
const { chromium } = await import(pathToFileURL(resolve(process.env.UI_PLAYWRIGHT_ROOT, "node_modules/playwright/index.mjs")));
const root = resolve("dist");
const { app: { security: { csp } } } = JSON.parse(await readFile("apps/windows/src-tauri/tauri.conf.json", "utf8"));
const output = resolve(process.env.UI_PREVIEW_OUTPUT || "ui-previews");
await mkdir(output, { recursive: true });
const server = createServer(async (request, response) => {
  try {
    const pathname = decodeURIComponent(new URL(request.url, "http://localhost").pathname);
    const file = resolve(root, `.${pathname === "/" ? "/index.html" : pathname}`);
    if (!file.startsWith(`${root}${sep}`) || !(await stat(file)).isFile()) {
      response.writeHead(404).end();
      return;
    }
    response.setHeader("Content-Type", ({ ".html": "text/html", ".js": "text/javascript", ".css": "text/css", ".svg": "image/svg+xml", ".png": "image/png", ".wasm": "application/wasm" })[extname(file)] || "application/octet-stream");
    response.setHeader("Content-Security-Policy", csp);
    response.end(await readFile(file));
  } catch { response.writeHead(404).end(); }
});
await new Promise((done) => server.listen(0, "127.0.0.1", done));
const origin = `http://127.0.0.1:${server.address().port}`;
const browser = await chromium.launch({ args: ["--autoplay-policy=no-user-gesture-required", "--disable-background-networking"] }).catch(async (error) => {
  await new Promise((done) => server.close(done));
  throw error;
});
const checks = [];
const problems = [];
const noiseMeasurements = [];
const browserDiagnostics = [];

const me = "f4bc53a4-2dc8-49a2-ae1d-c88a490a44e0";
const friend = "599d8f58-2791-44a9-9965-15a8c64eab48";
const otherFriend = "07e785a9-e965-4995-9f00-d99b2d118b90";
const requester = "5ca4fa22-2896-4258-81fc-bcda86654f09";
const blocked = "80000000-0000-0000-0000-000000000001";
const now = new Date();
const profile = (id, username, online = true) => ({ id, username, disabled: false, last_seen: online ? now.toISOString() : null, typing_peer: null, typing_at: null });
const people = [profile(me, "Arif"), profile(friend, "Nadia"), profile(otherFriend, "Rafi", false), profile(requester, "Samira")];
const session = {
  access_token: `${Buffer.from('{"alg":"HS256","typ":"JWT"}').toString("base64url")}.${Buffer.from(JSON.stringify({ sub: me, exp: Math.floor(Date.now() / 1000) + 86400 })).toString("base64url")}.fixture-only`,
  refresh_token: "fixture-only", expires_at: Math.floor(Date.now() / 1000) + 86400, user: { id: me },
};
const messages = [
  { sender: friend, body: "Are you free for a call after dinner?" },
  { sender: me, body: "Yes, I’ll be ready around eight." },
  { sender: friend, body: "Great. I can share the photos from our trip." },
  { sender: me, body: "Sounds good. See you then." },
].map((message, i) => ({ ...message, id: `10000000-0000-0000-0000-${String(i + 1).padStart(12, "0")}`, recipient: message.sender === me ? friend : me, created_at: new Date(now.getTime() - (4 - i) * 90000).toISOString() }));
// The browser fixture uses Asia/Dhaka. Exercise midnight, the exact five-minute
// boundary and sender changes without depending on when the workflow runs.
const groupedMessages = [
  [friend, "23:58", "I sent the travel photos"],
  [friend, "23:59", "Did you see the last one?"],
  [friend, "00:01", "The light was perfect"],
  [friend, "00:06", "Free for a call?"],
  [me, "00:07", "Yes, give me a minute"],
  [me, "00:08", "I’ll grab my headphones"],
].map(([sender, time, body], index) => ({
  id: `60000000-0000-0000-0000-${String(index + 1).padStart(12, "0")}`,
  sender, recipient: sender === me ? friend : me, body,
  created_at: new Date(`2026-12-${index < 2 ? 20 : 21}T${time}:00+06:00`).toISOString(),
}));
const call = { id: "20000000-0000-0000-0000-000000000001", caller: me, callee: friend, kind: "video", status: "active", transport: "direct", created_at: now.toISOString(), updated_at: now.toISOString() };
const order = (a, b) => Date.parse(a.created_at) - Date.parse(b.created_at) || a.id.localeCompare(b.id);
const history = (peer, count, prefix = "History", start = 1) => Array.from({ length: count }, (_, index) => ({
  id: `30000000-0000-0000-0000-${String(start + index).padStart(12, "0")}`,
  sender: peer, recipient: me, body: `${prefix} ${start + index}`,
  // Equal timestamps deliberately bisect the 50-message page boundary.
  created_at: new Date(now.getTime() - 3600000 + Math.floor((start + index) / 20) * 1000).toISOString(),
}));

async function openFixture(viewport, mode = "friends", initialTheme) {
  const context = await browser.newContext({ viewport, deviceScaleFactor: 1, reducedMotion: "reduce", locale: "en-US", timezoneId: "Asia/Dhaka", serviceWorkers: "block" });
  const page = await context.newPage();
  page.on("pageerror", (error) => problems.push(`Browser error: ${error.name}`));
  page.on("console", (message) => {
    if (["error", "warning"].includes(message.type())) browserDiagnostics.push({ mode, type: message.type(), text: message.text() });
  });
  page.on("requestfailed", (request) => {
    if (/noise|rnnoise/i.test(request.url())) browserDiagnostics.push({ mode, type: "requestfailed", text: `${request.url()} ${request.failure()?.errorText || ""}` });
  });
  const snapshot = {
    me: { ...people[0], owner: true }, people, blocks: [blocked], blocked_profiles: [{ id: blocked, username: "Mira" }],
    unread: { [friend]: 2 }, calls: mode === "call-unowned" ? [{ ...call }] : mode.startsWith("incoming") ? [{ ...call, caller: friend, callee: me, status: "ringing", created_at: new Date().toISOString() }] : [],
    friends: mode === "empty" ? [] : [
      { id: "friendship-1", requester: me, recipient: friend, status: "accepted" },
      { id: "friendship-2", requester: otherFriend, recipient: me, status: "accepted" },
      { id: "friendship-3", requester, recipient: me, status: "pending" },
    ],
  };
  const fixture = {
    snapshot, requests: [], replies: [], held: [],
    threads: new Map([[friend, mode === "history" ? history(friend, 75) : structuredClone(messages)], [otherFriend, [{
      id: "40000000-0000-0000-0000-000000000001", sender: otherFriend, recipient: me,
      body: "Rafi’s private conversation", created_at: now.toISOString(),
    }]]]),
    failures: new Map(),
    defer(action, matches = () => true) {
      let enter, release, finish;
      const started = new Promise((resolve) => { enter = resolve; });
      const response = new Promise((resolve) => { release = resolve; });
      const completed = new Promise((resolve) => { finish = resolve; });
      const gate = { action, matches, enter, response, finish, claimed: false };
      this.held.push(gate);
      return { started, completed, release: (data, status = 200) => release({ data, status }) };
    },
  };
  if (mode === "call-failure" || mode === "incoming") {
    fixture.failures.set("call_end", "Fixture call cleanup unavailable");
    fixture.failures.set("call_decline", "Fixture call cleanup unavailable");
  }
  await context.route("**/*", async (route) => {
    const request = route.request();
    const url = new URL(request.url());
    if (url.origin === origin) return route.continue();
    if (url.pathname === "/functions/v1/api" && request.method() === "POST") {
      const { action, body = {} } = request.postDataJSON();
      fixture.requests.push({ action, body });
      const fulfill = async (data, status = 200) => {
        await route.fulfill({ status, contentType: "application/json", body: JSON.stringify(data) });
        fixture.replies.push({ action, body, data, status });
      };
      const gate = fixture.held.find((item) => !item.claimed && item.action === action && item.matches(body));
      if (gate) {
        gate.claimed = true;
        gate.enter(body);
        const { data, status } = await gate.response;
        try { await fulfill(data, status); } finally { gate.finish(); }
        return;
      }
      if (fixture.failures.has(action)) return fulfill({ error: fixture.failures.get(action) }, 503);
      if (action === "missed_calls") return fulfill([
        { id: "missed-1", caller: friend, username: "Nadia", kind: "voice", created_at: now.toISOString() },
        { id: "missed-2", caller: otherFriend, username: "Rafi", kind: "video", created_at: new Date(now.getTime() - 3600000).toISOString() },
      ]);
      if (["messages", "message_sync", "send", "message_edit", "message_delete", "message_react"].includes(action)) {
        const rows = fixture.threads.get(body.peer) || [];
        let revision = Math.max(0, ...rows.map((row) => row.revision || 0));
        for (const row of rows) row.revision ??= ++revision;
        const render = (row) => {
          const quoted = rows.find((source) => source.id === row.reply_to);
          return { ...row, reply: quoted ? { id: quoted.id, sender: quoted.sender,
            body: quoted.body.slice(0, 160), deleted_at: quoted.deleted_at, revision: quoted.revision } : null };
        };
        if (action === "messages")
          return fulfill(rows.filter((item) => order(item, { created_at: body.before, id: body.before_id }) < 0)
            .sort(order).slice(-50).map(render));
        if (action === "message_sync") {
          if (body.after_revision === undefined)
            return fulfill([...rows].sort(order).slice(-50).map((row) => ({ ...render(row), sync_revision: revision })));
          return fulfill(rows.filter((row) => row.revision > body.after_revision)
            .sort((a, b) => a.revision - b.revision).slice(0, 50).map(render));
        }
        const existing = rows.find((item) => item.id === body.id);
        if (action === "send") {
          if (existing) return fulfill(render(existing));
          const message = { id: body.id, sender: me, recipient: body.peer, body: body.body,
            reply_to: body.reply_to, created_at: new Date().toISOString(), revision: ++revision };
          rows.push(message);
          fixture.threads.set(body.peer, rows);
          return fulfill(render(message));
        }
        if (action === "message_react" && existing && !existing.deleted_at) {
          const reactions = existing.reactions ?? [];
          const current = reactions.find((item) => item.user_id === me);
          existing.reactions = reactions.filter((item) => item.user_id !== me);
          if (current?.emoji !== body.emoji) existing.reactions.push({ user_id: me, emoji: body.emoji });
          existing.revision = ++revision;
          return fulfill(render(existing));
        }
        if (!existing || existing.sender !== me || existing.deleted_at || existing.revision !== body.revision)
          return fulfill({ error: "Message changed or unavailable" }, 400);
        existing.revision = ++revision;
        existing.body = action === "message_edit" ? body.body : "Message deleted";
        existing[action === "message_edit" ? "edited_at" : "deleted_at"] = new Date().toISOString();
        return fulfill(render(existing));
      }
      if (action === "lookup") return fulfill(people.find((person) => person.username.toLowerCase() === body.username.toLowerCase()) || null);
      if (action === "password") return fulfill({ error: "Current password incorrect" }, 400);
      if (action === "owner_invite") return fulfill({ error: "Could not create invitation. Try again." }, 503);
      if (action === "unblock") {
        snapshot.blocks = snapshot.blocks.filter((id) => id !== body.peer);
        snapshot.blocked_profiles = snapshot.blocked_profiles.filter((person) => person.id !== body.peer);
        return fulfill({});
      }
      if (action === "call_start") {
        assert.match(body.id, /^[0-9a-f-]{36}$/i, "UI persists its owned call UUID before starting");
        assert.equal((await cleanupMarkers(page)).some((marker) => marker.actor === me && marker.callId === body.id), true, "Call marker is persisted before call_start reaches the network");
        const started = { ...call, id: body.id, callee: body.peer, kind: body.kind, created_at: new Date().toISOString(), updated_at: new Date().toISOString() };
        snapshot.calls.push(started);
        // The fixture peer accepts immediately; ownership still comes from the UI.
        return fulfill(started);
      }
      if (action === "call_accept") {
        const accepted = snapshot.calls.find((item) => item.id === body.id);
        assert.ok(accepted, "Only the fixture incoming call can be accepted");
        if (mode === "incoming-competing") {
          accepted.status = "active";
          accepted.updated_at = new Date().toISOString();
          return fulfill({ error: "Call already accepted" }, 409);
        }
        assert.equal((await cleanupMarkers(page)).some((marker) => marker.actor === me && marker.callId === body.id), false, "An unconfirmed accept does not grant ownership");
        accepted.status = "active";
        accepted.updated_at = new Date().toISOString();
        return fulfill(accepted);
      }
      if (action === "call_end" || action === "call_decline") {
        const ended = snapshot.calls.find((item) => item.id === body.id);
        if (!ended) return fulfill({ error: "Call unavailable" }, 400);
        ended.status = action === "call_decline" ? "declined" : "ended";
        return fulfill(ended);
      }
      if (action === "call_media") {
        const active = snapshot.calls.find((item) => item.id === body.id && item.status === "active");
        if (!active) return fulfill({ error: "Call unavailable" }, 400);
        active[active.caller === me ? "caller_sharing" : "callee_sharing"] = body.sharing;
        return fulfill(active);
      }
      if (mode === "updates" && action === "update") return fulfill({ available: false });
      const responses = { snapshot, presence: {}, read: {}, signals: [], signal: {}, typing: {}, request: {},
        call_heartbeat: snapshot.calls[0] || { ...call, status: "ended" }, owner_users: people, owner_invites: [],
      };
      if (Object.hasOwn(responses, action)) return fulfill(responses[action]);
      problems.push(`Unexpected fixture API action: ${action}`);
    } else problems.push(`Unexpected external ${request.resourceType()} request`);
    await route.abort("blockedbyclient");
  });
  // Never connect to a realtime server. Acknowledge local subscription messages.
  await context.routeWebSocket("**/*", (socket) => {
    socket.onMessage((data) => {
      try {
        const [joinRef, ref, topic, event] = JSON.parse(String(data));
        if (event === "phx_join" || event === "heartbeat") socket.send(JSON.stringify([joinRef, ref, topic, "phx_reply", { status: "ok", response: { postgres_changes: [] } }]));
      } catch { /* No live socket or external fallback is used. */ }
    });
  });
  await context.addInitScript(({ session, signedIn, syntheticNoise, initialTheme, updates }) => {
    if (initialTheme) localStorage.setItem("brotalk.theme", initialTheme);
    if (updates) {
      // The native bridge stays inside this isolated browser fixture.
      window.isTauri = true;
      window.__finished = 0;
      window.__callbacks = [];
      window.__TAURI_EVENT_PLUGIN_INTERNALS__ = { unregisterListener() {} };
      window.__TAURI_INTERNALS__ = {
        transformCallback(fn) { return window.__callbacks.push(fn) - 1; },
        async invoke(command, args) {
          if (command === "plugin:event|listen" && args.event === "brotalk-quit") {
            window.__quit = window.__callbacks[args.handler];
            return args.handler;
          }
          if (command === "plugin:event|unlisten") return;
          if (command === "finish_quit") { window.__finished++; return; }
          if (command === "load_session") return JSON.stringify(session);
          if (command === "plugin:app|version") return "0.1.0";
          if (command === "set_background_mode") {
            window.__background = args;
            return !window.__noTray;
          }
          throw new Error("Unexpected fixture command");
        },
      };
    }
    if (signedIn) sessionStorage.setItem("brotalk.session", JSON.stringify(session));
    window.__fixtureTracks = [];
    window.__fixturePeers = [];
    const tracked = (stream) => { window.__fixtureTracks.push(...stream.getTracks()); return stream; };
    // Synthetic tracks keep layout checks independent of real permissions/devices.
    const audioContext = new AudioContext({ sampleRate: 48000 });
    window.__fixtureAudioContext = audioContext;
    let microphoneSignal = "noise";
    const signalReaders = new Set();
    window.__fixtureSetMicrophoneSignal = (signal) => {
      if (signal !== "noise" && signal !== "voice") throw new Error("Unknown synthetic microphone signal");
      microphoneSignal = signal;
      for (const reader of signalReaders) reader(signal);
    };
    window.__fixtureInputs = [
      { deviceId: "fixture-mic", kind: "audioinput", label: "Built-in microphone", groupId: "fixture" },
      { deviceId: "fixture-camera", kind: "videoinput", label: "Built-in camera", groupId: "fixture" },
    ];
    Object.defineProperty(navigator.mediaDevices, "enumerateDevices", { value: async () => [...window.__fixtureInputs] });
    Object.defineProperty(navigator.mediaDevices, "getUserMedia", { value: async (constraints) => {
      if (constraints.audio) {
        if (constraints.audio.deviceId?.exact === "busy-headset") throw new Error("Fixture headset unavailable");
        const destination = audioContext.createMediaStreamDestination();
        const input = destination.stream.getAudioTracks()[0];
        const settings = input.getSettings.bind(input);
        input.getSettings = () => ({ ...settings(), deviceId: "fixture-mic" });
        if (syntheticNoise) {
          // Both signals are generated locally; neither accesses a microphone or recording.
          const noise = audioContext.createBuffer(1, 48000, 48000);
          const samples = noise.getChannelData(0);
          let seed = 12345;
          for (let i = 0; i < samples.length; i++) {
            seed = (Math.imul(seed, 1664525) + 1013904223) >>> 0;
            samples[i] = (seed / 0x100000000 * 2 - 1) * .1;
          }
          // Pitch movement, vowel formants, and syllable envelopes distinguish voiced
          // input from stationary noise. This checks signal survival, not speech quality.
          const voice = audioContext.createBuffer(1, 96000, 48000);
          const voiced = voice.getChannelData(0);
          let phase = 0, peak = 0;
          for (let i = 0; i < voiced.length; i++) {
            const time = i / 48000;
            const pitch = 140 + 20 * Math.sin(Math.PI * time) + 8 * Math.sin(2 * Math.PI * time);
            phase += 2 * Math.PI * pitch / 48000;
            const firstFormant = 650 + 150 * Math.sin(2 * Math.PI * time);
            const secondFormant = 1250 + 250 * Math.sin(Math.PI * time);
            let sample = 0;
            for (let harmonic = 1; harmonic <= 32; harmonic++) {
              const frequency = harmonic * pitch;
              const weight = .15 / harmonic
                + Math.exp(-.5 * ((frequency - firstFormant) / 120) ** 2)
                + .6 * Math.exp(-.5 * ((frequency - secondFormant) / 180) ** 2)
                + .3 * Math.exp(-.5 * ((frequency - 2600) / 250) ** 2);
              sample += weight * Math.sin(harmonic * phase);
            }
            const envelope = .3 + .7 * Math.sin(2 * Math.PI * time) ** 2;
            voiced[i] = sample * envelope;
            peak = Math.max(peak, Math.abs(voiced[i]));
          }
          for (let i = 0; i < voiced.length; i++) voiced[i] *= .3 / peak;
          let source;
          const playSignal = (signal) => {
            if (source) { source.stop(); source.disconnect(); }
            source = audioContext.createBufferSource();
            source.buffer = signal === "voice" ? voice : noise;
            source.loop = true;
            source.connect(destination);
            source.start();
          };
          signalReaders.add(playSignal);
          playSignal(microphoneSignal);
          const track = destination.stream.getAudioTracks()[0];
          const stop = track.stop.bind(track);
          track.stop = () => { signalReaders.delete(playSignal); source.stop(); source.disconnect(); stop(); };
          await audioContext.resume();
        }
        return tracked(destination.stream);
      }
      const canvas = document.createElement("canvas");
      canvas.width = 640; canvas.height = 360;
      const paint = () => {
        const draw = canvas.getContext("2d");
        draw.fillStyle = "#343740"; draw.fillRect(0, 0, 640, 360);
        draw.fillStyle = "#e6e7eb"; draw.font = "500 64px sans-serif";
        draw.textAlign = "center"; draw.fillText("AR", 320, 200);
      };
      paint();
      const stream = canvas.captureStream(1);
      setTimeout(paint, 50);
      return tracked(stream);
    } });
    // Only synthetic canvases are available to the picker. The second source
    // has no audio so stale audio on the previous sender is detectable.
    window.__fixtureDisplays = [];
    Object.defineProperty(navigator.mediaDevices, "getDisplayMedia", { value: async () => {
      const choice = window.__fixtureDisplayChoice;
      window.__fixtureDisplayChoice = undefined;
      if (choice === "cancel") throw new DOMException("Picker cancelled", "NotAllowedError");
      if (choice === "unavailable") throw new DOMException("Window is unavailable", "NotReadableError");
      if (!["monitor", "window", "sender-failure"].includes(choice)) throw new Error("Unexpected display request");
      const canvas = document.createElement("canvas");
      canvas.width = 320; canvas.height = 180;
      const draw = canvas.getContext("2d");
      draw.fillStyle = choice === "monitor" ? "#343740" : "#536b80";
      draw.fillRect(0, 0, canvas.width, canvas.height);
      const stream = canvas.captureStream(1);
      if (choice === "sender-failure") window.__fixtureRejectedDisplay = stream.getVideoTracks()[0];
      if (choice === "monitor") stream.addTrack(audioContext.createMediaStreamDestination().stream.getAudioTracks()[0]);
      window.__fixtureDisplays.push(stream);
      return tracked(stream);
    } });
    // Prevent STUN/ICE or media network traffic in addition to HTTP isolation.
    window.RTCPeerConnection = class FixturePeer {
      constructor() { window.__fixturePeers.push(this); }
      connectionState = "new";
      signalingState = "stable";
      transceivers = [];
      addTransceiver(trackOrKind) {
        const sender = {
          track: typeof trackOrKind === "string" ? null : trackOrKind,
          async replaceTrack(track) {
            if (track && track === window.__fixtureRejectedDisplay) throw new Error("Failed to attach video");
            this.track = track;
          },
          getParameters() { return { encodings: [{}] }; },
          async setParameters() {},
          setStreams() {},
        };
        const transceiver = { sender, receiver: { track: { kind: typeof trackOrKind === "string" ? trackOrKind : trackOrKind.kind } }, direction: "sendrecv" };
        this.transceivers.push(transceiver);
        return transceiver;
      }
      getTransceivers() { return this.transceivers; }
      async getStats() {
        return new Map([
          ["transport", { type: "transport", selectedCandidatePairId: "selected" }],
          ["selected", { type: "candidate-pair", currentRoundTripTime: .042 }],
          ["other", { type: "candidate-pair", state: "succeeded", nominated: true, currentRoundTripTime: 1 }],
        ]);
      }
      async createOffer() { return { type: "offer", sdp: "fixture-only" }; }
      async setLocalDescription() {
        this.signalingState = "have-local-offer";
        setTimeout(() => {
          if (this.connectionState === "closed") return;
          this.connectionState = "connected";
          this.onconnectionstatechange?.();
        }, 100);
      }
      close() { this.connectionState = "closed"; }
    };
  }, { session, signedIn: mode !== "auth", syntheticNoise: mode === "noise", initialTheme, updates: mode === "updates" });
  await page.goto(origin, { waitUntil: "networkidle" });
  await page.locator(mode === "auth" ? ".auth-card" : ".app-shell").waitFor();
  return { context, page, fixture };
}

async function inViewport(locator, label) {
  await locator.waitFor({ state: "visible" });
  const box = await locator.boundingBox();
  const viewport = locator.page().viewportSize();
  assert.ok(box && box.width > 0 && box.height > 0 && box.x >= -1 && box.y >= -1 && box.x + box.width <= viewport.width + 1 && box.y + box.height <= viewport.height + 1, `${label} must be fully visible`);
}
async function capture(page, name) {
  await page.evaluate(() => document.fonts.ready);
  const overflow = await page.evaluate(() => document.documentElement.scrollWidth > innerWidth + 1);
  await page.screenshot({ path: resolve(output, `${name}.png`), fullPage: true, animations: "disabled" });
  assert.equal(overflow, false, `${name} must not overflow horizontally`);
  checks.push(name);
}
async function checkInputContrast(page) {
  const ratios = await page.evaluate(() => {
    function luminance(css) {
      const channels = css.match(/[\d.]+/g).slice(0, 3).map(Number).map(value => {
        const n = value / 255;
        return n <= .04045 ? n / 12.92 : ((n + .055) / 1.055) ** 2.4;
      });
      return .2126 * channels[0] + .7152 * channels[1] + .0722 * channels[2];
    }
    function contrast(a, b) {
      const x = luminance(a), y = luminance(b);
      return (Math.max(x, y) + .05) / (Math.min(x, y) + .05);
    }
    const field = getComputedStyle(document.querySelector('input[name="current"]'));
    const panel = getComputedStyle(document.querySelector("dialog")).backgroundColor;
    return {
      outside: contrast(field.borderTopColor, panel),
      inside: contrast(field.borderTopColor, field.backgroundColor),
      text: contrast(field.color, field.backgroundColor),
    };
  });
  assert.ok(ratios.outside >= 3 && ratios.inside >= 3 && ratios.text >= 4.5,
    `Password field contrast: ${JSON.stringify(ratios)}`);
}
async function switchTheme(page, name) {
  const radio = page.getByRole("radio", { name, exact: true });
  await radio.check();
  await page.waitForFunction((theme) => document.documentElement.dataset.theme === theme &&
    localStorage.getItem("brotalk.theme") === theme, name.toLowerCase());
  assert.equal(await radio.isChecked(), true);
  assert.equal(await page.locator("main").evaluate(node => getComputedStyle(node).backgroundColor),
    name === "Onyx" ? "rgb(11, 11, 15)" : "rgb(43, 45, 51)");
}
async function keyboardFocus(page, selector) {
  const locator = page.locator(selector);
  await locator.focus();
  await page.keyboard.press("Tab");
  await page.keyboard.press("Shift+Tab");
  assert.equal(await locator.evaluate((element) => document.activeElement === element), true, `${selector} must be keyboard focusable`);
}
async function eventually(check, label, timeout = 10000) {
  const deadline = Date.now() + timeout;
  while (!check()) {
    assert.ok(Date.now() < deadline, label);
    await new Promise((resolve) => setTimeout(resolve, 25));
  }
}
async function rendered(page) {
  await page.evaluate(() => new Promise((resolve) => requestAnimationFrame(() => requestAnimationFrame(resolve))));
}
async function checkScreenChange(page, name) {
  const share = page.getByRole("button", { name: "Share screen", exact: true });
  const change = page.getByRole("button", { name: "Change screen", exact: true });
  const stop = page.getByRole("button", { name: "Stop sharing", exact: true });
  const choose = async (button, choice) => {
    await page.evaluate((source) => { window.__fixtureDisplayChoice = source; }, choice);
    await button.click();
    await page.waitForFunction(() => window.__fixtureDisplayChoice === undefined);
    await rendered(page);
  };
  const outgoing = () => page.evaluate(() => {
    const [, , video, audio] = window.__fixturePeers.at(-1).getTransceivers();
    const displays = window.__fixtureDisplays;
    return {
      video: displays.findIndex((stream) => stream.getVideoTracks()[0] === video.sender.track),
      audio: displays.findIndex((stream) => stream.getAudioTracks().includes(audio.sender.track)),
      live: displays.map((stream) => stream.getTracks().filter((track) => track.readyState === "live").length),
    };
  });
  await page.evaluate(() => { window.__fixtureDisplays = []; });
  assert.equal(await change.isVisible(), false, "Change screen is only available during a share");
  await choose(share, "monitor");
  await inViewport(change, "Change screen");
  await inViewport(stop, "Stop sharing");
  await inViewport(page.getByRole("button", { name: "End call", exact: true }), "End call during screen sharing");
  assert.deepEqual(await outgoing(), { video: 0, audio: 0, live: [2] }, "Monitor shares both video and audio");
  await capture(page, name);
  const alert = page.locator(".game-overlay").getByRole("alert");
  const overlay = await page.locator(".game-overlay").isVisible();
  if (overlay) {
    await choose(change, "unavailable");
    await inViewport(alert, "Failed screen change with the previous screen live");
    assert.equal(await alert.innerText(), "Change failed. Still sharing the previous screen.");
    assert.deepEqual(await outgoing(), { video: 0, audio: 0, live: [2] });
    await inViewport(stop, "Stop remains accessible after a picker error");
    await capture(page, "game-overlay-change-failed");
  }
  await choose(change, "window");
  assert.equal(await alert.isVisible(), false, "Retry clears the failed screen change");
  const windowOnly = { video: 1, audio: -1, live: [0, 1] };
  assert.deepEqual(await outgoing(), windowOnly, "Switching to a window releases the monitor and its audio");
  await choose(change, "cancel");
  assert.equal(await alert.isVisible(), false, "Cancelling the picker is quiet");
  assert.deepEqual(await outgoing(), windowOnly, "Cancelling keeps the window share live");
  await stop.click();
  await share.waitFor();
  assert.deepEqual(await outgoing(), { video: -1, audio: -1, live: [0, 0] }, "Stop releases all display tracks");
  assert.equal(await change.isVisible(), false, "Change screen disappears when sharing ends");
  if (overlay) {
    await choose(share, "monitor");
    await choose(change, "sender-failure");
    await inViewport(alert, "Failed screen change after capture stopped");
    assert.equal(await alert.innerText(), "Change failed. Screen sharing stopped.");
    assert.deepEqual(await outgoing(), { video: -1, audio: -1, live: [0, 0, 0, 0] });
    await inViewport(share, "Share screen remains accessible after a failed handoff");
    await capture(page, "game-overlay-share-stopped");
    await choose(share, "monitor");
    await stop.waitFor();
    assert.equal(await alert.isVisible(), false, "Starting a fresh share clears the failure");
    await choose(change, "unavailable");
    await alert.waitFor();
    await stop.click();
    await share.waitFor();
    assert.equal(await alert.isVisible(), false, "Stopping clears the failed screen change");
  }
}
async function nativeDialogFocus(page, title) {
  const dialog = page.getByRole("dialog", { name: title, exact: true });
  await dialog.waitFor();
  assert.equal(await dialog.evaluate((element) => element instanceof HTMLDialogElement && element.open && element.matches(":modal")), true, `${title} uses the native modal top layer`);
  await dialog.getByRole("button", { name: "Close", exact: true }).focus();
  await page.locator(".rail button").first().evaluate((element) => element.focus());
  assert.equal(await dialog.evaluate((element) => element.contains(document.activeElement)), true, `${title} makes background controls inert`);
  const assertTabFocus = async (key) => {
    await page.keyboard.press(key);
    // Chromium can hand one Tab stop to browser chrome at the native dialog
    // boundary. The document reports body there; background controls stay inert.
    if (await page.evaluate(() => document.activeElement === document.body)) await page.keyboard.press(key);
    const focus = await dialog.evaluate((element) => ({
      contained: element.contains(document.activeElement),
      active: document.activeElement?.outerHTML.slice(0, 240),
    }));
    assert.equal(focus.contained, true, `${title} contains ${key} focus: ${focus.active}`);
  };
  const stops = await dialog.locator("button, input, select, textarea, a[href]").count();
  for (let index = 0; index < stops + 2; index++) {
    await assertTabFocus("Tab");
  }
  await assertTabFocus("Shift+Tab");
  return dialog;
}
async function escapeAndRestore(page, title, opener) {
  await page.keyboard.press("Escape");
  await page.getByRole("dialog", { name: title, exact: true }).waitFor({ state: "hidden" });
  assert.equal(await opener.evaluate((element) => element === document.activeElement), true, `${title} restores focus to its opener`);
}
async function friendConversation(page, name) {
  await page.locator(".conversation").filter({ hasText: name }).click();
  await page.getByRole("textbox", { name: `Message ${name}`, exact: true }).waitFor();
}
async function cleanupMarkers(page) {
  return page.evaluate(() => {
    const saved = JSON.parse(localStorage.getItem("brotalk.call-cleanup") || "null");
    return saved ? Array.isArray(saved) ? saved : [saved] : [];
  });
}
async function assertFollowingBottom(page, label) {
  await rendered(page);
  const gap = await page.locator(".message-list").evaluate((element) => element.scrollHeight - element.scrollTop - element.clientHeight);
  assert.ok(Math.abs(gap) <= 1, `${label}: latest messages stay at the bottom (gap ${gap}px)`);
}
async function readingAnchor(page) {
  await rendered(page);
  return page.locator(".message-list").evaluate((element) => {
    const top = element.getBoundingClientRect().top;
    const message = [...element.querySelectorAll("[data-message-id]")].find((item) => item.getBoundingClientRect().bottom > top + 1);
    return { id: message?.getAttribute("data-message-id"), offset: message ? message.getBoundingClientRect().top - top : null,
      scrollTop: element.scrollTop, bottomGap: element.scrollHeight - element.scrollTop - element.clientHeight };
  });
}
async function assertReadingAnchor(page, expected, label) {
  const current = await readingAnchor(page);
  assert.equal(current.id, expected.id, `${label}: same history message remains at the top`);
  assert.ok(Math.abs(current.offset - expected.offset) <= 1, `${label}: history offset stays fixed`);
  assert.ok(Math.abs(current.scrollTop - expected.scrollTop) <= 1, `${label}: reading position is preserved`);
  assert.ok(current.bottomGap > 80, `${label}: history does not jump to the latest messages`);
}
async function startFixtureCall(page, fixture) {
  await friendConversation(page, "Nadia");
  await page.getByRole("button", { name: "Video call", exact: true }).click();
  await page.getByText("Connected directly", { exact: true }).waitFor();
  const started = fixture.requests.filter((item) => item.action === "call_start").at(-1);
  assert.ok(started, "Call capture follows an explicit start request");
  assert.equal((await cleanupMarkers(page)).some((marker) => marker.actor === me && marker.callId === started.body.id), true, "Owned call is recorded for interrupted-process cleanup");
  return started.body.id;
}

async function outgoingMicrophoneRms(page) {
  return page.evaluate(async () => {
    const audioContext = window.__fixtureAudioContext;
    const peer = window.__fixturePeers.at(-1);
    const track = peer.transceivers[0].sender.track;
    if (!track || track.readyState !== "live" || !track.enabled) throw new Error("Expected a live outgoing synthetic microphone");
    const input = audioContext.createMediaStreamSource(new MediaStream([track]));
    const analyser = audioContext.createAnalyser();
    analyser.fftSize = 2048;
    const silent = audioContext.createGain();
    silent.gain.value = 0;
    input.connect(analyser).connect(silent).connect(audioContext.destination);
    try {
      await audioContext.resume();
      // Warm up the real model on the selected signal before measuring its output.
      await new Promise((resolve) => setTimeout(resolve, 1000));
      const samples = new Float32Array(analyser.fftSize);
      let energy = 0;
      for (let frame = 0; frame < 16; frame++) {
        await new Promise((resolve) => setTimeout(resolve, 25));
        analyser.getFloatTimeDomainData(samples);
        for (const sample of samples) energy += sample * sample;
      }
      return Math.sqrt(energy / (16 * samples.length));
    } finally { input.disconnect(); analyser.disconnect(); silent.disconnect(); }
  });
}

try {
  for (const viewport of [{ width: 1120, height: 760 }, { width: 760, height: 560 }, { width: 1440, height: 900 }]) {
    const suffix = `${viewport.width}x${viewport.height}`;
    {
      const { context, page } = await openFixture(viewport, "auth");
      await keyboardFocus(page, 'input[autocomplete="username"]');
      await capture(page, `login-${suffix}`);
      await page.getByRole("button", { name: "Create account", exact: true }).click();
      await page.getByLabel("Invitation code", { exact: true }).waitFor();
      await page.getByRole("button", { name: "Create account", exact: true }).scrollIntoViewIfNeeded();
      await inViewport(page.getByRole("button", { name: "Create account", exact: true }), "Registration action");
      await capture(page, `register-${suffix}`);
      await context.close();
    }
    {
      const { context, page } = await openFixture(viewport, "auth", "onyx");
      await page.locator('html[data-theme="onyx"] .auth-card').waitFor();
      await capture(page, `onyx-login-${suffix}`);
      await page.getByRole("button", { name: "Create account", exact: true }).click();
      await page.getByLabel("Invitation code", { exact: true }).waitFor();
      await capture(page, `onyx-register-${suffix}`);
      await context.close();
    }
    {
      const { context, page } = await openFixture(viewport, "updates");
      const settings = page.getByRole("button", { name: "Settings", exact: true });
      await page.getByRole("heading", { name: "All friends", exact: true }).waitFor();
      await settings.click();
      await page.getByText("BroTalk is up to date.", { exact: true }).waitFor();
      assert.equal(await page.getByRole("radio", { name: "Dark", exact: true }).isChecked(), true);
      await checkInputContrast(page);
      await capture(page, `updates-${suffix}`);
      const background = page.getByRole("switch", { name: "Keep running when I close the window" });
      await page.waitForFunction(() => window.__background?.signedIn && window.__background.enabled);
      assert.equal(await background.isChecked(), true);
      await page.locator("#tray-help").scrollIntoViewIfNeeded();
      await capture(page, `background-${suffix}`);
      await background.click();
      await page.waitForFunction(() => window.__background?.enabled === false);
      assert.equal(await background.isChecked(), false);
      await switchTheme(page, "Onyx");
      await checkInputContrast(page);
      await inViewport(page.getByRole("button", { name: "Check for updates", exact: true }), "Update action");
      await capture(page, `onyx-updates-${suffix}`);
      await page.keyboard.press("ArrowLeft");
      assert.equal(await page.getByRole("radio", { name: "Dark", exact: true }).isChecked(), true,
        "The arrow keys can switch the theme");
      await switchTheme(page, "Onyx");
      await page.reload({ waitUntil: "networkidle" });
      await page.locator('html[data-theme="onyx"] .friends-page').waitFor();
      await capture(page, `onyx-friends-${suffix}`);
      await settings.click();
      assert.equal(await page.getByRole("radio", { name: "Onyx", exact: true }).isChecked(), true);
      await page.waitForFunction(() => window.__background?.signedIn && !window.__background.enabled);
      assert.equal(await background.isChecked(), false, "Background setting survives restart");
      await background.click();
      await page.waitForFunction(() => window.__background?.enabled === true);
      await page.locator("#tray-help").scrollIntoViewIfNeeded();
      await capture(page, `onyx-background-${suffix}`);
      await page.evaluate(() => { window.__noTray = true; });
      await background.click();
      await page.getByText("System tray unavailable.", { exact: false }).waitFor();
      await switchTheme(page, "Dark");
      await context.close();
    }
    {
      const { context, page, fixture } = await openFixture(viewport);
      await page.getByRole("heading", { name: "All friends", exact: true }).waitFor();
      await keyboardFocus(page, 'input[aria-label="Find a friend"]');
      await page.locator(".unread").waitFor();
      assert.match(await page.locator(".unread").textContent(), /^\s*2\s+unread\s*$/, "Sidebar reflects the supplied unread count");
      await capture(page, `friends-${suffix}`);
      await page.getByLabel("Find a friend").fill("No such contact");
      await page.getByRole("button", { name: "Clear search" }).click();
      await page.locator(".friend-row").filter({ hasText: "Nadia" }).waitFor();
      await page.getByRole("button", { name: "Pending", exact: true }).click();
      await page.getByText("Incoming friend request", { exact: true }).waitFor();
      await inViewport(page.getByRole("button", { name: "Accept request", exact: true }), "Accept request");
      await capture(page, `requests-${suffix}`);
      fixture.threads.set(friend, structuredClone(groupedMessages));
      await page.locator(".conversation").filter({ hasText: "Nadia" }).click();
      await page.getByText(groupedMessages.at(-1).body, { exact: true }).waitFor();
      assert.deepEqual(await page.locator(".message").evaluateAll((rows) => rows.map((row) => row.classList.contains("grouped"))),
        [false, true, false, false, false, true], "Message groups break at midnight, five minutes and sender changes");
      assert.equal(await page.locator(".message-day").count(), 2, "Each local date has a single divider");
      await keyboardFocus(page, 'input[aria-label="Message Nadia"]');
      await inViewport(page.locator(".composer"), "Message composer");
      await capture(page, `conversation-${suffix}`);
      const own = page.locator(`[data-message-id="${groupedMessages.at(-1).id}"]`);
      const received = page.locator(`[data-message-id="${groupedMessages[3].id}"]`);
      const composer = page.getByRole("textbox", { name: "Message Nadia", exact: true });
      const messageAction = async (row, name) => {
        const button = row.getByRole("button", { name, exact: true });
        await button.focus();
        await page.keyboard.press("Enter");
      };
      assert.equal(await received.getByRole("button", { name: /Edit message|Delete message/ }).count(), 0,
        "Incoming messages cannot be edited or deleted");
      await page.evaluate(() => {
        Object.defineProperty(navigator, "clipboard", { value: {
          async writeText(text) { window.__copiedText = text; },
        } });
      });
      await messageAction(received, "Copy message");
      await received.getByRole("button", { name: "Copied", exact: true }).waitFor();
      assert.equal(await page.evaluate(() => window.__copiedText), groupedMessages[3].body);
      await messageAction(received, "Add reaction");
      await received.getByRole("button", { name: "React with 👍", exact: true }).click();
      await received.getByRole("button", { name: "Remove 👍 reaction, 1 total" }).waitFor();
      await messageAction(received, "Add reaction");
      await received.getByRole("button", { name: "React with 🔥", exact: true }).click();
      const removeReaction = received.getByRole("button", { name: "Remove 🔥 reaction, 1 total" });
      await removeReaction.waitFor();
      assert.equal(await received.locator(".reaction-list button").count(), 1);
      await capture(page, `message-reactions-${suffix}`);
      await removeReaction.click();
      await received.locator(".reaction-list").waitFor({ state: "hidden" });
      assert.deepEqual(fixture.requests.filter((entry) => entry.action === "message_react").map((entry) => entry.body),
        ["👍", "🔥", "🔥"].map((emoji) => ({ peer: friend, id: groupedMessages[3].id, emoji })));
      await messageAction(received, "Reply");
      await page.locator(".reply-context").getByText("Replying to Nadia").waitFor();
      await composer.press("Escape");
      await page.locator(".reply-context").waitFor({ state: "hidden" });
      await messageAction(own, "Reply");
      await composer.fill("I’m ready now");
      await capture(page, `message-reply-${suffix}`);
      await composer.press("Enter");
      await page.locator(".message-quote").getByText(groupedMessages.at(-1).body, { exact: true }).waitFor();
      await eventually(() => fixture.requests.some(({ action, body }) =>
        action === "send" && body.reply_to === groupedMessages.at(-1).id), "Reply targets the selected message ID");
      await composer.fill("Keep my unsent draft");
      await messageAction(own, "Edit message");
      const editDialog = page.getByRole("dialog", { name: "Edit message", exact: true });
      await editDialog.getByRole("textbox").fill("Found my headphones");
      await capture(page, `message-edit-${suffix}`);
      await editDialog.getByRole("button", { name: "Save changes" }).click();
      await editDialog.waitFor({ state: "hidden" });
      await own.locator(".edited").waitFor();
      await page.locator(".message-quote").getByText("Found my headphones").waitFor();
      assert.equal(await composer.inputValue(), "Keep my unsent draft");
      await messageAction(own, "Delete message");
      const deletion = page.getByRole("dialog", { name: "Delete message?", exact: true });
      await deletion.getByRole("button", { name: "Cancel" }).click();
      assert.equal(fixture.requests.some((item) => item.action === "message_delete"), false);
      await messageAction(own, "Delete message");
      await capture(page, `message-delete-${suffix}`);
      await deletion.getByRole("button", { name: "Delete for both" }).click();
      await deletion.waitFor({ state: "hidden" });
      await own.getByText("Message deleted").waitFor();
      await page.locator(".message-quote").getByText("Message deleted").waitFor();
      assert.equal(await own.getByRole("button").count(), 0, "Deleted messages have no actions");
      assert.equal(await page.getByText("Found my headphones").count(), 0, "Deleted content disappears from replies");
      const options = page.getByRole("button", { name: "Conversation options" });
      const block = page.getByRole("button", { name: "Block friend" });
      assert.equal(await block.isVisible(), false, "Block is separated from call actions");
      await options.focus();
      await page.keyboard.press("Enter");
      await inViewport(block, "Block friend");
      await page.keyboard.press("Escape");
      await block.waitFor({ state: "hidden" });
      assert.equal(await options.evaluate((node) => node === document.activeElement), true, "Options restores keyboard focus");
      await page.getByRole("button", { name: "Settings", exact: true }).click();
      await page.getByRole("dialog", { name: "Settings", exact: true }).waitFor();
      await inViewport(page.getByRole("button", { name: "Close", exact: true }), "Dialog close");
      await capture(page, `settings-${suffix}`);
      await switchTheme(page, "Onyx");
      await capture(page, `onyx-settings-${suffix}`);
      await page.keyboard.press("Escape");
      await page.getByRole("dialog").waitFor({ state: "hidden" });
      assert.equal(await composer.inputValue(), "Keep my unsent draft");
      await capture(page, `onyx-conversation-${suffix}`);
      await messageAction(received, "Reply");
      await page.locator(".reply-context").getByText("Replying to Nadia").waitFor();
      await capture(page, `onyx-reply-${suffix}`);
      await composer.press("Escape");
      const sentReply = page.locator(".message").filter({ has: page.locator(".message-quote") });
      await messageAction(sentReply, "Edit message");
      await editDialog.getByRole("textbox").waitFor();
      await capture(page, `onyx-edit-${suffix}`);
      await escapeAndRestore(page, "Edit message", sentReply.getByRole("button", { name: "Edit message", exact: true }));
      await messageAction(sentReply, "Delete message");
      await deletion.waitFor();
      await capture(page, `onyx-delete-${suffix}`);
      await context.close();
    }
    {
      const { context, page } = await openFixture(viewport, "empty");
      await page.locator(".empty-state").waitFor();
      await capture(page, `empty-${suffix}`);
      await context.close();
    }
    {
      const { context, page, fixture } = await openFixture(viewport, "extras");
      fixture.threads.set(friend, [
        { ...messages[0], body: "Try https://example.org/guides/getting-started?source=chat#intro." },
        { ...messages[1], body: "https://name:password@example.org/private" },
        { ...messages[2], body: "file:///private.txt" },
        { ...messages[3], body: "javascript:alert(1)" },
      ]);
      await page.getByRole("button", { name: "Missed calls", exact: true }).click();
      const missed = page.getByRole("dialog", { name: "Missed calls" });
      await missed.getByText("Nadia", { exact: true }).waitFor();
      assert.equal(await missed.getByRole("listitem").count(), 2);
      await capture(page, `missed-calls-${suffix}`);
      await missed.getByRole("button", { name: "Message Nadia", exact: true }).click();
      const preview = page.getByRole("button", { name: "Open https://example.org in browser", exact: true });
      await preview.waitFor();
      assert.equal(await page.locator(".link-preview").count(), 1);
      assert.match(await preview.innerText(), /getting started/);
      assert.doesNotMatch(await preview.innerText(), /source=chat|intro/);
      await capture(page, `link-preview-${suffix}`);
      await page.evaluate(() => { window.open = (url) => { window.__opened = url; }; });
      await preview.click();
      assert.equal(await page.evaluate(() => window.__opened), "https://example.org/guides/getting-started?source=chat#intro");
      await context.close();
    }
    {
      const { context, page, fixture } = await openFixture(viewport, "call");
      await startFixtureCall(page, fixture);
      await page.getByText("Good · 42 ms", { exact: true }).waitFor();
      await assertFollowingBottom(page, "Opening a call");
      await page.getByRole("button", { name: "Mute", exact: true }).click();
      await page.getByRole("button", { name: "Unmute", exact: true }).waitFor();
      await inViewport(page.getByRole("button", { name: "End call", exact: true }), "End call");
      await inViewport(page.locator(".composer"), "In-call message composer");
      const quality = page.getByLabel("Screen quality", { exact: true });
      const fps = page.getByLabel("Screen frame rate", { exact: true });
      const trigger = page.getByRole("button", { name: "Call options", exact: true });
      const microphone = page.getByLabel("Microphone", { exact: true });
      const compact = viewport.width === 760;
      await inViewport(page.locator(".video-stage"), "Video stage");
      assert.equal(await page.locator(".call-buttons").evaluate((row) => {
        const controls = Array.from(row.children).map((control) => control.getBoundingClientRect());
        const panel = row.parentElement.getBoundingClientRect();
        return controls.every((box) => box.bottom <= panel.bottom + 1 && Math.abs(box.y - controls[0].y) < 2);
      }), true, "Call controls stay together and visible without scrolling");
      assert.equal(await quality.isVisible(), !compact, "Selectors are inline in wide windows");
      await capture(page, `call-muted-${suffix}`);
      await page.getByRole("button", { name: "Settings", exact: true }).click();
      await switchTheme(page, "Onyx");
      await page.keyboard.press("Escape");
      await page.getByRole("dialog").waitFor({ state: "hidden" });
      await inViewport(page.getByRole("button", { name: "Unmute", exact: true }), "Muted call survives a theme change");
      await capture(page, `onyx-call-${suffix}`);
      await checkScreenChange(page, `change-screen-${suffix}`);
      if (compact) {
        await trigger.focus();
        await page.keyboard.press("Enter");
        await page.waitForFunction(() => document.activeElement?.getAttribute("aria-label") === "Microphone");
        const optionsBox = await page.locator("#call-options").boundingBox();
        const buttonsBox = await page.locator(".call-buttons").boundingBox();
        assert.ok(optionsBox.y >= 0 && optionsBox.y + optionsBox.height <= buttonsBox.y,
          "Call options stays above the mute and end call controls");
        await capture(page, `call-options-${suffix}`);
      }
      await inViewport(quality, "Screen quality");
      await inViewport(fps, "Screen frame rate");
      await inViewport(microphone, "Microphone");
      await inViewport(page.getByLabel("Camera", { exact: true }), "Camera");
      await quality.selectOption("720p");
      await fps.selectOption("60");
      if (compact) {
        await page.keyboard.press("Escape");
        await quality.waitFor({ state: "hidden" });
        assert.equal(await trigger.evaluate((node) => node === document.activeElement), true, "Call options restores focus on Escape");
        await trigger.click();
      }
      assert.equal(await quality.inputValue(), "720p", "Quality survives closing Call options");
      assert.equal(await fps.inputValue(), "60", "Frame rate survives closing Call options");
      await page.waitForFunction(() => document.querySelector('select[aria-label="Microphone"]')?.value === "fixture-mic");
      await page.evaluate(() => {
        window.__fixtureInputs.push({ deviceId: "busy-headset", kind: "audioinput", label: "New headset", groupId: "fixture" });
        navigator.mediaDevices.dispatchEvent(new Event("devicechange"));
      });
      await microphone.selectOption("busy-headset");
      await page.getByText("Fixture headset unavailable", { exact: true }).waitFor();
      if (compact) {
        await quality.waitFor({ state: "hidden" });
        await trigger.click();
      }
      assert.equal(await microphone.inputValue(), "fixture-mic", "Failed switch keeps the confirmed input selected");
      if (compact) await page.keyboard.press("Escape");
      if (viewport.width === 1120) {
        // Simulate the Tauri bridge after login to isolate window operations from the update fixture.
        await page.evaluate(() => {
          window.isTauri = true;
          window.__windowCalls = [];
          window.__TAURI_INTERNALS__ = {
            metadata: { currentWindow: { label: "main" } },
            async invoke(command, options) {
              window.__windowCalls.push({ command, value: options?.value });
              if (command === "plugin:window|is_maximized") return false;
              if (command === "plugin:window|inner_size") return { width: innerWidth, height: innerHeight };
              if (command === "plugin:window|outer_position") return { x: 12, y: 12 };
              if (command.startsWith("plugin:window|set_")) return;
              throw new Error("Unexpected fixture command");
            },
          };
        });
        await page.getByRole("button", { name: "Unmute", exact: true }).click();
        const overlay = page.getByRole("button", { name: "Game overlay", exact: true });
        await overlay.click();
        const pinned = (enabled) => page.waitForFunction((value) =>
          window.__windowCalls.filter((entry) => entry.command === "plugin:window|set_always_on_top").at(-1)?.value === value, enabled);
        await pinned(true);
        await page.setViewportSize({ width: 392, height: 104 });
        await inViewport(page.getByRole("button", { name: "Restore BroTalk" }), "Restore overlay");
        await inViewport(page.getByRole("button", { name: "End call" }), "Hang up from overlay");
        if (!(await page.locator(".overlay-hint").innerText()).includes("M mute · V camera · S share · Esc exit"))
          throw new Error("Overlay shortcuts are not visible");
        await page.keyboard.press("m");
        await page.getByRole("button", { name: "Unmute", exact: true }).waitFor();
        await page.keyboard.press("m");
        await page.getByRole("button", { name: "Mute", exact: true }).waitFor();
        const cameraToggle = page.getByRole("button", { name: /^Turn camera (on|off)$/ });
        const cameraBefore = await cameraToggle.getAttribute("aria-label");
        const cameraAfter = cameraBefore === "Turn camera on" ? "Turn camera off" : "Turn camera on";
        await page.keyboard.press("v");
        await page.getByRole("button", { name: cameraAfter, exact: true }).waitFor();
        await page.keyboard.press("v");
        await page.getByRole("button", { name: cameraBefore, exact: true }).waitFor();
        await page.getByRole("button", { name: "Mute", exact: true }).click();
        await page.getByRole("button", { name: "Unmute", exact: true }).waitFor();
        await capture(page, "game-overlay");
        await checkScreenChange(page, "game-overlay-sharing");
        await page.keyboard.press("Escape");
        await pinned(false);
        await page.setViewportSize(viewport);
        await overlay.click();
        await pinned(true);
        await page.getByRole("button", { name: "End call", exact: true }).click();
        await pinned(false);
        await page.locator(".call-panel").waitFor({ state: "hidden" });
      }
      await context.close();
    }
    {
      const { context, page, fixture } = await openFixture(viewport, "noise");
      await startFixtureCall(page, fixture);
      const suppression = page.getByRole("switch", { name: "AI noise suppression", exact: true });
      const aiStatus = suppression.locator('#filter-status').filter({ hasText: /^On$/ });
      const offStatus = suppression.locator('#filter-status').filter({ hasText: /^Off$/ });
      await aiStatus.waitFor({ timeout: 12000 }).catch(async () => {
        const currentState = await page.evaluate(() => ({
          status: document.querySelector("[data-noise-suppression]")?.getAttribute("data-noise-suppression"),
          statusText: document.querySelector("#filter-status")?.textContent,
          errorText: document.querySelector(".call-error")?.textContent,
        }));
        throw new Error(`AI suppression startup state ${JSON.stringify(currentState)}; browser diagnostics ${JSON.stringify(browserDiagnostics.filter((entry) => entry.mode === "noise"))}`);
      });
      assert.equal(await suppression.getAttribute("aria-checked"), "true", "AI suppression is enabled by default");
      assert.equal(await suppression.getAttribute("data-noise-suppression"), "ai", "The displayed processing mode is active AI");
      await inViewport(suppression, "Noise suppression switch");
      const filteredRms = await outgoingMicrophoneRms(page);
      await suppression.click();
      await offStatus.waitFor();
      assert.equal(await suppression.getAttribute("aria-checked"), "false", "The switch reflects the disabled filter");
      const bypassRms = await outgoingMicrophoneRms(page);
      noiseMeasurements.push({ viewport: suffix, signal: "noise", filteredRms, bypassRms });
      assert.ok(Number.isFinite(filteredRms) && Number.isFinite(bypassRms), "Noise measurements contain only finite samples");
      assert.ok(bypassRms > .01, `The bypass passes the synthetic microphone (${bypassRms})`);
      assert.ok(filteredRms < bypassRms * .7, `The bundled RNNoise model reduces stationary noise (${filteredRms} vs ${bypassRms})`);
      await page.evaluate(() => window.__fixtureSetMicrophoneSignal("voice"));
      const bypassVoiceRms = await outgoingMicrophoneRms(page);
      await suppression.click();
      await aiStatus.waitFor();
      const filteredVoiceRms = await outgoingMicrophoneRms(page);
      noiseMeasurements.push({ viewport: suffix, signal: "voice", filteredRms: filteredVoiceRms, bypassRms: bypassVoiceRms });
      assert.ok(Number.isFinite(filteredVoiceRms) && Number.isFinite(bypassVoiceRms), "Voiced measurements contain only finite samples");
      assert.ok(bypassVoiceRms > .01, `The bypass passes voiced input (${bypassVoiceRms})`);
      assert.ok(filteredVoiceRms > Math.max(.0001, bypassVoiceRms * .01), `AI processing preserves nonzero voiced input (${filteredVoiceRms} vs ${bypassVoiceRms})`);
      assert.ok(filteredVoiceRms < bypassVoiceRms * 1.5, `AI processing keeps voiced output within a conservative level bound (${filteredVoiceRms} vs ${bypassVoiceRms})`);
      await page.getByRole("button", { name: "Mute", exact: true }).click();
      await page.getByRole("button", { name: "Unmute", exact: true }).waitFor();
      await suppression.click();
      await offStatus.waitFor();
      await suppression.click();
      await aiStatus.waitFor();
      assert.equal(await page.evaluate(() => window.__fixtureTracks.filter((track) => track.kind === "audio").every((track) => !track.enabled)), true, "Changing suppression keeps microphone capture muted");
      assert.equal(await page.evaluate(() => window.__fixturePeers.at(-1).transceivers[0].sender.track.enabled), false, "Changing suppression keeps outgoing audio muted");
      await capture(page, `call-noise-suppression-${suffix}`);
      await page.getByRole("button", { name: "End call", exact: true }).click();
      await page.locator(".call-panel").waitFor({ state: "hidden" });
      assert.equal(await page.evaluate(() => window.__fixtureTracks.every((track) => track.readyState === "ended")), true, "Hang-up releases every synthetic capture");
      await context.close();
    }
    {
      const { context, page } = await openFixture(viewport, "history");
      await friendConversation(page, "Nadia");
      await page.locator('[data-message-id="30000000-0000-0000-0000-000000000075"]').waitFor();
      await assertFollowingBottom(page, "Initial conversation");
      await page.getByRole("button", { name: "Video call", exact: true }).click();
      await page.getByText("Connected directly", { exact: true }).waitFor();
      await assertFollowingBottom(page, "Opening a call with a full message history");
      await page.getByRole("button", { name: "End call", exact: true }).click();
      await page.locator(".call-panel").waitFor({ state: "hidden" });
      await assertFollowingBottom(page, "Ending a call");
      await capture(page, `call-ended-following-${suffix}`);

      await page.locator(".message-list").evaluate((element) => {
        element.scrollTop = element.scrollHeight * .25;
        element.dispatchEvent(new Event("scroll"));
      });
      const anchor = await readingAnchor(page);
      assert.ok(anchor.id && anchor.bottomGap > 80, "History fixture starts above the latest messages");
      await page.getByRole("button", { name: "Video call", exact: true }).click();
      await page.getByText("Connected directly", { exact: true }).waitFor();
      await assertReadingAnchor(page, anchor, "Opening a call while reading history");
      await page.getByRole("button", { name: "End call", exact: true }).click();
      await page.locator(".call-panel").waitFor({ state: "hidden" });
      await assertReadingAnchor(page, anchor, "Ending a call while reading history");
      await capture(page, `call-ended-history-${suffix}`);
      await context.close();
    }
    {
      const { context, page, fixture } = await openFixture(viewport);
      const settings = page.getByRole("button", { name: "Settings", exact: true });
      await settings.click();
      let dialog = await nativeDialogFocus(page, "Settings");
      assert.equal(await dialog.getByText("Mira", { exact: true }).count(), 1, "Blocked username survives removal from people");
      assert.equal(await dialog.getByText(blocked.slice(0, 8), { exact: true }).count(), 0, "Blocked list does not show UUID fragments");
      await dialog.getByLabel("Current password", { exact: true }).fill("wrong password");
      await dialog.getByLabel("New password", { exact: true }).fill("new fixture password");
      await dialog.getByRole("button", { name: "Change password", exact: true }).click();
      await dialog.getByRole("alert").filter({ hasText: "Current password incorrect" }).waitFor();
      await inViewport(dialog.getByRole("alert"), "Password error inside dialog");
      const currentPassword = dialog.getByLabel("Current password", { exact: true });
      await inViewport(currentPassword, "The incorrect password field remains visible");
      await inViewport(dialog.getByRole("button", { name: "Change password", exact: true }), "Password retry");
      assert.equal(await currentPassword.evaluate(input => input === document.activeElement &&
        input.getAttribute("aria-invalid") === "true" && input.getAttribute("aria-describedby") === "password-error"), true);
      assert.equal(await page.locator(".error-banner").count(), 0, "Modal errors do not render behind the dialog");
      await capture(page, `settings-error-blocked-${suffix}`);
      await switchTheme(page, "Onyx");
      await currentPassword.scrollIntoViewIfNeeded();
      await currentPassword.fill("corrected password");
      assert.equal(await dialog.getByRole("alert").count(), 0, "Editing the invalid field clears its error");
      await dialog.getByRole("button", { name: "Change password", exact: true }).click();
      await dialog.getByRole("alert").filter({ hasText: "Current password incorrect" }).waitFor();
      await capture(page, `onyx-password-error-${suffix}`);
      await switchTheme(page, "Dark");
      await escapeAndRestore(page, "Settings", settings);

      const add = page.locator("button.add-friend");
      await add.click();
      dialog = await nativeDialogFocus(page, "Add a friend");
      const username = dialog.getByLabel("Username", { exact: true });
      await username.fill("NobodyHere");
      await dialog.getByRole("button", { name: "Find friend", exact: true }).click();
      await dialog.getByRole("alert").filter({ hasText: "No user found" }).waitFor();
      await inViewport(dialog.getByRole("alert"), "Lookup error inside dialog");
      await capture(page, `friend-search-error-${suffix}`);
      const delayed = fixture.defer("lookup", (body) => body.username === "Nadia");
      await username.fill("Nadia");
      await dialog.getByRole("button", { name: "Find friend", exact: true }).click();
      await eventually(() => fixture.held.some((gate) => gate.claimed && gate.action === "lookup"), "Delayed lookup started");
      await username.fill("Rafi");
      delayed.release({ id: friend, username: "Nadia" });
      await delayed.completed;
      await rendered(page);
      assert.equal(await dialog.getByRole("button", { name: "Send request", exact: true }).count(), 0, "Edited query ignores delayed lookup result");
      await dialog.getByRole("button", { name: "Find friend", exact: true }).click();
      await dialog.getByRole("button", { name: "Send request", exact: true }).waitFor();
      assert.equal(await dialog.locator(".friend-row strong").textContent(), "Rafi");
      const afterClose = fixture.defer("lookup", (body) => body.username === "Nadia");
      await username.fill("Nadia");
      await dialog.getByRole("button", { name: "Find friend", exact: true }).click();
      await eventually(() => fixture.held.filter((gate) => gate.claimed && gate.action === "lookup").length === 2, "Closing lookup started");
      await escapeAndRestore(page, "Add a friend", add);
      afterClose.release({ id: friend, username: "Nadia" });
      await afterClose.completed;
      await add.click();
      dialog = page.getByRole("dialog", { name: "Add a friend", exact: true });
      await rendered(page);
      assert.equal(await dialog.getByLabel("Username", { exact: true }).inputValue(), "", "New dialog starts with a fresh query");
      assert.equal(await dialog.getByRole("button", { name: "Send request", exact: true }).count(), 0, "Closed dialog ignores delayed lookup result");
      await capture(page, `friend-search-reset-${suffix}`);
      await escapeAndRestore(page, "Add a friend", add);

      const owner = page.getByRole("button", { name: "Owner controls", exact: true });
      await owner.click();
      dialog = await nativeDialogFocus(page, "Owner controls");
      await dialog.getByRole("button", { name: "Create invitation · 7 days", exact: true }).click();
      await dialog.getByRole("alert").filter({ hasText: "Could not create invitation" }).waitFor();
      await inViewport(dialog.getByRole("alert"), "Owner error inside dialog");
      await capture(page, `owner-error-${suffix}`);
      await escapeAndRestore(page, "Owner controls", owner);
      await context.close();
    }
    {
      const { context, page, fixture } = await openFixture(viewport, "history");
      await friendConversation(page, "Nadia");
      await page.locator('.message[data-message-id="30000000-0000-0000-0000-000000000075"]').waitFor();
      const composer = () => page.getByRole("textbox", { name: "Message Nadia", exact: true });
      await composer().fill("Nadia’s original draft");
      await friendConversation(page, "Rafi");
      await page.getByText("Rafi’s private conversation", { exact: true }).waitFor();
      assert.equal(await page.locator(".message-list").getByText("History 75", { exact: true }).count(), 0, "Switching peers clears previous rendered messages");
      await page.getByRole("textbox", { name: "Message Rafi", exact: true }).fill("Rafi’s draft");
      await friendConversation(page, "Nadia");
      assert.equal(await composer().inputValue(), "Nadia’s original draft", "Draft returns with its conversation");
      const failedSend = fixture.defer("send", (body) => body.peer === friend);
      await page.getByRole("button", { name: "Send message", exact: true }).click();
      await eventually(() => fixture.requests.some((item) => item.action === "send"), "Deferred send started");
      const sentBody = await failedSend.started;
      await composer().fill("Newer Nadia draft");
      await friendConversation(page, "Rafi");
      failedSend.release({ error: "Fixture send temporarily unavailable" }, 503);
      await failedSend.completed;
      await rendered(page);
      assert.equal(await page.getByRole("textbox", { name: "Message Rafi", exact: true }).inputValue(), "Rafi’s draft", "Other peer draft survives delayed send failure");
      assert.equal(await page.locator(".message-list").getByText(sentBody.body, { exact: true }).count(), 0, "Failed send stays in its original conversation");
      await friendConversation(page, "Nadia");
      await page.getByRole("button", { name: "Couldn’t send. Retry", exact: true }).waitFor();
      assert.equal(await page.locator(`[data-message-id="${sentBody.id}"] .message-meta`).count(), 1, "Failed send keeps its own metadata");
      assert.equal(await composer().inputValue(), "Newer Nadia draft", "Failure cannot replace typing after Send");
      await page.getByRole("button", { name: "Couldn’t send. Retry", exact: true }).click();
      await eventually(() => fixture.replies.some((item) => item.action === "send" && item.body.id === sentBody.id && item.status === 200), "Retried send acknowledged");
      await page.getByRole("button", { name: "Couldn’t send. Retry", exact: true }).waitFor({ state: "hidden" });
      assert.equal(fixture.requests.filter((item) => item.action === "send" && item.body.id === sentBody.id).length, 2, "Retry reuses original message ID");
      assert.equal(await page.locator(`[data-message-id="${sentBody.id}"]`).count(), 1, "Retry replaces the failed message without duplicates");

      const staleHistory = fixture.defer("messages", (body) => body.peer === friend && !!body.before);
      await page.getByRole("button", { name: "Load earlier messages", exact: true }).click();
      await eventually(() => fixture.requests.some((item) => item.action === "messages" && item.body.before), "Delayed older history started");
      await friendConversation(page, "Rafi");
      staleHistory.release(history(friend, 25));
      await staleHistory.completed;
      await rendered(page);
      assert.equal(await page.locator(".message-list").getByText("History 1", { exact: true }).count(), 0, "Delayed history does not cross conversations");
      assert.equal(await page.getByRole("textbox", { name: "Message Rafi", exact: true }).inputValue(), "Rafi’s draft");
      await capture(page, `conversation-switch-${suffix}`);

      await friendConversation(page, "Nadia");
      await page.getByRole("button", { name: "Load earlier messages", exact: true }).click();
      await page.locator('.message[data-message-id="30000000-0000-0000-0000-000000000001"]').waitFor({ state: "attached" });
      const earlier = await page.locator(".message-list").evaluate((element) => element.scrollTop + element.clientHeight < element.scrollHeight - 20);
      assert.equal(earlier, true, "Loading earlier messages preserves the reading position");
      // Establish an empty catch-up response before injecting an offline burst.
      const isCatchup = (item) => item.action === "message_sync" && item.body.peer === friend && item.body.after_revision !== undefined;
      const beforeCatchup = fixture.replies.filter(isCatchup).length;
      await page.evaluate(() => window.dispatchEvent(new Event("focus")));
      await eventually(() => fixture.replies.filter(isCatchup).length > beforeCatchup, "Catch-up cursor established before offline burst");
      // Prior viewports can take over a minute. Start beyond the last confirmed
      // send in this thread so the burst always follows the catch-up cursor.
      const latest = Math.max(...fixture.threads.get(friend).map((item) => Date.parse(item.created_at)));
      const burst = history(friend, 125, "Reconnected message", 76).map((message, index) => ({
        ...message, created_at: new Date(latest + 1000 + Math.floor(index / 20) * 1000).toISOString(),
      }));
      fixture.threads.get(friend).push(...burst);
      const readCount = fixture.requests.filter((item) => item.action === "read").length;
      const catchupStart = fixture.replies.length;
      await page.evaluate(() => window.dispatchEvent(new Event("focus")));
      await page.locator(`[data-message-id="${burst.at(-1).id}"]`).waitFor({ state: "attached", timeout: 10000 });
      assert.equal(await page.locator('.message p').filter({ hasText: /^Reconnected message / }).count(), 125, "Reconnect fetches all messages across more than two pages");
      const catchups = fixture.replies.slice(catchupStart).filter((item) => isCatchup(item) && item.data.length);
      assert.deepEqual(catchups.map((item) => item.data.length), [50, 50, 25], "Catch-up drains ascending 50-message pages");
      assert.equal(await composer().inputValue(), "Newer Nadia draft", "Catch-up preserves conversation draft");
      const readsWhileAbove = fixture.requests.filter((item) => item.action === "read").slice(readCount);
      assert.equal(readsWhileAbove.some((item) => burst.some((message) => message.id === item.body.message_id)), false, "Messages below the viewport remain unread");
      await page.locator(".message-list").evaluate((element) => { element.scrollTop = element.scrollHeight; element.dispatchEvent(new Event("scroll")); });
      await eventually(() => fixture.requests.some((item) => item.action === "read" && item.body.message_id === burst.at(-1).id), "Visible incoming message receives precise read acknowledgement");
      assert.equal(fixture.requests.filter((item) => item.action === "read").every((item) => typeof item.body.message_id === "string"), true, "UI sends message-scoped read receipts");
      await capture(page, `conversation-catchup-${suffix}`);
      await context.close();
    }
    {
      const { context, page, fixture } = await openFixture(viewport);
      await page.getByRole("button", { name: "Settings", exact: true }).click();
      const field = page.locator('input[name="current"]');
      await field.fill("unfinished");
      fixture.snapshot.calls.push({ ...call, caller: friend, callee: me, status: "ringing", created_at: new Date().toISOString() });
      await page.evaluate(() => window.dispatchEvent(new Event("focus")));
      const incoming = page.getByRole("dialog", { name: "Incoming call" });
      await inViewport(incoming.getByRole("button", { name: "Accept" }), "Accept above Settings");
      await capture(page, `incoming-over-settings-${suffix}`);
      await incoming.getByRole("button", { name: "Decline" }).click();
      await incoming.waitFor({ state: "hidden" });
      assert.equal(await field.inputValue(), "unfinished");
      await page.waitForFunction(() => document.activeElement?.getAttribute("name") === "current");
      await context.close();
    }
    if (viewport.width === 760) {
      const { context, page, fixture } = await openFixture(viewport, "updates");
      const id = await startFixtureCall(page, fixture);
      fixture.snapshot.calls[0].callee_sharing = true;
      await page.evaluate(() => {
        const pc = window.__fixturePeers.at(-1);
        const canvas = document.createElement("canvas");
        const track = canvas.captureStream(1).getVideoTracks()[0];
        pc.ontrack({ transceiver: pc.transceivers[2], track });
        track.onunmute();
        window.dispatchEvent(new Event("focus"));
      });
      await page.locator(".screen-video").waitFor();
      assert.equal(await page.locator(".remote-video").isVisible(), false);
      assert.equal(await page.locator(".remote-video").count(), 1, "Audio playback stays mounted");
      await capture(page, `screen-without-camera-${suffix}`);
      const cleanup = fixture.defer("call_end");
      await page.evaluate(() => { window.__quit(); window.__quit(); });
      assert.equal((await cleanup.started).id, id);
      assert.equal(await page.evaluate(() => window.__fixtureTracks.every(track => track.readyState === "ended")), true);
      assert.equal(await page.evaluate(() => window.__finished), 0);
      cleanup.release({ ...call, id, status: "ended" });
      await page.waitForFunction(() => window.__finished === 1);
      assert.equal((await cleanupMarkers(page)).length, 0);
      await context.close();
    }
    if (viewport.width === 1120) {
      const { context, page, fixture } = await openFixture(viewport, "updates");
      const start = fixture.defer("call_start"), early = fixture.defer("call_end");
      await friendConversation(page, "Nadia");
      await page.getByRole("button", { name: "Video call", exact: true }).click();
      const { id } = await start.started;
      await page.evaluate(() => window.__quit());
      assert.equal((await early.started).id, id);
      early.release({});
      await early.completed;
      assert.equal(await page.evaluate(() => window.__finished), 0);
      assert.equal((await cleanupMarkers(page))[0].callId, id);
      const late = { ...call, id, status: "ringing" };
      fixture.snapshot.calls.push(late);
      start.release(late);
      await page.waitForFunction(() => window.__finished === 1);
      assert.equal(late.status, "ended");
      assert.equal((await cleanupMarkers(page)).length, 0);
      assert.equal(await page.evaluate(() => window.__fixtureTracks.length), 0);
      await context.close();
    }
    for (const mode of ["call-failure", "incoming"]) {
      const { context, page, fixture } = await openFixture(viewport, mode);
      if (mode === "call-failure") {
        await startFixtureCall(page, fixture);
        await page.getByRole("button", { name: "End call", exact: true }).click();
      } else {
        await page.getByText("Incoming video call", { exact: true }).waitFor();
        await page.getByRole("button", { name: "Decline", exact: true }).click();
      }
      await page.locator(".call-panel").waitFor({ state: "hidden" });
      await page.getByRole("status").filter({ hasText: "Call ended" }).waitFor();
      if (mode === "call-failure") await assertFollowingBottom(page, "Ending a call while remote cleanup fails");
      if (mode === "call-failure") assert.equal(await page.evaluate(() => window.__fixtureTracks.length > 0 && window.__fixtureTracks.every((track) => track.readyState === "ended")), true, "Ending stops local tracks before cleanup completes");
      const terminalAction = mode === "incoming" ? "call_decline" : "call_end";
      await eventually(() => fixture.requests.filter((item) => item.action === terminalAction).length === 3, "Terminal cleanup retries stay bounded");
      const snapshots = fixture.requests.filter((item) => item.action === "snapshot").length;
      await page.evaluate(() => window.dispatchEvent(new Event("focus")));
      await eventually(() => fixture.requests.filter((item) => item.action === "snapshot").length > snapshots, "Stale server snapshot delivered after local end");
      await rendered(page);
      assert.equal(await page.locator(".call-panel").count(), 0, "Stale active snapshot cannot revive locally ended call");
      await capture(page, `${mode}-ended-${suffix}`);
      await context.close();
    }
    {
      const { context, page, fixture } = await openFixture(viewport, "call-unowned");
      await eventually(() => fixture.replies.some((item) => item.action === "snapshot"), "Unowned active call snapshot received");
      await rendered(page);
      assert.equal(await page.locator(".call-panel").count(), 0, "Active call on another device is not adopted");
      assert.equal(await page.evaluate(() => window.__fixtureTracks.length), 0, "An unowned active call cannot open microphone or camera");
      assert.equal(fixture.requests.some((item) => item.action === "call_end"), false, "Unowned active call is not ended");
      await capture(page, `call-unowned-${suffix}`);
      const oldRequests = fixture.requests.length;
      await page.evaluate(({ actor, callId }) => localStorage.setItem("brotalk.call-cleanup", JSON.stringify({ actor, callId })), { actor: otherFriend, callId: call.id });
      await page.reload({ waitUntil: "networkidle" });
      await page.locator(".app-shell").waitFor();
      await eventually(() => fixture.requests.slice(oldRequests).some((item) => item.action === "snapshot"), "Snapshot received with another account's cleanup marker");
      await rendered(page);
      assert.equal(fixture.requests.slice(oldRequests).some((item) => item.action === "call_end"), false, "Another account's saved marker cannot end a call");
      assert.equal(await page.evaluate(() => window.__fixtureTracks.length), 0, "Another account's marker cannot reopen capture");
      await context.close();
    }
    {
      const { context, page, fixture } = await openFixture(viewport);
      const ownedId = await startFixtureCall(page, fixture);
      const otherDevice = { ...call, id: "90000000-0000-0000-0000-000000000001", callee: otherFriend };
      fixture.snapshot.calls.push(otherDevice);
      const requestCount = fixture.requests.length;
      await page.reload({ waitUntil: "networkidle" });
      await page.locator(".app-shell").waitFor();
      await eventually(() => fixture.replies.slice().some((item) => item.action === "call_end" && item.body.id === ownedId), "Restart reconciles only the persisted owned call");
      await rendered(page);
      const cleanup = fixture.requests.slice(requestCount).filter((item) => item.action === "call_end");
      assert.deepEqual(cleanup.map((item) => item.body.id), [ownedId], "Restart cleanup uses only the saved call UUID");
      assert.equal(otherDevice.status, "active", "Restart leaves another device's active call alone");
      assert.equal(await page.locator(".call-panel").count(), 0, "Restart does not restore live call controls");
      assert.equal(await page.evaluate(() => window.__fixtureTracks.length), 0, "Restart does not reopen capture");
      await page.waitForFunction(() => localStorage.getItem("brotalk.call-cleanup") === null);
      assert.equal(await page.evaluate(() => localStorage.getItem("brotalk.call-cleanup")), null, "Successful interrupted-call cleanup clears its marker");
      await capture(page, `call-restart-cleanup-${suffix}`);
      await context.close();
    }
    {
      const { context, page, fixture } = await openFixture(viewport, "incoming-accept");
      const acceptance = fixture.defer("call_accept", (body) => body.id === call.id);
      const accept = page.getByRole("button", { name: "Accept", exact: true });
      await accept.evaluate((button) => { button.click(); button.click(); });
      await eventually(() => fixture.requests.some((item) => item.action === "call_accept"), "Incoming acceptance requested");
      await rendered(page);
      assert.equal(fixture.requests.filter((item) => item.action === "call_accept").length, 1, "Rapid duplicate Accept clicks send one request");
      assert.equal(await accept.isDisabled(), true, "Accept remains disabled while acknowledgement is pending");
      assert.equal((await cleanupMarkers(page)).some((marker) => marker.actor === me && marker.callId === call.id), false, "Pending acceptance does not grant ownership before the server responds");
      const accepted = fixture.snapshot.calls.find((item) => item.id === call.id);
      accepted.status = "active";
      acceptance.release(accepted);
      await acceptance.completed;
      await page.getByRole("button", { name: "End call", exact: true }).waitFor();
      await eventually(() => fixture.replies.some((item) => item.action === "call_accept"), "Incoming acceptance returned active call");
      await page.waitForFunction(() => window.__fixtureTracks.length > 0);
      assert.equal((await cleanupMarkers(page)).some((marker) => marker.actor === me && marker.callId === call.id), true, "Accept explicitly owns the incoming call before capture");
      await page.getByRole("button", { name: "End call", exact: true }).click();
      await page.locator(".call-panel").waitFor({ state: "hidden" });
      await capture(page, `incoming-accepted-ended-${suffix}`);
      await context.close();
    }
    {
      const { context, page, fixture } = await openFixture(viewport, "incoming-competing");
      await page.getByRole("button", { name: "Accept", exact: true }).click();
      await eventually(() => fixture.replies.some((item) => item.action === "call_accept" && item.status === 409), "A competing device wins acceptance");
      await page.locator(".call-panel").waitFor({ state: "hidden" });
      assert.equal((await cleanupMarkers(page)).some((marker) => marker.actor === me && marker.callId === call.id), false, "Rejected acceptance never persists ownership");
      assert.equal(fixture.requests.some((item) => item.action === "call_end" && item.body.id === call.id), false, "Rejected acceptance never ends the call accepted elsewhere");
      assert.equal(await page.evaluate(() => window.__fixtureTracks.length), 0, "Rejected acceptance opens no media capture");
      await capture(page, `incoming-competing-device-${suffix}`);
      await context.close();
    }
    {
      const { context, page, fixture } = await openFixture(viewport, "incoming-accept");
      const acceptance = fixture.defer("call_accept", (body) => body.id === call.id);
      await page.getByRole("button", { name: "Accept", exact: true }).click();
      await eventually(() => fixture.requests.some((item) => item.action === "call_accept"), "Acceptance starts before local cancellation");
      assert.equal((await cleanupMarkers(page)).some((marker) => marker.actor === me && marker.callId === call.id), false, "Pending acceptance is not persisted as ownership");
      await page.getByRole("button", { name: "Decline", exact: true }).click();
      await page.locator(".call-panel").waitFor({ state: "hidden" });
      const accepted = { ...call, caller: friend, callee: me, status: "active", updated_at: new Date().toISOString() };
      acceptance.release(accepted);
      await acceptance.completed;
      await eventually(() => fixture.replies.some((item) => item.action === "call_end" && item.body.id === call.id && item.status === 200), "A late successful accept is ended after local cancellation");
      // The browser still has to process the response after the fixture sends it.
      await page.waitForFunction(({ actor, id }) => {
        const saved = JSON.parse(localStorage.getItem("brotalk.call-cleanup") || "[]");
        return !saved.some(marker => marker.actor === actor && marker.callId === id);
      }, { actor: me, id: call.id }, { timeout: 5000 });
      assert.equal((await cleanupMarkers(page)).some((marker) => marker.actor === me && marker.callId === call.id), false, "Successful late cleanup clears its exact marker");
      assert.equal(await page.evaluate(() => window.__fixtureTracks.length), 0, "Cancelled late acceptance does not reopen media");
      await capture(page, `incoming-accept-cancelled-late-success-${suffix}`);
      await context.close();
    }
    {
      const { context, page, fixture } = await openFixture(viewport, "call-failure");
      const firstId = await startFixtureCall(page, fixture);
      await page.getByRole("button", { name: "End call", exact: true }).click();
      await page.locator(".call-panel").waitFor({ state: "hidden" });
      await eventually(() => fixture.requests.filter((item) => item.action === "call_end" && item.body.id === firstId).length === 3, "First call exhausts bounded cleanup attempts");
      fixture.failures.set("call_start", "One of you is already in a call");
      await page.getByRole("button", { name: "Video call", exact: true }).click();
      await eventually(() => fixture.requests.filter((item) => item.action === "call_start").length === 2, "A new call attempt is allowed while cleanup remains pending");
      const missingId = fixture.requests.filter((item) => item.action === "call_start").at(-1).body.id;
      await eventually(() => fixture.requests.filter((item) => item.action === "call_end" && item.body.id === missingId).length === 3, "Failed new start retains bounded cleanup state");
      const savedIds = (await cleanupMarkers(page)).filter((marker) => marker.actor === me).map((marker) => marker.callId).sort();
      assert.deepEqual(savedIds, [firstId, missingId].sort(), "A new failed call cannot overwrite an older cleanup identity");
      const unrelated = { ...call, id: "90000000-0000-0000-0000-000000000002", callee: otherFriend };
      fixture.snapshot.calls.push(unrelated);
      await page.evaluate(({ actor, callId }) => {
        const saved = JSON.parse(localStorage.getItem("brotalk.call-cleanup"));
        localStorage.setItem("brotalk.call-cleanup", JSON.stringify([...saved, { actor, callId }]));
      }, { actor: otherFriend, callId: unrelated.id });
      fixture.failures.delete("call_end");
      fixture.failures.delete("call_start");
      const requestsBeforeRestart = fixture.requests.length;
      await page.reload({ waitUntil: "networkidle" });
      await page.locator(".app-shell").waitFor();
      await eventually(() => fixture.requests.slice(requestsBeforeRestart).some((item) => item.action === "call_end" && item.body.id === firstId), "Restart still cleans the first interrupted owned call");
      await page.waitForFunction((id) => {
        const saved = JSON.parse(localStorage.getItem("brotalk.call-cleanup") || "[]");
        return !saved.some((marker) => marker.callId === id);
      }, firstId);
      assert.equal(fixture.snapshot.calls.find((item) => item.id === firstId).status, "ended", "Original server call is ended after failed later start");
      assert.equal(fixture.requests.slice(requestsBeforeRestart).some((item) => item.action === "call_end" && item.body.id === unrelated.id), false, "Other account cleanup markers are never executed");
      const remaining = await cleanupMarkers(page);
      assert.equal(remaining.some((marker) => marker.actor === otherFriend && marker.callId === unrelated.id), true, "Another account's marker remains intact");
      assert.equal(await page.evaluate(() => window.__fixtureTracks.length), 0, "Multiple interrupted calls reconcile without opening capture");
      await capture(page, `call-cleanup-preserved-${suffix}`);
      await context.close();
    }
  }
  assert.deepEqual(problems, [], "Fixture must not use unhandled API routes or have browser errors");
} finally {
  await writeFile(resolve(output, "verification.json"), JSON.stringify({ checks, problems, noiseMeasurements, browserDiagnostics, note: "CI fixtures only. No real accounts, messages, media, or network calls. Chromium layout does not establish native WebView2 or physical Android behavior." }, null, 2));
  await browser.close();
  await new Promise((done) => server.close(done));
}
console.log(`Verified ${checks.length} interface states with isolated fixtures`);
