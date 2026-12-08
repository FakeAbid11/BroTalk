import { after, mock, test } from "node:test";
import assert from "node:assert/strict";
import { CallMedia, type MediaState } from "../apps/windows/src/media.ts";
import type { Call } from "../packages/contracts/index.ts";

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

test("both call roles use negotiated senders and keep idle screen receivers out of the main video", async (t) => {
  class Peer {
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
  t.mock.method(devices, "getUserMedia", async (constraints?: MediaStreamConstraints) =>
    stream(constraints?.video ? localCamera : microphone));
  let answerSent = () => {};
  t.mock.method(globalThis, "fetch", async (_url: string | URL | Request, init?: RequestInit) => {
    const request = JSON.parse(init!.body as string);
    if (request.action === "signals")
      return Response.json([{ id: 1, payload: { type: "offer", sdp: "test-offer" } }]);
    if (request.action === "signal" && request.body.payload.type === "answer") answerSent();
    return Response.json(null);
  });

  for (const me of [call.caller, call.callee]) {
    microphone = track("audio");
    localCamera = track("video");
    let state!: MediaState;
    const videoCall = { ...call, kind: "video" as const };
    const media = new CallMedia(videoCall, me, (next) => { state = next; });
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
    } finally {
      media.stop();
    }
  }
});
