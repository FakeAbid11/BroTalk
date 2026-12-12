export interface PublishedMicrophone {
  readonly mediaStreamTrack: MediaStreamTrack;
  readonly isMuted: boolean;
  mute(): Promise<unknown>;
  unmute(): Promise<unknown>;
}

export type MicrophoneInput = {
  track: MediaStreamTrack;
  output: MediaStreamTrack;
  processorMuted?: (muted: boolean) => Promise<void>;
  publication?: PublishedMicrophone;
  active: boolean;
};
export type MicrophoneState = {
  muted: boolean;
  pending: boolean;
  desiredMuted: boolean;
  available: boolean;
  error: string;
};

/** One owner for microphone capture, SDK state, and asynchronous changes. */
export class MicrophoneController {
  private inputs = new Set<MicrophoneInput>();
  private queue: Promise<unknown> = Promise.resolve();
  private revision = 0;
  private closed = false;
  private jobs = 0;
  readonly state: MicrophoneState = { muted: false, pending: false, desiredMuted: false, available: false, error: "" };

  constructor(private changed: () => void, private unsafe: () => void) {}

  add(track: MediaStreamTrack): MicrophoneInput {
    // A capture must remain silent until its current owner explicitly applies intent.
    const input: MicrophoneInput = { track, output: track, active: true };
    try { this.disable(input); }
    catch (error) { this.stopInput(input); throw error; }
    if (this.closed) { track.stop(); return input; }
    this.inputs.add(input);
    this.revision++;
    return input;
  }

  remove(input: MicrophoneInput) {
    this.inputs.delete(input);
    this.stopInput(input);
    this.revision++;
    this.state.available = [...this.inputs].some((item) => item.active && item.track.readyState === "live");
  }

  /** Both raw capture and processed output must obey the same synchronous mute gate. */
  setOutput(input: MicrophoneInput, output: MediaStreamTrack, processorMuted?: (muted: boolean) => Promise<void>) {
    try {
      output.enabled = false;
      if (output.enabled) throw new Error("Microphone output did not mute");
      if (this.closed || !this.inputs.has(input)) { output.stop(); return; }
      this.disable(input);
      input.output = output;
      input.processorMuted = processorMuted;
      this.revision++;
    } catch (error) {
      try { output.stop(); } catch {}
      this.failClosed();
      throw error;
    }
  }

  setActive(input: MicrophoneInput, active: boolean) {
    input.active = active;
    this.revision++;
    if (!active) this.guard(input);
  }

  setPublication(input: MicrophoneInput, publication: PublishedMicrophone) {
    input.publication = publication;
    if (this.closed || !this.inputs.has(input)) this.stopInput(input);
    this.revision++;
  }

  /** Fence the SDK constructor's asynchronous raw-track initialization before publication. */
  async prepare(input: MicrophoneInput, publication: PublishedMicrophone) {
    this.setPublication(input, publication);
    try {
      await this.withDeadline(publication.mute());
      if (this.closed || !this.inputs.has(input)) { this.stopInput(input); return; }
      this.disable(input);
    } catch {
      if (this.closed) this.stopInput(input);
      else this.failClosed();
    }
  }

  /** SDK events run synchronously when an in-flight unmute enables its track. */
  guard(input: MicrophoneInput) {
    if (this.closed || !this.inputs.has(input)) { this.stopInput(input); return; }
    if (this.state.desiredMuted || !input.active) {
      try { this.disable(input); }
      catch { this.failClosed(); }
    }
  }

  /** Capture installation, publication, replacement, and mute use the same queue. */
  async serial<T>(operation: () => Promise<T>): Promise<T | undefined> {
    if (this.closed) return;
    this.jobs++;
    this.state.pending = true;
    this.changed();
    const result = this.queue.then(async () => {
      if (!this.closed) return operation();
    });
    this.queue = result.catch(() => {});
    try { return await result; }
    finally {
      this.jobs--;
      if (!this.closed) {
        this.state.pending = this.jobs > 0;
        this.changed();
      }
    }
  }

