import {
  useEffect,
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
  mergeMessages,
  otherParty,
  type Call,
  type Message,
  type Profile,
  type Snapshot,
} from "../../../packages/contracts";
import {
  api,
  authenticate,
  currentSession,
  logout,
  restoreSession,
  serviceUrl,
  supabase,
} from "./api";
import { CallMedia, type MediaState } from "./media";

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
  pressed,
}: {
  title: string;
  children: ReactNode;
  onClick: () => void;
  danger?: boolean;
  pressed?: boolean;
}) {
  return (
    <button
      className={`icon-button ${danger ? "danger" : ""}`}
      title={title}
      aria-label={title}
      aria-pressed={pressed}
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
  return (
    <div className="overlay" onClick={onClose}>
      <section
        className="modal"
        role="dialog"
        aria-modal="true"
        aria-label={title}
        onClick={(e) => e.stopPropagation()}
      >
        <header>
          <h2>{title}</h2>
          <IconButton title="Close" onClick={onClose}>
            <X size={20} />
          </IconButton>
        </header>
        {children}
      </section>
    </div>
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
}: {
  call: Call;
  me: string;
  name: string;
  onChange: () => void;
  onError: (s: string) => void;
}) {
  const controller = useRef<CallMedia | null>(null);
  const [media, setMedia] = useState<MediaState | null>(null),
    [quality, setQuality] = useState("Auto"),
    [fps, setFps] = useState(30),
    [devices, setDevices] = useState<MediaDeviceInfo[]>([]);
  useEffect(() => {
    if (call.status !== "active") return;
    const c = new CallMedia(call, me, setMedia);
    controller.current = c;
    void c.start();
    const h = setInterval(
      () =>
        void api<Call>("call_heartbeat", { id: call.id })
          .then((updated) => {
            void c.update(updated);
            if (updated.status !== "active") onChange();
          })
          .catch(() => {}),
      20000,
    );
    void navigator.mediaDevices.enumerateDevices().then(setDevices);
    return () => {
      clearInterval(h);
      c.stop();
      controller.current = null;
    };
  }, [call.id, call.status, me]);
  useEffect(() => {
    void controller.current?.update(call);
  }, [call]);
  useEffect(() => {
    if (call.status !== "ringing") return;
    const remaining = Date.parse(call.created_at) + 45100 - Date.now();
    const timeout = setTimeout(onChange, Math.max(0, Math.min(45100, remaining)));
    return () => clearTimeout(timeout);
  }, [call.id, call.status]);
  const execute = (fn: () => Promise<unknown>) =>
    void fn().catch((e) => onError(e.message));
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
              onClick={() =>
                execute(async () => {
                  await api("call_accept", { id: call.id });
                  onChange();
                })
              }
            >
              <Phone size={20} /> Accept
            </button>
          )}
          <button
            className="destructive"
            onClick={() =>
              execute(async () => {
                await api(call.callee === me ? "call_decline" : "call_end", {
                  id: call.id,
                });
                onChange();
              })
            }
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
            defaultValue=""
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
          title={media?.sharing ? "Stop sharing" : "Share screen"}
          onClick={() => execute(() => controller.current!.share(quality, fps))}
        >
          <MonitorUp />
        </IconButton>
        <IconButton
          title="End call"
          danger
          onClick={() =>
            execute(async () => {
              controller.current?.stop();
              await api("call_end", { id: call.id });
              onChange();
            })
          }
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
    [selected, setSelected] = useState<string | null>(null),
    [messages, setMessages] = useState<Message[]>([]),
    [text, setText] = useState(""),
    [error, setError] = useState(""),
    [modal, setModal] = useState(""),
    [tab, setTab] = useState("all"),
    [search, setSearch] = useState(""),
    [lookup, setLookup] = useState<Profile | null>(null),
    [ownerUsers, setOwnerUsers] = useState<Profile[]>([]),
    [invites, setInvites] = useState<
      { id: string; used: boolean; revoked: boolean; expires_at: string }[]
    >([]),
    [generated, setGenerated] = useState(""),
    [more, setMore] = useState(true),
    [connection, setConnection] = useState("Connecting");
  const bottom = useRef<HTMLDivElement>(null),
    selectedRef = useRef(selected),
    snapshotRef = useRef(snapshot),
    lastTyping = useRef(0),
    fetching = useRef(false),
    lastCalls = useRef(new Set<string>()),
    lastMessage = useRef("");
  selectedRef.current = selected;
  snapshotRef.current = snapshot;
  async function refresh() {
    if (fetching.current || !currentSession()) return;
    fetching.current = true;
    try {
      const data = await api<Snapshot>("snapshot");
      setSnapshot(data);
      setConnection("Connected");
      const peer = selectedRef.current;
      if (peer) {
        const incoming = await api<Message[]>("messages", { peer });
        if (selectedRef.current === peer && currentSession()) {
          setMessages((existing) => mergeMessages(existing, incoming));
          if (incoming.at(-1)?.id !== lastMessage.current) {
            lastMessage.current = incoming.at(-1)?.id || "";
            await api("read", { peer });
          }
        }
      }
      const c = activeCall(data.calls);
      if (
        c?.callee === data.me.id &&
        c.status === "ringing" &&
        !lastCalls.current.has(c.id)
      ) {
        lastCalls.current.add(c.id);
        void notify(
          "Incoming call",
          `${data.people.find((p) => p.id === c.caller)?.username || "A friend"} is calling.`,
        );
      }
    } catch (e) {
      setConnection("Reconnecting");
      setError((e as Error).message);
    } finally {
      fetching.current = false;
    }
  }
  async function notify(title: string, body: string) {
    if (!isTauri() || document.hasFocus()) return;
    const n = await import("@tauri-apps/plugin-notification");
    if (await n.isPermissionGranted()) n.sendNotification({ title, body });
  }
  useEffect(() => {
    void restoreSession().then((s) => {
      setSignedIn(!!s);
      setReady(true);
    });
  }, []);
  useEffect(() => {
    const expired = () => {
      setSignedIn(false);
      setSnapshot(null);
      setSelected(null);
      setMessages([]);
      setText("");
      setModal("");
      setGenerated("");
      setOwnerUsers([]);
      setInvites([]);
      lastCalls.current.clear();
    };
    window.addEventListener("brotalk-session-expired", expired);
    return () => window.removeEventListener("brotalk-session-expired", expired);
  }, []);
  useEffect(() => {
    if (!signedIn) return;
    void refresh();
    void api("presence").catch(() => {});
    const timer = setInterval(() => void refresh(), 60000),
      presence = setInterval(() => void api("presence").catch(() => {}), 60000);
    let scheduled: ReturnType<typeof setTimeout> | undefined;
    const channel = supabase
      ?.channel(`updates-${currentSession()?.user.id}`)
      .on("postgres_changes", { event: "*", schema: "public" }, (payload) => {
        if (payload.table === "messages") {
          const message = payload.new as Message;
          if (
            message.recipient === currentSession()?.user.id &&
            message.sender !== selectedRef.current
          )
            void notify("New message", "A friend sent you a message.");
        }
        clearTimeout(scheduled);
        scheduled = setTimeout(() => void refresh(), 200);
      })
      .subscribe();
    const focus = () => void refresh();
    window.addEventListener("focus", focus);
    window.addEventListener("online", focus);
    return () => {
      clearTimeout(scheduled);
      clearInterval(timer);
      clearInterval(presence);
      if (channel) void supabase?.removeChannel(channel);
      window.removeEventListener("focus", focus);
      window.removeEventListener("online", focus);
    };
  }, [signedIn]);
  useEffect(() => {
    setMessages([]);
    setMore(true);
    lastMessage.current = "";
    if (!selected) return;
    let cancelled = false;
    void api<Message[]>("messages", { peer: selected })
      .then((data) => {
        if (!cancelled) {
          setMessages(data);
          setMore(data.length === 50);
          void api("read", { peer: selected });
        }
      })
      .catch((e) => setError(e.message));
    return () => {
      cancelled = true;
    };
  }, [selected]);
  useEffect(() => {
    bottom.current?.scrollIntoView({ behavior: "smooth" });
  }, [messages.at(-1)?.id]);
  const me = snapshot?.me,
    peer = snapshot?.people.find((p) => p.id === selected),
    call = snapshot ? activeCall(snapshot.calls) : undefined;
  const execute = (fn: () => Promise<unknown>) =>
    void fn()
      .then(() => refresh())
      .catch((e) => setError(e.message));
  async function send(e: FormEvent) {
    e.preventDefault();
    if (!selected || !text.trim() || !me) return;
    const value = text;
    setText("");
    const optimistic: Message = {
      id: crypto.randomUUID(),
      sender: me.id,
      recipient: selected,
      body: value,
      created_at: new Date().toISOString(),
      pending: true,
    };
    setMessages((m) => mergeMessages(m, [optimistic]));
    await deliver(optimistic);
  }
  async function deliver(m: Message) {
    try {
      const saved = await api<Message>("send", {
        id: m.id,
        peer: m.recipient,
        body: m.body,
      });
      setMessages((all) => mergeMessages(all, [saved]));
    } catch (e) {
      setMessages((all) =>
        all.map((item) =>
          item.id === m.id ? { ...item, pending: false, failed: true } : item,
        ),
      );
      setError((e as Error).message);
    }
  }
  async function owner() {
    setModal("owner");
    setGenerated("");
    setOwnerUsers(await api("owner_users"));
    setInvites(await api("owner_invites"));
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
          <button title="Owner controls" onClick={() => execute(owner)}>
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
            onClick={() =>
              execute(async () => {
                await logout();
                setSignedIn(false);
                setSnapshot(null);
                setSelected(null);
              })
            }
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
                    await api("call_start", { peer: peer.id, kind: "voice" });
                  })
                }
              >
                <Phone size={21} />
              </IconButton>
              <IconButton
                title="Video call"
                onClick={() =>
                  execute(async () => {
                    await api("call_start", { peer: peer.id, kind: "video" });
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
          />
        )}
        {peer ? (
          <>
            <div className="message-list">
              {more && messages.length > 0 && (
                <button
                  className="load-more"
                  onClick={() =>
                    execute(async () => {
                      const first = messages[0];
                      const older = await api<Message[]>("messages", {
                        peer: selected,
                        before: first.created_at,
                        before_id: first.id,
                      });
                      setMessages((m) => mergeMessages(older, m));
                      setMore(older.length === 50);
                    })
                  }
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
          <p>Enter your friend’s exact username</p>
          <form
            onSubmit={(e) => {
              e.preventDefault();
              execute(async () => {
                const person = await api<Profile | null>("lookup", {
                  username: search,
                });
                setLookup(person);
                if (!person) setError("No user found with that username.");
              });
            }}
          >
            <label>
              Username
              <input
                value={search}
                maxLength={24}
                onChange={(e) => setSearch(e.target.value)}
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
                    await api("request", { peer: lookup.id });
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
                {snapshot.people.find((p) => p.id === id)?.username ||
                  id.slice(0, 8)}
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
            BroTalk 0.1.5 · Windows
            <br />
            Calls adapt to your connection. Higher sharing quality uses more
            data and processing power.
          </p>
        </Modal>
      )}
      {modal === "owner" && (
        <Modal title="Owner controls" onClose={() => setModal("")}>
          <p>Invite people you trust. Each code creates one account.</p>
          <button
            className="primary"
            onClick={() =>
              execute(async () => {
                setGenerated(
                  (await api<{ code: string }>("owner_invite")).code,
                );
                setInvites(await api("owner_invites"));
              })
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
                    execute(async () => {
                      await api("owner_revoke", { hash: i.id });
                      setInvites(await api("owner_invites"));
                    })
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
                      execute(async () => {
                        setGenerated(
                          (
                            await api<{ code: string }>("owner_reset", {
                              peer: p.id,
                            })
                          ).code,
                        );
                      })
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
                        execute(async () => {
                          await api("owner_disable", {
                            peer: p.id,
                            disabled: !p.disabled,
                          });
                          setOwnerUsers(await api("owner_users"));
                        });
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
