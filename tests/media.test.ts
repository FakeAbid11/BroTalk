import { after, mock, test } from "node:test";
import assert from "node:assert/strict";
import { EventEmitter } from "node:events";
import { CallMedia, type LiveKitModule, type MediaState } from "../apps/windows/src/media.ts";
import type { Call } from "../packages/contracts/index.ts";
import type { NoisePipeline, NoisePipelineFactory } from "../apps/windows/src/noise-suppression.ts";

class TestStream {
  constructor(private tracks: MediaStreamTrack[] = []) {}
  getTracks() { return [...this.tracks]; }
  getTrackById(id: string) { return this.tracks.find((track) => track.id === id); }
  getAudioTracks() { return this.tracks.filter((track) => track.kind === "audio"); }
  getVideoTracks() { return this.tracks.filter((track) => track.kind === "video"); }
  addTrack(track: MediaStreamTrack) { this.tracks.push(track); }
  removeTrack(track: MediaStreamTrack) { this.tracks = this.tracks.filter((item) => item !== track); }
}
function track(kind: string): MediaStreamTrack {
  let ended = false;
  return {
    kind, id: `${kind}-test`, enabled: true,
    get readyState() { return ended ? "ended" : "live"; },
    stop() { ended = true; },
  } as unknown as MediaStreamTrack;
}
const stream = (...tracks: MediaStreamTrack[]) => new TestStream(tracks) as unknown as MediaStream;
const devices = {
  getUserMedia: async (): Promise<MediaStream> => { throw new Error("Unexpected media request"); },
  getDisplayMedia: async (): Promise<MediaStream> => { throw new Error("Unexpected display request"); },
};
const originals = ["MediaStream", "navigator"].map((key) => [key, Object.getOwnPropertyDescriptor(globalThis, key)] as const);
Object.defineProperty(globalThis, "MediaStream", { configurable: true, value: TestStream });
Object.defineProperty(globalThis, "navigator", { configurable: true, value: { mediaDevices: devices } });
const network = mock.method(globalThis, "fetch", async () => { throw new Error("Network unavailable"); });
after(() => {
  network.mock.restore();
  for (const [key, descriptor] of originals) {
    if (descriptor) Object.defineProperty(globalThis, key, descriptor);
    else Reflect.deleteProperty(globalThis, key);
  }
});

const call: Call = {
  id: "call", caller: "me", callee: "friend", kind: "voice", status: "active", transport: "direct",
  created_at: "2026-12-08T00:00:00Z", updated_at: "2026-12-08T00:00:00Z",
};
function pending() {
  let resolve!: (stream: MediaStream) => void;
  const promise = new Promise<MediaStream>((done) => { resolve = done; });
  return { promise, resolve };
}

function fakeLiveKit(connectWait: Promise<void> = Promise.resolve()) {
  class Audio extends EventEmitter {
    isMuted = false;
    source = "microphone";
    readonly initialized: Promise<void>;
    constructor(readonly mediaStreamTrack: MediaStreamTrack, _constraints?: unknown, readonly userProvided = true) {
      super();
      // Pinned SDK initializes raw.enabled asynchronously from its own mute flag.
      this.initialized = Promise.resolve().then(() => { mediaStreamTrack.enabled = !this.isMuted; });
    }
    async mute() {
      await this.initialized;
      if (this.isMuted) return this;
      this.isMuted = true;
      this.mediaStreamTrack.enabled = false;
      this.emit("muted");
      return this;
    }
    async unmute() {
      await this.initialized;
      if (!this.isMuted) return this;
      this.isMuted = false;
      this.mediaStreamTrack.enabled = true;
      this.emit("unmuted");
      return this;
    }
    stop() { this.mediaStreamTrack.stop(); }
  }
  const rooms: Room[] = [];
  let resolveCreated!: (room: Room) => void;
  const created = new Promise<Room>((resolve) => { resolveCreated = resolve; });
  class Room extends EventEmitter {
    connected = false;
    failNextPublish = false;
    failNextCameraPublish = false;
    failScreenAudio = false;
    displays: MediaStreamTrack[] = [];
    cameras: MediaStreamTrack[] = [];
    published: Audio[] = [];
    attempts: Array<{ enabled: boolean; sdkMuted: boolean; prepared: boolean }> = [];
    localParticipant = {
      publishTrack: async (value: Audio | MediaStreamTrack, options: { source: string }) => {
        assert.equal(this.connected, true, "must not publish into a connecting room");
        if (options.source === "camera") {
          if (this.failNextCameraPublish) { this.failNextCameraPublish = false; throw new Error("Publishing camera failed"); }
          this.cameras.push(value as MediaStreamTrack);
          return {};
        }
        if (options.source === "screen" || options.source === "screen-audio") {
          const display = value as MediaStreamTrack;
          if (options.source === "screen-audio" && this.failScreenAudio) throw new Error("Screen audio failed");
          assert.ok(!this.displays.some((item) => item.kind === display.kind), "duplicate display publication");
          this.displays.push(display);
          return {};
        }
        if (options.source !== "microphone") return {};
        if (this.failNextPublish) { this.failNextPublish = false; throw new Error("Publishing microphone failed"); }
        const audio = value instanceof Audio ? value : new Audio(value);
        await audio.initialized;
        this.attempts.push({ enabled: audio.mediaStreamTrack.enabled, sdkMuted: audio.isMuted, prepared: value instanceof Audio });
        this.published.push(audio);
        this.emit("localTrackPublished", { track: audio, source: "microphone" });
        return { track: audio, source: "microphone" };
      },
      unpublishTrack: async (value: Audio | MediaStreamTrack) => {
        this.displays = this.displays.filter((display) => display !== value);
        this.published = this.published.filter((audio) => audio !== value && audio.mediaStreamTrack !== value);
        this.cameras = this.cameras.filter((camera) => camera !== value);
      },
    };
    constructor(readonly options: { adaptiveStream: boolean }) { super(); rooms.push(this); resolveCreated(this); }
    async connect() { await connectWait; this.connected = true; }
    async disconnect() { this.connected = false; }
  }
  const sdk = {
    Room, LocalAudioTrack: Audio,
    Track: { Source: { Microphone: "microphone", Camera: "camera", ScreenShare: "screen", ScreenShareAudio: "screen-audio" } },
    TrackEvent: { Unmuted: "unmuted", Restarted: "restarted" },
    RoomEvent: { TrackSubscribed: "trackSubscribed", TrackUnsubscribed: "trackUnsubscribed",
      Reconnecting: "reconnecting", Reconnected: "reconnected", Disconnected: "disconnected", LocalTrackPublished: "localTrackPublished" },
  } as unknown as LiveKitModule;
  return { rooms, sdk, created };
}

