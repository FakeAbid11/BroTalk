import { test } from "node:test";
import assert from "node:assert/strict";
import { MicrophoneController, type PublishedMicrophone } from "../apps/windows/src/microphone.ts";

function track() {
  let ended = false;
  return { enabled: true, get readyState() { return ended ? "ended" : "live"; },
    stop() { ended = true; } } as unknown as MediaStreamTrack;
}
function deferred() {
  let resolve!: () => void;
  const promise = new Promise<void>((done) => { resolve = done; });
  return { promise, resolve };
}
function published(raw: MediaStreamTrack): PublishedMicrophone {
  return {
    mediaStreamTrack: raw, isMuted: true,
    async mute() { (this as { isMuted: boolean }).isMuted = true; raw.enabled = false; },
    async unmute() { (this as { isMuted: boolean }).isMuted = false; raw.enabled = true; },
  };
}

test("ordinary mute silences outgoing capture while keeping unrelated audio unchanged", async () => {
  const microphone = track(), playback = track(), screenAudio = track();
  const control = new MicrophoneController(() => {}, () => assert.fail("must not end call"));
  control.add(microphone);
  await control.refresh();
  assert.equal(microphone.enabled, true);
  await control.setMuted(true);
  assert.equal(microphone.enabled, false);
  assert.equal(control.state.muted, true);
  assert.equal(control.state.pending, false);
  assert.equal(playback.enabled, true);
  assert.equal(screenAudio.enabled, true);
  await control.setMuted(false);
  assert.equal(microphone.enabled, true);
  control.close();
});

test("a muted intent applies before a delayed capture is attached", async () => {
  const control = new MicrophoneController(() => {}, () => assert.fail("must not end call"));
  await control.setMuted(true);
  const microphone = track();
  control.add(microphone);
  assert.equal(microphone.enabled, false);
  await control.refresh();
  assert.equal(control.state.muted, true);
  assert.equal(microphone.enabled, false);
  control.close();
});

test("SDK already-muted fast path cannot conceal an enabled raw track", async () => {
  const microphone = track();
  const control = new MicrophoneController(() => {}, () => assert.fail("must not end call"));
  const input = control.add(microphone);
  const sdk = published(microphone);
  sdk.mute = async () => {}; // LiveKit's already-muted fast path.
  control.setPublication(input, sdk);
  await control.setMuted(true);
  microphone.enabled = true;
  await control.refresh();
  assert.equal(microphone.enabled, false);
  assert.equal(control.state.muted, true);
  control.close();
});

test("a newer mute wins over pending SDK unmute and never reports it confirmed early", async () => {
  const microphone = track(), pending = deferred(), entered = deferred();
  const states: Array<{ muted: boolean; pending: boolean }> = [];
  const control = new MicrophoneController(() => { states.push({ ...control.state }); }, () => assert.fail("must not end call"));
  const input = control.add(microphone), sdk = published(microphone);
  control.setPublication(input, sdk);
  await control.setMuted(true);
  sdk.unmute = async () => {
    entered.resolve();
    await pending.promise;
    (sdk as { isMuted: boolean }).isMuted = false;
    microphone.enabled = true;
    control.guard(input); // Production TrackEvent.Unmuted listener.
    assert.equal(microphone.enabled, false);
  };
  const unmuting = control.setMuted(false);
  await entered.promise;
  const muting = control.setMuted(true);
  assert.equal(control.state.pending, true);
  pending.resolve();
  await Promise.all([unmuting, muting]);
  assert.equal(microphone.enabled, false);
  assert.equal(sdk.isMuted, true);
  assert.equal(control.state.muted, true);
  assert.equal(control.state.pending, false);
  control.close();
});

test("a rejected unmute stays muted and a later explicit retry can succeed", async () => {
  const microphone = track();
  const control = new MicrophoneController(() => {}, () => assert.fail("must not end call"));
  const input = control.add(microphone), sdk = published(microphone);
  control.setPublication(input, sdk);
  await control.setMuted(true);
  sdk.unmute = async () => { throw new Error("device unavailable"); };
  await control.setMuted(false);
  assert.equal(microphone.enabled, false);
  assert.equal(control.state.muted, true);
  assert.match(control.state.error, /retry/i);
  sdk.unmute = async () => { (sdk as { isMuted: boolean }).isMuted = false; microphone.enabled = true; };
  await control.setMuted(false);
  assert.equal(microphone.enabled, true);
  assert.equal(control.state.error, "");
  control.close();
});

