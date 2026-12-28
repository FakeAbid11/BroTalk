import assert from "node:assert/strict";

// Exercise the real Edge Function and Supabase client without a production URL or network access.
Deno.test("rotating setup codes leaves owner login intact", async () => {
  const originalServe = Object.getOwnPropertyDescriptor(Deno, "serve")!;
  const originalFetch = globalThis.fetch;
  const env = {
    SUPABASE_URL: "https://fixture.invalid",
    SUPABASE_SERVICE_ROLE_KEY: "fixture-service",
    SUPABASE_ANON_KEY: "fixture-anon",
    OWNER_SETUP_CODE: "a".repeat(48),
  };
  let handle!: (req: Request) => Promise<Response>;
  const user = { id: "00000000-0000-0000-0000-000000000001", email: "fakeabid@users.brotalk.invalid" };
  const password = "test-only-password";
  let created = 0;
  let registered = false;
  const calls: string[] = [];
  try {
    for (const [name, value] of Object.entries(env)) Deno.env.set(name, value);
    Object.defineProperty(Deno, "serve", {
      configurable: true, writable: true,
      value: (handler: typeof handle) => { handle = handler; },
    });
    globalThis.fetch = async (input, init) => {
      const request = new Request(input, init);
      const url = new URL(request.url);
      assert.equal(url.hostname, "fixture.invalid");
      const body = await request.json();
      calls.push(url.pathname);
      switch (url.pathname) {
        case "/rest/v1/rpc/rate_limit": return Response.json(true);
        case "/rest/v1/rpc/reserve_registration":
          assert.equal(body.p_bootstrap, true);
          assert.equal(body.p_username, "FakeAbid");
          return registered
            ? Response.json({ message: "Owner setup unavailable" }, { status: 400 })
            : Response.json(null);
        case "/auth/v1/admin/users":
          assert.equal(body.password, password);
          created++;
          return Response.json(user);
        case "/rest/v1/rpc/finish_registration":
          assert.equal(body.p_user, user.id);
          registered = true;
          return Response.json(null);
        case "/auth/v1/token":
          assert.equal(registered, true);
          assert.equal(body.email, user.email);
          assert.equal(body.password, password);
          return Response.json({ user, access_token: "fixture", token_type: "bearer", refresh_token: "fixture", expires_in: 3600 });
        case "/rest/v1/rpc/command":
          assert.equal(body.p_action, "presence");
          return Response.json(null);
        default: throw new Error("Unexpected fixture request");
      }
    };
    await import("../supabase/functions/api/index.ts");
    const send = async (action: string, code?: string) => {
      const res = await handle(new Request("https://fixture.invalid/api", {
        method: "POST",
        body: JSON.stringify({ action, body: { username: "FakeAbid", password, code } }),
      }));
      return { status: res.status, data: await res.json() };
    };
    assert.equal((await send("bootstrap", "incorrect")).data.error, "Owner setup code invalid");
    assert.deepEqual(calls, ["/rest/v1/rpc/rate_limit"]);
    assert.equal((await send("bootstrap", env.OWNER_SETUP_CODE)).data.user?.id, user.id);
    const replacement = "b".repeat(48);
    Deno.env.set("OWNER_SETUP_CODE", replacement);
    assert.equal((await send("bootstrap", env.OWNER_SETUP_CODE)).data.error, "Owner setup code invalid");
    assert.equal((await send("bootstrap", replacement)).data.error, "Owner setup unavailable");
    assert.equal(created, 1);
    assert.equal((await send("login")).data.user?.id, user.id);
    assert.equal(calls.at(-1), "/rest/v1/rpc/command");
  } finally {
    globalThis.fetch = originalFetch;
    Object.defineProperty(Deno, "serve", originalServe);
    for (const name of Object.keys(env)) Deno.env.delete(name);
  }
});
