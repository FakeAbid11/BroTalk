import type { Call, Signal } from "../../../packages/contracts";
import { api } from "./api";
import { MicrophoneController, type MicrophoneInput, type MicrophoneState } from "./microphone";

export type LiveKitModule = Pick<typeof import("livekit-client"),
  "Room" | "LocalAudioTrack" | "Track" | "TrackEvent" | "RoomEvent">;

export type MediaState = {
  local: MediaStream;
  remote: MediaStream;
  screen: MediaStream;
  status: string;
  muted: boolean;
  microphone: MicrophoneState;
  camera: boolean;
  sharing: boolean;
  receivingScreen: boolean;
};
export class CallMedia {
  private call: Call;
  private me: string;
  private pc?: RTCPeerConnection;
  private room?: import("livekit-client").Room;
  private local = new MediaStream();
  private remote = new MediaStream();
  private screen = new MediaStream();
  private capture?: MediaStream;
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
  private camera = false;
  private status = "Connecting directly…";
  constructor(call: Call, me: string, onState: (s: MediaState) => void,
    private loadLiveKit: () => Promise<LiveKitModule> = () => import("livekit-client")) {
    this.call = call;
    this.me = me;
    this.onState = onState;
    this.microphone = new MicrophoneController(() => this.emit(), () => {
      this.status = "Couldn’t mute safely, so the call was ended.";
      this.emit();
      this.stop();
      void api("call_end", { id: this.call.id }).catch(() => {});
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
        camera: this.camera,
        sharing: !!this.capture,
        // Direct calls reserve a screen receiver before the peer starts sharing.
        // Its existence (or unmute event) alone does not mean it has screen video.
        receivingScreen: !!this.screen.getVideoTracks().length &&
          (this.room ? true : !!(this.call.caller === this.me
            ? this.call.callee_sharing : this.call.caller_sharing)),
      });
  }
  private fallbackRequested() {
    return this.call.transport === "livekit";
  }
  async start() {
    try {
      const audio = await navigator.mediaDevices.getUserMedia({
        audio: {
          echoCancellation: true,
          noiseSuppression: true,
          autoGainControl: true,
        },
        video: false,
      });
      if (this.stopped) {
        audio.getTracks().forEach((t) => t.stop());
        return;
      }
      const microphone = audio.getAudioTracks()[0];
      audio.getTracks().filter((track) => track !== microphone).forEach((track) => track.stop());
      if (!microphone) throw new Error("No microphone is available");
      this.microphoneInput = this.microphone.add(microphone);
      this.local.addTrack(microphone);
      await this.microphone.serial(() => this.microphone.apply());
      if (this.stopped) return;
      if (this.call.kind === "video") await this.enableCamera(true);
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
        await this.pc.setLocalDescription(offer);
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
      this.status = e instanceof Error ? e.message : "Media could not start";
      this.emit();
      this.stop();
      void api("call_end", { id: this.call.id }).catch(() => {});
    }
  }
  private async signal(payload: Record<string, unknown>) {
    await api("signal", { id: this.call.id, payload });
  }
  private scheduleFallback(ms: number) {
    clearTimeout(this.fallbackTimer);
    this.fallbackTimer = setTimeout(() => {
      if (!this.stopped && this.pc?.connectionState !== "connected")
        void api<Call>("call_fallback", { id: this.call.id })
          .then((c) => this.update(c))
          .catch((e) => {
            this.status = e.message;
            this.emit();
          });
    }, ms);
  }
  private async readSignals() {
    if (this.stopped || this.room || this.switching) return;
    try {
      const signals = await api<Signal[]>("signals", {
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
    } catch {
      /* Retry transient signaling failures without restarting capture. */
    }
    if (!this.stopped && !this.room)
      this.poll = setTimeout(() => void this.readSignals(), 1400);
  }
  async update(call: Call) {
    this.call = call;
    if (call.status !== "active") {
      this.stop();
      return;
    }
    if (call.transport === "livekit" && this.ready && !this.room && !this.switching)
      await this.fallback();
    this.emit();
  }
  private async fallback() {
    if (this.stopped || this.switching) return;
    this.switching = true;
    clearTimeout(this.poll);
    clearTimeout(this.fallbackTimer);
    this.pc?.close();
    this.pc = undefined;
    this.remote.getTracks().forEach((t) => this.remote.removeTrack(t));
    this.screen.getTracks().forEach((t) => this.screen.removeTrack(t));
    this.status = "Connecting through fallback…";
    this.emit();
    try {
      const sdk = await this.loadLiveKit();
      const credentials = await api<{ url: string; token: string }>(
        "call_token",
        { id: this.call.id },
      );
      if (this.stopped) return;
      const room = new sdk.Room({ adaptiveStream: true, dynacast: true });
      this.room = room;
      room.on(sdk.RoomEvent.TrackSubscribed, (track, publication) => {
        const target =
          publication.source === sdk.Track.Source.ScreenShare
            ? this.screen
            : this.remote;
        target.addTrack(track.mediaStreamTrack);
        this.emit();
      });
      room.on(sdk.RoomEvent.TrackUnsubscribed, (track) => {
        for (const s of [this.remote, this.screen])
          s.getTracks()
            .filter((t) => t.id === track.mediaStreamTrack.id)
            .forEach((t) => s.removeTrack(t));
        this.emit();
      });
      room.on(sdk.RoomEvent.Reconnecting, () => {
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
          (input.publication === publication.track || input.track === publication.track.mediaStreamTrack)) {
          this.microphone.setPublication(input, publication.track);
          void this.microphone.refresh();
        }
      });
      room.on(sdk.RoomEvent.Disconnected, () => {
        if (!this.stopped) {
          this.status = "Call disconnected";
          this.emit();
          void api("call_end", { id: this.call.id }).catch(() => {});
        }
      });
      await room.connect(credentials.url, credentials.token);
      if (this.stopped) {
        await room.disconnect();
        return;
      }
      this.microphoneRoom = room;
      await this.microphone.serial(async () => {
        if (this.stopped || this.room !== room) return;
        if (this.microphoneInput) await this.publishMicrophone(room, sdk, this.microphoneInput);
      });
      if (this.stopped || this.room !== room) return;
      for (const track of this.local.getVideoTracks()) {
        if (this.stopped) return;
        await room.localParticipant.publishTrack(track, { source: sdk.Track.Source.Camera });
      }
      if (this.stopped) return;
      if (this.capture) await this.publishScreen();
      this.status = "Connected through fallback";
      this.emit();
    } catch (e) {
      this.status = `Fallback unavailable: ${e instanceof Error ? e.message : "connection failed"}`;
      this.emit();
      this.stop();
      void api("call_end", { id: this.call.id }).catch(() => {});
    } finally {
      this.switching = false;
    }
  }
  toggleMute() {
    if (this.stopped) return Promise.resolve();
    if (this.microphone.state.desiredMuted && this.ready &&
      (!this.microphoneInput || this.microphoneInput.track.readyState === "ended")) {
      return this.switchDevice("audioinput", "").then(() => this.microphone.setMuted(false));
    }
    return this.microphone.setMuted(!this.microphone.state.desiredMuted);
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
    const track = new sdk.LocalAudioTrack(input.track, undefined, true);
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
  async enableCamera(enabled: boolean) {
    if (!enabled) {
      for (const track of this.local.getVideoTracks()) {
        if (this.pc) await this.transceivers[1]?.sender.replaceTrack(null);
        if (this.room) await this.room.localParticipant.unpublishTrack(track);
        this.local.removeTrack(track);
        track.stop();
      }
      this.camera = false;
      this.emit();
      return;
    }
    if (enabled && !this.local.getVideoTracks().length) {
      const stream = await navigator.mediaDevices.getUserMedia({
        video: {
          width: { ideal: 1280 },
          height: { ideal: 720 },
          frameRate: { ideal: 30 },
        },
        audio: false,
      });
      if (this.stopped) {
        stream.getTracks().forEach((t) => t.stop());
        return;
      }
      const track = stream.getVideoTracks()[0];
      this.local.addTrack(track);
      if (this.pc) await this.transceivers[1]?.sender.replaceTrack(track);
      if (this.room) {
        const sdk = await this.loadLiveKit();
        await this.room.localParticipant.publishTrack(track, {
          source: sdk.Track.Source.Camera,
        });
      }
    }
    this.camera = enabled;
    this.local.getVideoTracks().forEach((t) => (t.enabled = enabled));
    this.emit();
  }
  async share(quality: string, fps: number) {
    if (this.capture) {
      await this.stopShare();
      return;
    }
    if (this.pc && !this.transceivers[2])
      throw new Error("Wait for the call to connect before sharing your screen.");
    const resolution =
      quality === "720p"
        ? 1280
        : quality === "1080p" || quality === "Auto"
          ? 1920
          : 3840;
    const stream = await navigator.mediaDevices.getDisplayMedia({
      video: {
        width: { ideal: resolution },
        frameRate: { ideal: fps, max: fps },
      },
      audio: true,
    });
    if (this.stopped) {
      stream.getTracks().forEach((t) => t.stop());
      return;
    }
    this.capture = stream;
    const video = stream.getVideoTracks()[0];
    video.contentHint = "detail";
    video.onended = () => void this.stopShare();
    this.emit();
    try {
      if (this.pc && this.transceivers.length) {
        await this.transceivers[2].sender.replaceTrack(video);
        const params = this.transceivers[2].sender.getParameters();
        if (params.encodings.length) {
          params.encodings[0].maxBitrate =
            resolution === 3840
              ? 16000000
              : resolution === 1920
                ? 8000000
                : 3000000;
          await this.transceivers[2].sender.setParameters(params);
        }
        if (stream.getAudioTracks()[0])
          await this.transceivers[3].sender.replaceTrack(
            stream.getAudioTracks()[0],
          );
      }
      if (this.room) await this.publishScreen();
      await api("call_media", { id: this.call.id, sharing: true });
      this.emit();
    } catch (error) {
      await this.stopShare();
      throw error;
    }
  }
  private async publishScreen() {
    const sdk = await this.loadLiveKit();
    if (!this.capture || !this.room) return;
    for (const track of this.capture.getTracks())
      await this.room.localParticipant.publishTrack(track, {
        source:
          track.kind === "video"
            ? sdk.Track.Source.ScreenShare
            : sdk.Track.Source.ScreenShareAudio,
        simulcast: false,
        videoEncoding: { maxBitrate: 12000000, maxFramerate: 60 },
      });
  }
  async stopShare() {
    const stream = this.capture;
    this.capture = undefined;
    stream?.getTracks().forEach((track) => track.stop());
    this.emit();
    await Promise.allSettled([
      ...(this.pc
        ? this.transceivers.slice(2).map((item) => item.sender.replaceTrack(null))
        : []),
      ...(this.room
        ? (stream?.getTracks() || []).map((track) =>
            this.room!.localParticipant.unpublishTrack(track),
          )
        : []),
    ]);
    await api("call_media", { id: this.call.id, sharing: false }).catch(
      () => {},
    );
    this.emit();
  }
  async switchDevice(kind: "audioinput" | "videoinput", deviceId: string) {
    const revision = kind === "audioinput" ? ++this.microphoneDeviceRevision : 0;
    const stream = await navigator.mediaDevices.getUserMedia(
      kind === "audioinput"
        ? { audio: deviceId ? { deviceId: { exact: deviceId } } : true, video: false }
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
      try {
        await this.microphone.serial(async () => {
          if (this.stopped || revision !== this.microphoneDeviceRevision) { this.microphone.remove(input); return; }
          const old = this.microphoneInput, oldPublication = this.microphonePublished;
          try {
            // Keep the previous capture recoverable, but silent, until replacement succeeds.
            if (old) this.microphone.setActive(old, false);
            await this.microphone.apply();
            if (this.stopped || revision !== this.microphoneDeviceRevision) {
              this.microphone.remove(input);
              if (old) this.microphone.setActive(old, true);
              return;
            }
            this.microphoneInput = input;
            this.local.addTrack(track);
            if (this.pc) await this.transceivers[0]?.sender.replaceTrack(track);
            if (this.microphoneRoom) {
              const sdk = await this.loadLiveKit();
              if (!this.stopped && this.microphoneRoom) await this.publishMicrophone(this.microphoneRoom, sdk, input);
            }
            await this.microphone.apply();
            if (old) {
              this.microphone.remove(old);
              this.local.removeTrack(old.track);
              if (oldPublication) await oldPublication.room.localParticipant.unpublishTrack(old.track).catch(() => {});
            }
            } catch (error) {
            this.microphone.remove(input);
            this.local.removeTrack(track);
            if (this.microphoneRoom) {
              void this.microphoneRoom.localParticipant.unpublishTrack(track).catch(() => {});
            }
            this.microphoneInput = old;
            this.microphonePublished = oldPublication;
            if (old) this.microphone.setActive(old, true);
            // Update intent and close capture now; queued SDK work runs after rollback.
            void this.microphone.setMuted(true);
            if (old && this.pc) {
              try { await this.transceivers[0]?.sender.replaceTrack(old.track); }
              catch { this.stop(); void api("call_end", { id: this.call.id }).catch(() => {}); }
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
    const old = this.local.getTracks().find((t) => t.kind === track.kind);
    if (old) {
      if (this.room) await this.room.localParticipant.unpublishTrack(old);
      this.local.removeTrack(old);
      old.stop();
    }
    this.local.addTrack(track);
    track.enabled = this.camera;
    if (this.pc)
      await this.transceivers[
        track.kind === "audio" ? 0 : 1
      ]?.sender.replaceTrack(track);
    if (this.room) {
      const sdk = await this.loadLiveKit();
      await this.room.localParticipant.publishTrack(track, {
        source:
          track.kind === "audio"
            ? sdk.Track.Source.Microphone
            : sdk.Track.Source.Camera,
      });
    }
    this.emit();
  }
  stop() {
    this.stopped = true;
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
