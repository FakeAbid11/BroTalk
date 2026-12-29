import type { Call, Signal } from "../../../packages/contracts";
import { callQuality } from "./call-quality";
import { bindSessionApi, isSessionError } from "./api";
import { MicrophoneController, type MicrophoneInput, type MicrophoneState } from "./microphone";
import {
  createNoisePipeline, microphoneConstraints, noiseSuppressionPreference, saveNoiseSuppressionPreference,
  type NoisePipeline, type NoisePipelineFactory, type NoiseSuppressionState,
} from "./noise-suppression";

export type LiveKitModule = Pick<typeof import("livekit-client"),
  "Room" | "LocalAudioTrack" | "Track" | "TrackEvent" | "RoomEvent">;

export type MediaState = {
  local: MediaStream;
  remote: MediaStream;
  screen: MediaStream;
  status: string;
  muted: boolean;
  microphone: MicrophoneState;
  microphoneDevice: string;
  noiseSuppression: NoiseSuppressionState;
  camera: boolean;
  sharing: boolean;
  canShare: boolean;
  receivingScreen: boolean;
};

async function setBasicNoiseSuppression(track: MediaStreamTrack, enabled: boolean) {
  try {
    await track.applyConstraints?.({ noiseSuppression: enabled });
  } catch (error) {
    // RNNoise remains usable when a browser/device cannot change its own filter.
    if ((error as { name?: string })?.name !== "OverconstrainedError") throw error;
  }
}

