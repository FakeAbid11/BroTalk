import {
  randomBytes,
  scryptSync,
  createCipheriv,
  createDecipheriv,
} from "node:crypto";
import { readFileSync, writeFileSync } from "node:fs";
const [mode, source, destination] = process.argv.slice(2);
if (!process.env.OWNER_SETUP_CODE) throw new Error("OWNER_SETUP_CODE required");
if (mode === "encrypt") {
  const salt = randomBytes(16),
    iv = randomBytes(12),
    key = scryptSync(process.env.OWNER_SETUP_CODE, salt, 32);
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
  );
} else {
  const saved = JSON.parse(readFileSync(source, "utf8"));
  const key = scryptSync(
    process.env.OWNER_SETUP_CODE,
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
  );
}
