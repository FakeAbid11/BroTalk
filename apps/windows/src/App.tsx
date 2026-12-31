import {
  Fragment,
  useCallback,
  useEffect,
  useId,
  useLayoutEffect,
  useRef,
  useState,
  type FormEvent,
  type ReactNode,
} from "react";
import {
  MessageCircle,
  Users,
  UserPlus,
  Settings,
  LogOut,
  Phone,
  Video,
  Mic,
  MicOff,
  VideoOff,
  MonitorUp,
  ScreenShareOff,
  ArrowRightLeft,
  PhoneOff,
  Send,
  Shield,
  X,
  Search,
  Check,
  Ban,
  Copy,
  SlidersHorizontal,
  Ellipsis,
  AudioLines,
  Gamepad2,
  Maximize2,
  PhoneMissed,
  SmilePlus,
  Signal,
  Reply,
  Pencil,
  Trash2,
} from "lucide-react";
import { version } from "../../../package.json";
import { flushSync } from "react-dom";
import { invoke, isTauri } from "@tauri-apps/api/core";
import {
  activeCall,
  otherParty,
  previewOf,
  type Call,
  type Message,
  type Profile,
  type Snapshot,
} from "../../../packages/contracts";
import {
  api,
  bindSessionApi,
  authenticate,
  currentSession,
  logout,
  restoreSession,
  serviceUrl,
  supabase,
  sessionRevision,
  isSessionCurrent,
} from "./api";
import { CallMedia, type MediaState } from "./media";
import type { CallQuality } from "./call-quality";
import { dragOverlay, useGameOverlay } from "./game-overlay";
import { LinkPreview } from "./link-preview";
import { Conversations } from "./conversations";
import { useUpdates } from "./use-updates";
import { useBackground } from "./background";
import { MessageAlerts, snapshotDelay } from "./background-sync";
import { Appearance } from "./appearance";
import { acceptOwnedCall, endCallRemotely, newerCall, reconcileCalls, OwnedCalls } from "./call-lifecycle";

function BrandMark({ size = 40 }: { size?: number }) {
  return (
    <svg className="brand-mark" width={size} height={size} viewBox="0 0 1024 1024" aria-hidden="true">
      <rect width="1024" height="1024" rx="240" fill="var(--surface)" />
      <path d="M264 260h496a76 76 0 0 1 76 76v300a76 76 0 0 1-76 76H468L288 836V712h-24a76 76 0 0 1-76-76V336a76 76 0 0 1 76-76Z" fill="var(--brand)" />
      <rect x="318" y="398" width="388" height="48" rx="24" fill="var(--surface)" />
      <rect x="318" y="518" width="270" height="48" rx="24" fill="var(--surface)" />
    </svg>
  );
}

function Avatar({ name, small = false }: { name: string; small?: boolean }) {
  return (
    <span
      className={`avatar ${small ? "small" : ""}`}
      aria-hidden="true"
      style={{
        background: ["var(--avatar-iris)", "var(--avatar-green)", "var(--avatar-rose)", "var(--avatar-sand)"][
          name.split("").reduce((sum, character) => sum + character.charCodeAt(0), 0) % 4
        ],
      }}
    >
      {name.slice(0, 2).toUpperCase()}
    </span>
  );
}

const messageTime = new Intl.DateTimeFormat(undefined, { hour: "2-digit", minute: "2-digit" });
const messageDay = new Intl.DateTimeFormat(undefined, { dateStyle: "medium" });
function messageHeading(previous: Message | undefined, message: Message) {
  const current = new Date(message.created_at);
  if (!Number.isFinite(current.getTime())) return { grouped: false, time: "", day: "" };
  const before = previous && new Date(previous.created_at);
  const showDay = before?.toDateString() !== current.toDateString();
  const elapsed = before ? current.getTime() - before.getTime() : 0;
  const grouped = previous && !showDay && previous.sender === message.sender &&
    !previous.pending && !previous.failed && !message.pending && !message.failed &&
    elapsed >= 0 && elapsed < 300_000;
  return { grouped, time: messageTime.format(current), day: showDay ? messageDay.format(current) : "" };
}

function IconButton({
  title,
  children,
  onClick,
  danger = false,
  disabled = false,
  pressed,
}: {
  title: string;
  children: ReactNode;
  onClick: () => void;
  danger?: boolean;
  disabled?: boolean;
  pressed?: boolean;
}) {
  return (
    <button
      className={`icon-button ${danger ? "danger" : ""}`}
      title={title}
      aria-label={title}
      aria-pressed={pressed}
      disabled={disabled}
      onClick={onClick}
    >
      {children}
    </button>
  );
}
function Modal({
  title,
  children,
  onClose,
}: {
  title: string;
  children: ReactNode;
  onClose: () => void;
}) {
  const dialog = useRef<HTMLDialogElement>(null);
  const opener = useRef(document.activeElement);
  useLayoutEffect(() => {
    const previous = opener.current;
    const element = dialog.current;
    element?.showModal();
    return () => {
      element?.close();
      if (previous instanceof HTMLElement && previous.isConnected) previous.focus();
    };
  }, []);
  return (
      <dialog
        ref={dialog}
        className="modal"
        aria-label={title}
        onCancel={(event) => { event.preventDefault(); onClose(); }}
        onClick={(event) => {
          if (event.target !== event.currentTarget) return;
          const rect = event.currentTarget.getBoundingClientRect();
          if (event.clientX < rect.left || event.clientX > rect.right || event.clientY < rect.top || event.clientY > rect.bottom) onClose();
        }}
      >
        <header>
          <h2>{title}</h2>
          <IconButton title="Close" onClick={onClose}>
            <X size={20} />
          </IconButton>
        </header>
        {children}
      </dialog>
  );
}
function DialogError({ message }: { message: string }) {
  const alert = useRef<HTMLParagraphElement>(null);
  useLayoutEffect(() => {
    if (message) alert.current?.scrollIntoView({ block: "nearest" });
  }, [message]);
  return message ? <p ref={alert} role="alert" className="form-error">{message}</p> : null;
}
const reactions = ["👍", "❤️", "😂", "😮", "😢", "🔥"];

function CopyMessage({ body, onError }: { body: string; onError: (text: string) => void }) {
  const [copied, setCopied] = useState(false);
  useEffect(() => {
    if (!copied) return;
    const timer = setTimeout(() => setCopied(false), 1600);
    return () => clearTimeout(timer);
  }, [copied]);
  async function copy() {
    const owner = sessionRevision();
    try {
      await navigator.clipboard.writeText(body);
      if (isSessionCurrent(owner)) setCopied(true);
    } catch {
      if (isSessionCurrent(owner)) onError("Couldn’t access the clipboard. Select the message text and press Ctrl+C.");
    }
  }
  return (
    <IconButton title={copied ? "Copied" : "Copy message"} onClick={() => void copy()}>
      {copied ? <><Check size={16} /><span role="status" className="sr-only">Message copied</span></> : <Copy size={16} />}
    </IconButton>
  );
}

function ReactionPicker({ mine, disabled, onReact }: {
  mine?: string; disabled: boolean; onReact: (emoji: string) => void;
}) {
  const id = useId();
  const trigger = useRef<HTMLButtonElement>(null);
  return (
    <>
      <button ref={trigger} className="icon-button" title="Add reaction" aria-label="Add reaction"
        disabled={disabled} popoverTarget={id}><SmilePlus size={16} /></button>
      <div id={id} className="reaction-picker" popover="auto" role="group" aria-label="Reactions"
        onToggle={(event) => {
          const panel = event.currentTarget;
          if (!panel.matches(":popover-open") || !trigger.current) return;
          const anchor = trigger.current.getBoundingClientRect();
          panel.style.top = (anchor.top > panel.offsetHeight + 10 ? anchor.top - panel.offsetHeight - 4 : anchor.bottom + 4) + "px";
          panel.style.left = Math.max(8, Math.min(window.innerWidth - panel.offsetWidth - 8, anchor.right - panel.offsetWidth)) + "px";
          panel.querySelector("button")?.focus({ preventScroll: true });
        }}>
        {reactions.map((emoji) => (
          <button key={emoji} disabled={disabled} aria-pressed={mine === emoji}
            aria-label={mine === emoji ? "Remove " + emoji + " reaction" : "React with " + emoji}
            onClick={(event) => {
              event.currentTarget.parentElement?.hidePopover();
              trigger.current?.focus({ preventScroll: true });
              onReact(emoji);
            }}>{emoji}</button>
        ))}
      </div>
    </>
  );
}

