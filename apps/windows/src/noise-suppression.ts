export type NoisePipeline = {
  readonly output: MediaStreamTrack;
  setEnabled(enabled: boolean): Promise<void>;
  setMuted(muted: boolean): Promise<void>;
  stop(): void;
};
export type NoisePipelineFactory = (
  source: MediaStreamTrack, enabled: boolean, signal: AbortSignal, failed: (reason?: string) => void,
) => Promise<NoisePipeline | undefined>;
export type NoiseSuppressionState = { enabled: boolean; status: "starting" | "ai" | "basic" | "off"; error: string };

export const microphoneConstraints = (deviceId = ""): MediaTrackConstraints => ({
  ...(deviceId ? { deviceId: { exact: deviceId } } : {}),
  echoCancellation: true,
  autoGainControl: true,
  noiseSuppression: true,
  channelCount: 1,
});

const preferenceKey = "brotalk-ai-noise-suppression";
export function noiseSuppressionPreference() {
  try { return globalThis.localStorage?.getItem(preferenceKey) !== "off"; } catch { return true; }
}
export function saveNoiseSuppressionPreference(enabled: boolean) {
  try { globalThis.localStorage?.setItem(preferenceKey, enabled ? "on" : "off"); } catch {}
}

export const createNoisePipeline: NoisePipelineFactory = async (source, enabled, signal, failed) => {
  if (typeof AudioContext === "undefined" || typeof AudioWorkletNode === "undefined") {
    console.warn("AI noise suppression is unavailable because AudioWorklet is not supported");
    return undefined;
  }
  const [{ createBrowserNoisePipeline }, { default: workletUrl }] = await Promise.all([
    import("./noise-suppression-browser"), import("./rnnoise-worklet.ts?worker&url"),
  ]);
  if (signal.aborted) return undefined;
  return createBrowserNoisePipeline(source, enabled, signal, failed, workletUrl);
};
