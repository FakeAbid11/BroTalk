import { test } from "node:test";
import assert from "node:assert/strict";
import { NoiseFrameProcessor } from "../apps/windows/src/noise-frame.ts";
import { MicrophoneController } from "../apps/windows/src/microphone.ts";

test("noise frame adaptation preserves sample order across arbitrary render quanta", () => {
  let calls = 0;
  const adapter = new NoiseFrameProcessor((frame) => {
    calls++;
    assert.equal(frame.length, 480);
    assert.ok(frame.some((sample) => Math.abs(sample) > 1), "RNNoise receives PCM16 magnitudes");
  });
  const input = Float32Array.from({ length: 3840 }, (_, i) => Math.sin(i * .031) * .4);
  const output: number[] = [];
  let offset = 0;
  for (const size of [128, 256, 64, 512, 128, 960, 128, 128, 1536]) {
    const part = new Float32Array(size);
    adapter.process(input.subarray(offset, offset + size), part);
    output.push(...part);
    offset += size;
  }
  assert.equal(calls, 8);
  assert.ok(output.slice(0, 480).every((sample) => sample === 0));
  assert.deepEqual(output.slice(480), [...input.subarray(0, input.length - 480)]);
});

test("reset discards queued speech before processing resumes", () => {
  const adapter = new NoiseFrameProcessor(() => {});
  adapter.process(new Float32Array(512).fill(.5), new Float32Array(512));
  adapter.reset();
  const output = new Float32Array(1024);
  adapter.process(new Float32Array(1024), output);
  assert.ok(output.every((sample) => sample === 0));
});

test("mute gates raw capture and processed output synchronously without muting shared audio", async () => {
  const track = () => {
    let ended = false;
    return { enabled: true, get readyState() { return ended ? "ended" : "live"; }, stop() { ended = true; } } as MediaStreamTrack;
  };
  const raw = track(), output = track(), screen = track();
  const owner = new MicrophoneController(() => {}, () => assert.fail("mute must remain safe"));
  const input = owner.add(raw);
  owner.setOutput(input, output);
  await owner.refresh();
  assert.equal(raw.enabled, true);
  assert.equal(output.enabled, true);
  const muting = owner.setMuted(true);
  assert.equal(raw.enabled, false);
  assert.equal(output.enabled, false);
  assert.equal(screen.enabled, true);
  await muting;
  owner.close();
  assert.equal(raw.readyState, "ended");
  assert.equal(output.readyState, "ended");
  assert.equal(screen.readyState, "live");
});

test("processor reset must finish before unmute and cannot override a newer mute", async () => {
  const track = () => ({ enabled: true, readyState: "live", stop() {} }) as MediaStreamTrack;
  const raw = track(), output = track();
  let resolve!: () => void, entered!: () => void, block = false;
  const resetting = new Promise<void>((done) => { resolve = done; });
  const reached = new Promise<void>((done) => { entered = done; });
  const commands: boolean[] = [];
  const owner = new MicrophoneController(() => {}, () => assert.fail("processor reset must remain safe"));
  const input = owner.add(raw);
  owner.setOutput(input, output, async (muted) => {
    commands.push(muted);
    if (!muted && block) { entered(); await resetting; }
  });
  try {
    await owner.refresh();
    await owner.setMuted(true);
    block = true;
    const unmuting = owner.setMuted(false);
    await reached;
    assert.equal(raw.enabled, false, "raw capture stays gated while resetting the processor");
    assert.equal(output.enabled, false, "processed output stays gated while resetting the processor");
    const muting = owner.setMuted(true);
    resolve();
    await Promise.all([unmuting, muting]);
    assert.equal(commands.at(-1), true);
    assert.equal(raw.enabled, false);
    assert.equal(output.enabled, false);
    assert.equal(owner.state.muted, true);
  } finally { resolve(); owner.close(); }
});
