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
export interface Message {
  id: string;
  sender: string;
  recipient: string;
  body: string;
  created_at: string;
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
export function mergeMessages(
  existing: Message[],
  incoming: Message[],
): Message[] {
  const items = new Map(existing.map((m) => [m.id, m]));
  for (const message of incoming) items.set(message.id, message);
  return [...items.values()].sort(
    (a, b) =>
      a.created_at.localeCompare(b.created_at) || a.id.localeCompare(b.id),
  );
}