  setMuted(muted: boolean): Promise<void | undefined> {
    if (this.closed) return Promise.resolve();
    this.state.desiredMuted = muted;
    this.state.error = "";
    this.revision++;
    // Silence existing senders before waiting for any in-flight SDK operation.
    if (muted && !this.silence()) return Promise.resolve();
    return this.serial(() => this.apply());
  }

  refresh(): Promise<void | undefined> {
    if (this.state.desiredMuted && !this.silence()) return Promise.resolve();
    return this.serial(() => this.apply());
  }

  /** Call only inside serial(), including before and after publishing a track. */
  async apply(): Promise<void> {
    while (!this.closed) {
      const revision = this.revision, muted = this.state.desiredMuted;
      try {
        for (const input of this.inputs) {
          const inputMuted = muted || !input.active;
          if (inputMuted) this.disable(input);
          // Clear the processor's queued speech before a publication can reopen.
          if (input.processorMuted) {
            await this.withDeadline(input.processorMuted(inputMuted));
            if (this.closed || !this.inputs.has(input)) { this.stopInput(input); return; }
            if (revision !== this.revision) { this.disable(input); break; }
          }
          const publication = input.publication;
          if (publication) {
            await this.withDeadline(inputMuted ? publication.mute() : publication.unmute());
            if (this.closed || !this.inputs.has(input)) { this.stopInput(input); return; }
            if (revision !== this.revision) {
              this.disable(input);
              break;
            }
            if (publication.isMuted !== inputMuted) throw new Error("Microphone publication rejected the change");
          }
          this.setEnabled(input, !inputMuted);
        }
        if (this.closed) return;
        if (revision !== this.revision) continue;
        this.state.muted = muted;
        this.state.available = [...this.inputs].some((input) => input.active && input.track.readyState === "live");
        this.changed();
        return;
      } catch (error) {
        if (this.closed) return;
        // An operation that timed out can still complete later: end its media now.
        if (error instanceof MicrophoneTimeout) {
          this.failClosed();
          return;
        }
        if (revision !== this.revision) {
          if (!this.silence()) return;
          continue;
        }
        this.state.desiredMuted = true;
        this.revision++;
        if (!this.silence()) return;
        this.state.muted = true;
        this.state.error = "Microphone stayed muted. Select Unmute to retry.";
        this.changed();
        return;
      }
    }
  }

  private setEnabled(input: MicrophoneInput, enabled: boolean) {
    for (const track of new Set([input.track, input.output, input.publication?.mediaStreamTrack].filter((t): t is MediaStreamTrack => !!t))) {
      if (track.readyState === "ended") {
        if (enabled) throw new Error("Microphone is no longer available");
        continue;
      }
      track.enabled = enabled;
      if (track.enabled !== enabled) throw new Error("Microphone did not apply the change");
    }
  }

  private disable(input: MicrophoneInput) { this.setEnabled(input, false); }
  private silence(): boolean {
    try { this.inputs.forEach((input) => this.disable(input)); return true; }
    catch { this.failClosed(); return false; }
  }
  private stopInput(input: MicrophoneInput) {
    for (const track of new Set([input.track, input.output, input.publication?.mediaStreamTrack])) {
      if (track) { try { track.enabled = false; } catch {} try { track.stop(); } catch {} }
    }
  }
  private failClosed() {
    this.close();
    this.unsafe();
  }
  close() {
    this.closed = true;
    this.revision++;
    this.inputs.forEach((input) => this.stopInput(input));
    this.inputs.clear();
  }
  private async withDeadline<T>(operation: Promise<T>): Promise<T> {
    let timer: ReturnType<typeof setTimeout> | undefined;
    try {
      return await Promise.race([operation, new Promise<never>((_, reject) => {
        timer = setTimeout(() => reject(new MicrophoneTimeout()), 8000);
      })]);
    } finally { clearTimeout(timer); }
  }
}

class MicrophoneTimeout extends Error {}
