import { createHmac, createPrivateKey, sign } from "node:crypto";
const required = [
  "SUPABASE_URL",
  "SUPABASE_PROJECT_REF",
  "SUPABASE_PUBLISHABLE_KEY",
  "SUPABASE_ACCESS_TOKEN",
  "FIREBASE_PROJECT_ID",
  "GOOGLE_SERVICES_JSON",
  "FIREBASE_SERVICE_ACCOUNT_JSON",
  "LIVEKIT_URL",
  "LIVEKIT_API_KEY",
  "LIVEKIT_API_SECRET",
  "OWNER_SETUP_CODE",
];
if (required.some((name) => !process.env[name]))
  throw new Error("One or more required repository secrets are missing");
const e = process.env;
if (!/^[a-f0-9]{48}$/.test(e.OWNER_SETUP_CODE))
  throw new Error("OWNER_SETUP_CODE must contain 24 random bytes in lowercase hex");
if (
  new URL(e.SUPABASE_URL).hostname !== `${e.SUPABASE_PROJECT_REF}.supabase.co`
)
  throw new Error("SUPABASE_URL and SUPABASE_PROJECT_REF do not match");
const firebase = JSON.parse(e.GOOGLE_SERVICES_JSON),
  sa = JSON.parse(e.FIREBASE_SERVICE_ACCOUNT_JSON);
if (
  firebase.project_info.project_id !== e.FIREBASE_PROJECT_ID ||
  sa.project_id !== e.FIREBASE_PROJECT_ID
)
  throw new Error("Firebase configuration files belong to different projects");
if (
  !firebase.client.some(
    (c) =>
      c.client_info.android_client_info.package_name ===
      "com.fakeabid11.brotalk",
  )
)
  throw new Error("Firebase Android package must be com.fakeabid11.brotalk");
// Normal pushes only read project status. A manual recovery run can unpause
// the configured project before checking the pooler and Auth endpoints.
const projectUrl = `https://api.supabase.com/v1/projects/${e.SUPABASE_PROJECT_REF}`;
const projectHeaders = { Authorization: `Bearer ${e.SUPABASE_ACCESS_TOKEN}` };
async function projectStatus() {
  const response = await fetch(projectUrl, { headers: projectHeaders, signal: AbortSignal.timeout(20000) });
  if (!response.ok) throw new Error(`Cannot read Supabase project status (${response.status})`);
  const { status } = await response.json();
  if (!/^[A-Z_]{2,32}$/.test(status)) throw new Error("Unexpected Supabase project status");
  console.log(`Supabase project status: ${status}`);
  return status;
}
let status = await projectStatus();
if (status === "INACTIVE") {
  if (e.RESUME_SUPABASE !== "true" || e.GITHUB_EVENT_NAME !== "workflow_dispatch")
    throw new Error("Supabase is paused. Run Verify and build manually with resume_supabase enabled.");
  const resume = await fetch(projectUrl + "/restore", {
    method: "POST", headers: projectHeaders, signal: AbortSignal.timeout(30000),
  });
  if (!resume.ok) throw new Error(`Supabase resume failed (${resume.status}). Check the project dashboard.`);
  console.log("Requested resume of the paused project.");
  status = "RESTORING";
}
const deadline = Date.now() + 8 * 60_000;
while (["INACTIVE", "RESTORING", "COMING_UP", "RESTARTING", "ACTIVE_UNHEALTHY"].includes(status) && Date.now() < deadline) {
  await new Promise((resolve) => setTimeout(resolve, 15_000));
  status = await projectStatus();
}
if (status !== "ACTIVE_HEALTHY") throw new Error(`Supabase project is not ready (${status})`);
const management = await fetch(
  `https://api.supabase.com/v1/projects/${e.SUPABASE_PROJECT_REF}/config/auth`,
  { headers: { Authorization: `Bearer ${e.SUPABASE_ACCESS_TOKEN}` } },
);
if (!management.ok)
  throw new Error(
    `Supabase deployment token or project configuration invalid (${management.status})`,
  );
const pooler = await fetch(
  `https://api.supabase.com/v1/projects/${e.SUPABASE_PROJECT_REF}/config/database/pooler`,
  { headers: { Authorization: `Bearer ${e.SUPABASE_ACCESS_TOKEN}` } },
);
if (!pooler.ok)
  throw new Error(
    `Supabase IPv4 pooler configuration rejected (${pooler.status}). The project-scoped deployment token needs Database > Connection pooling: Read only. Update SUPABASE_ACCESS_TOKEN if a replacement token is required.`,
  );
const poolerConfigs = await pooler.json();
if (!poolerConfigs.some((config) => config.database_type === "PRIMARY" && config.connection_string))
  throw new Error("Supabase did not return a primary IPv4 connection pooler for deployment");
// A restored project may report ACTIVE_HEALTHY before its DNS record and
// public Auth endpoint are available. Never retry a rejected credential.
const authDeadline = Date.now() + 120_000;
for (;;) {
  try {
    const health = await fetch(`${e.SUPABASE_URL}/auth/v1/health`, {
      headers: { apikey: e.SUPABASE_PUBLISHABLE_KEY },
      signal: AbortSignal.timeout(10_000),
    });
    if (health.ok) break;
    if (![502, 503, 504].includes(health.status) || Date.now() >= authDeadline)
      throw new Error(`Supabase Auth health check failed (${health.status})`);
  } catch (error) {
    const temporary = error.name === "TimeoutError" ||
      ["ENOTFOUND", "EAI_AGAIN", "ECONNRESET", "ETIMEDOUT"].includes(error.cause?.code);
    if (!temporary || Date.now() >= authDeadline) throw error;
  }
  console.log("Waiting for the public Supabase Auth endpoint.");
  await new Promise((resolve) => setTimeout(resolve, 10_000));
}
const base64 = (value) =>
  Buffer.from(JSON.stringify(value)).toString("base64url");
const now = Math.floor(Date.now() / 1000);
const unsigned = `${base64({ alg: "HS256", typ: "JWT" })}.${base64({ iss: e.LIVEKIT_API_KEY, sub: "brotalk-preflight", nbf: now - 5, exp: now + 60, video: { roomList: true } })}`;
const jwt = `${unsigned}.${createHmac("sha256", e.LIVEKIT_API_SECRET).update(unsigned).digest("base64url")}`;
const lk = new URL(e.LIVEKIT_URL);
lk.protocol = "https:";
lk.pathname = "/twirp/livekit.RoomService/ListRooms";
const livekit = await fetch(lk, {
  method: "POST",
  headers: {
    Authorization: `Bearer ${jwt}`,
    "Content-Type": "application/json",
  },
  body: "{}",
});
if (!livekit.ok)
  throw new Error(
    `LiveKit project URL or API credentials rejected (${livekit.status})`,
  );
const claim = `${base64({ alg: "RS256", typ: "JWT" })}.${base64({ iss: sa.client_email, scope: "https://www.googleapis.com/auth/firebase.messaging", aud: "https://oauth2.googleapis.com/token", iat: now, exp: now + 300 })}`;
const assertion = `${claim}.${sign("RSA-SHA256", Buffer.from(claim), createPrivateKey(sa.private_key)).toString("base64url")}`;
const oauth = await fetch("https://oauth2.googleapis.com/token", {
  method: "POST",
  body: new URLSearchParams({
    grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer",
    assertion,
  }),
});
if (!oauth.ok)
  throw new Error(
    `Firebase notification credentials rejected (${oauth.status})`,
  );
console.log(
  "Supabase, LiveKit, Firebase, and Android configuration verified. No credentials logged.",
);