type MissedCall = Pick<Call, "id" | "caller" | "kind" | "created_at"> & { username: string };
function MissedCalls({ friends, onMessage }: { friends: Set<string>; onMessage: (id: string) => void }) {
  const [calls, setCalls] = useState<MissedCall[]>();
  const [error, setError] = useState(false);
  const [attempt, setAttempt] = useState(0);
  useEffect(() => {
    const request = new AbortController();
    const owner = sessionRevision();
    void api<MissedCall[]>("missed_calls", {}, { signal: request.signal, timeoutMs: 8000 })
      .then((rows) => { if (!request.signal.aborted && isSessionCurrent(owner)) setCalls(rows); })
      .catch(() => { if (!request.signal.aborted && isSessionCurrent(owner)) setError(true); });
    return () => request.abort();
  }, [attempt]);
  return (
    <>
      {error ? <DialogError message="Couldn’t load missed calls. Check your connection." />
        : !calls ? <p role="status">Loading missed calls…</p>
        : !calls.length ? <p role="status">No missed calls</p>
        : <ul className="missed-calls">
          {calls.map((entry) => {
            const video = entry.kind === "video";
            const when = new Date(entry.created_at);
            const name = entry.username || "Unknown caller";
            return (
              <li key={entry.id}>
                {video ? <Video aria-hidden="true" /> : <Phone aria-hidden="true" />}
                <div>
                  <strong>{name}</strong>
                  <small>{video ? "Video" : "Voice"} call · <time dateTime={entry.created_at}>
                    {messageDay.format(when)}, {messageTime.format(when)}
                  </time></small>
                </div>
                {friends.has(entry.caller) && <IconButton title={"Message " + name} onClick={() => onMessage(entry.caller)}>
                  <MessageCircle size={18} />
                </IconButton>}
              </li>
            );
          })}
        </ul>}
      {(calls || error) && <button className="secondary" onClick={() => {
        setError(false); setCalls(undefined); setAttempt((value) => value + 1);
      }}>{error ? "Retry" : "Refresh"}</button>}
    </>
  );
}
function PasswordForm() {
  const [error, setError] = useState("");
  const [busy, setBusy] = useState(false);
  const form = useRef<HTMLFormElement>(null);
  const invalid = error === "Current password incorrect" ? "current"
    : error.startsWith("Password must contain") ? "new" : null;

  useLayoutEffect(() => {
    if (!error) return;
    const target = form.current?.querySelector<HTMLInputElement>('[aria-invalid="true"]');
    target?.focus({ preventScroll: true });
    target?.select();
    form.current?.scrollIntoView({ block: "nearest" });
  }, [error]);

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    if (busy) return;
    const data = new FormData(event.currentTarget);
    setBusy(true);
    setError("");
    try {
      // The password API signs us out after a successful change.
      await api("password", { current_password: data.get("current"), password: data.get("new") });
    } catch (failure) {
      setError(failure instanceof Error ? failure.message : "Couldn’t change password. Try again.");
    } finally {
      setBusy(false);
    }
  }

  return (
    <form className="password-form" ref={form} onSubmit={submit}>
      <label>
        Current password
        <input name="current" type="password" required autoComplete="current-password"
          readOnly={busy} aria-invalid={invalid === "current" || undefined}
          aria-describedby={invalid === "current" ? "password-error" : undefined}
          onChange={() => { if (invalid !== "new") setError(""); }} />
      </label>
      {invalid === "current" && <p role="alert" className="form-error" id="password-error">{error}</p>}
      <label>
        New password
        <input name="new" type="password" minLength={10} maxLength={128} required autoComplete="new-password"
          readOnly={busy} aria-invalid={invalid === "new" || undefined}
          aria-describedby={invalid === "new" ? "password-error" : undefined}
          onChange={() => { if (invalid !== "current") setError(""); }} />
      </label>
      {error && invalid !== "current" && <p role="alert" className="form-error" id="password-error">{error}</p>}
      <button className="primary" disabled={busy}>{busy ? "Changing password…" : "Change password"}</button>
    </form>
  );
}
type MessageAction = { kind: "edit" | "delete"; id: string; revision: number };
function MessageDialog({ action, message, onClose, onSave }: {
  action: MessageAction;
  message?: Message;
  onClose: () => void;
  onSave: (text: string) => Promise<void>;
}) {
  const editing = action.kind === "edit";
  const [body, setBody] = useState(message?.body ?? "");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const changed = message?.revision !== action.revision || !!message?.deleted_at;
  const close = () => { if (!busy) onClose(); };
  const disabled = busy || changed || (editing && (!body.trim() || body === message?.body));
  async function submit(event: FormEvent) {
    event.preventDefault();
    if (disabled) return;
    setBusy(true);
    setError("");
    try { await onSave(body); }
    catch (e) { setError((e as Error).message); }
    finally { setBusy(false); }
  }
  return (
    <Modal title={editing ? "Edit message" : "Delete message?"} onClose={close}>
      <DialogError message={changed ? "This message changed or was deleted. Close this window to see the latest conversation." : error} />
      <form onSubmit={submit}>
        {editing && !message?.deleted_at ? (
          <label>
            Message
            <textarea autoFocus rows={4} value={body} maxLength={4000} disabled={busy} readOnly={changed}
              onChange={(event) => setBody(event.target.value)}
              onKeyDown={(event) => {
                if (event.key === "Enter" && !event.shiftKey && !event.nativeEvent.isComposing) {
                  event.preventDefault();
                  event.currentTarget.form?.requestSubmit();
                }
              }} />
          </label>
        ) : !changed && (
          <>
            <p>This removes the message for both of you. You can’t undo this.</p>
            <blockquote className="delete-preview">{message?.body}</blockquote>
          </>
        )}
        <div className="message-dialog-actions">
          <button type="button" className="secondary" disabled={busy} onClick={close}>Cancel</button>
          <button className={editing ? "primary" : "destructive"} disabled={disabled}>
            {editing ? (busy ? "Saving…" : "Save changes") : (busy ? "Deleting…" : "Delete for both")}
          </button>
        </div>
      </form>
    </Modal>
  );
}
function Auth({ onLogin }: { onLogin: () => void }) {
  const [mode, setMode] = useState("login"),
    [name, setName] = useState(""),
    [pass, setPass] = useState(""),
    [code, setCode] = useState(""),
    [error, setError] = useState(""),
    [busy, setBusy] = useState(false),
    [resetDone, setResetDone] = useState(false);
  function changeMode(next: string) {
    setMode(next);
    setError("");
    setCode("");
    setResetDone(false);
    if (next === "bootstrap") setName("FakeAbid");
  }
  async function submit(e: FormEvent) {
    e.preventDefault();
    setBusy(true);
    setError("");
    setResetDone(false);
    try {
      await authenticate(mode, { username: name, password: pass, code });
      if (mode === "reset") {
        changeMode("login");
        setResetDone(true);
      } else onLogin();
    } catch (e) {
      setError((e as Error).message);
    } finally {
      setBusy(false);
    }
  }
  return (
    <div className="auth-page">
      <div className="auth-intro">
        <div className="brand">
          <BrandMark />
          <strong>BroTalk</strong>
        </div>
        <h1>Private conversations<br />with friends</h1>
        <p>Send a message, start a call or share your screen</p>
        <div className="auth-note">
          <UserPlus aria-hidden="true" /> New accounts need an invitation code
        </div>
      </div>
      <section className="auth-card">
        <h2>
          {mode === "login"
            ? "Log in to BroTalk"
            : mode === "register"
              ? "Create your account"
              : mode === "bootstrap"
                ? "Set up your owner account"
                : "Reset your password"}
        </h2>
        <p>
          {mode === "login"
            ? "Use your username and password"
            : mode === "register"
              ? "Use the invitation code you received"
              : mode === "bootstrap"
                ? "Use your owner setup code to get started"
                : "Use the reset code from your account owner"}
        </p>
        <form onSubmit={submit}>
          <label>
            Username
            <input
              autoComplete="username"
              value={name}
              onChange={(e) => setName(e.target.value)}
              required
              maxLength={24}
            />
          </label>
          <label>
            {mode === "reset" ? "New password" : "Password"}
            <input
              type="password"
              autoComplete={
                mode === "login" ? "current-password" : "new-password"
              }
              minLength={mode === "login" ? undefined : 10}
              maxLength={128}
              value={pass}
              onChange={(e) => setPass(e.target.value)}
              required
            />
            {mode !== "login" && <small className="muted">At least 10 characters</small>}
          </label>
          {mode !== "login" && (
            <label>
              {mode === "register"
                ? "Invitation code"
                : mode === "bootstrap"
                  ? "Owner setup code"
                  : "Reset code"}
              <input
                type="password"
                value={code}
                onChange={(e) => setCode(e.target.value)}
                required
                autoComplete="off"
              />
            </label>
          )}
          {resetDone && <p role="status" className="success">Password reset. You can log in now.</p>}
          {error && (
            <p role="alert" className="form-error">
              {error}
            </p>
          )}
          <button className="primary" disabled={busy || !serviceUrl}>
            {busy
              ? "Please wait…"
              : mode === "login"
                ? "Log in"
                : mode === "register"
                  ? "Create account"
                  : mode === "bootstrap"
                    ? "Create owner account"
                    : "Reset password"}
          </button>
          {!serviceUrl && (
            <p className="form-error">
              Service configuration is missing from this build.
            </p>
          )}
        </form>
        <div className="auth-links">
          <button disabled={busy} onClick={() => changeMode(mode === "login" ? "register" : "login")}>
            {mode === "login"
              ? "Create account"
              : "Back to log in"}
          </button>
          {mode === "login" && (
            <>
              <button disabled={busy} onClick={() => changeMode("reset")}>Forgot password?</button>
              <button disabled={busy} className="owner-link" onClick={() => changeMode("bootstrap")}>
                Owner setup
              </button>
            </>
          )}
        </div>
      </section>
    </div>
  );
}
function IncomingDialog({ children }: { children: ReactNode }) {
  const dialog = useRef<HTMLDialogElement>(null);
  useEffect(() => {
    const node = dialog.current!;
    const previous = document.activeElement;
    node.showModal();
    return () => {
      node.close();
      if (previous instanceof HTMLElement && previous.isConnected) previous.focus();
    };
  }, []);
  return <dialog ref={dialog} className="modal incoming-dialog" aria-label="Incoming call"
    onCancel={event => event.preventDefault()}>{children}</dialog>;
}
function VideoPane({
  stream,
  muted = false,
  className = "",
}: {
  stream?: MediaStream;
  muted?: boolean;
  className?: string;
}) {
  const ref = useRef<HTMLVideoElement>(null);
  useEffect(() => {
    if (ref.current && stream) {
      ref.current.srcObject = stream;
      void ref.current.play().catch(() => {});
    }
  }, [
    stream,
    stream
      ?.getTracks()
      .map((t) => t.id)
      .join(","),
  ]);
  return (
    <video ref={ref} autoPlay playsInline muted={muted} className={className} />
  );
}
const compactCallQuery = window.matchMedia("(max-width: 1079px), (max-height: 699px)");

function QualityIndicator({ controller, status }: { controller: CallMedia; status: string }) {
  const [sample, setSample] = useState<CallQuality>();
  useEffect(() => {
    let disposed = false, timer: ReturnType<typeof setTimeout>;
    const measure = async () => {
      const next = await controller.connectionQuality().catch(() => undefined);
      if (disposed) return;
      setSample(next);
      timer = setTimeout(measure, 4000);
    };
    void measure();
    return () => { disposed = true; clearTimeout(timer); };
  }, [controller, status]);
  const route = (sample?.relay ?? status.includes("fallback")) ? "relay server" : "other caller";
  return (
    <span className="ping" data-quality={sample?.rating}
      title={"Round-trip time to the " + route + ". Quality includes reported audio packet loss."}>
      <Signal size={14} aria-hidden="true" />
      {sample ? sample.rating + " · " + (sample.relay ? "Relay " : "") + sample.ping + " ms" : "Ping unavailable"}
    </span>
  );
}