test("mute before microphone permission resolves survives fallback SDK wrapping", async (t) => {
  const permission = pending(), microphone = track("audio"), fake = fakeLiveKit();
  t.mock.method(devices, "getUserMedia", () => permission.promise);
  t.mock.method(globalThis, "fetch", async () => Response.json({ url: "wss://example.invalid", token: "test" }));
  let state!: MediaState;
  const media = new CallMedia({ ...call, transport: "livekit" }, "me", (next) => { state = next; }, async () => fake.sdk);
  try {
    const starting = media.start();
    await media.toggleMute();
    permission.resolve(stream(microphone));
    await starting;
    assert.equal(microphone.enabled, false);
    assert.equal(state.muted, true);
    assert.deepEqual(fake.rooms[0].attempts, [{ enabled: false, sdkMuted: true, prepared: true }]);
    await media.toggleMute();
    assert.equal(microphone.enabled, true);
    assert.equal(state.muted, false);
  } finally { media.stop(); }
});

test("muted fallback microphone replacement publishes silent SDK state and ignores stale events", async (t) => {
  const first = track("audio"), second = track("audio"), fake = fakeLiveKit();
  let capture = first;
  t.mock.method(devices, "getUserMedia", async () => stream(capture));
  t.mock.method(globalThis, "fetch", async () => Response.json({ url: "wss://example.invalid", token: "test" }));
  const media = new CallMedia({ ...call, transport: "livekit" }, "me", () => {}, async () => fake.sdk);
  try {
    await media.start();
    await media.toggleMute();
    const room = fake.rooms[0], old = room.published[0];
    capture = second;
    await media.switchDevice("audioinput", "second");
    assert.equal(first.readyState, "ended");
    assert.equal(second.enabled, false);
    assert.equal(room.published.length, 1);
    assert.deepEqual(room.attempts[1], { enabled: false, sdkMuted: true, prepared: true });
    room.emit("localTrackPublished", { track: old, source: "microphone" });
    await media.toggleMute();
    assert.equal(second.enabled, true, "old publication cannot replace the new microphone owner");
    assert.equal(first.readyState, "ended");
  } finally { media.stop(); }
});

test("reconnect reapplies mute even when SDK claims a reenabled track is already muted", async (t) => {
  const microphone = track("audio"), fake = fakeLiveKit();
  t.mock.method(devices, "getUserMedia", async () => stream(microphone));
  t.mock.method(globalThis, "fetch", async () => Response.json({ url: "wss://example.invalid", token: "test" }));
  let state!: MediaState;
  const media = new CallMedia({ ...call, transport: "livekit" }, "me", (next) => { state = next; }, async () => fake.sdk);
  try {
    await media.start();
    await media.toggleMute();
    microphone.enabled = true;
    fake.rooms[0].emit("reconnected");
    assert.equal(microphone.enabled, false, "event must close capture before awaiting SDK work");
    // Joining a subsequent request also drains the event's serialized reconciliation.
    await media.toggleMute();
    await media.toggleMute();
    assert.equal(microphone.enabled, false);
    assert.equal(state.muted, true);
  } finally { media.stop(); }
});

test("changing microphone while fallback connects publishes only the latest capture once", { timeout: 3000 }, async (t) => {
  let resolveConnect!: () => void;
  const connection = new Promise<void>((resolve) => { resolveConnect = resolve; });
  const first = track("audio"), second = track("audio"), fake = fakeLiveKit(connection);
  let capture = first;
  t.mock.method(devices, "getUserMedia", async () => stream(capture));
  t.mock.method(globalThis, "fetch", async () => Response.json({ url: "wss://example.invalid", token: "test" }));
  const media = new CallMedia({ ...call, transport: "livekit" }, "me", () => {}, async () => fake.sdk);
  try {
    await media.toggleMute();
    const starting = media.start();
    await fake.created;
    capture = second;
    await media.switchDevice("audioinput", "second");
    assert.equal(fake.rooms[0].attempts.length, 0);
    resolveConnect();
    await starting;
    assert.equal(first.readyState, "ended");
    assert.equal(fake.rooms[0].attempts.length, 1);
    assert.equal(fake.rooms[0].published[0].mediaStreamTrack, second);
    assert.equal(second.enabled, false);
  } finally { resolveConnect(); media.stop(); }
});

test("late fallback connection after hangup cannot publish microphone audio", { timeout: 3000 }, async (t) => {
  let resolveConnect!: () => void;
  const connection = new Promise<void>((resolve) => { resolveConnect = resolve; });
  const microphone = track("audio"), fake = fakeLiveKit(connection);
  t.mock.method(devices, "getUserMedia", async () => stream(microphone));
  t.mock.method(globalThis, "fetch", async () => Response.json({ url: "wss://example.invalid", token: "test" }));
  const media = new CallMedia({ ...call, transport: "livekit" }, "me", () => {}, async () => fake.sdk);
  const starting = media.start();
  await fake.created;
  media.stop();
  resolveConnect();
  await starting;
  assert.equal(microphone.readyState, "ended");
  assert.equal(fake.rooms[0].attempts.length, 0);
});

test("failed microphone replacement retains the previous input for an explicit unmute retry", async (t) => {
  const first = track("audio"), second = track("audio"), fake = fakeLiveKit();
  first.getSettings = () => ({ deviceId: "first" });
  second.getSettings = () => ({ deviceId: "second" });
  let capture = first;
  t.mock.method(devices, "getUserMedia", async () => stream(capture));
  t.mock.method(globalThis, "fetch", async () => Response.json({ url: "wss://example.invalid", token: "test" }));
  let state!: MediaState;
  const media = new CallMedia({ ...call, transport: "livekit" }, "me", (next) => { state = next; }, async () => fake.sdk);
  try {
    await media.start();
    capture = second;
    fake.rooms[0].failNextPublish = true;
    await assert.rejects(media.switchDevice("audioinput", "second"), /Publishing microphone failed/);
    assert.equal(state.microphoneDevice, "first");
    assert.equal(first.readyState, "live");
    assert.equal(first.enabled, false);
    assert.equal(second.readyState, "ended");
    assert.equal(state.muted, true);
    await media.toggleMute();
    assert.equal(first.enabled, true);
    assert.equal(state.muted, false);
    assert.equal(state.microphone.available, true);
  } finally { media.stop(); }
});
test("hanging up while microphone permission is pending releases the eventual capture", async (t) => {
  const permission = pending(), microphone = track("audio");
  t.mock.method(devices, "getUserMedia", () => permission.promise);
  const media = new CallMedia(call, "me", () => {});
  const started = media.start();
  media.stop();
  permission.resolve(stream(microphone));
  await started;
  assert.equal(microphone.readyState, "ended");
});

test("a camera granted after hang-up is immediately released", async (t) => {
  const permission = pending(), camera = track("video");
  let requested!: () => void;
  const captureRequested = new Promise<void>((resolve) => { requested = resolve; });
  t.mock.method(devices, "getUserMedia", () => { requested(); return permission.promise; });
  const media = new CallMedia(call, "me", () => {});
  const enabled = media.enableCamera(true);
  await captureRequested;
  media.stop();
  permission.resolve(stream(camera));
  await enabled;
  assert.equal(camera.readyState, "ended");
});

