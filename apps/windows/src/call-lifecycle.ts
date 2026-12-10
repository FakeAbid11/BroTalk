import { bindSessionApi, isSessionError } from "./api";
import type { api } from "./api";
import type { Call } from "../../../packages/contracts";
import { retryCallEnd } from "./call-cleanup";

export const callCleanupKey = "brotalk.call-cleanup";
type CleanupMarker = { actor: string; callId: string };
type MarkerStorage = Pick<Storage, "getItem" | "setItem" | "removeItem">;

/** A persisted marker permits cleanup only. Capture requires explicit ownership in this process. */
export class OwnedCalls {
  private owned = new Set<string>();
  constructor(private storage: MarkerStorage = localStorage) {}
  owns(actor: string, callId: string) { return this.owned.has(`${actor}:${callId}`); }
  current(actor: string) {
    const prefix = `${actor}:`;
    return [...this.owned].find((key) => key.startsWith(prefix))?.slice(prefix.length);
  }
  private markers(): CleanupMarker[] {
    try {
      const value = JSON.parse(this.storage.getItem(callCleanupKey) || "null");
      return (Array.isArray(value) ? value : value ? [value] : []).filter((item): item is CleanupMarker =>
        typeof item?.actor === "string" && !!item.actor && typeof item.callId === "string" && !!item.callId);
    } catch { return []; }
  }
  identities(actor: string) { return this.markers().filter((item) => item.actor === actor); }
  claim(actor: string, callId: string) {
    const markers = this.markers().filter((item) => item.actor !== actor || item.callId !== callId);
    this.storage.setItem(callCleanupKey, JSON.stringify([...markers, { actor, callId }]));
    this.owned.add(`${actor}:${callId}`);
  }
  release(actor: string, callId: string) { this.owned.delete(`${actor}:${callId}`); }
  reset() { this.owned.clear(); }
  recovery(actor: string): CleanupMarker[] {
    return this.identities(actor).filter((item) => !this.owns(actor, item.callId));
  }
  confirmed(actor: string, callId: string) {
    this.release(actor, callId);
    try {
      const remaining = this.markers().filter((item) => item.actor !== actor || item.callId !== callId);
      if (remaining.length) this.storage.setItem(callCleanupKey, JSON.stringify(remaining));
      else this.storage.removeItem(callCleanupKey);
    } catch {}
  }
  visible(actor: string, call: Call) {
    return this.owns(actor, call.id) || (call.status === "ringing" && call.callee === actor);
  }
}

/** Responses may arrive out of order; a call can only advance towards ended. */
export function newerCall(previous: Call | undefined, incoming: Call): Call {
  if (!previous) return incoming;
  const terminal = (call: Call) => call.status !== "ringing" && call.status !== "active";
  if (terminal(previous)) return previous;
  if (terminal(incoming)) return incoming;
  if (previous.status === "active" && incoming.status === "ringing") return previous;
  return previous.updated_at > incoming.updated_at ? previous : incoming;
}

export function reconcileCalls(previous: Call[], incoming: Call[]): Call[] {
  const merged = incoming.map((call) => newerCall(previous.find((item) => item.id === call.id), call));
  // A snapshot begun before call_start can omit a newly confirmed call. Keep
  // it until a later snapshot supplies its terminal state (calls are retained).
  for (const call of previous) {
    if ((call.status === "ringing" || call.status === "active") && !merged.some((item) => item.id === call.id)) merged.push(call);
  }
  return merged;
}

/** An incoming-ring snapshot is not ownership; only a successful accept grants it. */
export async function acceptOwnedCall(actor: string, callId: string, request: typeof api,
  claim: (actor: string, callId: string) => void, cancelled: () => boolean = () => false,
  cleanup: (actor: string, callId: string) => Promise<unknown> = async () => {}): Promise<Call> {
  const accepted = await request<Call>("call_accept", { id: callId });
  if (accepted.status !== "active") throw new Error("The call was not accepted.");
  claim(actor, callId);
  if (cancelled()) await cleanup(actor, callId);
  return accepted;
}

/** Local termination happens at the caller before this bounded server cleanup. */
export async function endCallRemotely(id: string, action = "call_end", request = bindSessionApi()): Promise<boolean> {
  return retryCallEnd(id, action, request, isSessionError);
}
