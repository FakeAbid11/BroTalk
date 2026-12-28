import { spawnSync } from "node:child_process";
const ref = process.env.SUPABASE_PROJECT_REF;
const access = process.env.SUPABASE_ACCESS_TOKEN;
if (!ref || !access)
  throw new Error("Supabase deployment configuration is incomplete");
const names = ["OWNER_SETUP_CODE"];
if (process.env.SYNC_SERVICE_SECRETS === "true")
  names.push("LIVEKIT_URL", "LIVEKIT_API_KEY", "LIVEKIT_API_SECRET", "FIREBASE_SERVICE_ACCOUNT_JSON");
const secrets = names.map(name => ({ name, value: process.env[name] }));
if (secrets.some(s => !s.value)) throw new Error("Backend service secrets missing");
if (!/^[a-f0-9]{48}$/.test(process.env.OWNER_SETUP_CODE))
  throw new Error("Invalid OWNER_SETUP_CODE format");
function diagnostics(result) {
  let output = [result.stdout, result.stderr].filter(Boolean).join("\n");
  for (const name of ["SUPABASE_ACCESS_TOKEN", "SUPABASE_DB_PASSWORD", "OWNER_SETUP_CODE", "LIVEKIT_API_KEY", "LIVEKIT_API_SECRET", "FIREBASE_SERVICE_ACCOUNT_JSON"]) {
    const value = process.env[name];
    if (value) {
      output = output.replaceAll(value, "[redacted]");
      output = output.replaceAll(encodeURIComponent(value), "[redacted]");
    }
  }
  console.error(output);
}
async function management(path, method = "GET", body) {
  const r = await fetch(`https://api.supabase.com/v1/projects/${ref}/${path}`, {
    method,
    headers: {
      Authorization: `Bearer ${access}`,
      "Content-Type": "application/json",
    },
    ...(body ? { body: JSON.stringify(body) } : {}),
  });
  if (!r.ok)
    throw new Error(
      `Supabase ${path} failed (${r.status}); inspect project-scoped token permissions`,
    );
  const text = await r.text();
  return text.trim() ? JSON.parse(text) : null;
}
// Disable public registration before creating any application objects.
await management("config/auth", "PATCH", {
  disable_signup: true,
  external_anonymous_users_enabled: false,
  external_phone_enabled: false,
  password_min_length: 10,
});
const linked = spawnSync("supabase", ["link", "--project-ref", ref], {
  stdio: "pipe",
  encoding: "utf8",
  shell: process.platform === "win32",
});
if (linked.status !== 0) {
  diagnostics(linked);
  throw new Error(
    "Could not link Supabase project. Check project reference, DB password, and deployment-token permissions.",
  );
}
const pushed = spawnSync("supabase", ["db", "push", `--remote=${ref}`, "--yes"], {
  stdio: "pipe",
  encoding: "utf8",
  shell: process.platform === "win32",
});
if (pushed.status !== 0) {
  diagnostics(pushed);
  throw new Error("Database migration failed");
}
await management("secrets", "POST", secrets);
console.log("Published backend settings", names.join(", "));
const deployed = spawnSync(
  "supabase",
  ["functions", "deploy", "api", `--remote=${ref}`, "--use-api", "--no-verify-jwt", "--yes"],
  { stdio: "pipe", encoding: "utf8", shell: process.platform === "win32" },
);
if (deployed.status !== 0) {
  diagnostics(deployed);
  throw new Error("Edge Function deployment failed");
}
const apiUrl = `${process.env.SUPABASE_URL}/functions/v1/api`;
const health = await fetch(apiUrl, {
  method: "POST",
  headers: {
    apikey: process.env.SUPABASE_PUBLISHABLE_KEY,
    "Content-Type": "application/json",
  },
  body: JSON.stringify({ action: "snapshot" }),
});
if (health.status !== 401)
  throw new Error(
    `Backend health check returned ${health.status}, expected 401`,
  );
console.log("Backend deployed; authentication guard verified.");
await import("./smoke.mjs");
