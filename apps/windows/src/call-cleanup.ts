import type { api } from "./api";

/** Reused by live call owners and logout's exact-call, captured-token cleanup. */
export async function retryCallEnd(id: string, action: string, request: typeof api,
  shouldStop: (error: unknown) => boolean): Promise<boolean> {
  const deadline = Date.now() + 10000;
  for (let attempt = 0; attempt < 3; attempt++) {
    if (attempt) await new Promise((resolve) => setTimeout(resolve, attempt === 1 ? 250 : 750));
    const remaining = deadline - Date.now();
    if (remaining <= 0) return false;
    let timer: ReturnType<typeof setTimeout> | undefined;
    try {
      await Promise.race([
        request(action, { id }, { timeoutMs: Math.min(3000, remaining) }),
        new Promise<never>((_, reject) => { timer = setTimeout(() => reject(new Error("Call cleanup timed out")), Math.min(3000, remaining)); }),
      ]);
      return true;
    } catch (error) { if (shouldStop(error)) return false; }
    finally { clearTimeout(timer); }
  }
  return false;
}
