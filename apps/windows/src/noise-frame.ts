/** Adapt arbitrary Web Audio render quanta to RNNoise's 10 ms, 48 kHz PCM frames. */
export class NoiseFrameProcessor {
  private readonly frame = new Float32Array(480);
  private readonly queued = new Float32Array(960);
  private filled = 0;
  private read = 0;
  private write = 0;
  private count = 0;

  constructor(private denoise: (frame: Float32Array) => void) {}

  reset() {
    this.frame.fill(0);
    this.queued.fill(0);
    this.filled = this.read = this.write = this.count = 0;
  }

  process(input: Float32Array, output: Float32Array) {
    for (let i = 0; i < output.length; i++) {
      output[i] = this.count ? this.queued[this.read] : 0;
      if (this.count) { this.read = (this.read + 1) % this.queued.length; this.count--; }
      this.frame[this.filled++] = (input[i] || 0) * 32768;
      if (this.filled === this.frame.length) {
        this.denoise(this.frame);
        for (const sample of this.frame) {
          this.queued[this.write] = Math.max(-1, Math.min(1, sample / 32768));
          this.write = (this.write + 1) % this.queued.length;
          this.count++;
        }
        this.filled = 0;
      }
    }
  }
}
