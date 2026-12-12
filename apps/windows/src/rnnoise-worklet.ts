import createRnnoise from "@jitsi/rnnoise-wasm/dist/rnnoise-sync.js";
import { NoiseFrameProcessor } from "./noise-frame";

declare const sampleRate: number;
declare class AudioWorkletProcessor { readonly port: MessagePort; }
declare function registerProcessor(name: string, processor: new (options: AudioWorkletNodeOptions) => AudioWorkletProcessor): void;

class BroTalkNoiseProcessor extends AudioWorkletProcessor {
  private module?: ReturnType<typeof createRnnoise>;
  private state = 0;
  private buffer = 0;
  private frames?: NoiseFrameProcessor;
  private enabled = true;
  private muted = true;
  private destroyed = false;

  constructor(options: AudioWorkletNodeOptions) {
    super();
    this.enabled = options.processorOptions?.enabled !== false;
    this.port.onmessage = (event) => {
      if (event.data?.type === "destroy") this.destroy();
      if ((event.data?.type === "enabled" || event.data?.type === "muted") && !this.destroyed) {
        try {
          const enabled = event.data.type === "enabled" ? !!event.data.enabled : this.enabled;
          const muted = event.data.type === "muted" ? !!event.data.muted : this.muted;
          // Also reset repeated mute commands: rapid mute/unmute intent may be
          // coalesced by the media queue while capture is synchronously gated.
          this.frames?.reset();
          if (this.module?._rnnoise_init(this.state, 0) !== 0) throw new Error("Could not reset noise suppression");
          this.enabled = enabled;
          this.muted = muted;
          this.port.postMessage({ type: "configured", id: event.data.id });
        } catch (error) { this.fail(error); }
      }
    };
    try {
      if (sampleRate !== 48000) throw new Error("AI noise suppression requires 48 kHz audio");
      const module = createRnnoise();
      this.module = module;
      this.state = module._rnnoise_create(0);
      this.buffer = module._malloc(480 * 4);
      if (!this.state || !this.buffer) throw new Error("Could not allocate noise suppression buffers");
      this.frames = new NoiseFrameProcessor((frame) => {
        const offset = this.buffer / 4;
        module.HEAPF32.set(frame, offset);
        module._rnnoise_process_frame(this.state, this.buffer, this.buffer);
        frame.set(module.HEAPF32.subarray(offset, offset + 480));
      });
      this.port.postMessage({ type: "ready" });
    } catch (error) {
      this.fail(error);
    }
  }

  process(inputs: Float32Array[][], outputs: Float32Array[][]) {
    const output = outputs[0]?.[0];
    if (!output) return !this.destroyed;
    output.fill(0);
    if (this.destroyed) return false;
    if (this.muted) return true;
    const input = inputs[0]?.[0];
    if (!input) return true;
    try {
      if (this.enabled) this.frames?.process(input, output);
      else output.set(input);
    } catch (error) { this.fail(error); }
    return !this.destroyed;
  }

  private fail(error: unknown) {
    this.port.postMessage({ type: "failed", reason: error instanceof Error ? error.message : String(error) });
    this.destroy();
  }
  private destroy() {
    if (this.destroyed) return;
    this.destroyed = true;
    this.frames?.reset();
    if (this.state) this.module?._rnnoise_destroy(this.state);
    if (this.buffer) this.module?._free(this.buffer);
    this.state = this.buffer = 0;
    this.module = undefined;
  }
}

registerProcessor("brotalk-noise-suppression", BroTalkNoiseProcessor);
