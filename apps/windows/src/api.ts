import { invoke, isTauri } from "@tauri-apps/api/core";
import { createClient } from "@supabase/supabase-js";
import type { Session } from "../../../packages/contracts";
export const serviceUrl = import.meta.env?.VITE_SUPABASE_URL || "";
const publicKey = import.meta.env?.VITE_SUPABASE_PUBLISHABLE_KEY || "";
export const supabase =
  serviceUrl && publicKey
    ? createClient(serviceUrl, publicKey, {
        auth: { persistSession: false, autoRefreshToken: false },
      })
    : null;
let session: Session | null = null;
let refreshJob: Promise<void> | null = null;
async function save() {
  if (isTauri())
    await invoke("save_session", {
      value: session ? JSON.stringify(session) : null,
    });
  else sessionStorage.setItem("brotalk.session", JSON.stringify(session));
}
export async function restoreSession() {
  try {
    const value = isTauri()
      ? await invoke<string | null>("load_session")
      : sessionStorage.getItem("brotalk.session");
    session = value ? JSON.parse(value) : null;
    if (session) {
      await refresh();
      await supabase?.realtime.setAuth(session!.access_token);
    }
  } catch {
    session = null;
  }
  return session;
}
export async function setSession(value: Session | null) {
  session = value;
  await save();
  if (value) await supabase?.realtime.setAuth(value.access_token);
}
export function currentSession() {
  return session;
}
async function raw(
  action: string,
  body: Record<string, unknown>,
  token?: string,
) {
  const response = await fetch(`${serviceUrl}/functions/v1/api`, {
    method: "POST",
    headers: {
      "Content-Type": "application/json",
      apikey: publicKey,
      ...(token ? { Authorization: `Bearer ${token}` } : {}),
    },
    body: JSON.stringify({ action, body }),
    signal: AbortSignal.timeout(30000),
  });
  const data = await response.json();
  if (!response.ok) {
    if (response.status === 401 && session) {
      await setSession(null);
      window.dispatchEvent(new Event("brotalk-session-expired"));
    }
    throw new Error(data.error || "Connection failed");
  }
  return data;
}
async function refresh() {
  if (!session || session.expires_at * 1000 > Date.now() + 60000) return;
  if (!refreshJob)
    refreshJob = (async () => {
      const data = await raw("refresh", {
        refresh_token: session!.refresh_token,
      });
      await setSession(data.session);
    })().finally(() => {
      refreshJob = null;
    });
  await refreshJob;
}
export async function api<T = unknown>(
  action: string,
  body: Record<string, unknown> = {},
): Promise<T> {
  await refresh();
  const result = await raw(action, body, session?.access_token);
  if (action === "password") {
    await setSession(null);
    window.dispatchEvent(new Event("brotalk-session-expired"));
  }
  return result;
}
export async function authenticate(
  action: string,
  body: Record<string, unknown>,
) {
  const data = await raw(action, body);
  if (data.session) await setSession(data.session);
  return data;
}
export async function logout() {
  try {
    await api("logout");
  } finally {
    await setSession(null);
  }
}
