import assert from "node:assert/strict";
import { test } from "node:test";
import { updateParts } from "../supabase/functions/api/updates.ts";
import { delivery } from "../supabase/functions/api/delivery.ts";

const sha256 = "a".repeat(64);
const signature = "a".repeat(86) + "==";
const manifest = {
  version: "0.10.0",
  android: { size: 5 * 1024 * 1024 + 1, sha256 },
  windows: { size: 42, sha256, signature },
};

test("the updater signs only the requested platform's newer stable files", () => {
  assert.equal(updateParts("android", "0.10.0", manifest), null);
  assert.equal(updateParts("windows", "1.0.0", manifest), null);
  assert.deepEqual(updateParts("android", "0.9.99", manifest), {
    ...manifest.android, version: manifest.version,
    paths: [0, 1].map(i => ["0.10.0", "android", sha256, i].join("/")),
  });
  assert.deepEqual(updateParts("windows", "0.1.11", manifest), {
    ...manifest.windows, version: manifest.version,
    paths: [["0.10.0", "windows", sha256, 0].join("/")],
  });
});

test("invalid update paths and unsigned Windows metadata fail closed", () => {
  assert.throws(() => updateParts("../", "0.1.0", manifest));
  for (const bad of ["1.2.3-beta", "01.0.0", "0.2", "../latest", 12]) {
    assert.throws(() => updateParts("android", bad, manifest));
    assert.throws(() => updateParts("android", "0.1.0", { ...manifest, version: bad }));
  }
  for (const bad of [{ signature: undefined }, { sha256: "../" }, { size: 0 }, { size: 2 ** 28 }]) {
    assert.throws(() => updateParts("windows", "0.1.0", { ...manifest, windows: { ...manifest.windows, ...bad } }));
  }
});

test("edits, deletes and catch-up never send extra push notifications", () => {
  for (const action of ["message_edit", "message_delete", "message_sync"]) {
    assert.equal(delivery(action, { inserted: true, status: "ringing" }).notify, false);
  }
});
