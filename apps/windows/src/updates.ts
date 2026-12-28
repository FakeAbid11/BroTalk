const partSize = 5 * 1024 * 1024;
const maxSize = 128 * 1024 * 1024;
const stable = /^(?:0|[1-9]\d{0,5})(?:\.(?:0|[1-9]\d{0,5})){2}$/;

export type WindowsUpdate = {
  version: string;
  size: number;
  sha256: string;
  signature: string;
  urls: string[];
};

function releaseParts(value: string) {
  if (typeof value !== "string" || !stable.test(value)) throw new Error("Invalid release version");
  return value.split(".").map(Number);
}

/** Validate the entire manifest before making even the first signed request. */
export function parseUpdate(reply: unknown, installed: string, serviceUrl: string): WindowsUpdate | null {
  if (!reply || typeof reply !== "object") throw new Error("Missing update response");
  const data = reply as Partial<WindowsUpdate> & { available?: boolean };
  if (data.available === false) return null;
  const { version, size, sha256, signature, urls } = data;
  if (data.available !== true || !version) throw new Error("Invalid update response");
  const local = releaseParts(installed);
  const next = releaseParts(version);
  const different = local.findIndex((part, i) => part !== next[i]);
  if (different === -1 || next[different] < local[different]) return null;

  if (typeof size !== "number" || !Number.isSafeInteger(size) || size < 1 || size > maxSize ||
      typeof sha256 !== "string" || !/^[a-f0-9]{64}$/.test(sha256) ||
      typeof signature !== "string" || !/^[A-Za-z0-9+/]{86}==$/.test(signature) ||
      !Array.isArray(urls) || urls.length !== Math.ceil(size / partSize)) {
    throw new Error("Invalid update metadata");
  }
  const origin = new URL(serviceUrl).origin;
  for (const [index, value] of urls.entries()) {
    if (typeof value !== "string") throw new Error("Missing update URL");
    const url = new URL(value);
    if (url.protocol !== "https:" || url.origin !== origin || url.username || url.password || url.hash ||
        url.pathname !== `/storage/v1/object/sign/brotalk-updates/${version}/windows/${sha256}/${index}` ||
        !url.searchParams.get("token")) throw new Error("Invalid update URL");
  }
  return { version, size, sha256, signature, urls };
}

export async function downloadUpdate(update: WindowsUpdate, signal: AbortSignal, progress: (percent: number) => void) {
  signal.throwIfAborted();
  const bytes = new Uint8Array(update.size);
  let offset = 0;
  for (const url of update.urls) {
    signal.throwIfAborted();
    const response = await fetch(url, {
      signal: AbortSignal.any([signal, AbortSignal.timeout(120_000)]),
      credentials: "omit", redirect: "error", referrerPolicy: "no-referrer", cache: "no-store",
    });
    const end = Math.min(update.size, offset + partSize);
    if (response.status !== 200 || !response.body) throw new Error("Download unavailable");
    const reader = response.body.getReader();
    try {
      while (true) {
        const { value, done } = await reader.read();
        if (done) break;
        if (offset + value.length > end) throw new Error("Oversized update part");
        bytes.set(value, offset);
        offset += value.length;
      }
    } finally {
      await reader.cancel().catch(() => {});
    }
    if (offset !== end) throw new Error("Incomplete update part");
    progress(Math.floor(100 * offset / update.size));
  }
  signal.throwIfAborted();
  const digest = new Uint8Array(await crypto.subtle.digest("SHA-256", bytes));
  if (Array.from(digest, (b) => b.toString(16).padStart(2, "0")).join("") !== update.sha256)
    throw new Error("Update checksum mismatch");
  signal.throwIfAborted();
  return bytes;
}
