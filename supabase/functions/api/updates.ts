export const updateBucket = "brotalk-updates";
const partSize = 5 * 1024 * 1024;

function stable(version: unknown): number[] {
  if (typeof version !== "string" ||
      !/^(0|[1-9]\d{0,5})\.(0|[1-9]\d{0,5})\.(0|[1-9]\d{0,5})$/.test(version)) {
    throw new Error("Invalid app version");
  }
  return version.split(".").map(Number);
}

export function updateParts(platform: unknown, installed: unknown, manifest: Record<string, any>) {
  if (platform !== "windows" && platform !== "android") throw new Error("Invalid platform");
  const local = stable(installed);
  const latest = stable(manifest.version);
  const different = latest.findIndex((part, i) => local[i] !== part);
  if (different < 0 || latest[different] < local[different]) return null;
  const { sha256, size, signature } = manifest[platform] || {};
  if (typeof sha256 !== "string" || !/^[a-f0-9]{64}$/.test(sha256) ||
      !Number.isSafeInteger(size) || size < 1 || size > 128 * 1024 * 1024 ||
      (platform === "windows" && (typeof signature !== "string" || !/^[A-Za-z0-9+/]{86}==$/.test(signature)))) {
    throw new Error("Invalid update metadata");
  }
  const paths = Array.from({ length: Math.ceil(size / partSize) },
    (_, i) => [manifest.version, platform, sha256, i].join("/"));
  return {
    paths, version: manifest.version, sha256, size,
    ...(platform === "windows" ? { signature } : {}),
  };
}