test("turning video off releases the camera device", async (t) => {
  const camera = track("video");
  t.mock.method(devices, "getUserMedia", async () => stream(camera));
  const media = new CallMedia(call, "me", () => {});
  await media.enableCamera(true);
  await media.enableCamera(false);
  assert.equal(camera.readyState, "ended");
  media.stop();
});

test("selecting a camera while off remembers the device without opening capture", async (t) => {
  const camera = track("video");
  const capture = t.mock.method(devices, "getUserMedia", async (constraints?: MediaStreamConstraints) => {
    assert.deepEqual((constraints?.video as MediaTrackConstraints).deviceId, { exact: "preferred-camera" });
    return stream(camera);
  });
  const media = new CallMedia(call, "me", () => {});
  try {
    await media.switchDevice("videoinput", "preferred-camera");
    assert.equal(capture.mock.callCount(), 0);
    await media.enableCamera(true);
    assert.equal(capture.mock.callCount(), 1);
    await media.enableCamera(false);
    await media.switchDevice("videoinput", "another-camera");
    assert.equal(capture.mock.callCount(), 1);
    assert.equal(camera.readyState, "ended");
  } finally { media.stop(); }
});

test("hangup releases a provisional camera while old camera unpublication is pending", async (t) => {
  const microphone = track("audio"), first = track("video"), second = track("video"), fake = fakeLiveKit();
  let selected = first;
  t.mock.method(devices, "getUserMedia", async (constraints?: MediaStreamConstraints) => stream(constraints?.video ? selected : microphone));
  t.mock.method(globalThis, "fetch", async () => Response.json({ url: "wss://example.invalid", token: "test" }));
  const media = new CallMedia({ ...call, kind: "video", transport: "livekit" }, "me", () => {}, async () => fake.sdk);
  let release!: () => void, entered!: () => void;
  const waiting = new Promise<void>((resolve) => { release = resolve; });
  const reached = new Promise<void>((resolve) => { entered = resolve; });
  try {
    await media.start();
    const room = fake.rooms[0], original = room.localParticipant.unpublishTrack;
    t.mock.method(room.localParticipant, "unpublishTrack", async (value: Parameters<typeof original>[0]) => {
      if (value === first) { entered(); await waiting; }
      await original(value);
    });
    selected = second;
    const changing = media.switchDevice("videoinput", "second");
    await reached;
    assert.equal(second.readyState, "live");
    media.stop();
    assert.equal(second.readyState, "ended", "stop owns provisional capture before SDK completes");
    release();
    await changing;
    assert.equal(room.cameras.includes(second), false, "late unpublish cannot publish another camera");
  } finally { release(); media.stop(); }
});

test("failed camera publication releases replacement capture and keeps camera off", async (t) => {
  const microphone = track("audio"), first = track("video"), second = track("video"), fake = fakeLiveKit();
  let selected = first, state!: MediaState;
  t.mock.method(devices, "getUserMedia", async (constraints?: MediaStreamConstraints) => stream(constraints?.video ? selected : microphone));
  t.mock.method(globalThis, "fetch", async () => Response.json({ url: "wss://example.invalid", token: "test" }));
  const media = new CallMedia({ ...call, kind: "video", transport: "livekit" }, "me", (next) => { state = next; }, async () => fake.sdk);
  try {
    await media.start();
    selected = second;
    fake.rooms[0].failNextCameraPublish = true;
    await assert.rejects(media.switchDevice("videoinput", "second"), /Publishing camera failed/);
    assert.equal(first.readyState, "ended");
    assert.equal(second.readyState, "ended");
    assert.equal(state.camera, false);
    assert.deepEqual(state.local.getVideoTracks(), []);
  } finally { media.stop(); }
});

test("camera off during publication releases capture immediately and rejects late success", async (t) => {
  const microphone = track("audio"), camera = track("video"), fake = fakeLiveKit();
  t.mock.method(devices, "getUserMedia", async (constraints?: MediaStreamConstraints) => stream(constraints?.video ? camera : microphone));
  t.mock.method(globalThis, "fetch", async () => Response.json({ url: "wss://example.invalid", token: "test" }));
  let state!: MediaState, release!: () => void, entered!: () => void;
  const waiting = new Promise<void>((resolve) => { release = resolve; });
  const reached = new Promise<void>((resolve) => { entered = resolve; });
  const media = new CallMedia({ ...call, transport: "livekit" }, "me", (next) => { state = next; }, async () => fake.sdk);
  try {
    await media.start();
    const room = fake.rooms[0], original = room.localParticipant.publishTrack;
    t.mock.method(room.localParticipant, "publishTrack", async (value: Parameters<typeof original>[0], options: Parameters<typeof original>[1]) => {
      if (options.source === "camera") { entered(); await waiting; }
      return original(value, options);
    });
    const enabling = media.enableCamera(true);
    await reached;
    const disabling = media.enableCamera(false);
    assert.equal(camera.readyState, "ended");
    release();
    await Promise.all([enabling, disabling]);
    assert.equal(state.camera, false);
    assert.deepEqual(room.cameras, []);
  } finally { release(); media.stop(); }
});

test("fallback retries temporary failures three times then ends locally", { timeout: 8000 }, async (t) => {
  const microphone = track("audio"), fake = fakeLiveKit();
  t.mock.method(devices, "getUserMedia", async () => stream(microphone));
  let attempts = 0, ended = 0;
  t.mock.method(globalThis, "fetch", async (_url: unknown, options?: RequestInit) => {
    const { action } = JSON.parse(options!.body as string);
    if (action === "call_token") { attempts++; throw new Error("Temporary network outage"); }
    return Response.json({ ...call, transport: "livekit" });
  });
  const media = new CallMedia({ ...call, transport: "livekit" }, "me", () => {}, async () => fake.sdk, () => { ended++; });
  await media.start();
  assert.equal(attempts, 3);
  assert.equal(ended, 1);
  assert.equal(microphone.readyState, "ended");
  await media.update({ ...call, transport: "livekit" });
  assert.equal(attempts, 3, "a late snapshot cannot revive exhausted recovery");
});

test("temporary fallback failure preserves mute and camera-off intent", { timeout: 5000 }, async (t) => {
  const microphone = track("audio"), fake = fakeLiveKit();
  const capture = t.mock.method(devices, "getUserMedia", async (constraints?: MediaStreamConstraints) => {
    assert.equal(constraints?.video, false);
    return stream(microphone);
  });
  let attempts = 0, state!: MediaState;
  t.mock.method(globalThis, "fetch", async (_url: unknown, options?: RequestInit) => {
    const { action } = JSON.parse(options!.body as string);
    if (action === "call_token" && ++attempts === 1) throw new Error("Temporary outage");
    return Response.json(action === "call_token" ? { url: "wss://example.invalid", token: "test" } : { ...call, transport: "livekit" });
  });
  const media = new CallMedia({ ...call, transport: "livekit" }, "me", (next) => { state = next; }, async () => fake.sdk);
  try {
    await media.toggleMute();
    await media.enableCamera(false);
    await media.start();
    assert.equal(attempts, 2);
    assert.equal(capture.mock.callCount(), 1);
    assert.equal(state.muted, true);
    assert.equal(state.camera, false);
    assert.equal(microphone.enabled, false);
    assert.equal(state.status, "Connected through fallback");
  } finally { media.stop(); }
});

