import type { NoisePipeline } from "./noise-suppression";

/** Local-only capture processing; the raw microphone and output remain owned by CallMedia. */
export async function createBrowserNoisePipeline(
  raw: MediaStreamTrack, enabled: boolean, signal: AbortSignal, failed: (reason?: string) => void, workletUrl: string,
): Promise<NoisePipeline | undefined> {
  const context = new AudioContext({ sampleRate: 48000, latencyHint: "interactive" });
  let node: AudioWorkletNode | undefined, source: MediaStreamAudioSourceNode | undefined;
  let destination: MediaStreamAudioDestinationNode | undefined, stopped = false, ready = false, started = false;
  let rejectReady: ((reason: Error) => void) | undefined, sequence = 0;
  let rejectStopped!: (error: Error) => void;
  const interrupted = new Promise<never>((_, reject) => { rejectStopped = reject; });
  // stop() also runs after startup, when no operation is waiting on this promise.
  void interrupted.catch(() => {});
  const pending = new Map<number, { resolve: () => void; reject: (error: Error) => void; timer: ReturnType<typeof setTimeout> }>();
  let startupTimer: ReturnType<typeof setTimeout> | undefined;
  let startupStage = "loading worklet";
  const onAbort = () => stop();
  const stop = (reason = new Error("Noise suppression stopped")) => {
    if (stopped) return;
    stopped = true;
    clearTimeout(startupTimer);
    rejectStopped(reason);
    rejectReady?.(reason);
    signal.removeEventListener("abort", onAbort);
    if (node) {
      node.port.onmessage = null;
      node.onprocessorerror = null;
      try { node.port.postMessage({ type: "destroy" }); } catch {}
      try { node.disconnect(); } catch {}
      try { node.port.close(); } catch {}
    }
    try { source?.disconnect(); } catch {}
    destination?.stream.getTracks().forEach((track) => {
      try { track.enabled = false; } catch {}
      try { track.stop(); } catch {}
    });
    for (const job of pending.values()) { clearTimeout(job.timer); job.reject(new Error("Noise suppression stopped")); }
    pending.clear();
    context.onstatechange = null;
    try { void context.close().catch(() => {}); } catch {}
  };
  const fail = (reason: Error = new Error("Noise suppression processor stopped")) => {
    if (stopped) return;
    const wasStarted = started;
    stop(reason);
    if (wasStarted && !signal.aborted) failed(reason.message);
  };
  signal.addEventListener("abort", onAbort, { once: true });
  startupTimer = setTimeout(() => {
    const error = new Error(`Noise suppression startup timed out while ${startupStage}`);
    console.warn(error.message);
    stop(error);
  }, 8000);
  try {
    if (signal.aborted || context.sampleRate !== 48000) { stop(); return undefined; }
    await Promise.race([context.audioWorklet.addModule(workletUrl), interrupted]);
    if (stopped) return undefined;
    startupStage = "creating processor";
    node = new AudioWorkletNode(context, "brotalk-noise-suppression", {
      numberOfInputs: 1, numberOfOutputs: 1, outputChannelCount: [1],
      channelCount: 1, channelCountMode: "explicit", processorOptions: { enabled },
    });
    const initialization = new Promise<void>((resolve, reject) => {
      rejectReady = reject;
      node!.port.onmessage = (event) => {
        if (event.data?.type === "ready") { ready = true; rejectReady = undefined; resolve(); }
        if (event.data?.type === "failed") {
          console.warn("AI noise suppression processor stopped:", event.data.reason);
          fail(new Error(event.data.reason || "Audio worklet processor stopped"));
        }
        if (event.data?.type === "configured") {
          const job = pending.get(event.data.id);
          if (job) { clearTimeout(job.timer); pending.delete(event.data.id); job.resolve(); }
        }
      };
      node!.onprocessorerror = () => fail(new Error("Audio worklet processor error"));
    });
    destination = context.createMediaStreamDestination();
    const output = destination.stream.getAudioTracks()[0];
    output.enabled = false;
    source = context.createMediaStreamSource(new MediaStream([raw]));
    source.connect(node);
    node.connect(destination);
    // The render graph must run before the worklet constructor can acknowledge.
    // Raw capture, worklet processing, and destination output remain gated.
    startupStage = "resuming audio graph";
    await Promise.race([context.resume(), interrupted]);
    if (stopped || context.state !== "running") { stop(); return undefined; }
    startupStage = "waiting for processor readiness";
    await Promise.race([initialization, interrupted]);
    if (stopped) return undefined;
  context.onstatechange = () => { if (ready && !stopped && context.state !== "running") fail(new Error("Noise suppression audio context stopped")); };
    clearTimeout(startupTimer);
    started = true;
    const configure = async (message: { type: "enabled"; enabled: boolean } | { type: "muted"; muted: boolean }) => {
      if (stopped) throw new Error("Noise suppression is unavailable");
      const id = ++sequence;
      await new Promise<void>((resolve, reject) => {
        const timer = setTimeout(() => {
          pending.delete(id);
          const error = new Error("Noise suppression did not respond");
          reject(error);
          fail(error);
        }, 3000);
        pending.set(id, { resolve, reject, timer });
        try { node!.port.postMessage({ ...message, id }); }
        catch {
          clearTimeout(timer);
          pending.delete(id);
          reject(new Error("Noise suppression is unavailable"));
          fail(new Error("Noise suppression command could not be sent"));
        }
      });
    };
    return {
      output,
      setEnabled: (value) => configure({ type: "enabled", enabled: value }),
      setMuted: (value) => configure({ type: "muted", muted: value }),
      stop,
    };
  } catch (error) {
    if (signal.aborted) { stop(); return undefined; }
    console.warn("AI noise suppression could not start:", error);
    stop(error instanceof Error ? error : new Error(String(error)));
    throw error;
  }
}
