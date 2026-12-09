import { bindSessionApi, isSessionError } from "./api";
import type { Call } from "../../../packages/contracts";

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

/** Local termination happens at the caller before this bounded server cleanup. */
export async function endCallRemotely(id: string, action = "call_end", request = bindSessionApi()) {
  const deadline = Date.now() + 10000;
  for (let attempt = 0; attempt < 3; attempt++) {
    if (attempt) await new Promise((resolve) => setTimeout(resolve, attempt === 1 ? 250 : 750));
    const remaining = deadline - Date.now();
    if (remaining <= 0) return;
    let timer: ReturnType<typeof setTimeout> | undefined;
    try {
      await Promise.race([
        request(action, { id }, { timeoutMs: Math.min(3000, remaining) }),
        new Promise<never>((_, reject) => { timer = setTimeout(() => reject(new Error("Call cleanup timed out")), Math.min(3000, remaining)); }),
      ]);
      return;
    } catch (error) { if (isSessionError(error)) return; }
    finally { clearTimeout(timer); }
  }
}
