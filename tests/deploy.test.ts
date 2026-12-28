import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { test } from "node:test";

function deployWithSecretsResponse(status: number, body: string | null, sync = false) {
  const script = new URL("../scripts/deploy.mjs", import.meta.url).href;
  // Exercise the deployment entry point without contacting services or running the CLI.
  const fixture = `
    import assert from "node:assert/strict";
    import childProcess from "node:child_process";
    import { syncBuiltinESMExports } from "node:module";
    const commands = [];
    childProcess.spawnSync = (command, args) => {
      assert.equal(command, "supabase");
      if (args[0] === "functions" && args[1] === "deploy") {
        assert.ok(args.includes("--yes"), "CI function deployment must confirm without a terminal");
        assert.ok(args.includes("--remote=" + process.env.SUPABASE_PROJECT_REF));
      }
      commands.push(args);
      return { status: 0, stdout: "", stderr: "" };
    };
    syncBuiltinESMExports();
    let secretsSaved = false;
    globalThis.fetch = async (url, options) => {
      const path = new URL(url).pathname;
      if (path.endsWith("/config/auth"))
        return Response.json({ disable_signup: true });
      if (path.endsWith("/secrets")) {
        assert.ok(commands.some(args => args[0] === "db" && args[1] === "push"));
        const names = JSON.parse(options.body).map(item => item.name);
        const expected = ["OWNER_SETUP_CODE"];
        if (process.env.SYNC_SERVICE_SECRETS === "true")
          expected.push("LIVEKIT_URL", "LIVEKIT_API_KEY", "LIVEKIT_API_SECRET", "FIREBASE_SERVICE_ACCOUNT_JSON");
        assert.deepEqual(names, expected);
        secretsSaved = true;
        return new Response(${JSON.stringify(body)}, { status: ${status} });
      }
      if (path === "/functions/v1/api") {
        assert.ok(secretsSaved);
        const { action } = JSON.parse(options.body);
        return action === "register"
          ? Response.json({ error: "Invitation invalid" }, { status: 400 })
          : Response.json({ error: "Unauthorized" }, { status: 401 });
      }
      if (path === "/auth/v1/signup")
        return Response.json({ error_code: "signup_disabled" }, { status: 400 });
      throw new Error("Unexpected network request in deployment test");
    };
    await import(${JSON.stringify(script)});
    assert.ok(commands.some(args => args[0] === "functions" && args[1] === "deploy"));
  `;
  return spawnSync(process.execPath, ["--input-type=module", "--eval", fixture], {
    encoding: "utf8",
    timeout: 10000,
    env: {
      ...process.env,
      SUPABASE_PROJECT_REF: "abcdefghijklmnopqrst",
      SUPABASE_ACCESS_TOKEN: "test-token",
      SUPABASE_URL: "https://abcdefghijklmnopqrst.supabase.co",
      SUPABASE_PUBLISHABLE_KEY: "test-public-key",
      LIVEKIT_URL: "wss://test.invalid",
      LIVEKIT_API_KEY: "test-key",
      LIVEKIT_API_SECRET: "test-secret",
      FIREBASE_SERVICE_ACCOUNT_JSON: "{}",
      OWNER_SETUP_CODE: "a".repeat(48),
      SYNC_SERVICE_SECRETS: String(sync),
    },
  });
}

test("deployment reaches function deployment and smoke checks after empty or JSON success responses", () => {
  for (const [status, body] of [[200, ""], [201, ""], [204, null], [201, "{}"]] as const) {
    const result = deployWithSecretsResponse(status, body);
    assert.equal(result.status, 0, result.stderr);
    assert.match(result.stdout, /Deployed backend verified/);
  }
});

test("deployment stops when saving secrets is forbidden", () => {
  const result = deployWithSecretsResponse(403, "private-service-response");
  assert.notEqual(result.status, 0);
  assert.match(result.stderr, /Supabase secrets failed \(403\)/);
  assert.doesNotMatch(result.stderr, /private-service-response/);
  assert.doesNotMatch(result.stdout, /Deployed backend verified/);
});

test("a manual sync also publishes the Firebase and LiveKit settings", () => {
  const result = deployWithSecretsResponse(200, "", true);
  assert.equal(result.status, 0, result.stderr);
  assert.match(result.stdout, /Published backend settings OWNER_SETUP_CODE, LIVEKIT_URL/);
});