function CallView({
  call,
  aboveDialog,
  me,
  name,
  onChange,
  onError,
  onEnd,
  onAccept,
}: {
  call: Call;
  aboveDialog: boolean;
  me: string;
  name: string;
  onChange: () => void;
  onError: (s: string) => void;
  onEnd: (id: string, reason?: string, action?: string) => void;
  onAccept: (call: Call) => Promise<void>;
}) {
  const controller = useRef<CallMedia | null>(null);
  const ended = useRef(false), heartbeat = useRef<ReturnType<typeof setTimeout> | undefined>(undefined);
  const request = useRef(bindSessionApi()).current;
  const owner = useRef(sessionRevision()).current;
  const overlay = useGameOverlay(call.status === "active", onError);
  const shareAction = useRef(0);
  const [shareFailure, setShareFailure] = useState<{ changing: boolean; detail: string }>();
  const acceptingRef = useRef(false);
  function end(action = "call_end", reason = "Call ended") {
    if (ended.current) return;
    ended.current = true;
    clearTimeout(heartbeat.current);
    controller.current?.stop();
    if (isSessionCurrent(owner)) onEnd(call.id, reason, action);
  }
  const [media, setMedia] = useState<MediaState | null>(null),
    [accepting, setAccepting] = useState(false),
    [quality, setQuality] = useState("Auto"),
    [fps, setFps] = useState(30),
    [devices, setDevices] = useState<MediaDeviceInfo[]>([]),
    [compact, setCompact] = useState(compactCallQuery.matches);
  useEffect(() => {
    const resize = () => setCompact(compactCallQuery.matches);
    compactCallQuery.addEventListener("change", resize);
    return () => compactCallQuery.removeEventListener("change", resize);
  }, []);
  useEffect(() => {
    const expire = () => {
      ended.current = true;
      clearTimeout(heartbeat.current);
      controller.current?.stop();
    };
    window.addEventListener("brotalk-session-expired", expire);
    return () => window.removeEventListener("brotalk-session-expired", expire);
  }, []);
  useEffect(() => {
    if (call.status !== "active") return;
    const c = new CallMedia(call, me, setMedia, undefined, (reason) => end("call_end", reason));
    controller.current = c;
    void c.start();
    let disposed = false;
    const beat = async () => {
      if (disposed || ended.current) return;
      try {
        const updated = await request<Call>("call_heartbeat", { id: call.id });
        if (disposed || ended.current) return;
        await c.update(updated);
        if (updated.status !== "active") { end(); return; }
      } catch {}
      if (!disposed && !ended.current) heartbeat.current = setTimeout(() => void beat(), 20000);
    };
    heartbeat.current = setTimeout(() => void beat(), 20000);
    return () => {
      disposed = true;
      clearTimeout(heartbeat.current);
      c.stop();
      controller.current = null;
    };
  }, [call.id, call.status, me]);
  useEffect(() => {
    if (call.status !== "active") return;
    // Browser labels and IDs can be withheld until capture permission succeeds.
    let version = 0;
    const refreshDevices = () => {
      const request = ++version;
      void navigator.mediaDevices.enumerateDevices().then((items) => {
        if (request === version) setDevices(items.filter((item) => !!item.deviceId));
      }).catch(() => {});
    };
    refreshDevices();
    navigator.mediaDevices.addEventListener("devicechange", refreshDevices);
    return () => {
      version++;
      navigator.mediaDevices.removeEventListener("devicechange", refreshDevices);
    };
  }, [call.id, call.status, media?.microphone.available, media?.camera]);
  useEffect(() => {
    if (!ended.current) void controller.current?.update(call);
  }, [call]);
  useEffect(() => {
    if (call.status !== "ringing") return;
    const remaining = Date.parse(call.created_at) + 45100 - Date.now();
    const timeout = setTimeout(onChange, Math.max(0, Math.min(45100, remaining)));
    return () => clearTimeout(timeout);
  }, [call.id, call.status]);
  const execute = (fn: () => Promise<unknown>) =>
    void fn().catch((e) => {
      if (ended.current) return;
      // Keep a failed device change visible in the app's error banner.
      document.querySelector<HTMLElement>("#call-options:popover-open")?.hidePopover();
      onError(e.message);
    });
  function shareScreen(changing: boolean) {
    const current = controller.current;
    if (!current) return;
    const action = ++shareAction.current;
    setShareFailure(undefined);
    const operation = changing ? current.changeScreen(quality, fps) : current.share(quality, fps);
    void operation.catch((error) => {
      if (ended.current || current !== controller.current || action !== shareAction.current) return;
      setShareFailure({ changing, detail: error instanceof Error ? error.message : "" });
    });
  }
  useEffect(() => {
    if (!shareFailure) return;
    const timeout = setTimeout(() => setShareFailure(undefined), 10000);
    return () => clearTimeout(timeout);
  }, [shareFailure]);
  useEffect(() => {
    if (!overlay.enabled) return;
    const shortcut = (event: KeyboardEvent) => {
      // The overlay has no text fields, so keep the common call controls close at hand.
      // Modifier combinations are left to the operating system and other apps.
      if (event.defaultPrevented || event.altKey || event.ctrlKey || event.metaKey) return;
      const key = event.key.toLowerCase();
      if (key === "m" && controller.current) {
        event.preventDefault();
        execute(() => controller.current!.toggleMute());
      } else if (key === "v" && controller.current) {
        event.preventDefault();
        execute(() => controller.current!.enableCamera(!media?.camera));
      } else if (key === "s" && controller.current && (media?.sharing || media?.canShare)) {
        event.preventDefault();
        shareScreen(false);
      }
    };
    window.addEventListener("keydown", shortcut);
    return () => window.removeEventListener("keydown", shortcut);
  }, [overlay.enabled, media?.camera, media?.sharing, media?.canShare, quality, fps]);
  if (call.status === "ringing") {
    const panel = (
      <div className="call-panel ringing">
        <Avatar name={name} />
        <h2>{name}</h2>
        <p>
          {call.callee === me
            ? `Incoming ${call.kind} call`
            : `${call.kind === "video" ? "Video" : "Voice"} call · Waiting for an answer`}
        </p>
        <div className="call-buttons">
          {call.callee === me && (
            <button
              className="primary"
              disabled={accepting}
              onClick={() =>
                execute(async () => {
                  if (acceptingRef.current) return;
                  acceptingRef.current = true;
                  setAccepting(true);
                  try { await onAccept(call); if (!ended.current) onChange(); }
                  finally { acceptingRef.current = false; if (!ended.current) setAccepting(false); }
                })
              }
            >
              <Phone size={20} /> Accept
            </button>
          )}
          <button
            className="destructive"
            onClick={() => end(call.callee === me ? "call_decline" : "call_end")}
          >
            <PhoneOff size={20} />
            {call.callee === me ? "Decline" : "Cancel"}
          </button>
        </div>
      </div>
    );
    return aboveDialog && call.callee === me ? <IncomingDialog>{panel}</IncomingDialog> : panel;
  }
  const suppression = media?.noiseSuppression;
  // A failed picker keeps the previous screen live. A failed handoff can
  // stop both captures. Read the latest media state after the operation.
  const shareAlert = shareFailure?.changing
    ? media?.sharing ? "Change failed. Still sharing the previous screen." : "Change failed. Screen sharing stopped."
    : "Screen sharing failed. Try again.";
  const filterStatus = !suppression || suppression.status === "starting" ? "Starting…"
    : !suppression.enabled ? "Off" : suppression.status === "ai" ? "On" : "Basic";
  return (
    <div className={overlay.enabled ? "call-panel game-overlay" : "call-panel"}>
      <div className="call-status">
        {overlay.enabled && (
          <strong className="overlay-peer" title={"Drag to move • " + name}
            onMouseDown={(event) => { if (event.button === 0) dragOverlay(); }}>{name}</strong>
        )}
        <span className={`status-dot ${media?.status.startsWith("Connected") ? "" : "pending"}`} />
        {(!overlay.enabled || !media?.status.startsWith("Connected")) &&
          <span className="call-connection">{media?.status || "Starting call…"}</span>}
        {media?.status.startsWith("Connected") && controller.current &&
          <QualityIndicator key={media.status} controller={controller.current} status={media.status} />}
        <span className="microphone-status" role="status">
          {media?.microphone.pending
            ? (media.microphone.desiredMuted ? "Muting…" : "Unmuting…")
            : media?.muted ? "Muted" : media?.microphone.available ? "Microphone on" : "Starting microphone…"}
        </span>
        {!overlay.enabled && <span className="call-peer">{name}</span>}
        {isTauri() && !overlay.enabled &&
          <IconButton title="Game overlay" onClick={() => overlay.setEnabled(true)}><Gamepad2 size={17} /></IconButton>}
      </div>
      <div
        className={`video-stage ${media?.receivingScreen ? "has-screen" : ""}`}
      >
        <VideoPane stream={media?.remote} className={media?.receivingScreen && !media.remote.getVideoTracks().length
          ? "remote-video audio-only" : "remote-video"} />
        {!media?.remote.getVideoTracks().length && (
          <div className="voice-avatar">
            <Avatar name={name} />
            <strong>{name}</strong>
          </div>
        )}
        {media?.receivingScreen && (
          <VideoPane stream={media.screen} muted className="screen-video" />
        )}
        {media?.camera && (
          <VideoPane stream={media.local} muted className="local-video" />
        )}
      </div>
      <div
        id="call-options"
        className="call-options"
        popover={compact ? "auto" : undefined}
        role="group"
        aria-label="Call options"
        onToggle={(event) => {
          const panel = event.currentTarget;
          if (panel.matches(":popover-open")) panel.querySelector("select")?.focus();
        }}
      >
        {compact && (
          <header>
            <h3>Call options</h3>
            <button className="icon-button" aria-label="Close call options" popoverTarget="call-options" popoverTargetAction="hide">
              <X />
            </button>
          </header>
        )}
        {(["audioinput", "videoinput"] as const).map((kind) => {
          const label = kind === "audioinput" ? "Microphone" : "Camera";
          const active = kind === "audioinput" ? media?.microphoneDevice
            : media?.local.getVideoTracks()[0]?.getSettings().deviceId;
          const inputs = devices.filter((device) => device.kind === kind);
          const current = inputs.find((item) => item.deviceId === active);
          return (
            <label key={kind}>
              {label}
              <select
                aria-label={label}
                title={current?.label || label}
                {...(kind === "audioinput" ? { value: current?.deviceId || "" } : { defaultValue: "" })}
                onChange={(e) => execute(() => controller.current!.switchDevice(kind, e.target.value))}
              >
                <option value="" disabled>{kind === "audioinput" ? "System default" : current?.label || "System default"}</option>
                {inputs.map((device, i) => (
                  <option key={device.deviceId} value={device.deviceId}>
                    {device.label || `${label} ${i + 1}`}
                  </option>
                ))}
              </select>
            </label>
          );
        })}
        <label>
          Screen quality
          <select aria-label="Screen quality" value={quality} onChange={(e) => setQuality(e.target.value)}>
            {["Auto", "720p", "1080p", "Source"].map((q) => (
              <option key={q}>{q}</option>
            ))}
          </select>
        </label>
        <label>
          Frame rate
          <select aria-label="Screen frame rate" value={fps} onChange={(e) => setFps(Number(e.target.value))}>
            <option value={30}>30 FPS</option>
            <option value={60}>60 FPS</option>
          </select>
        </label>
        <span className="sharing-help">Quality and frame rate apply when you start or change screens. Audio depends on the source you choose.</span>
      </div>
      <div className="call-buttons">
        {overlay.enabled && (
          <IconButton title="Restore BroTalk (Escape)" onClick={() => overlay.setEnabled(false)}><Maximize2 size={18} /></IconButton>
        )}
        <button
          type="button"
          className="noise-suppression-toggle"
          role="switch"
          aria-label="AI noise suppression"
          aria-describedby="filter-status"
          aria-checked={suppression?.enabled !== false}
          data-noise-suppression={suppression?.status || "starting"}
          disabled={!suppression || suppression.status === "starting"}
          onClick={() => { if (controller.current) execute(() => controller.current!.setNoiseSuppression(!suppression?.enabled)); }}
        >
          <AudioLines aria-hidden="true" /> AI noise suppression
          <span id="filter-status">{filterStatus}</span>
        </button>
        <IconButton
          pressed={!!media?.muted}
          title={media?.microphone.pending
            ? (media.microphone.desiredMuted ? "Muting…" : "Unmuting…")
            : media?.muted ? "Unmute" : "Mute"}
          onClick={() => { if (controller.current) execute(() => controller.current!.toggleMute()); }}
        >
          {media?.muted ? <MicOff /> : <Mic />}
        </IconButton>
        <IconButton
          pressed={!!media?.camera}
          title={media?.camera ? "Turn camera off" : "Turn camera on"}
          onClick={() =>
            execute(() => controller.current!.enableCamera(!media?.camera))
          }
        >
          {media?.camera ? <Video /> : <VideoOff />}
        </IconButton>
        <IconButton
          pressed={!!media?.sharing}
          disabled={!media?.sharing && !media?.canShare}
          title={media?.sharing ? "Stop sharing" : "Share screen"}
          onClick={() => shareScreen(false)}
        >
          {media?.sharing ? <ScreenShareOff /> : <MonitorUp />}
        </IconButton>
        {overlay.enabled && media?.sharing && (
          <IconButton title="Change screen" disabled={!media.canShare}
            onClick={() => shareScreen(true)}>
            <ArrowRightLeft />
          </IconButton>
        )}
        {compact && !overlay.enabled && (
          <button className="icon-button options-trigger" title="Call options" aria-label="Call options" popoverTarget="call-options">
            <SlidersHorizontal />
          </button>
        )}
        <IconButton
          title="End call"
          danger
          onClick={() => end()}
        >
          <PhoneOff />
        </IconButton>
      </div>
      {suppression?.error && <p className="call-error" role="status">{suppression.error}</p>}
      {media?.microphone.error && <p className="call-error" role="alert">{media.microphone.error}</p>}
      {shareFailure && !overlay.enabled && (
        <p className="call-error" role="alert">{shareAlert} {shareFailure.detail}</p>
      )}
      {media?.sharing && !overlay.enabled && (
        <div className="sharing-label">
          <span>Sharing your screen</span>
          <button type="button" className="secondary" disabled={!media.canShare}
            onClick={() => shareScreen(true)}>
            <ArrowRightLeft aria-hidden="true" /> Change screen
          </button>
        </div>
      )}
      {overlay.enabled && shareFailure && (
        <div className="overlay-hint" role="alert" title={shareFailure.detail}
          onMouseDown={(event) => { if (event.button === 0) dragOverlay(); }}>
          {shareAlert}
        </div>
      )}
      {overlay.enabled && !shareFailure && (
        <div className="overlay-hint" role="status" aria-live="polite"
          onMouseDown={(event) => { if (event.button === 0) dragOverlay(); }}>
          {media?.microphone.error ? "Microphone error" : media?.sharing ? "Sharing screen" : media?.camera ? "Camera on" : "Call active"}
          <span aria-hidden="true"> · Drag to move · M mute · V camera · S share · Esc exit</span>
          <span className="sr-only">Drag the overlay to move it. Use M to mute, V to toggle the camera, S to share your screen, or Escape to restore BroTalk.</span>
        </div>
      )}
    </div>
  );
}
export default function App() {
  const [quitting, setQuitting] = useState(false);
  const [ready, setReady] = useState(false),
    [signedIn, setSignedIn] = useState(false),
    [snapshot, setSnapshot] = useState<Snapshot | null>(null),
    [selected, updateSelected] = useState<string | null>(null),
    [messages, setMessages] = useState<Message[]>([]),
    [replyId, setReplyId] = useState<string>(),
    [messageAction, setMessageAction] = useState<MessageAction>(),
    [reacting, setReacting] = useState<Set<string>>(new Set()),
    [text, setText] = useState(""),
    [error, setError] = useState(""),
    [modal, updateModal] = useState(""),
    [dialogError, setDialogError] = useState(""),
    [friendQuery, setFriendQuery] = useState(""),
    [tab, setTab] = useState("all"),
    [search, setSearch] = useState(""),
    [lookup, setLookup] = useState<Profile | null>(null),
    [ownerUsers, setOwnerUsers] = useState<Profile[]>([]),
    [invites, setInvites] = useState<{ id: string; used: boolean; revoked: boolean; expires_at: string }[]>([]),
    [generated, setGenerated] = useState(""),
    [pendingCall, setPendingCall] = useState<Call | null>(null),
    [callEnded, setCallEnded] = useState(""),
    [more, setMore] = useState(true),
    [connection, setConnection] = useState("Connecting");
  const bottom = useRef<HTMLDivElement>(null), list = useRef<HTMLDivElement>(null),
    composer = useRef<HTMLInputElement>(null),
    selectedRef = useRef(selected), snapshotRef = useRef(snapshot), modalRef = useRef(modal),
    lastTyping = useRef(0), fetching = useRef<number | null>(null),
    lastCalls = useRef(new Set<string>()), endedCalls = useRef(new Set<string>()),
    messageAlerts = useRef(new MessageAlerts()), refreshQueued = useRef(false),
    starting = useRef<{ id: string; response: Promise<Call> } | null>(null), closing = useRef(false),
    pendingCallRef = useRef<Call | null>(null),
    ownedCalls = useRef(new OwnedCalls()), recoveredSession = useRef<number | undefined>(undefined),
    acceptingCalls = useRef(new Map<string, { id: string; response: Promise<Call> }>()),
    conversations = useRef(new Conversations()), selectionRevision = useRef(0), dialogRevision = useRef(0),
    lookupRevision = useRef(0), followBottom = useRef(true), loadingHistory = useRef(false),
    catchUp = useRef<() => void>(() => {}), readVisible = useRef<() => void>(() => {}),
    readThrough = useRef(new Map<string, string>());
  selectedRef.current = selected;
  snapshotRef.current = snapshot;
  modalRef.current = modal;
  const me = snapshot?.me, peer = snapshot?.people.find((person) => person.id === selected),
    call = (snapshot ? activeCall(snapshot.calls.filter((item) => !endedCalls.current.has(item.id) && ownedCalls.current.visible(snapshot.me.id, item))) : undefined) ||
      (pendingCall && !endedCalls.current.has(pendingCall.id) ? pendingCall : undefined);
  const replyingTo = replyId ? messages.find((m) => m.id === replyId) : undefined;
  const updates = useUpdates(signedIn && !!me, !!call);
  const quit = useCallback(async () => {
    const actor = currentSession()?.user.id;
    const id = actor && ownedCalls.current.current(actor);
    const pending = starting.current;
    closing.current = true;
    const accepting = [...acceptingCalls.current.values()];
    if (id) endedCalls.current.add(id);
    for (const answer of accepting) endedCalls.current.add(answer.id);
    // Stop capture synchronously, before waiting for any network response.
    flushSync(() => setQuitting(true));
    if (actor && id) {
      if (pending?.id === id) {
        // Cancel immediately. Keep the marker until Start settles and retry
        // after a late commit, including against older servers.
        const request = bindSessionApi();
        await Promise.allSettled([endCallRemotely(id, "call_end", request), pending.response]);
        await cleanupCall(actor, id, "call_end", request);
      } else await cleanupCall(actor, id);
    }
    // A pending answer only owns the call when the server confirms it.
    await Promise.allSettled(accepting.map(answer => answer.response));
  }, []);
  const background = useBackground(signedIn,
    !!call && (call.status === "active" || call.caller === me?.id), quit);
  useEffect(() => {
    if (!call || call.status !== "ringing" || call.callee !== me?.id) return;
    const id = call.id;
    // A failed refresh must not leave an expired incoming call covering a
    // dialog. Only dismiss the local invitation; an answer may be in flight.
    const timer = setTimeout(() => {
      const snapshot = snapshotRef.current;
      if (!snapshot?.calls.some(item => item.id === id && item.status === "ringing")) return;
      const next = { ...snapshot, calls: snapshot.calls.filter(item => item.id !== id) };
      snapshotRef.current = next;
      setSnapshot(next);
    }, Math.max(0, Math.min(45_000, Date.parse(call.created_at) + 45_000 - Date.now())));
    return () => clearTimeout(timer);
  }, [call?.id, call?.status, call?.callee, call?.created_at, me?.id]);
  function setModal(value: string) {
    dialogRevision.current++;
    lookupRevision.current++;
    modalRef.current = value;
    updateModal(value);
    if (value !== "message") setMessageAction(undefined);
    setDialogError("");
    setFriendQuery("");
    setLookup(null);
    setGenerated("");
    if (value !== "owner") { setOwnerUsers([]); setInvites([]); }
  }
  function display(account: string, peer: string) {
    if (currentSession()?.user.id !== account || selectedRef.current !== peer) return;
    const conversation = conversations.current.get(account, peer);
    setMessages(conversations.current.visible(account, peer));
    setReplyId(conversation.replyId);
    setText(conversation.draft);
    setMore(conversation.more);
  }
  function setSelected(value: string | null) {
    selectionRevision.current++;
    selectedRef.current = value;
    updateSelected(value);
    followBottom.current = true;
    const account = currentSession()?.user.id;
    if (value && account) display(account, value);
    else { setMessages([]); setReplyId(undefined); setText(""); setMore(true); }
  }
  function resetAccount() {
    selectionRevision.current++;
    fetching.current = null;
    refreshQueued.current = false;
    messageAlerts.current = new MessageAlerts();
    starting.current = null;
    conversations.current.clear();
    setReacting(new Set());
    ownedCalls.current.reset();
    acceptingCalls.current.clear();
    endedCalls.current.clear();
    lastCalls.current.clear();
    readThrough.current.clear();
    setSignedIn(false);
    setSnapshot(null);
    snapshotRef.current = null;
    setSelected(null);
    setModal("");
    setSearch("");
    setError("");
    setTab("all");
    setConnection("Connecting");
    setCallEnded("");
    pendingCallRef.current = null;
    setPendingCall(null);
    lastTyping.current = 0;
  }
  async function refresh() {
    const owner = sessionRevision();
    if (!currentSession()) return;
    if (fetching.current === owner) { refreshQueued.current = true; return; }
    fetching.current = owner;
    try {
      const data = await api<Snapshot>("snapshot", { alerts: true }, { timeoutMs: 5000 });
      if (!isSessionCurrent(owner)) return;
      const previous = snapshotRef.current;
      const previousCalls = previous?.calls || [];
      const previouslyLive = activeCall(previousCalls) || pendingCallRef.current;
      data.calls = reconcileCalls(previousCalls, data.calls);
      for (const item of data.calls) {
        if (item.status !== "ringing" && item.status !== "active") {
          ownedCalls.current.confirmed(data.me.id, item.id);
          endedCalls.current.add(item.id);
          if (previouslyLive?.id === item.id) setCallEnded("Call ended");
        }
      }
      if (pendingCallRef.current && data.calls.some((item) => item.id === pendingCallRef.current?.id)) {
        pendingCallRef.current = null;
        setPendingCall(null);
      }
      data.calls = data.calls.filter((item) => !endedCalls.current.has(item.id) &&
        (item.callee !== data.me.id || item.status !== "ringing" || Date.parse(item.created_at) + 45_000 > Date.now()));
      snapshotRef.current = data;
      setSnapshot(data);
      setConnection("Connected");
      for (const peer of messageAlerts.current.update(previous, data)) messageAlert(peer, owner);
      const c = activeCall(data.calls.filter((item) => ownedCalls.current.visible(data.me.id, item)));
      if (c) setCallEnded("");
      if (c?.callee === data.me.id && c.status === "ringing") alertIncoming(data, c, owner);
    } catch (e) {
      if (isSessionCurrent(owner)) { setConnection("Reconnecting"); setError((e as Error).message); }
    } finally {
      if (fetching.current === owner) {
        fetching.current = null;
        if (refreshQueued.current && isSessionCurrent(owner)) {
          refreshQueued.current = false;
          void refresh();
        }
      }
    }
  }
  function messageAlert(peer: string, owner: number) {
    void notify("New message", "A friend sent you a message.", owner, { peer });
  }
  function alertIncoming(data: Snapshot, call: Call, owner: number) {
    if (!isTauri() || lastCalls.current.has(call.id) ||
        (document.hasFocus() && !document.hidden && !modalRef.current)) return;
    lastCalls.current.add(call.id);
    void notify("Incoming call", `${data.people.find(p => p.id === call.caller)?.username || "A friend"} is calling.`, owner, { call: call.id });
  }
  async function notify(title: string, body: string, owner: number, target: { peer?: string; call?: string }) {
    const viewingChat = () => document.hasFocus() && document.visibilityState === "visible" &&
      !document.querySelector(".game-overlay") && !(target.call && modalRef.current);
    if (!isTauri() || viewingChat()) return;
    try {
      const n = await import("@tauri-apps/plugin-notification");
      if (await n.isPermissionGranted() && isSessionCurrent(owner) && !viewingChat()) {
        if (target.call && !snapshotRef.current?.calls.some(c => c.id === target.call && c.status === "ringing")) return;
        n.sendNotification({ title, body, extra: { ...target, session: alertSession.current } });
      }
    } catch { console.warn("BroTalk: desktop notification unavailable"); }
  }
  const alertSession = useRef("");
  useEffect(() => {
    if (!signedIn || !isTauri()) return;
    const session = alertSession.current = crypto.randomUUID();
    const listener = import("@tauri-apps/plugin-notification").then(n => n.onAction(({ notification }) => {
      const target = notification?.extra;
      if (alertSession.current !== session || target?.session !== session) return;
      if (typeof target.peer === "string" && snapshotRef.current?.people.some(p => p.id === target.peer)) {
        setSelected(target.peer);
      }
      window.dispatchEvent(new Event("brotalk-restore"));
      void invoke("restore_window").catch(() => console.warn("BroTalk: could not restore window"));
    })).catch(() => undefined);
    return () => {
      alertSession.current = "";
      void listener.then(handle => handle?.unregister()).catch(() => {});
    };
  }, [signedIn]);
  useEffect(() => {
    let active = true;
    void restoreSession().then((session) => { if (active) { setSignedIn(!!session); setReady(true); } });
    return () => { active = false; };
  }, []);
  useEffect(() => {
    window.addEventListener("brotalk-session-expired", resetAccount);
    return () => window.removeEventListener("brotalk-session-expired", resetAccount);
  }, []);
  useEffect(() => {
    if (dialogError) document.querySelector<HTMLElement>("dialog .form-error")?.scrollIntoView({ block: "nearest" });
  }, [dialogError]);
  useEffect(() => {
    if (!signedIn) return;
    const owner = sessionRevision(), request = bindSessionApi();
    const actor = currentSession()?.user.id;
    if (actor && recoveredSession.current !== owner) {
      recoveredSession.current = owner;
      for (const interrupted of ownedCalls.current.recovery(actor)) endCall(interrupted.callId, "Previous call ended");
    }
    let stopped = false, subscribed = false;
    let timer: ReturnType<typeof setTimeout> | undefined, scheduled: ReturnType<typeof setTimeout> | undefined;
    const poll = async () => {
      await refresh();
      if (!stopped && isSessionCurrent(owner)) timer = setTimeout(() => void poll(),
        snapshotDelay(document.hidden, snapshotRef.current?.calls ?? [], subscribed));
    };
    void poll();
    void request("presence").catch(() => {});
    const presence = setInterval(() => void request("presence").catch(() => {}), 60000);
    const channel = supabase?.channel(`updates-${currentSession()?.user.id}`)
      .on("postgres_changes", { event: "*", schema: "public" }, (payload) => {
        if (!isSessionCurrent(owner)) return;
        if (payload.table === "messages") {
          catchUp.current();
          if (payload.eventType === "INSERT" && messageAlerts.current.insert(payload.new)) {
            messageAlert(payload.new.sender, owner);
          }
        }
        clearTimeout(scheduled);
        scheduled = setTimeout(() => void refresh(), 200);
      }).subscribe(status => {
        if (stopped || !isSessionCurrent(owner)) return;
        subscribed = status === "SUBSCRIBED";
        if (subscribed) void refresh();
      });
    const focus = () => { void refresh(); catchUp.current(); readVisible.current(); };
    const blur = () => {
      const data = snapshotRef.current;
      const ringing = data?.calls.find(c => c.callee === data.me.id && c.status === "ringing");
      if (data && ringing && isSessionCurrent(owner)) alertIncoming(data, ringing, owner);
    };
    window.addEventListener("blur", blur);
    window.addEventListener("focus", focus);
    window.addEventListener("online", focus);
    document.addEventListener("visibilitychange", focus);
    return () => {
      stopped = true;
      clearTimeout(timer); clearTimeout(scheduled); clearInterval(presence);
      if (channel) void supabase?.removeChannel(channel);
      window.removeEventListener("focus", focus); window.removeEventListener("online", focus);
      window.removeEventListener("blur", blur);
      document.removeEventListener("visibilitychange", focus);
    };
  }, [signedIn]);
  useEffect(() => {
    const account = currentSession()?.user.id, owner = sessionRevision(), peer = selected;
    if (!signedIn || !account || !peer) return;
    const request = bindSessionApi(), abort = new AbortController();
    let stopped = false, running = false, rerun = false, failures = 0;
    let timer: ReturnType<typeof setTimeout> | undefined;
    const pump = async () => {
      if (stopped || document.hidden) return;
      if (running) { rerun = true; return; }
      running = true;
      clearTimeout(timer);
      let delay = 2000;
      try {
        const conversation = conversations.current.get(account, peer);
        const initial = conversation.syncRevision === undefined;
        const data = await request<Message[]>("message_sync", { peer,
          after_revision: conversation.syncRevision,
        }, { timeoutMs: 5000, signal: abort.signal });
        if (stopped || !isSessionCurrent(owner)) return;
        conversations.current.confirmed(account, peer, data, initial);
        if (initial || data.length) display(account, peer);
        failures = 0;
        if (!initial && data.length === 50) delay = 250;
      } catch (e) {
        if (!stopped && isSessionCurrent(owner)) {
          delay = Math.min(10000, 1000 * 2 ** Math.min(failures++, 4));
          setError((e as Error).message);
        }
      } finally {
        running = false;
        if (!stopped && !document.hidden && isSessionCurrent(owner)) {
          if (rerun) { delay = 250; rerun = false; }
          timer = setTimeout(() => void pump(), delay);
        }
      }
    };
    catchUp.current = () => void pump();
    display(account, peer);
    void pump();
    return () => { stopped = true; abort.abort(); clearTimeout(timer); catchUp.current = () => {}; };
  }, [selected, signedIn]);
  useLayoutEffect(() => {
    const container = list.current;
    if (!container) return;
    const follow = () => {
      if (!container.clientHeight) return;
      if (followBottom.current) container.scrollTop = container.scrollHeight;
      readVisible.current();
    };
    // Follow call transitions before a layout-induced scroll event can clear the user's intent.
    follow();
    // Call panels and their status rows change the available conversation height.
    const resize = new ResizeObserver(follow);
    resize.observe(container);
    return () => resize.disconnect();
  }, [selected, messages, call?.id, call?.status, callEnded]);
  useEffect(() => {
    const owner = sessionRevision(), account = currentSession()?.user.id, peer = selected;
    if (!account || !peer) return;
    let stopped = false, running = false;
    const mark = async () => {
      const container = list.current;
      if (stopped || running || !container || modalRef.current || !document.hasFocus() || document.visibilityState !== "visible") return;
      const viewport = container.getBoundingClientRect();
      const incoming = messages.filter((message) => message.sender === peer && !message.pending && !message.failed && !message.deleted_at);
      const last = incoming.filter((message) => {
        const element = container.querySelector<HTMLElement>(`[data-message-id="${message.id}"]`);
        if (!element) return false;
        const rect = element.getBoundingClientRect();
        return rect.bottom > Math.max(viewport.top, 0) && rect.top < Math.min(viewport.bottom, window.innerHeight) && rect.width > 0;
      }).at(-1);
      const key = `${account}:${peer}`;
      if (!last || readThrough.current.get(key) === last.id) return;
      running = true;
      try {
        await api("read", { peer, message_id: last.id }, { timeoutMs: 5000 });
        if (!stopped && isSessionCurrent(owner)) { readThrough.current.set(key, last.id); void refresh(); }
      } catch {} finally { running = false; }
    };
    readVisible.current = () => void mark();
    const frame = requestAnimationFrame(() => void mark());
    return () => { stopped = true; cancelAnimationFrame(frame); readVisible.current = () => {}; };
  }, [messages, selected, modal, signedIn]);
  const execute = (fn: () => Promise<unknown>) => {
    const owner = sessionRevision(), dialog = modalRef.current, generation = dialogRevision.current;
    if (dialog) setDialogError("");
    void fn().then(() => { if (isSessionCurrent(owner)) void refresh(); }).catch((e) => {
      if (!isSessionCurrent(owner)) return;
      if (dialog) { if (dialogRevision.current === generation) setDialogError(e.message); }
      else setError(e.message);
    });
  };
  async function cleanupCall(actor: string, id: string, action = "call_end", request = bindSessionApi()) {
    if (await endCallRemotely(id, action, request)) {
      if (starting.current?.id !== id) ownedCalls.current.confirmed(actor, id);
    } else console.warn("BroTalk: call cleanup unconfirmed");
  }
  function logOut() {
    const actor = currentSession()?.user.id;
    const callIds = actor ? ownedCalls.current.identities(actor).map((item) => item.callId) : [];
    void logout(actor ? { actor, callIds, onEnded: (id) => ownedCalls.current.confirmed(actor, id) } : undefined).catch(() => {});
  }
  function endCall(id: string, reason = "Call ended", action = "call_end") {
    const actor = currentSession()?.user.id;
    endedCalls.current.add(id);
    if (actor) ownedCalls.current.release(actor, id);
    if (pendingCallRef.current?.id === id) { pendingCallRef.current = null; setPendingCall(null); }
    setCallEnded(reason);
    setSnapshot((value) => value && ({ ...value, calls: value.calls.filter((item) => item.id !== id) }));
    if (snapshotRef.current) snapshotRef.current = { ...snapshotRef.current, calls: snapshotRef.current.calls.filter((item) => item.id !== id) };
    if (actor) void cleanupCall(actor, id, action);
  }
  async function acceptCall(call: Call) {
    const actor = currentSession()?.user.id, owner = sessionRevision(), request = bindSessionApi();
    if (!actor || call.callee !== actor || endedCalls.current.has(call.id)) return;
    const key = `${owner}:${call.id}`;
    if (acceptingCalls.current.has(key)) return;
    let confirmed = false;
    try {
      const response = acceptOwnedCall(actor, call.id, request, (user, id) => {
        confirmed = true;
        ownedCalls.current.claim(user, id);
      }, () => endedCalls.current.has(call.id), (user, id) => cleanupCall(user, id, "call_end", request));
      acceptingCalls.current.set(key, { id: call.id, response });
      const saved = await response;
      if (!isSessionCurrent(owner)) return;
      if (endedCalls.current.has(call.id)) return;
      const value = snapshotRef.current;
      if (value) {
        const updated = { ...value, calls: [...value.calls.filter((item) => item.id !== saved.id), newerCall(value.calls.find((item) => item.id === saved.id), saved)] };
        snapshotRef.current = updated;
        setSnapshot(updated);
      }
    } catch (error) {
      if (isSessionCurrent(owner)) {
        if (confirmed) {
          // Storage failure happened only after this request won acceptance.
          endedCalls.current.add(call.id);
          void cleanupCall(actor, call.id, "call_end", request);
        }
        void refresh();
      }
      throw error;
    } finally { acceptingCalls.current.delete(key); }
  }
  async function startCall(peer: string, kind: "voice" | "video") {
    const account = currentSession()?.user.id, owner = sessionRevision(), request = bindSessionApi();
    if (!account || pendingCallRef.current || activeCall(snapshotRef.current?.calls || [])) return;
    const id = crypto.randomUUID(), now = new Date().toISOString();
    ownedCalls.current.claim(account, id);
    const pending: Call = { id, caller: account, callee: peer, kind, status: "ringing", transport: "direct", created_at: now, updated_at: now };
    pendingCallRef.current = pending;
    setPendingCall(pending);
    setCallEnded("");
    try {
      const response = request<Call>("call_start", { id, peer, kind }, { timeoutMs: 10000 });
      starting.current = { id, response };
      const saved = await response.finally(() => {
        if (starting.current?.id === id) starting.current = null;
      });
      if (!isSessionCurrent(owner)) return;
      if (endedCalls.current.has(id)) {
        if (!closing.current) void cleanupCall(account, id, "call_end", request);
        return;
      }
      pendingCallRef.current = null;
      setPendingCall(null);
      const value = snapshotRef.current;
      if (value) {
        const updated = { ...value, calls: [...value.calls.filter((item) => item.id !== saved.id), newerCall(value.calls.find((item) => item.id === saved.id), saved)] };
        snapshotRef.current = updated;
        setSnapshot(updated);
      }
      void refresh();
    } catch (e) {
      if (!isSessionCurrent(owner)) return;
      // A snapshot may already have confirmed creation while its response was lost.
      if (!endedCalls.current.has(id) && snapshotRef.current?.calls.some((item) => item.id === id)) return;
      if (!endedCalls.current.has(id)) { endCall(id); setError((e as Error).message); }
      else if (!closing.current) void cleanupCall(account, id, "call_end", request);
    }
  }
  function reply(id?: string) {
    if (!me || !selected) return;
    conversations.current.reply(me.id, selected, id);
    setReplyId(id);
    composer.current?.focus();
  }
  function beginAction(kind: MessageAction["kind"], message: Message) {
    if (!message.revision || message.sender !== me?.id || message.deleted_at) return;
    setMessageAction({ kind, id: message.id, revision: message.revision });
    setModal("message");
  }
  async function react(id: string, emoji: string) {
    if (!me || !selected || reacting.has(id)) return;
    const owner = sessionRevision();
    setReacting((items) => new Set(items).add(id));
    try {
      const saved = await api<Message>("message_react", { id, peer: selected, emoji });
      if (!isSessionCurrent(owner)) return;
      conversations.current.merge(me.id, selected, [saved]);
      display(me.id, selected);
    } catch (failure) {
      if (isSessionCurrent(owner) && selectedRef.current === selected) {
        setError(failure instanceof Error ? failure.message : "Couldn’t update your reaction.");
        catchUp.current();
      }
    } finally {
      if (isSessionCurrent(owner)) setReacting((items) => {
        const remaining = new Set(items);
        remaining.delete(id);
        return remaining;
      });
    }
  }
  async function saveMessage(body: string) {
    if (!me || !selected || !messageAction) return;
    const owner = sessionRevision(), generation = dialogRevision.current;
    const { id, kind, revision } = messageAction;
    try {
      const saved = await api<Message>(kind === "edit" ? "message_edit" : "message_delete",
        { id, peer: selected, revision, ...(kind === "edit" ? { body } : {}) });
      if (!isSessionCurrent(owner)) return;
      conversations.current.merge(me.id, selected, [saved]);
      display(me.id, selected);
      if (dialogRevision.current === generation) setModal("");
    } catch (error) {
      if (isSessionCurrent(owner) && selectedRef.current === selected) catchUp.current();
      throw error;
    }
  }
  async function send(e: FormEvent) {
    e.preventDefault();
    if (!selected || !text.trim() || !me || (replyId && (!replyingTo || replyingTo.deleted_at))) return;
    const conversation = conversations.current.get(me.id, selected);
    const optimistic: Message = { id: conversation.restoredDraftId ?? crypto.randomUUID(), sender: me.id, recipient: selected,
      body: text, created_at: new Date().toISOString(), pending: true,
      reply_to: replyId, reply: replyingTo && previewOf(replyingTo) };
    conversations.current.draft(me.id, selected, "");
    conversations.current.reply(me.id, selected);
    followBottom.current = true;
    await deliver(optimistic, conversation.draftRevision);
  }
  async function deliver(message: Message, draftRevision?: number) {
    const owner = sessionRevision(), account = currentSession()?.user.id;
    if (!account || account !== message.sender) return;
    conversations.current.merge(account, message.recipient, [{ ...message, pending: true, failed: false }]);
    display(account, message.recipient);
    try {
      const saved = await api<Message>("send", { id: message.id, peer: message.recipient, body: message.body, reply_to: message.reply_to });
      if (!isSessionCurrent(owner)) return;
      conversations.current.merge(account, message.recipient, [saved]);
    } catch (e) {
      if (!isSessionCurrent(owner)) return;
      const failed = conversations.current.failed(account, message.recipient, message, draftRevision);
      if (failed && selectedRef.current === message.recipient) setError((e as Error).message);
    }
    display(account, message.recipient);
  }
  async function loadEarlier() {
    const account = currentSession()?.user.id, peer = selectedRef.current, owner = sessionRevision(), generation = selectionRevision.current;
    if (!account || !peer || loadingHistory.current) return;
    const first = conversations.current.get(account, peer).oldestPageRow;
    if (!first) return;
    loadingHistory.current = true;
    const beforeHeight = list.current?.scrollHeight || 0, beforeTop = list.current?.scrollTop || 0;
    try {
      const older = await api<Message[]>("messages", { peer, before: first.created_at, before_id: first.id });
      if (!isSessionCurrent(owner) || selectionRevision.current !== generation) return;
      conversations.current.history(account, peer, older);
      followBottom.current = false;
      display(account, peer);
      requestAnimationFrame(() => { if (selectionRevision.current === generation && list.current) list.current.scrollTop = beforeTop + list.current.scrollHeight - beforeHeight; });
    } finally { loadingHistory.current = false; }
  }
  async function owner() {
    setModal("owner");
    const generation = dialogRevision.current, account = sessionRevision();
    try {
      const [users, codes] = await Promise.all([api<Profile[]>("owner_users"), api<typeof invites>("owner_invites")]);
      if (isSessionCurrent(account) && dialogRevision.current === generation) { setOwnerUsers(users); setInvites(codes); }
    } catch (e) { if (isSessionCurrent(account) && dialogRevision.current === generation) setDialogError((e as Error).message); }
  }
  async function findFriend() {
    const generation = ++lookupRevision.current, dialog = dialogRevision.current, account = sessionRevision();
    setDialogError(""); setLookup(null);
    try {
      const person = await api<Profile | null>("lookup", { username: friendQuery });
      if (!isSessionCurrent(account) || generation !== lookupRevision.current || dialog !== dialogRevision.current) return;
      setLookup(person);
      if (!person) setDialogError("No user found with that username.");
    } catch (e) {
      if (isSessionCurrent(account) && generation === lookupRevision.current && dialog === dialogRevision.current) setDialogError((e as Error).message);
    }
  }
  async function ownerAction(action: string, body: Record<string, unknown> = {}) {
    const generation = dialogRevision.current, account = sessionRevision(), request = bindSessionApi();
    const result = await request<{ code?: string }>(action, body);
    if (!isSessionCurrent(account) || generation !== dialogRevision.current) return;
    if (result?.code) setGenerated(result.code);
    if (action === "owner_invite" || action === "owner_revoke") {
      const codes = await request<typeof invites>("owner_invites");
      if (isSessionCurrent(account) && generation === dialogRevision.current) setInvites(codes);
    }
    if (action === "owner_disable") {
      const users = await request<Profile[]>("owner_users");
      if (isSessionCurrent(account) && generation === dialogRevision.current) setOwnerUsers(users);
    }
  }
  if (quitting) return <div className="loading">Closing BroTalk…</div>;
  if (!ready)
    return (
      <div className="loading">
        <BrandMark size={48} />
        <p>Opening BroTalk…</p>
      </div>
    );
  if (!signedIn) return <Auth onLogin={() => setSignedIn(true)} />;
  const accepted = snapshot?.friends.filter((friend) => friend.status === "accepted") || [];
  const requests = snapshot?.friends.filter((friend) => friend.status === "pending") || [];
  const incoming = requests.filter((friend) => friend.recipient === me?.id).length;
  const visibleFriends = (tab === "pending" ? requests : accepted).flatMap((f) => {
    const p = snapshot?.people.find((person) =>
      person.id === (f.requester === me?.id ? f.recipient : f.requester));
    if (!p || !p.username.toLowerCase().includes(search.trim().toLowerCase())) return [];
    const online = !!p.last_seen && Date.now() - Date.parse(p.last_seen) < 90000;
    return tab === "online" && !online ? [] : [{ f, p, online }];
  });
  const noFriends = tab === "all" && !accepted.length && !search.trim();
  return (
    <div className="app-shell">
      <nav className="rail" aria-label="Main navigation">
        <div className="rail-logo" title="BroTalk">
          <BrandMark size={44} />
        </div>
        <button title="Missed calls" aria-label="Missed calls" disabled={!me} onClick={() => setModal("missed")}>
          <PhoneMissed />
        </button>
        {peer && (
          <button title="Add friend" onClick={() => setModal("add")}>
            <UserPlus />
          </button>
        )}
        <div className="rail-spacer" />
        {me?.owner && (
          <button title="Owner controls" onClick={() => void owner()}>
            <Shield />
          </button>
        )}
        <button title="Settings" onClick={() => setModal("settings")}>
          <Settings />
        </button>
      </nav>
      <aside className="sidebar">
        <header className="sidebar-header">
          <strong>BroTalk</strong>
        </header>
        <button
          className={`friends-shortcut ${!selected ? "active" : ""}`}
          aria-current={!selected ? "page" : undefined}
          onClick={() => setSelected(null)}
        >
          <Users /> Friends
          {incoming > 0 && <span>{incoming} {incoming === 1 ? "request" : "requests"}</span>}
        </button>
        <div className="list-heading">Direct messages</div>
        <div className="conversation-list">
          {snapshot && accepted.map((f) => {
              const p = snapshot.people.find(
                (p) =>
                  p.id === (f.requester === me?.id ? f.recipient : f.requester),
              );
              if (!p) return null;
              return (
                <button
                  key={p.id}
                  className={`conversation ${selected === p.id ? "active" : ""}`}
                  aria-current={selected === p.id ? "page" : undefined}
                  title={p.username}
                  onClick={() => setSelected(p.id)}
                >
                  <div className="avatar-wrap">
                    <Avatar name={p.username} small />
                    <i
                      className={
                        p.last_seen &&
                        Date.now() - Date.parse(p.last_seen) < 90000
                          ? "online"
                          : ""
                      }
                    />
                  </div>
                  <span>{p.username}</span>
                  {!!snapshot.unread[p.id] && (
                    <span className="unread">
                      <svg width="12" height="12" viewBox="0 0 12 12" aria-hidden="true">
                        <path d="M1 4h10M1 8h7" stroke="currentColor" strokeWidth="2" strokeLinecap="round" />
                      </svg>
                      {snapshot.unread[p.id]}<span className="sr-only"> unread</span>
                    </span>
                  )}
                </button>
              );
            })}
          {!accepted.length && (
            <p className="sidebar-hint">No conversations yet</p>
          )}
        </div>
        {updates?.available && !updates.dismissed && (
          <section className="update-notice" aria-label="Application update">
            <strong role="status">BroTalk {updates.available} is ready</strong>
            <div>
              <button className="secondary" onClick={() => setModal("settings")}>Review</button>
              <button onClick={updates.dismiss}>Later</button>
            </div>
          </section>
        )}
        <div className="self">
          <Avatar name={me?.username || "?"} small />
          <div>
            <strong>{me?.username || "Loading…"}</strong>
            <small>
              <span className={`status-dot ${connection === "Connected" ? "" : "pending"}`} />
              {connection}
            </small>
          </div>
          <IconButton
            title="Log out"
            onClick={logOut}
          >
            <LogOut size={17} />
          </IconButton>
        </div>
      </aside>
      <main>
        <header className="main-header">
          {peer ? (
            <>
              <Avatar name={peer.username} small />
              <strong title={peer.username}>{peer.username}</strong>
              <span className="header-caption">
                {peer.last_seen && Date.now() - Date.parse(peer.last_seen) < 90000 ? "Online" : "Offline"}
              </span>
              <div className="header-spacer" />
              <IconButton
                title="Voice call"
                disabled={!!call}
                onClick={() =>
                  execute(async () => {
                    await startCall(peer.id, "voice");
                  })
                }
              >
                <Phone size={21} />
              </IconButton>
              <IconButton
                title="Video call"
                disabled={!!call}
                onClick={() =>
                  execute(async () => {
                    await startCall(peer.id, "video");
                  })
                }
              >
                <Video size={23} />
              </IconButton>
              <button className="icon-button conversation-trigger" title="Conversation options" aria-label="Conversation options" popoverTarget="conversation-options">
                <Ellipsis />
              </button>
              <div id="conversation-options" key={peer.id} popover="auto">
                <button
                  onClick={(event) => {
                    event.currentTarget.parentElement?.hidePopover();
                    if (confirm(`Block ${peer.username}? This stops calls and removes your friendship.`))
                      execute(async () => {
                        await api("block", { peer: peer.id });
                        if (selectedRef.current === peer.id) setSelected(null);
                      });
                  }}
                >
                  <Ban /> Block friend
                </button>
              </div>
            </>
          ) : (
            <>
              <Users size={22} />
              <strong>Friends</strong>
              <span className="header-divider" />
              {["all", "online", "pending"].map((t) => (
                <button
                  key={t}
                  className={`tab ${tab === t ? "selected" : ""}`}
                  aria-pressed={tab === t}
                  onClick={() => { setTab(t); setSearch(""); }}
                >
                  {t[0].toUpperCase() + t.slice(1)}
                </button>
              ))}
              <div className="header-spacer" />
              {!noFriends && (
                <button className="add-friend" onClick={() => setModal("add")}>
                  <UserPlus /> Add friend
                </button>
              )}
            </>
          )}
        </header>
        {error && (
          <div className="error-banner" role="alert">
            <span>{error}</span>
            <button onClick={() => setError("")} aria-label="Dismiss error">
              <X size={17} />
            </button>
          </div>
        )}
        {callEnded && !call && <p className="call-ended" role="status">{callEnded}</p>}
        {call && me && (
          <CallView
            key={call.id}
            aboveDialog={!!modal}
            call={call}
            me={me.id}
            name={
              snapshot?.people.find((p) => p.id === otherParty(call, me.id))
                ?.username || "Friend"
            }
            onChange={() => void refresh()}
            onError={setError}
            onEnd={endCall}
            onAccept={acceptCall}
          />
        )}
        {peer ? (
          <>
            <div className="message-list" ref={list} onScroll={() => {
              if (list.current?.clientHeight) followBottom.current = list.current.scrollHeight - list.current.scrollTop - list.current.clientHeight < 80;
              readVisible.current();
            }}>
              {more && messages.length > 0 && (
                <button
                  className="load-more"
                  onClick={() => execute(loadEarlier)}
                >
                  Load earlier messages
                </button>
              )}
              {!more && (
                <div className="conversation-start">
                  <Avatar name={peer.username} />
                  <div>
                    <h1>{peer.username}</h1>
                    <p>{messages.length ? "Beginning of your conversation" : "Send your first message"}</p>
                  </div>
                </div>
              )}
              {messages.map((m, i) => {
                const name = m.sender === me?.id ? me.username : peer.username;
                const { grouped, time, day } = messageHeading(messages[i - 1], m);
                const mine = m.reactions?.find((item) => item.user_id === me?.id)?.emoji;
                return (
                  <Fragment key={m.id}>
                    {day && <div className="message-day">{day}</div>}
                    <article
                      data-message-id={m.id}
                      aria-label={grouped ? `${name}, ${time}` : undefined}
                      className={`message ${grouped ? "grouped" : ""} ${m.pending ? "pending" : ""}`}
                    >
                      {!grouped && <Avatar name={name} small />}
                      <div>
                        {!grouped && (
                          <div className="message-meta">
                            <strong>{name}</strong>
                            <time dateTime={m.created_at}>{time}</time>
                          </div>
                        )}
                        {!m.deleted_at && m.reply && (
                          <div className="message-quote">
                            <Reply size={14} aria-hidden="true" />
                            <strong>{m.reply.sender === me?.id ? "You" : peer.username}</strong>
                            <span>{m.reply.deleted_at ? "Message deleted" : m.reply.body}</span>
                          </div>
                        )}
                        <p title={grouped ? time : undefined}>
                          {m.deleted_at ? <em className="muted">Message deleted</em> : m.body}
                          {!m.deleted_at && m.edited_at && <small className="edited"> edited</small>}
                        </p>
                        {!m.deleted_at && <LinkPreview body={m.body} onError={setError} />}
                        {!m.deleted_at && !!m.reactions?.length && (
                          <div className="reaction-list">
                            {reactions.map((emoji) => {
                              const count = m.reactions?.filter((item) => item.emoji === emoji).length;
                              if (!count) return null;
                              const action = mine === emoji ? "Remove " + emoji + " reaction" : "React with " + emoji;
                              return (
                                <button key={emoji} aria-pressed={mine === emoji} aria-label={action + ", " + count + " total"}
                                  title={action} disabled={reacting.has(m.id)} onClick={() => void react(m.id, emoji)}>
                                  <span>{emoji}</span> {count}
                                </button>
                              );
                            })}
                          </div>
                        )}
                        {m.pending && <span className="muted" role="status">Sending…</span>}
                        {m.failed && (
                          <button className="retry" onClick={() => void deliver(m)}>
                            Couldn’t send. Retry
                          </button>
                        )}
                      </div>
                      {!m.pending && !m.failed && !m.deleted_at && !!m.revision && (
                        <div className="message-actions" role="group" aria-label="Message actions">
                          <ReactionPicker mine={mine} disabled={reacting.has(m.id)} onReact={(emoji) => void react(m.id, emoji)} />
                          <IconButton title="Reply" onClick={() => reply(m.id)}><Reply size={16} /></IconButton>
                          <CopyMessage body={m.body} onError={setError} />
                          {m.sender === me?.id && (
                            <>
                              <IconButton title="Edit message" onClick={() => beginAction("edit", m)}><Pencil size={15} /></IconButton>
                              <IconButton title="Delete message" onClick={() => beginAction("delete", m)}><Trash2 size={16} /></IconButton>
                            </>
                          )}
                        </div>
                      )}
                    </article>
                  </Fragment>
                );
              })}
              <div ref={bottom} />
            </div>
            {replyId && (
              <div className="reply-context" role="status">
                <Reply size={16} aria-hidden="true" />
                <div>
                  <strong>{!replyingTo || replyingTo.deleted_at ? "Original message deleted" :
                    replyingTo.sender === me?.id ? "Replying to yourself" : `Replying to ${peer.username}`}</strong>
                  <span>{!replyingTo || replyingTo.deleted_at ? "Cancel the reply to send your draft." : replyingTo.body}</span>
                </div>
                <IconButton title="Cancel reply" onClick={() => reply()}><X size={17} /></IconButton>
              </div>
            )}
            <form className="composer" onSubmit={send}>
              <input
                ref={composer}
                onKeyDown={(event) => { if (replyId && event.key === "Escape") reply(); }}
                aria-label={`Message ${peer.username}`}
                placeholder={`Message ${peer.username}`}
                value={text}
                maxLength={4000}
                onChange={(e) => {
                  if (me) conversations.current.draft(me.id, peer.id, e.target.value);
                  setText(e.target.value);
                  if (Date.now() - lastTyping.current > 3000) {
                    lastTyping.current = Date.now();
                    void api("typing", { peer: peer.id }).catch(() => {});
                  }
                }}
              />
              <button aria-label="Send message" disabled={!text.trim() || !!replyId && (!replyingTo || !!replyingTo.deleted_at)}>
                <Send size={20} />
              </button>
            </form>
            <div className="typing-indicator">
              {peer.typing_peer === me?.id &&
              peer.typing_at &&
              Date.now() - Date.parse(peer.typing_at) < 6000
                ? `${peer.username} is typing…`
                : " "}
            </div>
          </>
        ) : (
          <div className="friends-page">
            <div className="search-field">
              <Search size={18} />
              <input
                placeholder="Find a friend"
                aria-label="Find a friend"
                value={search}
                onChange={(e) => setSearch(e.target.value)}
              />
            </div>
            <h2>
              {tab === "pending"
                ? "Friend requests"
                : tab === "online"
                  ? "Online friends"
                  : "All friends"}
            </h2>
            {visibleFriends.map(({ f, p, online }) => {
                return (
                  <div className="friend-row" key={f.id}>
                    <Avatar name={p.username} small />
                    <div>
                      <strong>{p.username}</strong>
                      <small className={f.status === "accepted" && online ? "success" : undefined}>
                        {f.status === "pending"
                          ? f.recipient === me?.id
                            ? "Incoming friend request"
                            : "Request sent"
                          : online
                            ? "Online"
                            : "Offline"}
                      </small>
                    </div>
                    <div className="header-spacer" />
                    {f.status === "pending" ? (
                      <>
                        {f.recipient === me?.id && (
                          <IconButton
                            title="Accept request"
                            onClick={() =>
                              execute(() => api("accept", { id: f.id }))
                            }
                          >
                            <Check size={20} />
                          </IconButton>
                        )}
                        <IconButton
                          title={f.recipient === me?.id ? "Decline request" : "Cancel request"}
                          onClick={() =>
                            execute(() => api("remove", { id: f.id }))
                          }
                        >
                          <X size={20} />
                        </IconButton>
                      </>
                    ) : (
                      <>
                        <IconButton
                          title="Message"
                          onClick={() => setSelected(p.id)}
                        >
                          <MessageCircle size={20} />
                        </IconButton>
                        <IconButton
                          title="Remove friend"
                          onClick={() => {
                            if (confirm(`Remove ${p.username} from friends?`))
                              execute(() => api("remove", { id: f.id }));
                          }}
                        >
                          <X size={18} />
                        </IconButton>
                      </>
                    )}
                  </div>
                );
              })}
            {snapshot && !visibleFriends.length && (
              <div className="empty-state">
                {noFriends && <BrandMark size={64} />}
                <h2>{search.trim() ? "No matching friends" : tab === "online" ? "No friends online" :
                  tab === "pending" ? "No friend requests" : "Start with a friend"}</h2>
                {search.trim() ? (
                  <button className="secondary" onClick={() => setSearch("")}>Clear search</button>
                ) : noFriends ? (
                  <>
                    <p>Enter a friend’s username to start a conversation</p>
                    <button className="primary" onClick={() => setModal("add")}><UserPlus /> Add a friend</button>
                  </>
                ) : tab === "online" ? (
                  <button className="secondary" onClick={() => setTab("all")}>See all friends</button>
                ) : <p>Your sent and received requests will appear here</p>}
              </div>
            )}
          </div>
        )}
      </main>
      {modal === "missed" && (
        <Modal title="Missed calls" onClose={() => setModal("")}>
          <MissedCalls friends={new Set(accepted.map((f) => f.requester === me?.id ? f.recipient : f.requester))}
            onMessage={(caller) => { setModal(""); setSelected(caller); }} />
        </Modal>
      )}
      {modal === "message" && messageAction && (
        <MessageDialog action={messageAction} message={messages.find((m) => m.id === messageAction.id)}
          onClose={() => setModal("")} onSave={saveMessage} />
      )}
      {modal === "add" && (
        <Modal title="Add a friend" onClose={() => setModal("")}>
          <DialogError message={dialogError} />
          <p>Enter your friend’s exact username</p>
          <form
            onSubmit={(e) => {
              e.preventDefault();
              void findFriend();
            }}
          >
            <label>
              Username
              <input
                value={friendQuery}
                maxLength={24}
                onChange={(e) => {
                  lookupRevision.current++;
                  setFriendQuery(e.target.value);
                  setLookup(null);
                  setDialogError("");
                }}
                autoFocus
                required
              />
            </label>
            <button className="primary">Find friend</button>
          </form>
          {lookup && (
            <div className="friend-row">
              <Avatar name={lookup.username} small />
              <strong>{lookup.username}</strong>
              <button
                className="primary"
                onClick={() =>
                  execute(async () => {
                    const generation = dialogRevision.current;
                    await api("request", { peer: lookup.id });
                    if (generation !== dialogRevision.current) return;
                    setModal("");
                    setTab("pending");
                    setSelected(null);
                    setSearch("");
                  })
                }
              >
                Send request
              </button>
            </div>
          )}
        </Modal>
      )}
      {modal === "settings" && (
        <Modal title="Settings" onClose={() => setModal("")}>
          <DialogError message={dialogError} />
          <Appearance />
          {updates && <>
            <h3>Automatic updates</h3>
            <p role="status">{updates.status}</p>
            <div className="update-actions">
              {updates.available && <button className="primary" onClick={updates.install}>Install and exit</button>}
              <button className="secondary" onClick={updates.retry} disabled={updates.disabled}>
                {updates.failed ? "Retry update" : "Check for updates"}
              </button>
            </div>
          </>}
          {background}
          <h3>Notifications</h3>
          <p>
            Receive desktop alerts for messages and calls while BroTalk is running
          </p>
          <button
            className="secondary"
            onClick={() =>
              execute(async () => {
                if (isTauri()) {
                  const n = await import("@tauri-apps/plugin-notification");
                  await n.requestPermission();
                }
              })
            }
          >
            Enable desktop notifications
          </button>
          <h3>Change password</h3>
          <PasswordForm />
          <h3>Blocked users</h3>
          {!snapshot?.blocks.length && <p>No blocked users</p>}
          {snapshot?.blocks.map((id) => (
            <div className="friend-row" key={id}>
              <span>
                {snapshot.blocked_profiles?.find((p) => p.id === id)?.username ||
                  snapshot.people.find((p) => p.id === id)?.username || "Blocked user"}
              </span>
              <button
                className="secondary"
                onClick={() => execute(() => api("unblock", { peer: id }))}
              >
                Unblock
              </button>
            </div>
          ))}
          <p className="muted">
            BroTalk {version} · Windows
            <br />
            Calls adapt to your connection. Higher sharing quality uses more
            data and processing power.
          </p>
        </Modal>
      )}
      {modal === "owner" && (
        <Modal title="Owner controls" onClose={() => setModal("")}>
          <DialogError message={dialogError} />
          <p>Invite people you trust. Each code creates one account.</p>
          <button
            className="primary"
            onClick={() =>
              execute(() => ownerAction("owner_invite"))
            }
          >
            Create invitation · 7 days
          </button>
          {generated && (
            <div className="generated-code">
              <code>{generated}</code>
              <IconButton
                title="Copy code"
                onClick={() => void navigator.clipboard.writeText(generated)}
              >
                <Copy size={18} />
              </IconButton>
            </div>
          )}
          <h3>Invitations</h3>
          {!invites.length && <p>No invitations to show</p>}
          {invites.map((i) => (
            <div className="friend-row" key={i.id}>
              <span>
                {i.used
                  ? "Used"
                  : i.revoked
                    ? "Revoked"
                    : `Expires ${new Date(i.expires_at).toLocaleDateString()}`}
              </span>
              {!i.used && !i.revoked && (
                <button
                  className="secondary"
                  onClick={() =>
                    execute(() => ownerAction("owner_revoke", { hash: i.id }))
                  }
                >
                  Revoke
                </button>
              )}
            </div>
          ))}
          <h3>Accounts</h3>
          {ownerUsers.map((p) => (
            <div className="owner-row" key={p.id}>
              <Avatar name={p.username} small />
              <strong>{p.username}</strong>
              {p.id !== me?.id && (
                <>
                  <button
                    className="secondary"
                    onClick={() =>
                      execute(() => ownerAction("owner_reset", { peer: p.id }))
                    }
                  >
                    Reset code
                  </button>
                  <button
                    className={p.disabled ? "secondary" : "secondary risk"}
                    onClick={() => {
                      if (
                        confirm(
                          `${p.disabled ? "Enable" : "Disable"} ${p.username}?`,
                        )
                      )
                        execute(() => ownerAction("owner_disable", {
                            peer: p.id,
                            disabled: !p.disabled,
                          }));
                    }}
                  >
                    {p.disabled ? "Enable" : "Disable"}
                  </button>
                </>
              )}
            </div>
          ))}
        </Modal>
      )}
    </div>
  );
}
