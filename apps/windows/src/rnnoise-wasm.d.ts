declare module "@jitsi/rnnoise-wasm/dist/rnnoise-sync.js" {
  interface RnnoiseModule {
    HEAPF32: Float32Array;
    _malloc(size: number): number;
    _free(pointer: number): void;
    _rnnoise_create(model: number): number;
    _rnnoise_init(state: number, model: number): number;
    _rnnoise_destroy(state: number): void;
    _rnnoise_process_frame(state: number, output: number, input: number): number;
  }
  export default function createRnnoise(): RnnoiseModule;
}