export class CallMedia {
  private call: Call;
  private me: string;
  private pc?: RTCPeerConnection;
  private room?: import("livekit-client").Room;
  private local = new MediaStream();
  private remote = new MediaStream();
  private screen = new MediaStream();
  private capture?: MediaStream;
  private retiringCapture?: MediaStream;
  private sharePending = false;
  private shareStopping = false;
  private sharePublished = false;
  private shareAnnouncements: Promise<void> = Promise.resolve();
  private transceivers: RTCRtpTransceiver[] = [];
  private cursor = 0;
  private stopped = false;
  private ready = false;
  private queue: RTCIceCandidateInit[] = [];
  private poll?: ReturnType<typeof setTimeout>;
  private fallbackTimer?: ReturnType<typeof setTimeout>;
  private switching = false;
  private onState: (state: MediaState) => void;
  private microphone: MicrophoneController;
  private microphoneInput?: MicrophoneInput;
  private microphoneRoom?: import("livekit-client").Room;
  private microphonePublished?: { input: MicrophoneInput; room: import("livekit-client").Room };
  private microphoneDeviceRevision = 0;
  private microphoneDevice = "";
  private noiseEnabled = noiseSuppressionPreference();
  private noiseUnavailable = false;
  private noisePending = 0;
  private noiseError = "";
  private noisePipelines = new Map<MicrophoneInput, NoisePipeline>();
  private provisionalMicrophones = new Set<MicrophoneInput>();
  private noiseInitializations = new Map<MicrophoneInput, AbortController>();
  private noiseConfigurations = new Set<AbortController>();
  private noiseRecovery?: Promise<void>;
  private camera = false;
  private desiredCamera = false;
  private cameraDevice = "";
  private cameraRevision = 0;
  private cameraQueue: Promise<unknown> = Promise.resolve();
  private cameras = new Set<MediaStreamTrack>();
  private cameraPublished = new Map<MediaStreamTrack, import("livekit-client").Room>();
  private transportRevision = 0;
  private recoveryTimer?: ReturnType<typeof setTimeout>;
  private recoveryDeadline?: ReturnType<typeof setTimeout>;
  private cancelRecoveryWait?: () => void;
  private request = bindSessionApi();
  private status = "Connecting directly…";
  constructor(call: Call, me: string, onState: (s: MediaState) => void,
    private loadLiveKit: () => Promise<LiveKitModule> = () => import("livekit-client"),
    private onEnded: (reason: string) => void = () => {},
    private loadNoisePipeline: NoisePipelineFactory = createNoisePipeline) {
    this.call = call;
    this.desiredCamera = call.kind === "video";
    this.me = me;
    this.onState = onState;
    this.microphone = new MicrophoneController(() => this.emit(), () => {
      this.endLocally("Couldn’t mute safely, so the call was ended.");
    });
  }
  private emit() {
    if (!this.stopped)
      this.onState({
        local: this.local,
        remote: this.remote,
        screen: this.screen,
        status: this.status,
        muted: this.microphone.state.muted,
        microphone: { ...this.microphone.state },
        microphoneDevice: this.microphoneInput ? this.microphoneDevice : "",
        noiseSuppression: {
          enabled: this.noiseEnabled,
          status: this.noisePending ? "starting" : !this.noiseEnabled ? "off"
            : this.microphoneInput && this.noisePipelines.has(this.microphoneInput) ? "ai" : "basic",
          error: this.noiseError,
        },
        camera: this.camera,
        sharing: this.sharePublished,
        canShare: !this.sharePending && !this.shareStopping && this.screenTransportReady(),
        // Direct calls reserve a screen receiver before the peer starts sharing.
        // Its existence (or unmute event) alone does not mean it has screen video.
        receivingScreen: !!this.screen.getVideoTracks().length &&
          (this.room ? true : !!(this.call.caller === this.me
            ? this.call.callee_sharing : this.call.caller_sharing)),
      });
  }
  private screenTransportReady() {
    return !this.stopped && this.ready && !this.switching &&
      ((this.pc?.connectionState === "connected" && !!this.transceivers[2] && !!this.transceivers[3]) ||
       (!!this.room && this.microphoneRoom === this.room));
  }
  private fallbackRequested() {
    return this.call.transport === "livekit";
  }
  async connectionQuality() {
    const room = this.room;
    const transport = room ? room.engine?.pcManager?.publisher : this.pc;
    if (this.stopped || !transport || !this.status.startsWith("Connected")) return;
    const report = await transport.getStats();
    if (this.stopped || !this.status.startsWith("Connected") ||
        transport !== (this.room ? this.room.engine?.pcManager?.publisher : this.pc)) return;
    return callQuality(report, !!room);
  }
  async start() {
    try {
      const audio = await navigator.mediaDevices.getUserMedia({
        audio: microphoneConstraints(),
        video: false,
      });
      if (this.stopped) {
        audio.getTracks().forEach((t) => t.stop());
        return;
      }
      const microphone = audio.getAudioTracks()[0];
      audio.getTracks().filter((track) => track !== microphone).forEach((track) => track.stop());
      if (!microphone) throw new Error("No microphone is available");
      const input = this.microphone.add(microphone);
      this.provisionalMicrophones.add(input);
      this.microphone.setActive(input, false);
      this.microphoneInput = input;
      await this.prepareNoiseSuppression(input);
      if (this.stopped) return;
      if (this.microphoneInput === input) {
        this.provisionalMicrophones.delete(input);
        this.microphoneDevice = microphone.getSettings?.().deviceId || "";
        this.microphone.setActive(input, true);
        this.local.addTrack(input.output);
      }
      await this.microphone.serial(() => this.microphone.apply());
      if (this.stopped) return;
      if (this.desiredCamera) await this.enableCamera(true);
      if (this.stopped) return;
      if (this.fallbackRequested()) {
        this.ready = true;
        await this.fallback();
        return;
      }
      this.pc = new RTCPeerConnection({
        iceServers: [
          { urls: "stun:stun.cloudflare.com:3478" },
          { urls: "stun:stun.l.google.com:19302" },
        ],
      });
      const peer = this.pc;
      const streams = [
        this.local,
        this.local,
        new MediaStream(),
        new MediaStream(),
      ];
      const kinds = ["audio", "video", "video", "audio"] as const;
      // The answerer must use the transceivers created by the remote offer.
      // Precreating them with addTransceiver leaves its senders unnegotiated.
      this.transceivers = this.call.caller === this.me ? kinds.map((kind, i) =>
        this.pc!.addTransceiver(
          (i === 0
            ? this.local.getAudioTracks()[0]
            : i === 1
              ? this.local.getVideoTracks()[0]
              : undefined) || kind,
          { direction: "sendrecv", streams: [streams[i]] },
        ),
      ) : [];
      this.pc.onicecandidate = (e) => {
        if (e.candidate)
          void this.signal({
            type: "ice",
            candidate: e.candidate.toJSON(),
          }).catch(() => {});
      };
      this.pc.ontrack = (e) => {
        const target = e.transceiver === peer.getTransceivers()[2]
          ? this.screen : this.remote;
        const add = () => {
          if (!target.getTrackById(e.track.id)) target.addTrack(e.track);
          this.emit();
        };
        const remove = () => {
          target.removeTrack(e.track);
          this.emit();
        };
        e.track.onunmute = add;
        e.track.onmute = remove;
        e.track.onended = remove;
        if (!e.track.muted) add();
      };
      this.pc.onconnectionstatechange = () => {
        if (this.pc?.connectionState === "connected") {
          clearTimeout(this.fallbackTimer);
          this.status = "Connected directly";
          this.emit();
        }
        if (
          ["failed", "disconnected"].includes(this.pc?.connectionState || "")
        ) {
          this.status = "Reconnecting…";
          this.emit();
          this.scheduleFallback(7000);
        }
      };
      if (this.call.caller === this.me) {
        const offer = await this.pc.createOffer();
        if (this.stopped || this.pc !== peer) return;
        await peer.setLocalDescription(offer);
        if (this.stopped || this.pc !== peer) return;
        await this.signal({ type: "offer", sdp: offer.sdp });
      }
      this.ready = true;
      if (this.fallbackRequested()) {
        await this.fallback();
        return;
      }
      this.readSignals();
      this.scheduleFallback(14000);
      this.emit();
    } catch (e) {
      if (!this.stopped && this.microphoneInput && !this.fatal(e)) {
        this.ready = true;
        await this.fallback();
      } else this.endLocally(e instanceof Error ? e.message : "Media could not start");
    }
  }
  private async signal(payload: Record<string, unknown>) {
    if (this.stopped || this.switching || this.room) return;
    await this.request("signal", { id: this.call.id, payload });
  }
  private scheduleFallback(ms: number) {
    clearTimeout(this.fallbackTimer);
    this.fallbackTimer = setTimeout(() => {
      if (!this.stopped && this.pc?.connectionState !== "connected")
        void this.fallback();
    }, ms);
  }
  private async readSignals() {
    if (this.stopped || this.room || this.switching) return;
    try {
      const signals = await this.request<Signal[]>("signals", {
        id: this.call.id,
        after: this.cursor,
      });
      for (const s of signals) {
        if (this.stopped || !this.pc) return;
        const p = s.payload;
        if (p.type === "offer" && this.call.caller !== this.me) {
          await this.pc.setRemoteDescription({ type: "offer", sdp: p.sdp });
          this.transceivers = this.pc.getTransceivers();
          const kinds = ["audio", "video", "video", "audio"];
          if (this.transceivers.length !== kinds.length ||
            this.transceivers.some((item, index) => item.receiver.track.kind !== kinds[index]))
            throw new Error("Unsupported call media layout");
          for (const [index, item] of this.transceivers.entries()) {
            item.direction = "sendrecv";
            const track = index === 0 ? this.local.getAudioTracks()[0]
              : index === 1 ? this.local.getVideoTracks()[0] : undefined;
            item.sender.setStreams(index < 2 ? this.local : new MediaStream());
            await item.sender.replaceTrack(track || null);
          }
          const answer = await this.pc.createAnswer();
          await this.pc.setLocalDescription(answer);
          await this.signal({ type: "answer", sdp: answer.sdp });
        } else if (
          p.type === "answer" &&
          this.pc.signalingState === "have-local-offer"
        )
          await this.pc.setRemoteDescription({ type: "answer", sdp: p.sdp });
        else if (p.type === "ice" && p.candidate) {
          if (this.pc.remoteDescription)
            await this.pc.addIceCandidate(p.candidate);
          else this.queue.push(p.candidate);
        }
        if (this.pc.remoteDescription) {
          for (const ice of this.queue.splice(0))
            await this.pc.addIceCandidate(ice);
        }
        this.cursor = s.id;
      }
    } catch (error) {
      if (isSessionError(error)) this.endLocally("Your session ended");
      /* Retry transient signaling failures without restarting capture. */
    }
    if (!this.stopped && !this.room)
      this.poll = setTimeout(() => void this.readSignals(), 1400);
  }
  async update(call: Call) {
    if (this.stopped || call.id !== this.call.id) return;
    this.call = call;
    if (call.status !== "active") {
      this.endLocally("Call ended");
      return;
    }
    if (call.transport === "livekit" && this.ready && !this.room && !this.switching)
      await this.fallback();
    this.emit();
  }
  private async fallback() {
    if (this.stopped || this.switching) return;
    this.switching = true;
    const revision = ++this.transportRevision;
    this.releaseRetiringCapture();
    // A first share still awaiting publication has no confirmed peer state.
    if (this.capture && !this.sharePublished) void this.stopShare();
    const deadline = Date.now() + 30000;
    this.recoveryDeadline = setTimeout(() => this.endLocally("Call ended: connection recovery timed out"), 30000);
    clearTimeout(this.poll);
    clearTimeout(this.fallbackTimer);
    this.pc?.close();
    this.pc = undefined;
    this.transceivers = [];
    this.remote.getTracks().forEach((t) => this.remote.removeTrack(t));
    this.screen.getTracks().forEach((t) => this.screen.removeTrack(t));
    try {
      for (let attempt = 0; attempt < 3 && !this.stopped; attempt++) {
        if (attempt) await this.recoveryWait(attempt === 1 ? 1000 : 3000);
        if (this.stopped) return;
        let attemptRoom: import("livekit-client").Room | undefined;
        try {
          this.status = attempt ? `Retrying fallback (${attempt + 1}/3)…` : "Connecting through fallback…";
          this.emit();
          const budget = () => Math.max(1, Math.min(8000, deadline - Date.now()));
          if (Date.now() >= deadline) throw new Error("Connection recovery timed out");
          const fallbackCall = await this.request<Call>("call_fallback", { id: this.call.id }, { timeoutMs: budget() });
          if (this.stopped) return;
          if (fallbackCall?.status && fallbackCall.status !== "active") {
            this.endLocally("Call ended");
            return;
          }
          this.call = { ...this.call, transport: "livekit" };
          const sdk = await this.withDeadline(this.loadLiveKit(), budget());
          if (this.stopped || revision !== this.transportRevision) return;
          const credentials = await this.request<{ url: string; token: string }>(
            "call_token",
            { id: this.call.id }, { timeoutMs: budget() },
          );
          if (this.stopped) return;
          // VideoPane renders raw MediaStreams, not SDK-managed attached elements.
          const room = new sdk.Room({ adaptiveStream: false, dynacast: true,
            reconnectPolicy: { nextRetryDelayInMs: () => null } });
          let disconnected = false;
          const connectedAttempt = () => {
            if (disconnected) throw new Error("Fallback disconnected during setup");
          };
          attemptRoom = room;
          this.room = room;
          room.on(sdk.RoomEvent.TrackSubscribed, (track, publication) => {
            if (this.stopped || this.room !== room) return;
            const target =
              publication.source === sdk.Track.Source.ScreenShare
                ? this.screen
                : this.remote;
            target.addTrack(track.mediaStreamTrack);
            this.emit();
          });
          room.on(sdk.RoomEvent.TrackUnsubscribed, (track) => {
            if (this.stopped || this.room !== room) return;
            for (const s of [this.remote, this.screen])
              s.getTracks()
                .filter((t) => t.id === track.mediaStreamTrack.id)
                .forEach((t) => s.removeTrack(t));
            this.emit();
          });
          room.on(sdk.RoomEvent.Reconnecting, () => {
            if (this.stopped || this.room !== room) return;
            this.status = "Reconnecting fallback…";
            this.emit();
          });
          room.on(sdk.RoomEvent.Reconnected, () => {
            if (this.stopped || this.room !== room) return;
            void this.microphone.refresh();
            this.status = "Connected through fallback";
            this.emit();
          });
          room.on(sdk.RoomEvent.LocalTrackPublished, (publication) => {
            if (this.stopped || this.room !== room || publication.source !== sdk.Track.Source.Microphone) return;
            const input = this.microphoneInput;
            if (input && publication.track instanceof sdk.LocalAudioTrack &&
              (input.publication === publication.track || input.output === publication.track.mediaStreamTrack)) {
              this.microphone.setPublication(input, publication.track);
              void this.microphone.refresh();
            }
          });
          room.on(sdk.RoomEvent.Disconnected, () => {
            disconnected = true;
            if (!this.stopped && this.room === room && !this.switching) {
              this.releaseRoom(room);
              void this.fallback();
            }
          });
          const connecting = room.connect(credentials.url, credentials.token);
          void connecting.then(() => {
            if (this.stopped || this.room !== room) void room.disconnect(false).catch(() => {});
          }, () => {});
          await this.withDeadline(connecting, budget());
          connectedAttempt();
          if (this.stopped || this.room !== room) {
            void room.disconnect(false).catch(() => {});
            return;
          }
          this.microphoneRoom = room;
          if (!this.microphoneInput || this.microphoneInput.track.readyState === "ended") {
            await this.withDeadline(this.switchDevice("audioinput", this.microphoneDevice), budget());
          }
          await this.withDeadline(this.microphone.serial(async () => {
            if (this.stopped || this.room !== room) return;
            if (this.microphoneInput) await this.publishMicrophone(room, sdk, this.microphoneInput);
          }), budget());
          connectedAttempt();
          if (this.stopped || this.room !== room) return;
          if (this.desiredCamera && !this.local.getVideoTracks().length) {
            await this.withDeadline(this.replaceCamera(), budget());
          }
          await this.withDeadline(this.cameraSerial(async () => {
            for (const track of this.local.getVideoTracks()) {
              if (this.stopped || this.room !== room || !this.desiredCamera || track.readyState === "ended") return;
              await this.publishCamera(room, sdk, track, this.cameraRevision);
            }
          }), budget());
          connectedAttempt();
          if (this.stopped) return;
          if (this.capture) await this.withDeadline(this.publishScreen(), budget());
          connectedAttempt();
          this.status = "Connected through fallback";
          this.emit();
          return;
            } catch (error) {
          if (attemptRoom) this.releaseRoom(attemptRoom);
          if (this.stopped) return;
          if (this.fatal(error) || attempt === 2 || Date.now() >= deadline) {
            this.endLocally(`Call ended: ${error instanceof Error ? error.message : "connection failed"}`);
            return;
          }
        }
      }
    } finally {
      clearTimeout(this.recoveryDeadline);
      if (revision === this.transportRevision) {
        this.switching = false;
        this.emit();
      }
    }
  }
  private fatal(error: unknown) {
    return isSessionError(error) || (error instanceof Error &&
      (error.name === "NotAllowedError" || error.name === "SecurityError" ||
       /permission|unauthorized|forbidden|session|not active|call has ended|call unavailable/i.test(error.message)));
  }
  private releaseRoom(room: import("livekit-client").Room) {
    this.releaseRetiringCapture();
    if (this.room === room) this.room = undefined;
    if (this.microphoneRoom === room) {
      this.microphoneRoom = undefined;
      if (this.microphoneInput) {
        this.local.removeTrack(this.microphoneInput.output);
        this.removeMicrophone(this.microphoneInput);
        this.microphoneInput = undefined;
      }
    }
    if (this.microphonePublished?.room === room) this.microphonePublished = undefined;
    this.cameraRevision++;
    for (const track of this.cameras) { track.stop(); this.local.removeTrack(track); }
    this.cameras.clear();
    this.cameraPublished.clear();
    this.camera = false;
    if (this.capture) {
      const capture = this.capture;
      this.capture = undefined;
      this.sharePublished = false;
      capture.getTracks().forEach((track) => track.stop());
      void this.announceSharing(false);
    }
    void room.disconnect(false).catch(() => {});
    this.remote.getTracks().forEach((track) => this.remote.removeTrack(track));
    this.screen.getTracks().forEach((track) => this.screen.removeTrack(track));
  }
  private async withDeadline<T>(work: Promise<T>, ms: number): Promise<T> {
    let timer: ReturnType<typeof setTimeout> | undefined;
    try {
      return await Promise.race([work, new Promise<never>((_, reject) => {
        timer = setTimeout(() => reject(new Error("Connection recovery timed out")), ms);
      })]);
    } finally { clearTimeout(timer); }
  }
  private recoveryWait(ms: number) {
    return new Promise<void>((resolve) => {
      this.cancelRecoveryWait = resolve;
      this.recoveryTimer = setTimeout(() => { this.cancelRecoveryWait = undefined; resolve(); }, ms);
    });
  }
  private endLocally(reason: string) {
    if (this.stopped) return;
    this.status = reason;
    this.emit();
    this.stop();
    this.onEnded(reason);
  }
  toggleMute() {
    if (this.stopped) return Promise.resolve();
    if (this.microphone.state.desiredMuted && this.ready &&
      (!this.microphoneInput || this.microphoneInput.track.readyState === "ended")) {
      return this.switchDevice("audioinput", "").then(() => this.microphone.setMuted(false));
    }
    return this.microphone.setMuted(!this.microphone.state.desiredMuted);
  }
  private async prepareNoiseSuppression(input: MicrophoneInput) {
    if (this.stopped || this.noiseUnavailable) return;
    const initialization = new AbortController();
    this.noiseInitializations.set(input, initialization);
    this.noisePending++;
    this.emit();
    let pipeline: NoisePipeline | undefined, installed = false, unavailable = false, timedOut = false;
    const captureEnded = () => input.track.readyState === "ended";
    let cancelInitialization!: () => void;
    const cancelled = new Promise<undefined>((resolve) => {
      cancelInitialization = () => { pipeline?.stop(); resolve(undefined); };
    });
    initialization.signal.addEventListener("abort", cancelInitialization, { once: true });
    const deadline = setTimeout(() => { timedOut = true; initialization.abort(); }, 8000);
    try {
      const building = this.loadNoisePipeline(input.track, this.noiseEnabled, initialization.signal, (reason) => {
        if (this.stopped || captureEnded()) return;
        if (!installed) {
          unavailable = true;
          initialization.abort();
          return;
        }
        if (this.provisionalMicrophones.has(input)) {
          // A replacement can fail after preparation but before it owns a sender.
          // Detach its stopped command channel while its raw source stays gated.
          this.microphone.setOutput(input, input.track);
          this.noisePipelines.delete(input);
          pipeline?.stop();
          this.noiseUnavailable = true;
          this.noiseError = "AI noise suppression stopped. Using basic microphone processing.";
          try { void setBasicNoiseSuppression(input.track, true).catch(() => {}); } catch {}
          this.emit();
          return;
        }
        if (this.microphoneInput !== input) {
          input.processorMuted = undefined;
          return;
        }
        void this.recoverNoiseSuppression(input, reason);
      });
      // A loader that cannot be cancelled still owns and releases its late result.
      void building.then((pipeline) => { if (initialization.signal.aborted) pipeline?.stop(); }, () => {});
      pipeline = await Promise.race([building, cancelled]);
      if (!pipeline) {
        unavailable ||= !initialization.signal.aborted;
        return;
      }
      if (this.stopped || initialization.signal.aborted || captureEnded()) return;
      const candidate = pipeline;
      const configuring = (async () => {
        await candidate.setMuted(true);
        while (!initialization.signal.aborted) {
          const enabled = this.noiseEnabled;
          await candidate.setEnabled(enabled);
          if (initialization.signal.aborted) return false;
          // Keep echo cancellation and gain control; RNNoise performs noise filtering.
          await setBasicNoiseSuppression(input.track, !enabled);
          if (enabled === this.noiseEnabled) return true;
        }
        return false;
      })();
      const configured = await Promise.race([configuring, cancelled]);
      if (!configured || this.stopped || initialization.signal.aborted || captureEnded()) return;
      this.noisePipelines.set(input, pipeline);
      this.microphone.setOutput(input, pipeline.output, (muted) => candidate.setMuted(muted));
      installed = true;
      this.noiseError = "";
    } catch (error) {
      if (!initialization.signal.aborted) console.warn("AI noise suppression setup failed:", error);
      unavailable ||= !initialization.signal.aborted;
    } finally {
      clearTimeout(deadline);
      initialization.signal.removeEventListener("abort", cancelInitialization);
      if (this.noiseInitializations.get(input) === initialization) this.noiseInitializations.delete(input);
      if (!installed) {
        this.noisePipelines.delete(input);
        pipeline?.stop();
      }
      if (!installed && !this.stopped && input.track.readyState !== "ended" && (unavailable || timedOut)) {
        this.noiseUnavailable = true;
        this.noiseError = "AI noise suppression is unavailable. Using basic microphone processing.";
        try { void setBasicNoiseSuppression(input.track, true).catch(() => {}); } catch {}
      }
      this.noisePending--;
      this.emit();
    }
  }
  private removeMicrophone(input: MicrophoneInput) {
    this.provisionalMicrophones.delete(input);
    this.noiseInitializations.get(input)?.abort();
    this.noiseInitializations.delete(input);
    this.noisePipelines.get(input)?.stop();
    this.noisePipelines.delete(input);
    this.microphone.remove(input);
  }
  private recoverNoiseSuppression(input: MicrophoneInput, reason = ""): Promise<void> {
    if (this.noiseRecovery) return this.noiseRecovery;
    if (this.stopped || this.microphoneInput !== input) return Promise.resolve();
    this.noiseUnavailable = true;
    this.noiseError = reason
      ? `AI noise suppression stopped (${reason}). Using basic microphone processing.`
      : "AI noise suppression stopped. Using basic microphone processing.";
    this.microphone.setActive(input, false);
    // The failed processor may already be stopped. Its closed command channel must
    // not turn replacement's mute reconciliation into a new user mute request.
    input.processorMuted = undefined;
    const recovering = this.switchDevice("audioinput", this.microphoneDevice).catch(() => {
      if (!this.stopped) this.endLocally("Microphone processing could not recover safely");
    }).finally(() => { if (this.noiseRecovery === recovering) this.noiseRecovery = undefined; });
    this.noiseRecovery = recovering;
    return recovering;
  }
  async setNoiseSuppression(enabled: boolean) {
    if (this.stopped) return;
    this.noiseEnabled = enabled;
    saveNoiseSuppressionPreference(enabled);
    this.noiseError = "";
    const input = this.microphoneInput;
    const pipeline = input && this.noisePipelines.get(input);
    if (!input) { this.emit(); return; }
    if (!pipeline) {
      if (enabled && this.noiseUnavailable) {
        this.noiseUnavailable = false;
        await this.switchDevice("audioinput", this.microphoneDevice);
      } else this.emit();
      return;
    }
    this.noisePending++;
    this.emit();
    try {
      await this.microphone.serial(async () => {
        if (this.stopped || this.microphoneInput !== input) return;
        const configuration = new AbortController();
        this.noiseConfigurations.add(configuration);
        const cancelled = new Promise<never>((_, reject) => {
          configuration.signal.addEventListener("abort", () => reject(new Error("Noise suppression configuration stopped")), { once: true });
        });
        const deadline = setTimeout(() => configuration.abort(), 8000);
        try {
          const changing = (async () => {
            await pipeline.setEnabled(this.noiseEnabled);
            if (configuration.signal.aborted || this.stopped || this.microphoneInput !== input) return;
            await setBasicNoiseSuppression(input.track, !this.noiseEnabled);
            if (configuration.signal.aborted || this.stopped || this.microphoneInput !== input) return;
            await this.microphone.apply();
          })();
          await Promise.race([changing, cancelled]);
        } finally {
          clearTimeout(deadline);
          this.noiseConfigurations.delete(configuration);
        }
      });
    } catch {
      if (!this.stopped && this.microphoneInput === input) {
        await this.recoverNoiseSuppression(input);
      }
    } finally { this.noisePending--; this.emit(); }
  }
  private async publishMicrophone(room: import("livekit-client").Room,
    sdk: LiveKitModule, input: MicrophoneInput) {
    if (this.stopped || this.microphoneRoom !== room || this.microphoneInput !== input) return;
    if (this.microphonePublished?.input === input && this.microphonePublished.room === room) {
      await this.microphone.apply();
      return;
    }
    // Raw publication constructs an initially unmuted SDK wrapper. Prepare our
    // own user-provided wrapper while unattached, and publish only after mute.
    const track = new sdk.LocalAudioTrack(input.output, undefined, true);
    track.on(sdk.TrackEvent.Unmuted, () => this.microphone.guard(input));
    track.on(sdk.TrackEvent.Restarted, () => this.microphone.guard(input));
    await this.microphone.prepare(input, track);
    if (this.stopped || this.room !== room || this.microphoneInput !== input) { track.stop(); return; }
    await this.microphone.apply();
    if (this.stopped || this.room !== room || this.microphoneInput !== input) { track.stop(); return; }
    await room.localParticipant.publishTrack(track, { source: sdk.Track.Source.Microphone });
    if (this.stopped || this.room !== room || this.microphoneInput !== input) {
      track.stop();
      await room.localParticipant.unpublishTrack(track).catch(() => {});
      return;
    }
    this.microphonePublished = { input, room };
    await this.microphone.apply();
  }
  private cameraSerial<T>(operation: () => Promise<T>): Promise<T> {
    const job = this.cameraQueue.then(operation);
    this.cameraQueue = job.catch(() => {});
    return job;
  }
  enableCamera(enabled: boolean): Promise<void> {
    if (this.stopped) return Promise.resolve();
    this.desiredCamera = enabled;
    if (enabled) return this.replaceCamera();
    ++this.cameraRevision;
    const tracks = [...this.cameras], room = this.room, sender = this.transceivers[1]?.sender;
    // Release capture synchronously; SDK negotiation must never hold the camera open.
    for (const track of tracks) { track.stop(); this.local.removeTrack(track); this.cameraPublished.delete(track); }
    this.cameras.clear();
    this.camera = false;
    this.emit();
    return this.cameraSerial(async () => {
      if (sender) await sender.replaceTrack(null).catch(() => {});
      if (room) for (const track of tracks) await room.localParticipant.unpublishTrack(track).catch(() => {});
    });
  }
  private cameraCurrent(revision: number) {
    return !this.stopped && this.desiredCamera && revision === this.cameraRevision;
  }
  private cameraLive(track: MediaStreamTrack) { return track.readyState === "live"; }
  private async publishCamera(room: import("livekit-client").Room, sdk: LiveKitModule,
    track: MediaStreamTrack, revision: number) {
    if (!this.cameraCurrent(revision) || this.room !== room || !this.cameraLive(track)) return;
    if (this.cameraPublished.get(track) === room) return;
    try {
      await room.localParticipant.publishTrack(track, { source: sdk.Track.Source.Camera });
      if (!this.cameraCurrent(revision) || this.room !== room || !this.cameraLive(track)) {
        track.stop();
        await room.localParticipant.unpublishTrack(track).catch(() => {});
        return;
      }
      this.cameraPublished.set(track, room);
    } catch (error) {
      track.stop();
      this.local.removeTrack(track);
      this.cameras.delete(track);
      this.cameraPublished.delete(track);
      void room.localParticipant.unpublishTrack(track).catch(() => {});
      throw error;
    }
  }
  private replaceCamera(): Promise<void> {
    const revision = ++this.cameraRevision, deviceId = this.cameraDevice;
    return this.cameraSerial(async () => {
      if (!this.cameraCurrent(revision)) return;
      let stream: MediaStream;
      try {
        stream = await navigator.mediaDevices.getUserMedia({ audio: false, video: {
          ...(deviceId ? { deviceId: { exact: deviceId } } : {}),
          width: { ideal: 1280 }, height: { ideal: 720 }, frameRate: { ideal: 30 },
        } });
      } catch (error) {
        if (this.cameraCurrent(revision) && this.fatal(error)) this.endLocally("Camera permission was denied. Call ended.");
        throw error;
      }
      // Own every returned capture before the first asynchronous SDK operation.
      const track = stream.getVideoTracks()[0];
      for (const candidate of stream.getTracks()) {
        if (candidate === track) this.cameras.add(candidate); else candidate.stop();
      }
      if (!track) throw new Error("No camera is available");
      const room = this.room, sender = this.transceivers[1]?.sender;
      try {
        if (!this.cameraCurrent(revision)) return;
        for (const old of this.local.getVideoTracks()) {
          old.stop(); this.local.removeTrack(old); this.cameras.delete(old); this.cameraPublished.delete(old);
          if (room) await room.localParticipant.unpublishTrack(old);
          if (!this.cameraCurrent(revision)) return;
        }
        if (sender) await sender.replaceTrack(track);
        if (!this.cameraCurrent(revision)) return;
        if (room && this.room === room) {
          const sdk = await this.loadLiveKit();
          if (!this.cameraCurrent(revision)) return;
          await this.publishCamera(room, sdk, track, revision);
        }
        if (!this.cameraCurrent(revision) || (room && room !== this.room)) return;
        this.local.addTrack(track);
        this.camera = true;
      } catch (error) {
        if (this.cameraCurrent(revision) && !this.switching) this.desiredCamera = false;
        throw error;
      } finally {
        if (!this.local.getVideoTracks().includes(track) || !this.cameraCurrent(revision)) {
          track.stop(); this.cameras.delete(track); this.local.removeTrack(track); this.cameraPublished.delete(track);
          if (room) void room.localParticipant.unpublishTrack(track).catch(() => {});
          this.camera = this.local.getVideoTracks().some((candidate) => candidate.readyState === "live");
        }
        this.emit();
      }
    });
  }
  // The server applies call_media in arrival order. Serialize only the network
  // writes so a slow start can never delay turning off the capture devices.
  private announceSharing(sharing: boolean) {
    const sent = this.shareAnnouncements.then(async () => {
      if (this.stopped || (sharing && !this.capture)) return;
      await this.request("call_media", { id: this.call.id, sharing });
    });
    // A rejected start must not prevent the compensating stop from running.
    this.shareAnnouncements = sent.catch(() => {});
    return sharing ? sent : this.shareAnnouncements;
  }
  async share(quality: string, fps: number) {
    if (this.capture) {
      await this.stopShare();
      return;
    }
    await this.chooseScreen(quality, fps);
  }
  async changeScreen(quality: string, fps: number) {
    if (!this.capture || !this.sharePublished) return;
    await this.chooseScreen(quality, fps, this.capture);
  }
  private async chooseScreen(quality: string, fps: number, previous?: MediaStream) {
    if (this.sharePending || this.shareStopping || !this.screenTransportReady())
      throw new Error("Wait for the call to connect before sharing your screen.");
    this.sharePending = true;
    this.emit();
    try {
      await this.startShare(quality, fps, previous);
    } finally {
      this.releaseRetiringCapture();
      this.sharePending = false;
      this.emit();
    }
  }
  private releaseRetiringCapture() {
    this.retiringCapture?.getTracks().forEach((track) => track.stop());
    this.retiringCapture = undefined;
  }
  private async startShare(quality: string, fps: number, previous?: MediaStream) {
    const revision = this.transportRevision;
    const resolution =
      quality === "720p"
        ? 1280
        : quality === "1080p" || quality === "Auto"
          ? 1920
          : 3840;
    let stream: MediaStream;
    try {
      stream = await navigator.mediaDevices.getDisplayMedia({
        video: {
          width: { ideal: resolution },
          frameRate: { ideal: fps, max: fps },
        },
        audio: true,
      });
    } catch (error) {
      if (error instanceof Error && (error.name === "NotAllowedError" || error.name === "AbortError")) return;
      throw error;
    }
    if (this.capture !== previous || !this.screenTransportReady() || revision !== this.transportRevision) {
      stream.getTracks().forEach((t) => t.stop());
      if (!this.stopped && this.capture === previous) throw new Error("The call connection changed. Try sharing again.");
      return;
    }
    const video = stream.getVideoTracks()[0];
    if (!video || video.readyState === "ended") {
      stream.getTracks().forEach((track) => track.stop());
      throw new Error("No screen video is available.");
    }
    // Consent is complete. Stop and hang-up must now release both sources,
    // even while a sender or room operation is still pending.
    this.retiringCapture = previous;
    this.capture = stream;
    const current = () => !this.stopped && this.capture === stream && revision === this.transportRevision;
    try {
      previous?.getTracks().forEach((track) => { track.enabled = false; });
      video.contentHint = "detail";
      video.onended = () => { if (!this.stopped && this.capture === stream) void this.stopShare(); };
      if (this.pc && this.transceivers.length) {
        const sender = this.transceivers[2].sender;
        await sender.replaceTrack(video);
        if (!current()) return;
        await this.transceivers[3].sender.replaceTrack(stream.getAudioTracks().find(t => t.readyState === "live") ?? null);
        if (!current()) return;
        const params = sender.getParameters();
        if (params.encodings.length) {
          params.encodings[0].maxBitrate =
            resolution === 3840
              ? 16000000
              : resolution === 1920
                ? 8000000
                : 3000000;
          await sender.setParameters(params);
        }
      } else if (this.room) {
        const participant = this.room.localParticipant;
        if (previous) {
          await Promise.all(previous.getTracks().map((track) => participant.unpublishTrack(track, false)));
          if (!current()) return;
        }
        await this.publishScreen();
      }
      if (this.stopped || this.capture !== stream) return;
      if (revision !== this.transportRevision || stream.getVideoTracks()[0]?.readyState !== "live")
        throw new Error("Screen sharing was interrupted. Try sharing again.");
      if (previous) return;
      await this.announceSharing(true);
      if (this.stopped || this.capture !== stream) return;
      this.sharePublished = true;
      this.emit();
    } catch (error) {
      if (!current()) return;
      await this.stopShare();
      throw error;
    }
  }
  private async publishScreen() {
    const room = this.room, capture = this.capture;
    if (this.stopped || !room || !capture) return;
    const sdk = await this.loadLiveKit();
    if (this.stopped || this.room !== room || this.capture !== capture) return;
    // getTracks() has no guaranteed order. Video is required, sound is optional.
    const video = capture.getVideoTracks()[0];
    if (!video || video.readyState !== "live") throw new Error("No screen video is available.");
    for (const track of [video, ...capture.getAudioTracks()]) {
      if (this.stopped || this.room !== room || this.capture !== capture) return;
      if (track.kind === "audio" && track.readyState === "ended") continue;
      await room.localParticipant.publishTrack(track, {
        source:
          track.kind === "video"
            ? sdk.Track.Source.ScreenShare
            : sdk.Track.Source.ScreenShareAudio,
        simulcast: false,
        videoEncoding: { maxBitrate: 12000000, maxFramerate: 60 },
      });
      if (this.stopped || this.room !== room || this.capture !== capture) {
        track.stop();
        await room.localParticipant.unpublishTrack(track).catch(() => {});
        return;
      }
      if (video.readyState !== "live") throw new Error("Screen sharing was interrupted. Try sharing again.");
    }
  }
  async stopShare() {
    const stream = this.capture;
    if (!stream || this.stopped) return;
    this.shareStopping = true;
    this.capture = undefined;
    this.sharePublished = false;
    const tracks = [...stream.getTracks(), ...(this.retiringCapture?.getTracks() ?? [])];
    this.releaseRetiringCapture();
    stream.getTracks().forEach((track) => track.stop());
    this.emit();
    await Promise.allSettled([
      this.announceSharing(false),
      ...(this.pc
        ? this.transceivers.slice(2).map((item) => item.sender.replaceTrack(null))
        : []),
      ...(this.room
        ? tracks.map((track) =>
            this.room!.localParticipant.unpublishTrack(track),
          )
        : []),
    ]);
    this.shareStopping = false;
    this.emit();
  }
  async switchDevice(kind: "audioinput" | "videoinput", deviceId: string) {
    if (this.stopped) return;
    if (kind === "videoinput") {
      this.cameraDevice = deviceId;
      if (this.desiredCamera) await this.replaceCamera();
      return;
    }
    const revision = kind === "audioinput" ? ++this.microphoneDeviceRevision : 0;
    // Superseded processors must release their provisional captures immediately.
    for (const initialization of this.noiseInitializations.values()) initialization.abort();
    const stream = await navigator.mediaDevices.getUserMedia(
      kind === "audioinput"
        ? { audio: microphoneConstraints(deviceId), video: false }
        : { audio: false, video: { deviceId: { exact: deviceId } } },
    );
    const track = stream.getTracks()[0];
    if (!track) throw new Error("No capture device is available");
    stream.getTracks().filter((candidate) => candidate !== track).forEach((candidate) => candidate.stop());
    if (this.stopped || (kind === "audioinput" && revision !== this.microphoneDeviceRevision)) {
      track.stop();
      return;
    }
    if (kind === "audioinput") {
      const input = this.microphone.add(track);
      this.provisionalMicrophones.add(input);
      this.microphone.setActive(input, false);
      try {
        await this.prepareNoiseSuppression(input);
        await this.microphone.serial(async () => {
          if (this.stopped || revision !== this.microphoneDeviceRevision) { this.removeMicrophone(input); return; }
          const old = this.microphoneInput, oldPublication = this.microphonePublished;
          try {
            // Keep the previous capture recoverable, but silent, until replacement succeeds.
            if (old) this.microphone.setActive(old, false);
            await this.microphone.apply();
            if (this.stopped || revision !== this.microphoneDeviceRevision) {
              this.removeMicrophone(input);
              if (old) this.microphone.setActive(old, true);
              return;
            }
            this.microphoneInput = input;
            this.provisionalMicrophones.delete(input);
            this.microphone.setActive(input, true);
            this.local.addTrack(input.output);
            if (this.pc) await this.transceivers[0]?.sender.replaceTrack(input.output);
            if (this.microphoneRoom) {
              const sdk = await this.loadLiveKit();
              if (!this.stopped && this.microphoneRoom) await this.publishMicrophone(this.microphoneRoom, sdk, input);
            }
            await this.microphone.apply();
            // Keep the previous confirmed input through capture and publication
            // failures. Reconnect and the selector both use this value.
            if (this.microphoneInput === input && !this.stopped)
              this.microphoneDevice = track.getSettings?.().deviceId || deviceId;
            if (old) {
              this.removeMicrophone(old);
              this.local.removeTrack(old.output);
              if (oldPublication) await oldPublication.room.localParticipant.unpublishTrack(old.output).catch(() => {});
            }
          } catch (error) {
            this.removeMicrophone(input);
            this.local.removeTrack(input.output);
            if (this.microphoneRoom) {
              void this.microphoneRoom.localParticipant.unpublishTrack(input.output).catch(() => {});
            }
            this.microphoneInput = old;
            this.microphonePublished = oldPublication;
            if (old) this.microphone.setActive(old, true);
            // Update intent and close capture now; queued SDK work runs after rollback.
            if (!this.switching) void this.microphone.setMuted(true);
            if (old && this.pc) {
              try { await this.transceivers[0]?.sender.replaceTrack(old.output); }
              catch { this.endLocally("Microphone replacement failed safely"); }
            }
            throw error;
          }
        });
      } catch (error) {
        await this.microphone.refresh();
        throw error;
      }
      this.emit();
      return;
    }
  }
  stop() {
    if (this.stopped) return;
    this.stopped = true;
    this.releaseRetiringCapture();
    ++this.cameraRevision;
    ++this.microphoneDeviceRevision;
    ++this.transportRevision;
    clearTimeout(this.recoveryTimer);
    clearTimeout(this.recoveryDeadline);
    this.cancelRecoveryWait?.();
    this.cancelRecoveryWait = undefined;
    for (const track of this.cameras) { try { track.stop(); } catch {} }
    this.cameras.clear();
    this.cameraPublished.clear();
    for (const initialization of this.noiseInitializations.values()) initialization.abort();
    this.noiseInitializations.clear();
    for (const configuration of this.noiseConfigurations) configuration.abort();
    this.noiseConfigurations.clear();
    for (const pipeline of this.noisePipelines.values()) pipeline.stop();
    this.noisePipelines.clear();
    this.provisionalMicrophones.clear();
    this.microphone.close();
    this.microphoneRoom = undefined;
    this.microphonePublished = undefined;
    clearTimeout(this.poll);
    clearTimeout(this.fallbackTimer);
    try { this.pc?.close(); } catch {}
    try { void this.room?.disconnect().catch(() => {}); } catch {}
    for (const s of [this.local, this.remote, this.screen, this.capture])
      s?.getTracks().forEach((t) => { try { t.stop(); } catch {} });
  }
}
