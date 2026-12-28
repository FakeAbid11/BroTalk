import { randomBytes, randomUUID } from "node:crypto";

const url = process.env.SUPABASE_URL;
const key = process.env.SUPABASE_PUBLISHABLE_KEY;
if (!url || !key) throw new Error("Backend smoke-test configuration is missing");

async function request(path, body, method = "POST") {
  return fetch(`${url}${path}`, {
    method,
    headers: { apikey: key, "Content-Type": "application/json" },
    ...(body ? { body: JSON.stringify(body) } : {}),
    signal: AbortSignal.timeout(30000),
  });
}

for (const action of ["snapshot", "owner_users", "call_token", "update", "message_sync", "message_edit", "message_delete"]) {
  const response = await request("/functions/v1/api", { action, body: {} });
  if (response.status !== 401)
    throw new Error(`Unauthenticated ${action} returned ${response.status}, expected 401`);
}

const invitation = await request("/functions/v1/api", {
  action: "register",
  body: {
    username: `Probe_${randomBytes(6).toString("hex")}`,
    password: randomBytes(24).toString("hex"),
    code: randomBytes(24).toString("hex"),
  },
});
const rejected = await invitation.json();
if (invitation.status !== 400 || !rejected.error?.includes("Invitation invalid"))
  throw new Error("Registration did not reject an invalid invitation through the deployed database");

const signup = await request("/auth/v1/signup", {
  email: `${randomUUID()}@smoke-test.invalid`,
  password: randomBytes(24).toString("hex"),
});
const signupResult = await signup.json();
if (signup.ok || (signupResult.error_code || signupResult.code) !== "signup_disabled")
  throw new Error("Public Supabase account registration must remain disabled");

console.log("Deployed backend verified: private endpoints reject anonymous access, invalid invitations fail, and public signup is disabled.");
