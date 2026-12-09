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
    response.setHeader("Content-Type", ({ ".html": "text/html", ".js": "text/javascript", ".css": "text/css", ".svg": "image/svg+xml", ".png": "image/png" })[extname(file)] || "application/octet-stream");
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

const me = "f4bc53a4-2dc8-49a2-ae1d-c88a490a44e0";
const friend = "599d8f58-2791-44a9-9965-15a8c64eab48";
const otherFriend = "07e785a9-e965-4995-9f00-d99b2d118b90";
const requester = "5ca4fa22-2896-4258-81fc-bcda86654f09";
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
].map((message, i) => ({ ...message, id: `fixture-message-${i}`, recipient: message.sender === me ? friend : me, created_at: new Date(now.getTime() - (4 - i) * 90000).toISOString() }));
const call = { id: "fixture-call", caller: me, callee: friend, kind: "video", status: "active", transport: "direct", created_at: now.toISOString(), updated_at: now.toISOString() };

async function openFixture(viewport, mode = "friends") {
  const context = await browser.newContext({ viewport, deviceScaleFactor: 1, reducedMotion: "reduce", locale: "en-US", timezoneId: "Asia/Dhaka", serviceWorkers: "block" });
  const page = await context.newPage();
  page.on("pageerror", (error) => problems.push(`Browser error: ${error.name}`));
  const snapshot = {
    me: people[0], people, blocks: [], unread: { [friend]: 2 }, calls: mode === "call" ? [call] : [],
    friends: mode === "empty" ? [] : [
      { id: "friendship-1", requester: me, recipient: friend, status: "accepted" },
      { id: "friendship-2", requester: otherFriend, recipient: me, status: "accepted" },
      { id: "friendship-3", requester, recipient: me, status: "pending" },
    ],
  };
  await context.route("**/*", async (route) => {
    const request = route.request();
    const url = new URL(request.url());
    if (url.origin === origin) return route.continue();
    if (url.pathname === "/functions/v1/api" && request.method() === "POST") {
      const { action } = request.postDataJSON();
      const responses = { snapshot, messages, presence: {}, read: {}, signals: [], signal: {}, typing: {}, call_heartbeat: call };
      if (Object.hasOwn(responses, action)) return route.fulfill({ status: 200, contentType: "application/json", body: JSON.stringify(responses[action]) });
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
  await context.addInitScript(({ session, signedIn }) => {
    if (signedIn) sessionStorage.setItem("brotalk.session", JSON.stringify(session));
    // Synthetic tracks keep layout checks independent of real permissions/devices.
    const audioContext = new AudioContext();
    Object.defineProperty(navigator.mediaDevices, "enumerateDevices", { value: async () => [
      { deviceId: "fixture-mic", kind: "audioinput", label: "Built-in microphone", groupId: "fixture" },
      { deviceId: "fixture-camera", kind: "videoinput", label: "Built-in camera", groupId: "fixture" },
    ] });
    Object.defineProperty(navigator.mediaDevices, "getUserMedia", { value: async (constraints) => {
      if (constraints.audio) return audioContext.createMediaStreamDestination().stream;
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
      return stream;
    } });
    Object.defineProperty(navigator.mediaDevices, "getDisplayMedia", { value: async () => { throw new Error("Screen capture is outside this fixture"); } });
    // Prevent STUN/ICE or media network traffic in addition to HTTP isolation.
    window.RTCPeerConnection = class FixturePeer {
      connectionState = "new";
      signalingState = "stable";
      transceivers = [];
      addTransceiver(trackOrKind) {
        const sender = { track: typeof trackOrKind === "string" ? null : trackOrKind, async replaceTrack(track) { this.track = track; }, setStreams() {} };
        const transceiver = { sender, receiver: { track: { kind: typeof trackOrKind === "string" ? trackOrKind : trackOrKind.kind } }, direction: "sendrecv" };
        this.transceivers.push(transceiver);
        return transceiver;
      }
      getTransceivers() { return this.transceivers; }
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
  }, { session, signedIn: mode !== "auth" });
  await page.goto(origin, { waitUntil: "networkidle" });
  await page.locator(mode === "auth" ? ".auth-card" : ".app-shell").waitFor();
  return { context, page };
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
async function keyboardFocus(page, selector) {
  const locator = page.locator(selector);
  await locator.focus();
  await page.keyboard.press("Tab");
  await page.keyboard.press("Shift+Tab");
  assert.equal(await locator.evaluate((element) => document.activeElement === element), true, `${selector} must be keyboard focusable`);
}

try {
  for (const viewport of [{ width: 1120, height: 760 }, { width: 760, height: 560 }]) {
    const suffix = `${viewport.width}x${viewport.height}`;
    {
      const { context, page } = await openFixture(viewport, "auth");
      await keyboardFocus(page, 'input[autocomplete="username"]');
      await capture(page, `login-${suffix}`);
      await page.getByRole("button", { name: "Have an invitation? Create account", exact: true }).click();
      await page.getByLabel("Invitation code", { exact: true }).waitFor();
      await page.getByRole("button", { name: "Create account", exact: true }).scrollIntoViewIfNeeded();
      await inViewport(page.getByRole("button", { name: "Create account", exact: true }), "Registration action");
      await capture(page, `register-${suffix}`);
      await context.close();
    }
    {
      const { context, page } = await openFixture(viewport);
      await page.getByRole("heading", { name: "All friends", exact: true }).waitFor();
      await keyboardFocus(page, 'input[aria-label="Find a friend"]');
      await capture(page, `friends-${suffix}`);
      await page.getByRole("button", { name: "Pending", exact: true }).click();
      await page.getByText("Incoming friend request", { exact: true }).waitFor();
      await inViewport(page.getByRole("button", { name: "Accept request", exact: true }), "Accept request");
      await capture(page, `requests-${suffix}`);
      await page.locator(".conversation").filter({ hasText: "Nadia" }).click();
      await page.getByText(messages.at(-1).body, { exact: true }).waitFor();
      await keyboardFocus(page, 'input[aria-label="Message Nadia"]');
      await inViewport(page.locator(".composer"), "Message composer");
      await capture(page, `conversation-${suffix}`);
      await page.getByRole("button", { name: "Settings", exact: true }).click();
      await page.getByRole("dialog", { name: "Settings", exact: true }).waitFor();
      await inViewport(page.getByRole("button", { name: "Close", exact: true }), "Dialog close");
      await capture(page, `settings-${suffix}`);
      await context.close();
    }
    {
      const { context, page } = await openFixture(viewport, "empty");
      await page.locator(".empty-state").waitFor();
      await capture(page, `empty-${suffix}`);
      await context.close();
    }
    {
      const { context, page } = await openFixture(viewport, "call");
      await page.locator(".conversation").filter({ hasText: "Nadia" }).click();
      await page.getByText("Connected directly", { exact: true }).waitFor();
      await page.getByRole("button", { name: "Mute", exact: true }).click();
      await page.getByRole("button", { name: "Unmute", exact: true }).waitFor();
      await inViewport(page.getByRole("button", { name: "End call", exact: true }), "End call");
      await inViewport(page.locator(".composer"), "In-call message composer");
      await inViewport(page.getByLabel("Screen quality", { exact: true }), "Call options");
      await capture(page, `call-muted-${suffix}`);
      await context.close();
    }
  }
  assert.deepEqual(problems, [], "Fixture must not use unhandled API routes or have browser errors");
} finally {
  await writeFile(resolve(output, "verification.json"), JSON.stringify({ checks, problems, note: "CI fixtures only. No real accounts, messages, media, or network calls. Chromium layout does not establish native WebView2 or physical Android behavior." }, null, 2));
  await browser.close();
  await new Promise((done) => server.close(done));
}
console.log(`Verified ${checks.length} interface states with isolated fixtures`);
