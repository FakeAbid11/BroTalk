import { invoke, isTauri } from "@tauri-apps/api/core";
import { createClient } from "@supabase/supabase-js";
import type { Session } from "../../../packages/contracts";
export const serviceUrl = import.meta.env?.VITE_SUPABASE_URL || "";
const publicKey = import.meta.env?.VITE_SUPABASE_PUBLISHABLE_KEY || "";
export const supabase = serviceUrl && publicKey ? createClient(serviceUrl, publicKey, {
  auth: { persistSession: false, autoRefreshToken: false },
}) : null;
let session: Session | null = null;
let revision = 0;
let authentication = 0;
let refreshJob: { revision: number; promise: Promise<void> } | null = null;
let persistence: Promise<unknown> = Promise.resolve();
export class SessionChangedError extends Error {
  constructor() { super("Your session changed. Please try again."); }
}
export class ApiError extends Error {
  constructor(message: string, readonly status: number) { super(message); }
}
export const sessionRevision = () => revision;
export const isSessionCurrent = (owner: number) => owner === revision;
export const isSessionError = (error: unknown) => error instanceof SessionChangedError ||
  (error instanceof ApiError && (error.status === 401 || error.status === 403));
function assertOwner(owner: number) {
  if (!isSessionCurrent(owner)) throw new SessionChangedError();
}
function persist(owner: number) {
  const value = session ? JSON.stringify(session) : null;
  const token = session?.access_token;
  const job = persistence.catch(() => {}).then(async () => {
    if (!isSessionCurrent(owner)) return;
    if (isTauri()) await invoke("save_session", { value });
    else sessionStorage.setItem("brotalk.session", value || "null");
    if (isSessionCurrent(owner)) await supabase?.realtime.setAuth(token || "");
  });
  persistence = job;
  return job;
}
function expired() {
  if (typeof window !== "undefined") window.dispatchEvent(new Event("brotalk-session-expired"));
}
export async function restoreSession() {
  const owner = revision;
  try {
    const value = isTauri() ? await invoke<string | null>("load_session") : sessionStorage.getItem("brotalk.session");
    assertOwner(owner);
    try {
      session = value ? JSON.parse(value) : null;
      if (session && (!session.user?.id || !session.access_token || !session.refresh_token || !Number.isFinite(session.expires_at)))
        throw new Error("Invalid stored session");
    } catch { await setSession(null); return null; }
    await refresh(owner);
    assertOwner(owner);
    if (session) await supabase?.realtime.setAuth(session.access_token);
  } catch (error) {
    if (isSessionCurrent(owner) && isSessionError(error)) await setSession(null);
    // A temporary network failure keeps the stored account available offline.
  }
  return session;
}
export async function setSession(value: Session | null) {
  session = value;
  const owner = ++revision;
  authentication++;
  refreshJob = null;
  return persist(owner);
}
export function currentSession() { return session; }
type RequestOptions = { timeoutMs?: number; signal?: AbortSignal };
async function raw(action: string, body: Record<string, unknown>, token?: string, options: RequestOptions = {}) {
  const timeout = AbortSignal.timeout(options.timeoutMs ?? 30000);
  const response = await fetch(`${serviceUrl}/functions/v1/api`, {
    method: "POST",
    headers: { "Content-Type": "application/json", apikey: publicKey,
      ...(token ? { Authorization: `Bearer ${token}` } : {}) },
    body: JSON.stringify({ action, body }),
    signal: options.signal ? AbortSignal.any([options.signal, timeout]) : timeout,
  });
  const data = await response.json();
  if (!response.ok) throw new ApiError(data.error || "Connection failed", response.status);
  return data;
}
async function refresh(owner: number) {
  assertOwner(owner);
  if (!session || session.expires_at * 1000 > Date.now() + 60000) return;
  if (!refreshJob || refreshJob.revision !== owner) {
    const ownedSession = session;
    const job = { revision: owner, promise: Promise.resolve() };
    job.promise = (async () => {
      try {
        const data = await raw("refresh", { refresh_token: ownedSession.refresh_token });
        assertOwner(owner);
        session = data.session;
        await persist(owner);
        assertOwner(owner);
      } catch (error) {
        if (isSessionCurrent(owner) && error instanceof ApiError && error.status === 401) {
          const clearing = setSession(null);
          expired();
          await clearing;
        }
        throw error;
      } finally { if (refreshJob === job) refreshJob = null; }
    })();
    refreshJob = job;
  }
  await refreshJob.promise;
  assertOwner(owner);
}
function bounded<T>(operation: Promise<T>, signal: AbortSignal): Promise<T> {
  return new Promise<T>((resolve, reject) => {
    const abort = () => reject(signal.reason);
    operation.then(resolve, reject).finally(() => signal.removeEventListener("abort", abort));
    if (signal.aborted) reject(signal.reason);
    else signal.addEventListener("abort", abort, { once: true });
  });
}
function ownedApi<T>(owner: number, action: string, body: Record<string, unknown>, options: RequestOptions = {}): Promise<T> {
  const timeout = AbortSignal.timeout(options.timeoutMs ?? 30000);
  const signal = options.signal ? AbortSignal.any([options.signal, timeout]) : timeout;
  return bounded(performOwnedApi<T>(owner, action, body, { ...options, signal }), signal);
}
async function performOwnedApi<T>(owner: number, action: string, body: Record<string, unknown>, options: RequestOptions): Promise<T> {
  assertOwner(owner);
  options.signal?.throwIfAborted();
  await refresh(owner);
  assertOwner(owner);
  options.signal?.throwIfAborted();
  const token = session?.access_token;
  let result: T;
  try { result = await raw(action, body, token, options); }
  catch (error) {
    assertOwner(owner);
    options.signal?.throwIfAborted();
    if (error instanceof ApiError && error.status === 401 && token && token === session?.access_token) {
      const clearing = setSession(null);
      expired();
      await clearing;
    }
    throw error;
  }
  assertOwner(owner);
  options.signal?.throwIfAborted();
  if (action === "password") {
    const clearing = setSession(null);
    expired();
    await clearing;
  }
  return result;
}
export function api<T = unknown>(action: string, body: Record<string, unknown> = {}, options?: RequestOptions): Promise<T> {
  return ownedApi<T>(revision, action, body, options);
}
/** A call or background worker can never send using a subsequent account. */
export function bindSessionApi(): typeof api {
  const owner = revision;
  return <T = unknown>(action: string, body: Record<string, unknown> = {}, options?: RequestOptions) =>
    ownedApi<T>(owner, action, body, options);
}
export async function authenticate(action: string, body: Record<string, unknown>) {
  const owner = revision, attempt = ++authentication;
  const data = await raw(action, body);
  assertOwner(owner);
  if (attempt !== authentication) throw new SessionChangedError();
  if (data.session) {
    const saved = setSession(data.session), authenticated = revision;
    await saved;
    assertOwner(authenticated);
  }
  return data;
}
export async function logout() {
  const token = session?.access_token;
  const clearing = setSession(null); // Invalidate requests before any network or storage wait.
  expired();
  if (token) void raw("logout", {}, token, { timeoutMs: 3000 }).catch(() => {});
  await clearing;
}
