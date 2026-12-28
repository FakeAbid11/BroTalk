// Runs only in Actions. The publishing credential and signing key stay on the runner.
import { createHash, createPrivateKey, createPublicKey, sign, verify } from "node:crypto";
import { readFileSync } from "node:fs";
import { execFileSync } from "node:child_process";

const env = process.env;
const bucket = "brotalk-updates";
const partSize = 5 * 1024 * 1024;
const hash = bytes => createHash("sha256").update(bytes).digest("hex");
const version = JSON.parse(readFileSync("package.json", "utf8")).version;
const ref = env.SUPABASE_PROJECT_REF;
if (!/^[a-z0-9]{20}$/.test(ref) || !env.SUPABASE_ACCESS_TOKEN) throw Error("Check the update storage configuration");
const origin = "https://" + ref + ".supabase.co";
const root = origin + "/storage/v1";

function signWindows(digest) {
  const key = createPrivateKey({
    key: Buffer.from(env.WINDOWS_UPDATE_SIGNING_KEY || "", "base64"),
    format: "der", type: "pkcs8",
  });
  const publicKey = createPublicKey(key);
  const { x, y } = publicKey.export({ format: "jwk" });
  const point = Buffer.concat([Buffer.from(x, "base64url"), Buffer.from(y, "base64url")]);
  const pin = JSON.parse(readFileSync("ci/windows-update.json", "utf8"));
  if (point.toString("base64") !== pin.publicKey) throw Error("Windows update signing identity changed");
  const message = Buffer.from("BroTalk/windows/" + version + "/" + digest);
  const signature = sign("sha256", message, { key, dsaEncoding: "ieee-p1363" });
  if (!verify("sha256", message, { key: publicKey, dsaEncoding: "ieee-p1363" }, signature)) {
    throw Error("Could not verify Windows update signature");
  }
  return signature.toString("base64");
}

async function request(url, init) {
  for (let attempt = 1; ; attempt++) {
    try {
      const res = await fetch(url, { redirect: "error", signal: AbortSignal.timeout(60000), ...init });
      if (res.ok || (res.status < 500 && res.status !== 429) || attempt === 3) return res;
      await res.body?.cancel();
    } catch {
      if (attempt === 3) throw Error("Update storage network error");
    }
    await new Promise(resolve => setTimeout(resolve, attempt * 1500));
  }
}

const keys = await request("https://api.supabase.com/v1/projects/" + ref + "/api-keys?reveal=true", {
  headers: { Authorization: "Bearer " + env.SUPABASE_ACCESS_TOKEN },
});
if (!keys.ok) throw Error("Check project API key read permissions (" + keys.status + ")");
const available = await keys.json();
const key = (available.find(item => item.type === "secret" && item.api_key?.startsWith("sb_secret_"))
  ?? available.find(item => item.name === "service_role"))?.api_key;
if (!key || !/^[\w.-]+$/.test(key)) throw Error("No server key for private update storage");
console.log("::add-mask::" + key);
const headers = { apikey: key };
if (!key.startsWith("sb_secret_")) headers.Authorization = "Bearer " + key;

async function storage(path, payload, type = "application/json") {
  const res = await request(root + "/" + path, payload === undefined ? { headers } : {
    method: "POST",
    headers: { ...headers, "Content-Type": type, "x-upsert": "true", "cache-control": "max-age=0" },
    body: Buffer.isBuffer(payload) ? payload : JSON.stringify(payload),
  });
  if (!res.ok) throw Error("Update storage " + path.split("/")[0] + " failed (" + res.status + ")");
  return res;
}

const buckets = await (await storage("bucket")).json();
const existing = buckets.find(item => item.id === bucket);
if (existing && existing.public !== false) throw Error("Update bucket must be private");
if (process.argv[2] === "--check") {
  signWindows(hash("BroTalk release verification"));
  console.log("Checked update signing identity and access to private storage");
  process.exit(0);
}
if (env.GITHUB_REF !== "refs/heads/main" || env.TAG !== "v" + version || !/^\d+\.\d+\.\d+$/.test(version)) {
  throw Error("Publish only a verified stable main build");
}
if (!existing) await storage("bucket", { id: bucket, name: bucket, public: false });
const manifest = { version };
for (const [platform, name] of Object.entries({ windows: "BroTalk_" + version + "_x64-setup.exe", android: "app-release.apk" })) {
  const bytes = readFileSync("release/" + name);
  const size = bytes.length, sha256 = hash(bytes);
  if (!size || size > 128 * 1024 * 1024) throw Error("Invalid update size");
  const paths = [];
  for (let offset = 0; offset < size; offset += partSize) {
    const path = [version, platform, sha256, paths.length].join("/");
    paths.push(path);
    await storage("object/" + bucket + "/" + path, bytes.subarray(offset, offset + partSize), "application/octet-stream");
  }
  const links = await (await storage("object/sign/" + bucket, { paths, expiresIn: 1800 })).json();
  const downloaded = createHash("sha256");
  for (const path of paths) {
    const link = links.find(item => item.path === path && !item.error)?.signedURL;
    if (!link?.startsWith("/object/sign/" + bucket + "/" + path + "?token=")) throw Error("Invalid private link");
    const response = await request(root + link, {});
    if (!response.ok) throw Error("Failed to fetch signed part (" + response.status + ")");
    downloaded.update(Buffer.from(await response.arrayBuffer()));
  }
  if (downloaded.digest("hex") !== sha256) throw Error("Downloaded installer did not match the verified build");
  manifest[platform] = { size, sha256 };
  if (platform === "windows") manifest[platform].signature = signWindows(sha256);
  console.log("Verified private download", name, size, sha256);
}

// Publish only after both complete installers were read back. A failed final
// pointer update can be retried against the exact same GitHub release.
const gh = (...args) => execFileSync("gh", args, { encoding: "utf8" });
const project = "repos/" + env.GH_REPO;
const head = JSON.parse(gh("api", project + "/commits/main")).sha;
if (head !== env.GITHUB_SHA) throw Error("main changed during publication");
const assets = ["BroTalk_" + version + "_x64-setup.exe", "app-release.apk", "SHA256SUMS.txt"];
const releases = JSON.parse(gh("api", project + "/releases?per_page=100"));
if (!releases.some(item => item.tag_name === env.TAG)) {
  gh("release", "create", env.TAG, ...assets.map(name => "release/" + name),
    "--target", head, "--title", "BroTalk " + env.TAG, "--notes-file", "release-notes.txt");
}
const release = JSON.parse(gh("api", project + "/releases/tags/" + env.TAG));
const tag = JSON.parse(gh("api", project + "/git/ref/tags/" + env.TAG));
if (tag.object.sha !== head || release.draft || release.prerelease) throw Error("Release does not match main");
for (const name of assets) {
  const item = release.assets.find(asset => asset.name === name);
  if (item?.digest !== "sha256:" + hash(readFileSync("release/" + name))) throw Error("GitHub digest mismatch for " + name);
}
const pointer = "object/" + bucket + "/latest.json";
await storage(pointer, manifest);
const published = await (await storage(pointer + "?check=" + Date.now())).json();
for (const platform of ["windows", "android"]) {
  if (published.version !== version || published[platform]?.sha256 !== manifest[platform].sha256 ||
      published[platform]?.size !== manifest[platform].size || published[platform]?.signature !== manifest[platform].signature) {
    throw Error("Update metadata did not match the published installers");
  }
}
console.log("Verified GitHub assets and activated private BroTalk updates for " + version);