test("permission denial ends immediately without recovery attempts", async (t) => {
  const capture = t.mock.method(devices, "getUserMedia", async () => { throw new DOMException("Permission denied", "NotAllowedError"); });
  let ended = 0;
  const media = new CallMedia(call, "me", () => {}, undefined, () => { ended++; });
  await media.start();
  assert.equal(capture.mock.callCount(), 1);
  assert.equal(ended, 1);
});

test("disconnect during fallback publication retries instead of reporting a dead room as connected", { timeout: 5000 }, async (t) => {
  const first = track("audio"), second = track("audio"), fake = fakeLiveKit();
  let captures = 0, state!: MediaState;
  t.mock.method(devices, "getUserMedia", async () => stream(++captures === 1 ? first : second));
  t.mock.method(globalThis, "fetch", async () => Response.json({ url: "wss://example.invalid", token: "test" }));
  const media = new CallMedia({ ...call, transport: "livekit" }, "me", (next) => { state = next; }, async () => fake.sdk);
  try {
    await media.toggleMute();
    const starting = media.start();
    const room = await fake.created, original = room.localParticipant.publishTrack;
    t.mock.method(room.localParticipant, "publishTrack", async (value: Parameters<typeof original>[0], options: Parameters<typeof original>[1]) => {
      const result = await original(value, options);
      room.emit("disconnected");
      return result;
    });
    await starting;
    assert.equal(fake.rooms.length, 2);
    assert.equal(first.readyState, "ended");
    assert.equal(second.enabled, false);
    assert.equal(state.muted, true);
    assert.equal(state.status, "Connected through fallback");
  } finally { media.stop(); }
});

test("sharing waits for microphone permission and a usable connection before opening the picker", async (t) => {
  const permission = pending(), fake = fakeLiveKit();
  t.mock.method(devices, "getUserMedia", () => permission.promise);
  const picker = t.mock.method(devices, "getDisplayMedia", async () => stream(track("video")));
  t.mock.method(globalThis, "fetch", async () => Response.json({ url: "wss://example.invalid", token: "test" }));
  let state!: MediaState;
  const media = new CallMedia({ ...call, transport: "livekit" }, "me", (next) => { state = next; }, async () => fake.sdk);
  try {
    const starting = media.start();
    await assert.rejects(media.share("1080p", 30), /Wait for the call/);
    assert.equal(picker.mock.callCount(), 0);
    permission.resolve(stream(track("audio")));
    await starting;
    assert.equal(state.canShare, true);
    assert.equal(fake.rooms[0].options.adaptiveStream, false, "raw MediaStreams cannot signal SDK element visibility");
    const camera = track("video"), screen = track("video");
    fake.rooms[0].emit("trackSubscribed", { mediaStreamTrack: camera }, { source: "camera" });
    fake.rooms[0].emit("trackSubscribed", { mediaStreamTrack: screen }, { source: "screen" });
    assert.deepEqual(state.remote.getVideoTracks(), [camera]);
    assert.deepEqual(state.screen.getVideoTracks(), [screen]);
    assert.equal(state.receivingScreen, true);
    await media.share("1080p", 30);
    assert.equal(picker.mock.callCount(), 1);
    assert.equal(state.sharing, true);
  } finally { media.stop(); }
});

test("screen permission completing after hang-up cannot leave capture running", async (t) => {
  const permission = pending(), video = track("video"), audio = track("audio");
  t.mock.method(devices, "getDisplayMedia", () => permission.promise);
  t.mock.method(devices, "getUserMedia", async () => stream(track("audio")));
  t.mock.method(globalThis, "fetch", async () => Response.json({ url: "wss://example.invalid", token: "test" }));
  const fake = fakeLiveKit();
  const media = new CallMedia({ ...call, transport: "livekit" }, "me", () => {}, async () => fake.sdk);
  await media.start();
  const sharing = media.share("1080p", 30);
  media.stop();
  permission.resolve(stream(video, audio));
  await sharing;
  assert.equal(video.readyState, "ended");
  assert.equal(audio.readyState, "ended");
});

test("a failed screen-share announcement releases both screen and audio capture", async (t) => {
  const video = track("video"), audio = track("audio");
  t.mock.method(devices, "getDisplayMedia", async () => stream(video, audio));
  t.mock.method(devices, "getUserMedia", async () => stream(track("audio")));
  t.mock.method(globalThis, "fetch", async (_url: string | URL | Request, init?: RequestInit) => {
    if (JSON.parse(init!.body as string).action === "call_media") throw new Error("Network unavailable");
    return Response.json({ url: "wss://example.invalid", token: "test" });
  });
  const fake = fakeLiveKit(), states: MediaState[] = [];
  const media = new CallMedia({ ...call, transport: "livekit" }, "me", (next) => states.push(next), async () => fake.sdk);
  await media.start();
  await assert.rejects(media.share("1080p", 30), /Network unavailable/);
  assert.equal(states.some((state) => state.sharing), false);
  assert.equal(video.readyState, "ended");
  assert.equal(audio.readyState, "ended");
  media.stop();
});

test("stopping releases capture immediately and waits for a delayed start announcement", async (t) => {
  const fake = fakeLiveKit(), video = track("video"), audio = track("audio");
  const sent: boolean[] = [], received: boolean[] = [];
  let started!: () => void, deliver!: () => void, state!: MediaState;
  const inFlight = new Promise<void>(resolve => { started = resolve; });
  const delayed = new Promise<void>(resolve => { deliver = resolve; });
  t.mock.method(devices, "getUserMedia", async () => stream(track("audio")));
  t.mock.method(devices, "getDisplayMedia", async () => stream(video, audio));
  t.mock.method(globalThis, "fetch", async (_url: string | URL | Request, init?: RequestInit) => {
    const { action, body } = JSON.parse(init!.body as string);
    if (action === "call_media") {
      sent.push(body.sharing);
      if (body.sharing) { started(); await delayed; }
      received.push(body.sharing);
    }
    return Response.json({ url: "wss://example.invalid", token: "test" });
  });
  const media = new CallMedia({ ...call, transport: "livekit" }, "me", next => { state = next; }, async () => fake.sdk);
  try {
    await media.start();
    const starting = media.share("Auto", 30);
    await inFlight;
    const stopping = media.stopShare();
    assert.equal(video.readyState, "ended");
    assert.equal(audio.readyState, "ended");
    await new Promise<void>(resolve => setImmediate(resolve));
    assert.deepEqual(sent, [true]);
    assert.deepEqual(fake.rooms[0].displays, []);
    deliver();
    await Promise.all([starting, stopping]);
    assert.deepEqual(received, [true, false]);
    assert.equal(state.sharing, false);
    assert.equal(state.canShare, true);
  } finally { deliver(); media.stop(); }
});

