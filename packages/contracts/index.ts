export interface Profile {
  id: string;
  username: string;
  disabled: boolean;
  last_seen: string | null;
  typing_peer: string | null;
  typing_at: string | null;
  owner?: boolean;
}
export interface Friendship {
  id: string;
  requester: string;
  recipient: string;
  status: "pending" | "accepted";
}
export interface MessagePreview {
  id: string;
  sender: string;
  body: string;
  revision: number;
  deleted_at?: string | null;
}
export interface Message {
  id: string;
  sender: string;
  recipient: string;
  body: string;
  created_at: string;
  revision?: number;
  sync_revision?: number;
  reactions?: { user_id: string; emoji: string }[];
  edited_at?: string | null;
  deleted_at?: string | null;
  reply_to?: string | null;
  reply?: MessagePreview | null;
  pending?: boolean;
  failed?: boolean;
}
export type CallStatus = "ringing" | "active" | "ended" | "declined" | "missed";
export interface Call {
  id: string;
  caller: string;
  callee: string;
  kind: "voice" | "video";
  status: CallStatus;
  transport: "direct" | "livekit";
  created_at: string;
  updated_at: string;
  caller_sharing?: boolean;
  callee_sharing?: boolean;
}
export interface Snapshot {
  me: Profile;
  people: Profile[];
  friends: Friendship[];
  blocks: string[];
  blocked_profiles?: Pick<Profile, "id" | "username">[];
  unread: Record<string, number>;
  unread_latest?: Record<string, MessagePosition>;
  calls: Call[];
}
export interface Session {
  access_token: string;
  refresh_token: string;
  expires_at: number;
  user: { id: string };
}
export interface Signal {
  id: number;
  sender: string;
  payload: {
    type: string;
    sdp?: string;
    candidate?: RTCIceCandidateInit;
    stream?: string;
    source?: string;
  };
}
export function otherParty(call: Call, me: string) {
  return call.caller === me ? call.callee : call.caller;
}
export function activeCall(calls: Call[]) {
  return calls.find((c) => c.status === "ringing" || c.status === "active");
}
export function previewOf(message: Message): MessagePreview {
  const { id, sender, revision, body, deleted_at } = message;
  return { id, sender, revision: revision ?? 0, deleted_at,
    body: deleted_at ? "Message deleted" : Array.from(body).slice(0, 160).join("") };
}
export type MessagePosition = Pick<Message, "id" | "created_at">;
export function messageOrder(a: MessagePosition, b: MessagePosition) {
  return a.created_at.localeCompare(b.created_at) || a.id.localeCompare(b.id);
}
export function mergeMessages(
  existing: Message[],
  incoming: Message[],
): Message[] {
  const items = new Map(existing.map((m) => [m.id, m]));
  // Quotes have their own revisions. A history page or send response can
  // arrive after an edit, even when the reply itself hasn't changed.
  const previews = new Map<string, MessagePreview>();
  for (const message of [...existing, ...incoming]) {
    const quote = message.reply;
    if (quote && quote.revision > (previews.get(quote.id)?.revision ?? -1))
      previews.set(quote.id, quote);
  }
  for (const message of incoming) {
    const current = items.get(message.id);
    if (current && (current.revision ?? 0) > (message.revision ?? 0)) continue;
    if (current && !current.pending && !current.failed && (message.pending || message.failed)) continue;
    items.set(message.id, message);
  }
  for (const [id, preview] of previews) {
    const source = items.get(id);
    if (source && (source.revision ?? 0) >= preview.revision)
      previews.set(id, previewOf(source));
  }
  for (const [id, message] of items) {
    const reply = message.reply_to && previews.get(message.reply_to);
    if (reply && reply !== message.reply) items.set(id, { ...message, reply });
  }
  return [...items.values()].sort(messageOrder);
}
