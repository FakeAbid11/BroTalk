import {
  randomBytes,
  scryptSync,
  createCipheriv,
  createDecipheriv,
} from "node:crypto";
import { readFileSync, writeFileSync } from "node:fs";
const [mode, source, destination] = process.argv.slice(2);
const password = process.env.ANDROID_SIGNING_ENCRYPTION_KEY;
if (!password || !/^[a-f0-9]{64}$/.test(password))
  throw new Error("Set ANDROID_SIGNING_ENCRYPTION_KEY to 32 random bytes in lowercase hex");
if (!source || !destination || !["encrypt", "decrypt"].includes(mode))
  throw new Error("Usage: signing.mjs encrypt|decrypt source destination");
if (mode === "encrypt") {
  const salt = randomBytes(16),
    iv = randomBytes(12),
    key = scryptSync(password, salt, 32);
  const cipher = createCipheriv("aes-256-gcm", key, iv);
  const data = Buffer.concat([
    cipher.update(readFileSync(source)),
    cipher.final(),
  ]);
  writeFileSync(
    destination,
    JSON.stringify({
      version: 1,
      salt: salt.toString("base64"),
      iv: iv.toString("base64"),
      tag: cipher.getAuthTag().toString("base64"),
      data: data.toString("base64"),
    }),
    { mode: 0o600, flag: "wx" },
  );
} else {
  const saved = JSON.parse(readFileSync(source, "utf8"));
  if (saved.version !== 1) throw new Error("Unknown signing backup format");
  const key = scryptSync(
    password,
    Buffer.from(saved.salt, "base64"),
    32,
  );
  const decipher = createDecipheriv(
    "aes-256-gcm",
    key,
    Buffer.from(saved.iv, "base64"),
  );
  decipher.setAuthTag(Buffer.from(saved.tag, "base64"));
  writeFileSync(
    destination,
    Buffer.concat([
      decipher.update(Buffer.from(saved.data, "base64")),
      decipher.final(),
    ]),
    { mode: 0o600, flag: "wx" },
  );
}