test("LiveKit publishes screen video first even when the first track is ended audio", async (t) => {
  const fake = fakeLiveKit(), video = track("video"), audio = track("audio");
  audio.stop();
  let selection = stream(audio, video), state!: MediaState;
  t.mock.method(devices, "getUserMedia", async () => stream(track("audio")));
  t.mock.method(devices, "getDisplayMedia", async () => selection);
  t.mock.method(globalThis, "fetch", async () => Response.json({ url: "wss://example.invalid", token: "test" }));
  const media = new CallMedia({ ...call, transport: "livekit" }, "me", next => { state = next; }, async () => fake.sdk);
  try {
    await media.start();
    await media.share("Auto", 30);
    assert.deepEqual(fake.rooms[0].displays, [video]);
    assert.equal(state.sharing, true);
    const nextVideo = track("video"), nextAudio = track("audio");
    selection = stream(nextAudio, nextVideo);
    await media.changeScreen("Auto", 30);
    assert.deepEqual(fake.rooms[0].displays, [nextVideo, nextAudio]);
    await media.stopShare();
    assert.deepEqual(fake.rooms[0].displays, []);
  } finally { media.stop(); }
});

test("changing a LiveKit share keeps the call active, removes old audio and ignores stale end events", async (t) => {
  const fake = fakeLiveKit(), announced: boolean[] = [];
  const first = track("video"), audio = track("audio"), second = track("video");
  let selection = stream(first, audio), state!: MediaState;
  t.mock.method(devices, "getUserMedia", async () => stream(track("audio")));
  t.mock.method(devices, "getDisplayMedia", async () => selection);
  t.mock.method(globalThis, "fetch", async (_url: string | URL | Request, init?: RequestInit) => {
    const request = JSON.parse(init!.body as string);
    if (request.action === "call_media") announced.push(request.body.sharing);
    return Response.json({ url: "wss://example.invalid", token: "test" });
  });
  const media = new CallMedia({ ...call, transport: "livekit" }, "me", (next) => { state = next; }, async () => fake.sdk);
  try {
    await media.start();
    await media.share("1080p", 30);
    const room = fake.rooms[0];
    assert.deepEqual(room.displays, [first, audio]);
    const ended = first.onended;
    selection = stream(second);
    await media.changeScreen("720p", 60);
    ended?.call(first, new Event("ended"));
    assert.equal(first.readyState, "ended");
    assert.equal(audio.readyState, "ended");
    assert.equal(second.readyState, "live");
    assert.deepEqual(room.displays, [second]);
    assert.equal(state.sharing, true);
    assert.deepEqual(announced, [true]);

    const third = track("video"), nextAudio = track("audio");
    selection = stream(third, nextAudio);
    room.failScreenAudio = true;
    await assert.rejects(media.changeScreen("1080p", 30), /Screen audio failed/);
    assert.equal(state.sharing, false);
    assert.deepEqual(announced, [true, false]);
    assert.deepEqual(room.displays, []);
    for (const item of [second, third, nextAudio]) assert.equal(item.readyState, "ended");
    assert.equal(room.published.length, 1, "microphone remains connected");
  } finally { media.stop(); }
});

test("cancelling keeps the old share and a late choice cannot restart a stopped share", async (t) => {
  const fake = fakeLiveKit(), choice = pending(), first = track("video"), late = track("video");
  let state!: MediaState, attempt = 0;
  t.mock.method(devices, "getUserMedia", async () => stream(track("audio")));
  t.mock.method(devices, "getDisplayMedia", async () => {
    attempt++;
    if (attempt === 1) return stream(first);
    if (attempt === 2) throw new DOMException("Cancelled", "AbortError");
    return choice.promise;
  });
  t.mock.method(globalThis, "fetch", async () => Response.json({ url: "wss://example.invalid", token: "test" }));
  const media = new CallMedia({ ...call, transport: "livekit" }, "me", (next) => { state = next; }, async () => fake.sdk);
  try {
    await media.start();
    await media.share("Auto", 30);
    await media.changeScreen("Auto", 30);
    assert.equal(first.readyState, "live");
    assert.equal(state.sharing, true);
    const changing = media.changeScreen("Auto", 30);
    assert.equal(state.canShare, false);
    await media.stopShare();
    choice.resolve(stream(late));
    await changing;
    assert.equal(first.readyState, "ended");
    assert.equal(late.readyState, "ended");
    assert.equal(state.sharing, false);
    assert.equal(state.canShare, true);
    assert.deepEqual(fake.rooms[0].displays, []);
  } finally { media.stop(); }
});

