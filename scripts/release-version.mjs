import { execFileSync } from "node:child_process";
import { readFileSync, readdirSync } from "node:fs";
import { join } from "node:path";
import assert from "node:assert/strict";

const read = (file) => readFileSync(file, "utf8");
const gradle = read("apps/android/app/build.gradle.kts");
const android = gradle.match(/versionName\s*=\s*"([^"]+)"/)?.[1];
const code = gradle.match(/versionCode\s*=\s*(\d+)/)?.[1];
assert.ok(android && code, "Missing Android version");
const [mode, folder] = process.argv.slice(2);
const publishing = mode !== undefined && mode !== "--android";

function artifact(suffix) {
  const matches = readdirSync(folder).filter((name) => name.endsWith(suffix));
  assert.equal(matches.length, 1, `Expected one ${suffix} file`);
  return matches[0];
}

if (publishing || !android.includes("-")) {
  const tag = publishing ? mode : "v" + android;
  assert.match(tag, /^v\d+\.\d+\.\d+$/, "A stable release tag is required");
  const expected = tag.slice(1);
  assert.equal(android, expected, "Android version mismatch");
  assert.equal(JSON.parse(read("package.json")).version, expected, "Package version mismatch");
  assert.equal(JSON.parse(read("apps/windows/src-tauri/tauri.conf.json")).version, expected, "Windows version mismatch");
  const notes = read("docs/release-notes.md").split(/\r?\n/)[0];
  assert.ok(notes.startsWith(`BroTalk ${tag} `) && notes.includes(`(version code ${code})`),
    "The first line of release notes must identify the tag and Android version code");
  if (publishing) assert.equal(artifact(".exe"), `BroTalk_${expected}_x64-setup.exe`);
}

if (mode) {
  const tools = join(process.env.ANDROID_HOME || process.env.ANDROID_SDK_ROOT, "build-tools");
  const latest = readdirSync(tools).filter(name => /^\d+\.\d+\.\d+$/.test(name))
    .sort((a, b) => a.localeCompare(b, "en", { numeric: true })).at(-1);
  assert.ok(latest, "Android SDK build tools are missing");
  const apk = join(folder, artifact(".apk"));
  const report = execFileSync(join(tools, latest, "apksigner"), ["verify", "--print-certs", apk], { encoding: "utf8" });
  const certificates = new Set(
    Array.from(report.matchAll(/^.*Signer.*certificate SHA-256 digest: ([0-9a-f]{64})\s*$/gim),
      match => match[1].toLowerCase()),
  );
  const expectedSigner = read("ci/android-signer.sha256").trim();
  assert.deepEqual([...certificates], [expectedSigner], "APK signer differs from v0.1.9");
  console.log("Verified BroTalk APK signature and signing certificate", expectedSigner);
  const info = execFileSync(join(tools, latest, "aapt"), ["dump", "badging", apk], { encoding: "utf8" });
  const manifest = info.split(/\r?\n/).find(line => line.startsWith("package: "));
  assert.ok(manifest?.includes("name='com.fakeabid11.brotalk'"), "Unexpected Android package");
  assert.ok(manifest.includes(`versionName='${android}'`) && manifest.includes(`versionCode='${code}'`),
    "Built APK does not match the Android release configuration");
}
console.log(`Checked BroTalk Android ${android} (version code ${code})`);
