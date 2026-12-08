import { randomBytes } from "node:crypto";
import { existsSync, writeFileSync } from "node:fs";
import { join } from "node:path";
import { spawnSync } from "node:child_process";
const file = join(
  process.env.LOCALAPPDATA,
  "Temp",
  "opencode",
  "brotalk-owner-setup.txt",
);
if (existsSync(file))
  throw new Error("Owner setup file already exists; refusing to replace it");
const code = randomBytes(24).toString("hex");
const result = spawnSync(
  "gh",
  ["secret", "set", "OWNER_SETUP_CODE", "--repo", "FakeAbid11/BroTalk"],
  { input: code, encoding: "utf8" },
);
if (result.status !== 0)
  throw new Error("Could not store owner setup credential");
writeFileSync(file, code, { flag: "wx" });
console.log(`Owner setup credential saved privately at ${file}`);