test("both call roles use negotiated senders and keep idle screen receivers out of the main video", async (t) => {
  class Peer {
    connectionState = "connected";
    transceivers: RTCRtpTransceiver[] = [];
    precreatedAtOffer = -1;
    remoteDescription?: RTCSessionDescriptionInit;
    ontrack?: (event: RTCTrackEvent) => void;
    addTransceiver(value: string | MediaStreamTrack) {
      const transceiver = {
        mid: null,
        direction: "sendrecv",
        receiver: { track: track(typeof value === "string" ? value : value.kind) },
        sender: {
          track: typeof value === "string" ? null : value,
          async replaceTrack(next: MediaStreamTrack | null) { this.track = next; },
          getParameters() { return { encodings: [{}] }; },
          async setParameters() {},
          setStreams() {},
        },
      } as unknown as RTCRtpTransceiver;
      this.transceivers.push(transceiver);
      return transceiver;
    }
    getTransceivers() { return this.transceivers; }
    receiveVideo() {
      for (const index of [1, 2]) {
        const transceiver = this.transceivers[index];
        this.ontrack!({ track: transceiver.receiver.track, transceiver } as RTCTrackEvent);
      }
    }
    async setRemoteDescription(description: RTCSessionDescriptionInit) {
      this.precreatedAtOffer = this.transceivers.length;
      // An incoming offer creates new slots; unassociated addTransceiver slots
      // are not reused. Fire ontrack before the promise resolves, like WebRTC.
      for (const kind of ["audio", "video", "video", "audio"])
        this.addTransceiver(kind).direction = "recvonly";
      this.remoteDescription = description;
      this.receiveVideo();
    }
    async createOffer() { return { type: "offer", sdp: "test-offer" }; }
    async createAnswer() { return { type: "answer", sdp: "test-answer" }; }
    async setLocalDescription() {}
    close() {}
  }
  const descriptor = Object.getOwnPropertyDescriptor(globalThis, "RTCPeerConnection");
  let peer!: Peer;
  Object.defineProperty(globalThis, "RTCPeerConnection", {
    configurable: true,
    value: class extends Peer { constructor() { super(); peer = this; } },
  });
  t.after(() => {
    if (descriptor) Object.defineProperty(globalThis, "RTCPeerConnection", descriptor);
    else Reflect.deleteProperty(globalThis, "RTCPeerConnection");
  });
  let microphone: MediaStreamTrack, localCamera: MediaStreamTrack;
  let display: Promise<MediaStream>;
  t.mock.method(devices, "getDisplayMedia", () => display);
  t.mock.method(devices, "getUserMedia", async (constraints?: MediaStreamConstraints) =>
    stream(constraints?.video ? localCamera : microphone));
  let answerSent = () => {};
  t.mock.method(globalThis, "fetch", async (_url: string | URL | Request, init?: RequestInit) => {
    const request = JSON.parse(init!.body as string);
    if (request.action === "signals")
      return Response.json([{ id: 1, payload: { type: "offer", sdp: "test-offer" } }]);
    if (request.action === "call_token") return Response.json({ url: "wss://example.invalid", token: "test" });
    if (request.action === "signal" && request.body.payload.type === "answer") answerSent();
    return Response.json(null);
  });

  for (const me of [call.caller, call.callee]) {
    microphone = track("audio");
    localCamera = track("video");
    let state!: MediaState;
    const videoCall = { ...call, kind: "video" as const };
    const fake = fakeLiveKit();
    const media = new CallMedia(videoCall, me, (next) => { state = next; }, async () => fake.sdk);
    const answered = new Promise<void>((resolve) => { answerSent = resolve; });
    try {
      await media.start();
      if (me === call.callee) {
        let timeout!: ReturnType<typeof setTimeout>;
        try {
          await Promise.race([answered, new Promise((_, reject) => {
            timeout = setTimeout(() => reject(new Error("The answer was not sent")), 2000);
          })]);
        } finally { clearTimeout(timeout); }
        assert.equal(peer.precreatedAtOffer, 0, "answerer must adopt offered slots");
      } else peer.receiveVideo();
      assert.equal(peer.transceivers.length, 4);
      assert.equal(peer.transceivers[0].sender.track, microphone);
      assert.equal(peer.transceivers[1].sender.track, localCamera);
      assert.ok(peer.transceivers.every((item) => item.direction === "sendrecv"));
      const camera = peer.transceivers[1].receiver.track;
      const screen = peer.transceivers[2].receiver.track;
      assert.deepEqual(state.remote.getVideoTracks(), [camera]);
      assert.deepEqual(state.screen.getVideoTracks(), [screen]);
      assert.equal(state.receivingScreen, false, "reserved receiver must not shrink the camera");

      const localFlag = me === call.caller ? "caller_sharing" : "callee_sharing";
      const remoteFlag = me === call.caller ? "callee_sharing" : "caller_sharing";
      await media.update({ ...call, [localFlag]: true });
      assert.equal(state.receivingScreen, false, "local sharing must not select the remote screen");
      await media.update({ ...call, [remoteFlag]: true });
      assert.equal(state.receivingScreen, true);
      await media.update({ ...call, [remoteFlag]: false });
      assert.equal(state.receivingScreen, false, "stopping restores the camera even if the receiver remains");
      assert.deepEqual(state.remote.getVideoTracks(), [camera]);
      await media.toggleMute();
      assert.equal(microphone.enabled, false, "direct mute must disable the outgoing microphone");
      const monitor = track("video"), audio = track("audio"), windowTrack = track("video");
      display = Promise.resolve(stream(monitor, audio));
      await media.share("1080p", 30);
      assert.equal(peer.transceivers[3].sender.track, audio);
      display = Promise.resolve(stream(windowTrack));
      await media.changeScreen("720p", 60);
      assert.equal(peer.transceivers[2].sender.track, windowTrack);
      assert.equal(peer.transceivers[3].sender.track, null);
      assert.equal(monitor.readyState, "ended");
      assert.equal(audio.readyState, "ended");
      const choice = pending(), late = track("video");
      display = choice.promise;
      const changing = media.changeScreen("720p", 60);
      await media.update({ ...videoCall, transport: "livekit" });
      choice.resolve(stream(late));
      await assert.rejects(changing, /connection changed/);
      assert.equal(late.readyState, "ended");
      assert.deepEqual(fake.rooms[0].displays, [windowTrack]);
      assert.equal(microphone.enabled, false, "switching to fallback must preserve mute");
      assert.equal(state.muted, true);
      assert.deepEqual(fake.rooms[0].attempts, [{ enabled: false, sdkMuted: true, prepared: true }]);
    } finally {
      media.stop();
    }
  }
});

function fakeNoisePipeline(output: MediaStreamTrack): NoisePipeline {
  return { output, async setEnabled() {}, async setMuted() {}, stop() { output.enabled = false; output.stop(); } };
}

test("AI microphone publication owns raw and processed tracks through muted replacement", async (t) => {
  const raw = track("audio"), replacement = track("audio"), output = track("audio"), nextOutput = track("audio");
  const fake = fakeLiveKit(), pipelines = [fakeNoisePipeline(output), fakeNoisePipeline(nextOutput)];
  const requests: MediaStreamConstraints[] = [];
  let selected = raw, state!: MediaState;
  t.mock.method(devices, "getUserMedia", async (constraints?: MediaStreamConstraints) => {
    requests.push(constraints!);
    return stream(selected);
  });
  t.mock.method(globalThis, "fetch", async () => Response.json({ url: "wss://example.invalid", token: "test" }));
  const factory: NoisePipelineFactory = async (source) => {
    assert.equal(source.enabled, false, "raw capture is closed before processor initialization");
    return pipelines.shift();
  };
  const media = new CallMedia({ ...call, transport: "livekit" }, "me", (next) => { state = next; }, async () => fake.sdk, () => {}, factory);
  try {
    await media.start();
    assert.equal(state.noiseSuppression.status, "ai");
    assert.equal(fake.rooms[0].published[0].mediaStreamTrack, output);
    await media.toggleMute();
    assert.equal(raw.enabled, false);
    assert.equal(output.enabled, false);
    selected = replacement;
    await media.switchDevice("audioinput", "second");
    assert.equal(replacement.enabled, false);
    assert.equal(nextOutput.enabled, false);
    assert.equal(raw.readyState, "ended");
    assert.equal(output.readyState, "ended");
    await media.setNoiseSuppression(false);
    assert.equal(state.noiseSuppression.status, "off");
    assert.equal(state.muted, true);
    assert.equal(nextOutput.enabled, false, "bypassing AI cannot reopen a muted output");
    for (const request of requests) {
      const audio = request.audio as MediaTrackConstraints;
      assert.equal(audio.echoCancellation, true);
      assert.equal(audio.autoGainControl, true);
      assert.equal(audio.noiseSuppression, true, "every newly acquired source starts with basic cleanup");
    }
    assert.deepEqual((requests[1].audio as MediaTrackConstraints).deviceId, { exact: "second" });
  } finally { media.stop(); }
  assert.equal(replacement.readyState, "ended");
  assert.equal(nextOutput.readyState, "ended");
});

