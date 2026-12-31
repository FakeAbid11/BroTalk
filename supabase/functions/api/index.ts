import { updateBucket, updateParts } from "./updates.ts";
import { createClient } from "npm:@supabase/supabase-js@2.89.0";
import { AccessToken, RoomServiceClient } from "npm:livekit-server-sdk@2.15.0";
import { SignJWT, importPKCS8, decodeJwt } from "npm:jose@6.1.3";
import { internalEmail, password, username } from "./validation.ts";
import { delivery, pushFailures, roomFailure, resolvesRing } from "./delivery.ts";

declare const EdgeRuntime: {
  waitUntil<T>(promise: Promise<T>): Promise<T>;
};

const url = Deno.env.get("SUPABASE_URL")!;
const keys = (name: string, legacy: string) => {
  const raw = Deno.env.get(name);
  return raw
    ? (Object.values(JSON.parse(raw))[0] as string)
    : Deno.env.get(legacy)!;
};
const admin = createClient(
  url,
  keys("SUPABASE_SECRET_KEYS", "SUPABASE_SERVICE_ROLE_KEY"),
  { auth: { persistSession: false, autoRefreshToken: false } },
);
const publicKey = keys("SUPABASE_PUBLISHABLE_KEYS", "SUPABASE_ANON_KEY");
const headers = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Headers":
    "authorization, apikey, content-type, x-client-info",
  "Access-Control-Allow-Methods": "POST, OPTIONS",
  "Content-Type": "application/json",
  "Cache-Control": "no-store",
};
const hash = async (s: string) =>
  Array.from(
    new Uint8Array(
      await crypto.subtle.digest("SHA-256", new TextEncoder().encode(s)),
    ),
  )
    .map((v) => v.toString(16).padStart(2, "0"))
    .join("");
async function rpc(name: string, args: Record<string, unknown> = {}) {
  const { data, error } = await admin.rpc(name, args);
  if (error) throw new Error(error.message);
  return data;
}
const authClient = () =>
  createClient(url, publicKey, {
    auth: { persistSession: false, autoRefreshToken: false },
  });
