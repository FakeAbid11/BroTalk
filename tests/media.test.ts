import { after, mock, test } from "node:test";
import assert from "node:assert/strict";
import { CallMedia } from "../apps/windows/src/media.ts";
import type { Call } from "../packages/contracts/index.ts";

class TestStream {
  constructor(private tracks: MediaStreamTrack[] = []) {}
  getTracks() { return [...this.tracks]; }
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
  t.mock.method(devices, "getUserMedia", () => permission.promise);
  const media = new CallMedia(call, "me", () => {});
  const enabled = media.enableCamera(true);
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

test("screen permission completing after hang-up cannot leave capture running", async (t) => {
  const permission = pending(), video = track("video"), audio = track("audio");
  t.mock.method(devices, "getDisplayMedia", () => permission.promise);
  const media = new CallMedia(call, "me", () => {});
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
  const media = new CallMedia(call, "me", () => {});
  await assert.rejects(media.share("1080p", 30), /Network unavailable/);
  assert.equal(video.readyState, "ended");
  assert.equal(audio.readyState, "ended");
  media.stop();
});