test("hangup aborts processor initialization immediately and releases a late processed output", { timeout: 3000 }, async (t) => {
  const raw = track("audio"), output = track("audio"), fake = fakeLiveKit();
  let resolve!: (pipeline: NoisePipeline) => void, entered!: () => void, signal!: AbortSignal;
  const initializing = new Promise<NoisePipeline>((done) => { resolve = done; });
  const reached = new Promise<void>((done) => { entered = done; });
  t.mock.method(devices, "getUserMedia", async () => stream(raw));
  const factory: NoisePipelineFactory = async (_raw, _enabled, aborted) => { signal = aborted; entered(); return initializing; };
  const media = new CallMedia({ ...call, transport: "livekit" }, "me", () => {}, async () => fake.sdk, () => {}, factory);
  const starting = media.start();
  await reached;
  media.stop();
  assert.equal(signal.aborted, true);
  assert.equal(raw.readyState, "ended");
  await starting;
  let released!: () => void;
  const stopped = new Promise<void>((done) => { released = done; });
  const pipeline = fakeNoisePipeline(output);
  resolve({ ...pipeline, stop() { pipeline.stop(); released(); } });
  await stopped;
  assert.equal(output.readyState, "ended");
  assert.equal(fake.rooms.length, 0, "late noise processing cannot create or publish into a call");
});

test("processor configuration shares the startup deadline and stops its provisional output", async (t) => {
  t.mock.timers.enable({ apis: ["setTimeout"] });
  const raw = track("audio"), output = track("audio"), fake = fakeLiveKit();
  let entered!: () => void, finish!: () => void, state!: MediaState;
  const reached = new Promise<void>((done) => { entered = done; });
  const configuring = new Promise<void>((done) => { finish = done; });
  const pipeline = fakeNoisePipeline(output);
  t.mock.method(devices, "getUserMedia", async () => stream(raw));
  t.mock.method(globalThis, "fetch", async () => Response.json({ url: "wss://example.invalid", token: "test" }));
  const factory: NoisePipelineFactory = async () => ({ ...pipeline, setEnabled() { entered(); return configuring; } });
  const media = new CallMedia({ ...call, transport: "livekit" }, "me", (next) => { state = next; }, async () => fake.sdk, () => {}, factory);
  try {
    await media.toggleMute();
    const starting = media.start();
    await reached;
    t.mock.timers.tick(8000);
    await starting;
    assert.equal(output.readyState, "ended");
    assert.equal(raw.enabled, false);
    assert.equal(state.noiseSuppression.status, "basic");
    assert.match(state.noiseSuppression.error, /unavailable/);
    assert.equal(fake.rooms[0].published[0].mediaStreamTrack, raw);
    finish();
    await configuring;
    assert.equal(output.readyState, "ended");
  } finally { finish(); media.stop(); }
});

test("superseding a microphone aborts its processor without delaying the newest device", { timeout: 3000 }, async (t) => {
  const raw = track("audio"), stale = track("audio"), newest = track("audio");
  const output = track("audio"), staleOutput = track("audio"), newestOutput = track("audio");
  const fake = fakeLiveKit();
  let selected = raw, entered!: () => void, complete!: (pipeline: NoisePipeline) => void, staleSignal!: AbortSignal;
  const reached = new Promise<void>((done) => { entered = done; });
  const loading = new Promise<NoisePipeline>((done) => { complete = done; });
  t.mock.method(devices, "getUserMedia", async () => stream(selected));
  t.mock.method(globalThis, "fetch", async () => Response.json({ url: "wss://example.invalid", token: "test" }));
  const factory: NoisePipelineFactory = async (source, _enabled, signal) => {
    if (source === stale) { staleSignal = signal; entered(); return loading; }
    return fakeNoisePipeline(source === raw ? output : newestOutput);
  };
  const media = new CallMedia({ ...call, transport: "livekit" }, "me", () => {}, async () => fake.sdk, () => {}, factory);
  try {
    await media.start();
    await media.toggleMute();
    selected = stale;
    const replacing = media.switchDevice("audioinput", "stale");
    await reached;
    selected = newest;
    await media.switchDevice("audioinput", "newest");
    await replacing;
    assert.equal(staleSignal.aborted, true);
    assert.equal(stale.readyState, "ended");
    assert.equal(fake.rooms[0].published[0].mediaStreamTrack, newestOutput);
    assert.equal(newest.enabled, false);
    assert.equal(newestOutput.enabled, false);
    let released!: () => void;
    const stopped = new Promise<void>((done) => { released = done; });
    const pipeline = fakeNoisePipeline(staleOutput);
    complete({ ...pipeline, stop() { pipeline.stop(); released(); } });
    await stopped;
    assert.equal(staleOutput.readyState, "ended");
  } finally { complete(fakeNoisePipeline(staleOutput)); media.stop(); }
});

test("processor initialization failure keeps a muted call on basic filtering", async (t) => {
  const raw = track("audio"), fake = fakeLiveKit();
  let state!: MediaState;
  t.mock.method(devices, "getUserMedia", async () => stream(raw));
  t.mock.method(globalThis, "fetch", async () => Response.json({ url: "wss://example.invalid", token: "test" }));
  const factory: NoisePipelineFactory = async () => { throw new Error("Unsupported audio worklet"); };
  const media = new CallMedia({ ...call, transport: "livekit" }, "me", (next) => { state = next; }, async () => fake.sdk, () => {}, factory);
  try {
    await media.toggleMute();
    await media.start();
    assert.equal(state.noiseSuppression.status, "basic");
    assert.match(state.noiseSuppression.error, /unavailable/);
    assert.equal(raw.enabled, false);
    assert.equal(state.muted, true);
    assert.equal(fake.rooms[0].published[0].mediaStreamTrack, raw);
  } finally { media.stop(); }
});

test("unsupported browser noise constraints do not disable the RNNoise pipeline", async (t) => {
  const raw = track("audio"), output = track("audio"), fake = fakeLiveKit();
  let state!: MediaState;
  raw.applyConstraints = async () => { throw Object.assign(new Error("Cannot satisfy constraints"), { name: "OverconstrainedError" }); };
  t.mock.method(devices, "getUserMedia", async () => stream(raw));
  t.mock.method(globalThis, "fetch", async () => Response.json({ url: "wss://example.invalid", token: "test" }));
  const media = new CallMedia({ ...call, transport: "livekit" }, "me", (next) => { state = next; }, async () => fake.sdk, () => {}, async () => fakeNoisePipeline(output));
  try {
    await media.start();
    assert.equal(state.noiseSuppression.status, "ai");
    assert.equal(fake.rooms[0].published[0].mediaStreamTrack, output);
    assert.equal(state.noiseSuppression.error, "");
  } finally { media.stop(); }
});