test("a false SDK confirmation stays silent instead of showing microphone on", async () => {
  const microphone = track();
  const control = new MicrophoneController(() => {}, () => assert.fail("must not end call"));
  const input = control.add(microphone), sdk = published(microphone);
  control.setPublication(input, sdk);
  sdk.unmute = async () => { microphone.enabled = true; }; // SDK did not change publication state.
  await control.refresh();
  assert.equal(microphone.enabled, false);
  assert.equal(control.state.muted, true);
  assert.match(control.state.error, /retry/i);
  control.close();
});

test("hangup during an asynchronous unmute stops its late capture", async () => {
  const microphone = track(), pending = deferred(), entered = deferred();
  const control = new MicrophoneController(() => {}, () => assert.fail("must not end call"));
  const input = control.add(microphone), sdk = published(microphone);
  control.setPublication(input, sdk);
  sdk.unmute = async () => { entered.resolve(); await pending.promise; microphone.enabled = true; };
  const applying = control.refresh();
  await entered.promise;
  control.close();
  pending.resolve();
  await applying;
  assert.equal(microphone.readyState, "ended");
  assert.equal(microphone.enabled, false);
});

test("failure to disable a microphone stops capture before invoking call termination", async () => {
  const microphone = track();
  let terminated = false;
  const control = new MicrophoneController(() => {}, () => {
    assert.equal(microphone.readyState, "ended");
    terminated = true;
  });
  control.add(microphone);
  await control.refresh();
  Object.defineProperty(microphone, "enabled", { get: () => true, set: () => {} });
  await control.setMuted(true);
  assert.equal(terminated, true);
});

test("a failed initial mute releases the capture even before registration", () => {
  const microphone = track();
  Object.defineProperty(microphone, "enabled", { get: () => true, set: () => {} });
  const control = new MicrophoneController(() => {}, () => {});
  assert.throws(() => control.add(microphone));
  assert.equal(microphone.readyState, "ended");
});

test("an SDK timeout stops capture before ending the call and rejects a late unmute", async (t) => {
  t.mock.timers.enable({ apis: ["setTimeout"] });
  const microphone = track(), pending = deferred(), entered = deferred();
  let terminated = false;
  const control = new MicrophoneController(() => {}, () => {
    assert.equal(microphone.readyState, "ended");
    terminated = true;
  });
  const input = control.add(microphone), sdk = published(microphone);
  control.setPublication(input, sdk);
  sdk.unmute = async () => {
    entered.resolve();
    await pending.promise;
    microphone.enabled = true;
    control.guard(input);
  };
  const applying = control.refresh();
  await entered.promise;
  t.mock.timers.tick(8000);
  await applying;
  assert.equal(terminated, true);
  pending.resolve();
  await pending.promise;
  assert.equal(microphone.readyState, "ended");
  assert.equal(microphone.enabled, false);
});

test("a stale failed operation cannot overwrite a newer microphone intent", async () => {
  const microphone = track(), pending = deferred(), entered = deferred();
  const control = new MicrophoneController(() => {}, () => assert.fail("must not end call"));
  const input = control.add(microphone), sdk = published(microphone);
  control.setPublication(input, sdk);
  let attempts = 0;
  sdk.unmute = async () => {
    if (++attempts === 1) { entered.resolve(); await pending.promise; throw new Error("old failure"); }
    (sdk as { isMuted: boolean }).isMuted = false;
    microphone.enabled = true;
  };
  const initial = control.setMuted(false);
  await entered.promise;
  const mute = control.setMuted(true), unmute = control.setMuted(false);
  pending.resolve();
  await Promise.all([initial, mute, unmute]);
  assert.equal(control.state.desiredMuted, false);
  assert.equal(control.state.muted, false);
  assert.equal(microphone.enabled, true);
  control.close();
});