async function livekitCleanup(call: Record<string, string>) {
  if (call.transport !== "livekit") return;
  let failedRemovals = 0;
  try {
    const service = new RoomServiceClient(
      Deno.env.get("LIVEKIT_URL")!.replace("wss:", "https:"),
      Deno.env.get("LIVEKIT_API_KEY"),
      Deno.env.get("LIVEKIT_API_SECRET"),
    );
    const removals = await Promise.allSettled(
      [call.caller, call.callee].map((identity) =>
        service.removeParticipant(call.id, identity),
      ),
    );
    failedRemovals = removals.filter((item) => item.status === "rejected").length;
    await service.deleteRoom(call.id);
  } catch (error) {
    const status = roomFailure(error);
    if (status !== null) {
      console.error("LiveKit room cleanup failed", { status, failedRemovals });
    }
  }
}
async function cleanupClosedRooms(user: string) {
  const calls = await rpc("closed_call_rooms", { p_user: user });
  await Promise.all(calls.map(livekitCleanup));
}
let firebaseToken = "";
let firebaseExpiry = 0;
async function push(
  user: string,
  title: string,
  body: string,
  data: Record<string, string>,
) {
  const raw = Deno.env.get("FIREBASE_SERVICE_ACCOUNT_JSON");
  if (!raw) return;
  const sa = JSON.parse(raw);
  const tokens = await rpc("push_devices", { p_user: user });
  if (!tokens.length) return;
  if (Date.now() > firebaseExpiry) {
    const assertion = await new SignJWT({
      scope: "https://www.googleapis.com/auth/firebase.messaging",
    })
      .setProtectedHeader({ alg: "RS256" })
      .setIssuer(sa.client_email)
      .setAudience("https://oauth2.googleapis.com/token")
      .setIssuedAt()
      .setExpirationTime("1h")
      .sign(await importPKCS8(sa.private_key, "RS256"));
    const r = await fetch("https://oauth2.googleapis.com/token", {
      method: "POST",
      body: new URLSearchParams({
        grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer",
        assertion,
      }),
    });
    if (!r.ok) throw new Error("Push authentication failed");
    const t = await r.json();
    firebaseToken = t.access_token;
    firebaseExpiry = Date.now() + 3000000;
  }
  const failures = await pushFailures(
    tokens.map((token: string) =>
      fetch(
        `https://fcm.googleapis.com/v1/projects/${sa.project_id}/messages:send`,
        {
          method: "POST",
          headers: {
            Authorization: `Bearer ${firebaseToken}`,
            "Content-Type": "application/json",
          },
          body: JSON.stringify({
            message: {
              token,
              data: { title, body, ...data },
              android: {
                priority: "HIGH",
                ttl: data.type === "call" ? "40s" : "86400s",
              },
            },
          }),
        },
      )
    ),
  );
  if (Object.keys(failures).length) {
    console.error("Firebase delivery failed", { type: data.type, failures });
  }
}
Deno.serve(async (req) => {
  if (req.method === "OPTIONS") return new Response(null, { headers });
  if (req.method !== "POST")
    return Response.json({ error: "POST required" }, { status: 405, headers });
  try {
    if (Number(req.headers.get("content-length") || 0) > 90000)
      throw new Error("Request too large");
    const raw = await req.text();
    if (raw.length > 90000) throw new Error("Request too large");
    const { action, body = {} } = JSON.parse(raw);
    if (typeof action !== "string" || typeof body !== "object" || !body)
      throw new Error("Invalid request");
    if (
      ["register", "login", "refresh", "reset", "bootstrap"].includes(action)
    ) {
      const ip =
        req.headers.get("x-forwarded-for")?.split(",")[0]?.trim() || "unknown";
      if (
        !(await rpc("rate_limit", {
          p_key: `auth:${await hash(ip)}`,
          p_limit: 30,
          p_seconds: 600,
        }))
      )
        return Response.json(
          { error: "Too many attempts. Try again later." },
          { status: 429, headers },
        );
      if (action === "refresh") {
        const { data, error } = await authClient().auth.refreshSession({
          refresh_token: body.refresh_token,
        });
        if (error || !data.session)
          return Response.json(
            { error: "Session expired. Please log in again." },
            { status: 401, headers },
          );
        return Response.json(data, { headers });
      }
      const name = username(body.username);
      if (action === "login") {
        const { data, error } = await authClient().auth.signInWithPassword({
          email: internalEmail(name),
          password: body.password,
        });
        if (error) throw new Error("Incorrect username or password");
        try {
          await rpc("command", { p_actor: data.user.id, p_action: "presence" });
        } catch {
          throw new Error("Account unavailable");
        }
        return Response.json(data, { headers });
      }
      const pass = password(body.password);
      if (action === "reset") {
        const id = await rpc("consume_reset", {
          p_username: name,
          p_hash: await hash(String(body.code || "")),
        });
        const { error } = await admin.auth.admin.updateUserById(id, {
          password: pass,
        });
        if (error) throw new Error("Password reset failed; request a new code");
        await cleanupClosedRooms(id);
        return Response.json({ ok: true }, { headers });
      }
      const bootstrap = action === "bootstrap";
      if (bootstrap) {
        const expected = Deno.env.get("OWNER_SETUP_CODE");
        if (
          !expected ||
          (await hash(String(body.code || ""))) !== (await hash(expected))
        )
          throw new Error("Owner setup code invalid");
      }
      const codeHash = await hash(String(body.code || ""));
      await rpc("reserve_registration", {
        p_username: name,
        p_hash: codeHash,
        p_bootstrap: bootstrap,
      });
      let id: string | undefined;
      try {
        const { data, error } = await admin.auth.admin.createUser({
          email: internalEmail(name),
          password: pass,
          email_confirm: true,
        });
        if (error) throw new Error("Could not create account");
        id = data.user.id;
        await rpc("finish_registration", {
          p_username: name,
          p_user: id,
          p_bootstrap: bootstrap,
        });
      } catch (e) {
        if (id) await admin.auth.admin.deleteUser(id);
        await rpc("cancel_registration", { p_username: name });
        throw e;
      }
      const { data, error } = await authClient().auth.signInWithPassword({
        email: internalEmail(name),
        password: pass,
      });
      if (error) throw new Error("Account created. Please log in.");
      return Response.json(data, { headers });
    }
    const token = req.headers.get("authorization")?.replace(/^Bearer /i, "");
    if (!token)
      return Response.json(
        { error: "Sign in required" },
        { status: 401, headers },
      );
    const {
      data: { user },
      error,
    } = await admin.auth.getUser(token);
    if (error || !user)
      return Response.json(
        { error: "Session expired" },
        { status: 401, headers },
      );
    if (
      !(await rpc("validate_session", {
        p_user: user.id,
        p_issued: decodeJwt(token).iat || 0,
      }))
    )
      return Response.json(
        { error: "Session expired. Please log in again." },
        { status: 401, headers },
      );
    if (
      !(await rpc("rate_limit", {
        p_key: `user:${user.id}`,
        p_limit: 300,
        p_seconds: 60,
      }))
    )
      return Response.json(
        { error: "Slow down and try again" },
        { status: 429, headers },
      );
    if (action === "update") {
      const bucket = admin.storage.from(updateBucket);
      const { data: file, error: missing } = await bucket.download("latest.json");
      if (missing || !file || file.size > 4096) throw new Error("Updates unavailable");
      const update = updateParts(body.platform, body.version, JSON.parse(await file.text()));
      if (!update) return Response.json({ available: false }, { headers });
      const { paths, ...info } = update;
      const { data: links, error: failed } = await bucket.createSignedUrls(paths, 1800);
      if (failed || !links) throw new Error("Updates unavailable");
      const urls = paths.map((path) => {
        const link = links.find((item) => item.path === path && !item.error);
        if (!link?.signedUrl) throw new Error("Updates unavailable");
        return link.signedUrl;
      });
      return Response.json({ available: true, ...info, urls }, { headers });
    }
    if (action === "password") {
      password(body.password);
      const { error } = await authClient().auth.signInWithPassword({
        email: user.email!,
        password: body.current_password,
      });
      if (error) throw new Error("Current password incorrect");
      const r = await admin.auth.admin.updateUserById(user.id, {
        password: body.password,
      });
      if (r.error) throw new Error("Password change failed");
      await rpc("invalidate_sessions", { p_user: user.id });
      await cleanupClosedRooms(user.id);
      return Response.json({ ok: true }, { headers });
    }
    if (action === "logout") {
      await admin.auth.admin.signOut(token, "local");
      return Response.json({ ok: true }, { headers });
    }
    const saved = action === "send"
      ? await rpc("send_message", { p_actor: user.id, p_body: body })
      : await rpc("command", { p_actor: user.id, p_action: action, p_body: body });
    const { response: result, notify } = delivery(action, saved);
    if (action === "call_token") {
      if (result.transport !== "livekit")
        throw new Error("Fallback not active");
      const t = new AccessToken(
        Deno.env.get("LIVEKIT_API_KEY"),
        Deno.env.get("LIVEKIT_API_SECRET"),
        { identity: user.id, ttl: "10m" },
      );
      t.addGrant({
        roomJoin: true,
        room: result.id,
        canPublish: true,
        canSubscribe: true,
        canPublishData: false,
      });
      return Response.json(
        { url: Deno.env.get("LIVEKIT_URL"), token: await t.toJwt() },
        { headers },
      );
    }
    const resolved = resolvesRing(action, result);
    if (notify || resolved) {
      const recipient = action === "send" ? body.peer : result.callee;
      const job = push(
        recipient,
        action === "send" ? "New message" : resolved ? "Call updated" : "Incoming call",
        action === "send"
          ? "Open BroTalk to read your message."
          : resolved ? "" : "A friend is calling you.",
        {
          type: action === "send" ? "message" : "call",
          recipient,
          peer: action === "send" ? user.id : result.caller,
          ...(resolved ? { resolved: "true" } : {}),
          id: result.id,
        },
      );
      // Keep notification delivery alive after the API response without delaying chat.
      const handled = job.catch(() => console.error("Notification setup failed", {
        type: action === "send" ? "message" : "call",
      }));
      if (typeof EdgeRuntime !== "undefined") EdgeRuntime.waitUntil(handled);
      else await handled;
    }
    if (action === "call_end") await livekitCleanup(result);
    if (action === "block" || action === "remove")
      await cleanupClosedRooms(user.id);
    if (action === "owner_disable" && body.disabled)
      await cleanupClosedRooms(body.peer);
    if (action === "owner_disable" && body.disabled) {
      const { data } = await admin.auth.admin.getUserById(body.peer);
      if (data.user)
        await admin.auth.admin.updateUserById(body.peer, {
          ban_duration: "876000h",
        });
    } else if (action === "owner_disable" && !body.disabled)
      await admin.auth.admin.updateUserById(body.peer, {
        ban_duration: "none",
      });
    return Response.json(result, { headers });
  } catch (e) {
    return Response.json(
      { error: e instanceof Error ? e.message : "Request failed" },
      { status: 400, headers },
    );
  }
});
