import { test } from "node:test";
import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import { downloadUpdate, parseUpdate } from "../apps/windows/src/updates.ts";

const origin = "https://updates.example";
const partSize = 5 * 1024 * 1024;
const bytes = new Uint8Array([11, 23, 9]);
const manifest = (data = bytes, version = "0.1.10") => {
  const sha256 = createHash("sha256").update(data).digest("hex");
  const urls = Array.from({ length: Math.ceil(data.length / partSize) }, (_, index) =>
    `${origin}/storage/v1/object/sign/brotalk-updates/${version}/windows/${sha256}/${index}?token=test`);
  return { available: true, version, size: data.length, urls, sha256, signature: "A".repeat(86) + "==" };
};

test("only newer stable Windows releases can start downloads", () => {
  const reply = manifest();
  assert.equal(parseUpdate(reply, "0.1.9", origin)?.version, "0.1.10");
  assert.equal(parseUpdate(reply, "0.1.10", origin), null);
  assert.equal(parseUpdate(reply, "0.2.0", origin), null);
  assert.equal(parseUpdate({ available: false }, "0.1.9", origin), null);
  for (const version of ["0.01.10", "0.1.10-test", "1.0", "1000000.0.0"]) {
    assert.throws(() => parseUpdate(manifest(bytes, version), "0.1.9", origin));
  }
});

test("all Windows update locations, sizes and metadata must match the private feed", () => {
  const reply = manifest();
  const [url] = reply.urls;
  const invalid = [
    { size: 0 }, { size: 0.5 }, { size: 134217729 }, { signature: "" }, { sha256: "abc" },
    { urls: [] }, { urls: [url, url] },
    ...[url.replace("https:", "http:"), url.replace("updates.", "other."),
        url.replace("//", "//user@"), url.replace("windows", "android"), url.replace("0?", "1?"),
        url.split("?")[0], url.replace(reply.sha256, "b".repeat(64))].map(bad => ({ urls: [bad] })),
  ];
  for (const fields of invalid) {
    assert.throws(() => parseUpdate({ ...reply, ...fields }, "0.1.9", origin));
  }
});

test("Windows downloads use ordered bounded parts without sending credentials", async (t) => {
  const body = new Uint8Array(partSize + 1);
  body[partSize] = 200;
  const reply = manifest(body);
  const requested: string[] = [];
  const progress: number[] = [];
  t.mock.method(globalThis, "fetch", async (url: string, options: RequestInit) => {
    assert.equal(options.redirect, "error");
    assert.equal(options.credentials, "omit");
    const start = requested.length * partSize;
    requested.push(url);
    return new Response(body.slice(start, start + partSize));
  });
  const result = await downloadUpdate(parseUpdate(reply, "0.1.9", origin)!, new AbortController().signal,
    percent => progress.push(percent));
  assert.deepEqual(requested, reply.urls);
  assert.deepEqual(result, body);
  assert.deepEqual(progress, [99, 100]);
});

test("short, oversized, corrupted, expired or interrupted downloads cannot reach staging", async (t) => {
  const update = parseUpdate(manifest(), "0.1.9", origin)!;
  const controller = new AbortController();
  const responses = [
    new Response(bytes.slice(0, 2)), new Response(new Uint8Array(4)), new Response(new Uint8Array(3)),
    new Response(null, { status: 403 }),
  ];
  const request = t.mock.method(globalThis, "fetch", async () => responses.shift()!);
  const download = () => downloadUpdate(update, controller.signal, () => {});
  await assert.rejects(download, /Incomplete/);
  await assert.rejects(download, /Oversized/);
  await assert.rejects(download, /checksum/);
  await assert.rejects(download, /unavailable/);
  controller.abort();
  await assert.rejects(download, { name: "AbortError" });
  assert.equal(request.mock.callCount(), 4);
});
