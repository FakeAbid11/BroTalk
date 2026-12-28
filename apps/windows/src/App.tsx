import {
  useEffect,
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
  PhoneOff,
  Send,
  ArrowLeft,
  Shield,
  X,
  Search,
  Check,
  Ban,
  Copy,
  Headphones,
} from "lucide-react";
import { isTauri } from "@tauri-apps/api/core";
import {
  activeCall,
  otherParty,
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
import { Conversations } from "./conversations";
import { acceptOwnedCall, endCallRemotely, newerCall, reconcileCalls, OwnedCalls } from "./call-lifecycle";

function BrandMark({ size = 40 }: { size?: number }) {
  return (
    <svg className="brand-mark" width={size} height={size} viewBox="0 0 1024 1024" aria-hidden="true">
      <rect width="1024" height="1024" rx="240" fill="#24262b" />
      <path d="M264 260h496a76 76 0 0 1 76 76v300a76 76 0 0 1-76 76H468L288 836V712h-24a76 76 0 0 1-76-76V336a76 76 0 0 1 76-76Z" fill="#8492ee" />
      <rect x="318" y="398" width="388" height="48" rx="24" fill="#24262b" />
      <rect x="318" y="518" width="270" height="48" rx="24" fill="#24262b" />
    </svg>
  );
}

function Avatar({ name, small = false }: { name: string; small?: boolean }) {
  return (
    <span
      className={`avatar ${small ? "small" : ""}`}
      style={{
        background: ["#45495e", "#3d514b", "#57494b", "#504b3e"][
          name.split("").reduce((sum, character) => sum + character.charCodeAt(0), 0) % 4
        ],
      }}
    >
      {name.slice(0, 2).toUpperCase()}
    </span>
  );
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
  useEffect(() => {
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
function Auth({ onLogin }: { onLogin: () => void }) {
  const [mode, setMode] = useState("login"),
    [name, setName] = useState(""),
    [pass, setPass] = useState(""),
    [code, setCode] = useState(""),
    [error, setError] = useState(""),
    [busy, setBusy] = useState(false);
  async function submit(e: FormEvent) {
    e.preventDefault();
    setBusy(true);
    setError("");
    try {
      await authenticate(mode, { username: name, password: pass, code });
      if (mode === "reset") {
        setMode("login");
        setError("Password reset. You can log in now.");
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
        <h1>
          Your people
          <br />
          One conversation away
        </h1>
        <p>
          A quiet place for your friends. Chat, call, and share what’s on your
          screen.
        </p>
        <div className="auth-note">
          <span className="status-dot" /> Private by invitation
        </div>
      </div>
      <section className="auth-card">
        <h2>
          {mode === "login"
            ? "Log in to BroTalk"
            : mode === "register"
              ? "Join your friends"
              : mode === "bootstrap"
                ? "Set up your owner account"
                : "Reset your password"}
        </h2>
        <p>
          {mode === "login"
            ? "Use your username and password"
            : mode === "register"
              ? "Create an account with your invitation code"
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
          <button
            onClick={() => {
              setMode(mode === "login" ? "register" : "login");
              setError("");
            }}
          >
            {mode === "login"
              ? "Have an invitation? Create account"
              : "Back to log in"}
          </button>
          {mode === "login" && (
            <>
              <button onClick={() => setMode("reset")}>Forgot password?</button>
              <button
                onClick={() => {
                  setMode("bootstrap");
                  setName("FakeAbid");
                }}
              >
                Owner setup
              </button>
            </>
          )}
        </div>
      </section>
    </div>
  );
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
function CallView({
  call,
  me,
  name,
  onChange,
  onError,
  onEnd,
  onAccept,
}: {
  call: Call;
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
    [devices, setDevices] = useState<MediaDeviceInfo[]>([]);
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
    void fn().catch((e) => { if (!ended.current) onError(e.message); });
  if (call.status === "ringing")
    return (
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
  return (
    <div className="call-panel">
      <div className="call-status">
        <span className={`status-dot ${media?.status.startsWith("Connected") ? "" : "pending"}`} />
        <span className="call-connection">{media?.status || "Starting call…"}</span>
        <span className="call-peer">{name}</span>
      </div>
      <div
        className={`video-stage ${media?.receivingScreen ? "has-screen" : ""}`}
      >
        <VideoPane stream={media?.remote} className="remote-video" />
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
      <div className="call-options">
        <button
          type="button"
          className="noise-suppression-toggle"
          role="switch"
          aria-label="AI noise suppression"
          aria-checked={media?.noiseSuppression.enabled !== false}
          disabled={!media || media.noiseSuppression.status === "starting"}
          onClick={() => { if (controller.current) execute(() => controller.current!.setNoiseSuppression(!media?.noiseSuppression.enabled)); }}
        >
          AI noise suppression: {media?.noiseSuppression.enabled === false ? "Off" : "On"}
        </button>
        <select
          aria-label="Screen quality"
          value={quality}
          onChange={(e) => setQuality(e.target.value)}
        >
          {["Auto", "720p", "1080p", "Source"].map((q) => (
            <option key={q}>{q}</option>
          ))}
        </select>
        <select
          aria-label="Screen frame rate"
          value={fps}
          onChange={(e) => setFps(Number(e.target.value))}
        >
          <option value={30}>30 FPS</option>
          <option value={60}>60 FPS</option>
        </select>
        {(["audioinput", "videoinput"] as const).map((kind) => (
          <select
            key={kind}
            aria-label={kind === "audioinput" ? "Microphone" : "Camera"}
            {...(kind === "audioinput"
              ? { value: devices.some((item) => item.kind === kind && item.deviceId === media?.microphoneDevice)
                  ? media?.microphoneDevice || "" : "" }
              : { defaultValue: "" })}
            onChange={(e) =>
              execute(() =>
                controller.current!.switchDevice(kind, e.target.value),
              )
            }
          >
            <option value="" disabled>
              {kind === "audioinput" ? "Microphone" : "Camera"}
            </option>
            {devices
              .filter((d) => d.kind === kind)
              .map((d, i) => (
                <option key={d.deviceId || i} value={d.deviceId}>
                  {d.label || `${kind} ${i + 1}`}
                </option>
              ))}
          </select>
        ))}
      </div>
      <p className="microphone-status" role="status" data-noise-suppression={media?.noiseSuppression.status || "starting"}>
        {media?.noiseSuppression.status === "starting" || !media
          ? "AI noise suppression: Starting…"
          : `AI noise suppression: ${media.noiseSuppression.enabled ? "On" : "Off"} (${media.noiseSuppression.status === "ai" ? "AI" : "Basic"})`}
      </p>
      {media?.noiseSuppression.error && <p className="call-error" role="status">{media.noiseSuppression.error}</p>}
      <div className="call-buttons">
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
          onClick={() => execute(() => controller.current!.share(quality, fps))}
        >
          <MonitorUp />
        </IconButton>
        <IconButton
          title="End call"
          danger
          onClick={() => end()}
        >
          <PhoneOff />
        </IconButton>
      </div>
      <p className="microphone-status" role="status" aria-live="polite">
        {media?.microphone.pending
          ? (media.microphone.desiredMuted ? "Muting…" : "Unmuting…")
          : media?.muted ? "Muted" : media?.microphone.available ? "Microphone on" : "Starting microphone…"}
      </p>
      {media?.microphone.error && <p className="call-error" role="alert">{media.microphone.error}</p>}
      {media?.sharing && (
        <p className="sharing-label">Your screen is being shared</p>
      )}
    </div>
  );
}
export default function App() {
  const [ready, setReady] = useState(false),
    [signedIn, setSignedIn] = useState(false),
    [snapshot, setSnapshot] = useState<Snapshot | null>(null),
    [selected, updateSelected] = useState<string | null>(null),
    [messages, setMessages] = useState<Message[]>([]),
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
    selectedRef = useRef(selected), snapshotRef = useRef(snapshot), modalRef = useRef(modal),
    lastTyping = useRef(0), fetching = useRef<number | null>(null),
    lastCalls = useRef(new Set<string>()), endedCalls = useRef(new Set<string>()),
    pendingCallRef = useRef<Call | null>(null),
    ownedCalls = useRef(new OwnedCalls()), recoveredSession = useRef<number | undefined>(undefined),
    acceptingCalls = useRef(new Set<string>()),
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
  function setModal(value: string) {
    dialogRevision.current++;
    lookupRevision.current++;
    modalRef.current = value;
    updateModal(value);
    setDialogError("");
    setFriendQuery("");
    setLookup(null);
    setGenerated("");
    if (value !== "owner") { setOwnerUsers([]); setInvites([]); }
  }
  function display(account: string, peer: string) {
    if (currentSession()?.user.id !== account || selectedRef.current !== peer) return;
    const conversation = conversations.current.get(account, peer);
    setMessages([...conversation.messages]);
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
    else { setMessages([]); setText(""); setMore(true); }
  }
  function resetAccount() {
    selectionRevision.current++;
    fetching.current = null;
    conversations.current.clear();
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
    if (fetching.current === owner || !currentSession()) return;
    fetching.current = owner;
    try {
      const data = await api<Snapshot>("snapshot", {}, { timeoutMs: 5000 });
      if (!isSessionCurrent(owner)) return;
      const previousCalls = snapshotRef.current?.calls || [];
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
      data.calls = data.calls.filter((item) => !endedCalls.current.has(item.id));
      snapshotRef.current = data;
      setSnapshot(data);
      setConnection("Connected");
      const c = activeCall(data.calls.filter((item) => ownedCalls.current.visible(data.me.id, item)));
      if (c) setCallEnded("");
      if (c?.callee === data.me.id && c.status === "ringing" && !lastCalls.current.has(c.id)) {
        lastCalls.current.add(c.id);
        void notify("Incoming call", `${data.people.find((p) => p.id === c.caller)?.username || "A friend"} is calling.`, owner);
      }
    } catch (e) {
      if (isSessionCurrent(owner)) { setConnection("Reconnecting"); setError((e as Error).message); }
    } finally { if (fetching.current === owner) fetching.current = null; }
  }
  async function notify(title: string, body: string, owner = sessionRevision()) {
    if (!isTauri() || (document.hasFocus() && document.visibilityState === "visible")) return;
    try {
      const n = await import("@tauri-apps/plugin-notification");
      if (await n.isPermissionGranted() && isSessionCurrent(owner) &&
        (!document.hasFocus() || document.visibilityState !== "visible")) n.sendNotification({ title, body });
    } catch {}
  }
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
    let stopped = false, timer: ReturnType<typeof setTimeout> | undefined, scheduled: ReturnType<typeof setTimeout> | undefined;
    const poll = async () => {
      await refresh();
      if (!stopped && isSessionCurrent(owner)) timer = setTimeout(() => void poll(),
        snapshotRef.current?.calls.some((item) => item.status === "ringing") ? 2000 : 5000);
    };
    void poll();
    void request("presence").catch(() => {});
    const presence = setInterval(() => void request("presence").catch(() => {}), 60000);
    const channel = supabase?.channel(`updates-${currentSession()?.user.id}`)
      .on("postgres_changes", { event: "*", schema: "public" }, (payload) => {
        if (!isSessionCurrent(owner)) return;
        if (payload.table === "messages") {
          const message = payload.new as Message;
          if (message.recipient === currentSession()?.user.id &&
            (message.sender !== selectedRef.current || !document.hasFocus() || document.visibilityState !== "visible"))
            void notify("New message", "A friend sent you a message.", owner);
          catchUp.current();
        }
        clearTimeout(scheduled);
        scheduled = setTimeout(() => void refresh(), 200);
      }).subscribe();
    const focus = () => { void refresh(); catchUp.current(); readVisible.current(); };
    window.addEventListener("focus", focus);
    window.addEventListener("online", focus);
    document.addEventListener("visibilitychange", focus);
    return () => {
      stopped = true;
      clearTimeout(timer); clearTimeout(scheduled); clearInterval(presence);
      if (channel) void supabase?.removeChannel(channel);
      window.removeEventListener("focus", focus); window.removeEventListener("online", focus);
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
      if (stopped) return;
      if (running) { rerun = true; return; }
      running = true;
      clearTimeout(timer);
      let delay = 2000;
      try {
        const conversation = conversations.current.get(account, peer);
        const initial = !conversation.initialized;
        const cursor = conversation.cursor;
        const data = await request<Message[]>("messages", { peer,
          ...(cursor ? { after: cursor.created_at, after_id: cursor.id } : {}),
        }, { timeoutMs: 5000, signal: abort.signal });
        if (stopped || !isSessionCurrent(owner)) return;
        conversations.current.confirmed(account, peer, data, initial);
        display(account, peer);
        failures = 0;
        if (!initial && data.length === 50) delay = 250;
      } catch (e) {
        if (!stopped && isSessionCurrent(owner)) {
          delay = Math.min(10000, 1000 * 2 ** Math.min(failures++, 4));
          setError((e as Error).message);
        }
      } finally {
        running = false;
        if (!stopped && isSessionCurrent(owner)) {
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
    const follow = () => { if (followBottom.current) container.scrollTop = container.scrollHeight; };
    // Follow call transitions before a layout-induced scroll event can clear the user's intent.
    follow();
    // Call panels and their status rows change the available conversation height.
    const resize = new ResizeObserver(follow);
    resize.observe(container);
    return () => resize.disconnect();
  }, [selected, messages.at(-1)?.id, call?.id, call?.status, callEnded]);
  useEffect(() => {
    const owner = sessionRevision(), account = currentSession()?.user.id, peer = selected;
    if (!account || !peer) return;
    let stopped = false, running = false;
    const mark = async () => {
      const container = list.current;
      if (stopped || running || !container || modalRef.current || !document.hasFocus() || document.visibilityState !== "visible") return;
      const viewport = container.getBoundingClientRect();
      const incoming = messages.filter((message) => message.sender === peer && !message.pending && !message.failed);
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
    if (await endCallRemotely(id, action, request)) ownedCalls.current.confirmed(actor, id);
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
    acceptingCalls.current.add(key);
    let confirmed = false;
    try {
      const saved = await acceptOwnedCall(actor, call.id, request, (user, id) => {
        confirmed = true;
        ownedCalls.current.claim(user, id);
      }, () => endedCalls.current.has(call.id), (user, id) => cleanupCall(user, id, "call_end", request));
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
      const saved = await request<Call>("call_start", { id, peer, kind }, { timeoutMs: 10000 });
      if (!isSessionCurrent(owner)) return;
      if (endedCalls.current.has(id)) { void cleanupCall(account, id, "call_end", request); return; }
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
    }
  }
  async function send(e: FormEvent) {
    e.preventDefault();
    if (!selected || !text.trim() || !me) return;
    const optimistic: Message = { id: crypto.randomUUID(), sender: me.id, recipient: selected,
      body: text, created_at: new Date().toISOString(), pending: true };
    conversations.current.draft(me.id, selected, "");
    const draftRevision = conversations.current.get(me.id, selected).draftRevision;
    conversations.current.merge(me.id, selected, [optimistic]);
    followBottom.current = true;
    display(me.id, selected);
    await deliver(optimistic, draftRevision);
  }
  async function deliver(message: Message, draftRevision?: number) {
    const owner = sessionRevision(), account = currentSession()?.user.id;
    if (!account || account !== message.sender) return;
    conversations.current.merge(account, message.recipient, [{ ...message, pending: true, failed: false }]);
    display(account, message.recipient);
    try {
      const saved = await api<Message>("send", { id: message.id, peer: message.recipient, body: message.body });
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
    const first = conversations.current.get(account, peer).messages.find((message) => !message.pending && !message.failed);
    if (!first) return;
    loadingHistory.current = true;
    const beforeHeight = list.current?.scrollHeight || 0, beforeTop = list.current?.scrollTop || 0;
    try {
      const older = await api<Message[]>("messages", { peer, before: first.created_at, before_id: first.id });
      if (!isSessionCurrent(owner) || selectionRevision.current !== generation) return;
      conversations.current.merge(account, peer, older);
      conversations.current.get(account, peer).more = older.length === 50;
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
  if (!ready)
    return (
      <div className="loading">
        <BrandMark size={48} />
        <p>Opening BroTalk…</p>
      </div>
    );
  if (!signedIn) return <Auth onLogin={() => setSignedIn(true)} />;
  return (
    <div className="app-shell">
      <nav className="rail" aria-label="Main navigation">
        <div className="rail-logo" title="BroTalk">
          <BrandMark size={44} />
        </div>
        <button
          className={!selected ? "selected" : ""}
          title="Friends"
          onClick={() => setSelected(null)}
        >
          <Users />
        </button>
        <button
          title="Add friend"
          onClick={() => {
            setModal("add");
            setLookup(null);
          }}
        >
          <UserPlus />
        </button>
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
          onClick={() => setSelected(null)}
        >
          <Users size={20} /> Friends{" "}
          <span>
            {snapshot?.friends.filter(
              (f) => f.recipient === me?.id && f.status === "pending",
            ).length || ""}
          </span>
        </button>
        <div className="list-heading">
          <span>Direct messages</span>
          <button title="Add friend" onClick={() => setModal("add")}>
            <UserPlus size={16} />
          </button>
        </div>
        <div className="conversation-list">
          {snapshot?.friends
            .filter((f) => f.status === "accepted")
            .map((f) => {
              const p = snapshot.people.find(
                (p) =>
                  p.id === (f.requester === me?.id ? f.recipient : f.requester),
              );
              if (!p) return null;
              return (
                <button
                  key={p.id}
                  className={`conversation ${selected === p.id ? "active" : ""}`}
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
                    <b className="unread">{snapshot.unread[p.id]}</b>
                  )}
                </button>
              );
            })}
          {!snapshot?.friends.some((f) => f.status === "accepted") && (
            <p className="sidebar-hint">Your friends will appear here</p>
          )}
        </div>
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
              <strong>{peer.username}</strong>
              <span className="header-caption">Direct message</span>
              <div className="header-spacer" />
              <IconButton
                title="Voice call"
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
                onClick={() =>
                  execute(async () => {
                    await startCall(peer.id, "video");
                  })
                }
              >
                <Video size={23} />
              </IconButton>
              <IconButton
                title="Block friend"
                onClick={() => {
                  if (
                    confirm(
                      `Block ${peer.username}? This stops calls and removes your friendship.`,
                    )
                  )
                    execute(async () => {
                      await api("block", { peer: peer.id });
                      setSelected(null);
                    });
                }}
              >
                <Ban size={19} />
              </IconButton>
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
                  onClick={() => setTab(t)}
                >
                  {t[0].toUpperCase() + t.slice(1)}
                </button>
              ))}
              <button className="add-friend" onClick={() => setModal("add")}>
                Add friend
              </button>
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
              if (list.current) followBottom.current = list.current.scrollHeight - list.current.scrollTop - list.current.clientHeight < 80;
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
              <div className="conversation-start">
                <Avatar name={peer.username} />
                <h1>{peer.username}</h1>
                <p>
                  This is the beginning of your conversation with{" "}
                  {peer.username}.
                </p>
              </div>
              {messages.map((m, i) => {
                const name = m.sender === me?.id ? me.username : peer.username;
                const grouped =
                  i > 0 &&
                  messages[i - 1].sender === m.sender &&
                  Date.parse(m.created_at) -
                    Date.parse(messages[i - 1].created_at) <
                    300000;
                return (
                  <article
                    key={m.id}
                    data-message-id={m.id}
                    className={`message ${grouped ? "grouped" : ""} ${m.pending ? "pending" : ""}`}
                  >
                    {!grouped && <Avatar name={name} small />}
                    <div>
                      {!grouped && (
                        <div className="message-meta">
                          <strong>{name}</strong>
                          <time>
                            {new Date(m.created_at).toLocaleString([], {
                              month: "short",
                              day: "numeric",
                              hour: "2-digit",
                              minute: "2-digit",
                            })}
                          </time>
                        </div>
                      )}
                      <p>{m.body}</p>
                      {m.failed && (
                        <button
                          className="retry"
                          onClick={() => void deliver(m)}
                        >
                          Couldn’t send. Retry
                        </button>
                      )}
                    </div>
                  </article>
                );
              })}
              <div ref={bottom} />
            </div>
            <form className="composer" onSubmit={send}>
              <input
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
              <button aria-label="Send message" disabled={!text.trim()}>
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
            {snapshot?.friends
              .filter((f) =>
                tab === "pending"
                  ? f.status === "pending"
                  : f.status === "accepted",
              )
              .map((f) => {
                const p = snapshot.people.find(
                  (p) =>
                    p.id ===
                    (f.requester === me?.id ? f.recipient : f.requester),
                );
                if (
                  !p ||
                  !p.username.toLowerCase().includes(search.toLowerCase())
                )
                  return null;
                const online =
                  p.last_seen && Date.now() - Date.parse(p.last_seen) < 90000;
                if (tab === "online" && !online) return null;
                return (
                  <div className="friend-row" key={f.id}>
                    <Avatar name={p.username} small />
                    <div>
                      <strong>{p.username}</strong>
                      <small>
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
                          title="Dismiss request"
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
            {!snapshot?.friends.length && (
              <div className="empty-state">
                <div className="empty-illustration" aria-hidden="true">
                  <BrandMark size={80} />
                </div>
                <h2>Your first conversation starts here</h2>
                <p>
                  Add a friend by their username
                  <br />
                  Your conversations will appear here
                </p>
                <button className="primary" onClick={() => setModal("add")}>
                  Add a friend
                </button>
              </div>
            )}
          </div>
        )}
      </main>
      {modal === "add" && (
        <Modal title="Add a friend" onClose={() => setModal("")}>
          {dialogError && <p role="alert" className="form-error">{dialogError}</p>}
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
          {dialogError && <p role="alert" className="form-error">{dialogError}</p>}
          <h3>Notifications</h3>
          <p>
            BroTalk can notify you about messages and calls while it’s running.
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
          <form
            onSubmit={(e) => {
              e.preventDefault();
              const form = new FormData(e.currentTarget);
              execute(async () => {
                await api("password", {
                  current_password: form.get("current"),
                  password: form.get("new"),
                });
                setModal("");
              });
            }}
          >
            <label>
              Current password
              <input
                name="current"
                type="password"
                required
                autoComplete="current-password"
              />
            </label>
            <label>
              New password
              <input
                name="new"
                type="password"
                minLength={10}
                maxLength={128}
                required
                autoComplete="new-password"
              />
            </label>
            <button className="primary">Change password</button>
          </form>
          <h3>Blocked users</h3>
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
            BroTalk 0.1.7 · Windows
            <br />
            Calls adapt to your connection. Higher sharing quality uses more
            data and processing power.
          </p>
        </Modal>
      )}
      {modal === "owner" && (
        <Modal title="Owner controls" onClose={() => setModal("")}>
          {dialogError && <p role="alert" className="form-error">{dialogError}</p>}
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
                    className="secondary"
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