test("stalled noise constraints time out and recover without reopening a muted microphone", async (t) => {
  t.mock.timers.enable({ apis: ["setTimeout"] });
  const raw = track("audio"), replacement = track("audio"), output = track("audio"), fake = fakeLiveKit();
  let selected = raw, entered!: () => void, finish!: () => void, state!: MediaState;
  const reached = new Promise<void>((done) => { entered = done; });
  const constraints = new Promise<void>((done) => { finish = done; });
  t.mock.method(devices, "getUserMedia", async () => stream(selected));
  t.mock.method(globalThis, "fetch", async () => Response.json({ url: "wss://example.invalid", token: "test" }));
  const media = new CallMedia({ ...call, transport: "livekit" }, "me", (next) => { state = next; }, async () => fake.sdk, () => {}, async () => fakeNoisePipeline(output));
  try {
    await media.start();
    await media.toggleMute();
    raw.applyConstraints = () => { entered(); return constraints; };
    selected = replacement;
    const changing = media.setNoiseSuppression(true);
    await reached;
    t.mock.timers.tick(8000);
    await changing;
    assert.equal(state.noiseSuppression.status, "basic");
    assert.equal(raw.readyState, "ended");
    assert.equal(output.readyState, "ended");
    assert.equal(replacement.enabled, false);
    finish();
    await constraints;
    assert.equal(replacement.enabled, false, "late constraints cannot apply stale unmute intent");
  } finally { finish(); media.stop(); }
});

for (const muted of [false, true]) {
  test(`processor failure before device adoption preserves ${muted ? "muted" : "unmuted"} intent on gated basic capture`, { timeout: 3000 }, async (t) => {
    const raw = track("audio"), replacement = track("audio"), output = track("audio"), nextOutput = track("audio"), fake = fakeLiveKit();
    let selected = raw, state!: MediaState, fail!: () => void, replacing = false, failed = false, stopped = false;
    const constraints: boolean[] = [];
    replacement.applyConstraints = async (value) => { constraints.push(!!value?.noiseSuppression); };
    t.mock.method(devices, "getUserMedia", async () => stream(selected));
    t.mock.method(globalThis, "fetch", async () => Response.json({ url: "wss://example.invalid", token: "test" }));
    const candidate: NoisePipeline = {
      output: nextOutput,
      async setEnabled() { if (stopped) throw new Error("Noise suppression is unavailable"); },
      async setMuted() { if (stopped) throw new Error("Noise suppression is unavailable"); },
      stop() { stopped = true; nextOutput.enabled = false; nextOutput.stop(); },
    };
    const factory: NoisePipelineFactory = async (source, _enabled, _signal, failure) => {
      if (source === raw) return fakeNoisePipeline(output);
      fail = () => { candidate.stop(); failure(); };
      return candidate;
    };
    const media = new CallMedia({ ...call, transport: "livekit" }, "me", (next) => {
      state = next;
      // Preparation emits after installing its output, immediately before adoption queues.
      if (replacing && !failed && next.noiseSuppression.status !== "starting") {
        failed = true;
        assert.equal(replacement.enabled, false, "a provisional capture is still gated");
        fail();
        assert.equal(replacement.enabled, false, "basic fallback cannot open the provisional source");
      }
    }, async () => fake.sdk, () => {}, factory);
    try {
      await media.start();
      if (muted) await media.toggleMute();
      selected = replacement;
      replacing = true;
      await media.switchDevice("audioinput", "second");
      assert.equal(failed, true);
      assert.equal(state.noiseSuppression.status, "basic");
      assert.equal(state.microphone.desiredMuted, muted);
      assert.equal(state.muted, muted);
      assert.equal(replacement.enabled, !muted);
      assert.equal(nextOutput.readyState, "ended");
      assert.equal(raw.readyState, "ended");
      assert.equal(output.readyState, "ended");
      assert.equal(fake.rooms[0].published[0].mediaStreamTrack, replacement);
      assert.equal(constraints.at(-1), true, "basic noise processing is restored before adoption");
    } finally { media.stop(); }
  });

  test(`processor failure during initialization preserves ${muted ? "muted" : "unmuted"} intent on basic capture`, { timeout: 3000 }, async (t) => {
    const raw = track("audio"), output = track("audio"), fake = fakeLiveKit();
    let state!: MediaState, failure!: () => void;
    t.mock.method(devices, "getUserMedia", async () => stream(raw));
    t.mock.method(globalThis, "fetch", async () => Response.json({ url: "wss://example.invalid", token: "test" }));
    const factory: NoisePipelineFactory = async (_source, _enabled, _signal, failed) => {
      failure = failed;
      return {
        ...fakeNoisePipeline(output),
        async setMuted() { output.stop(); failure(); throw new Error("Noise suppression stopped"); },
      };
    };
    const media = new CallMedia({ ...call, transport: "livekit" }, "me", (next) => { state = next; }, async () => fake.sdk, () => {}, factory);
    try {
      if (muted) await media.toggleMute();
      await media.start();
      assert.equal(state.noiseSuppression.status, "basic");
      assert.match(state.noiseSuppression.error, /unavailable/);
      assert.equal(state.microphone.desiredMuted, muted);
      assert.equal(state.muted, muted);
      assert.equal(raw.enabled, !muted);
      assert.equal(output.readyState, "ended");
      assert.equal(fake.rooms[0].published[0].mediaStreamTrack, raw);
    } finally { media.stop(); }
  });

  test(`runtime processor failure preserves ${muted ? "muted" : "unmuted"} microphone intent on basic fallback`, { timeout: 3000 }, async (t) => {
    const raw = track("audio"), replacement = track("audio"), output = track("audio"), fake = fakeLiveKit();
    let selected = raw, state!: MediaState, fail!: () => void, complete!: () => void, builds = 0, stopped = false;
    const recovered = new Promise<void>((resolve) => { complete = resolve; });
    t.mock.method(devices, "getUserMedia", async () => stream(selected));
    t.mock.method(globalThis, "fetch", async () => Response.json({ url: "wss://example.invalid", token: "test" }));
    const pipeline: NoisePipeline = {
      output,
      async setEnabled() { if (stopped) throw new Error("Noise suppression is unavailable"); },
      async setMuted() { if (stopped) throw new Error("Noise suppression is unavailable"); },
      stop() { stopped = true; output.enabled = false; output.stop(); },
    };
    const factory: NoisePipelineFactory = async (_raw, _enabled, _signal, failed) => {
      builds++;
      // The browser closes its output and command channel before notifying CallMedia.
      fail = () => { pipeline.stop(); failed(); };
      return pipeline;
    };
    const media = new CallMedia({ ...call, transport: "livekit" }, "me", (next) => {
      state = next;
      if (raw.readyState === "ended" && !next.microphone.pending) complete();
    }, async () => fake.sdk, () => {}, factory);
    try {
      await media.start();
      if (muted) await media.toggleMute();
      selected = replacement;
      fail();
      await recovered;
      assert.equal(builds, 1, "recovery uses basic processing without reopening the failed processor");
      assert.equal(state.noiseSuppression.status, "basic");
      assert.match(state.noiseSuppression.error, /stopped/);
      assert.equal(state.microphone.desiredMuted, muted);
      assert.equal(state.muted, muted);
      assert.equal(replacement.enabled, !muted);
      assert.equal(raw.readyState, "ended");
      assert.equal(output.readyState, "ended");
      assert.equal(fake.rooms[0].published[0].mediaStreamTrack, replacement);
      if (!muted) await media.toggleMute();
      await media.toggleMute();
      assert.equal(state.muted, false, "the recovered basic microphone can unmute");
      assert.equal(replacement.enabled, true);
    } finally { media.stop(); }
  });
}
