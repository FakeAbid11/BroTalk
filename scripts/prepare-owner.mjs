import { randomBytes } from "node:crypto";
import { writeFileSync } from "node:fs";
import { isAbsolute, relative, resolve } from "node:path";
import { fileURLToPath } from "node:url";

// Generate a local candidate only. Updating GitHub is a separate, explicit step.
const [target, ...extra] = process.argv.slice(2);
if (!target || extra.length || !isAbsolute(target))
  throw new Error("Supply one absolute path outside the checkout in a private directory");
const repo = fileURLToPath(new URL("../", import.meta.url));
const path = resolve(target);
const rel = relative(repo, path);
if (!isAbsolute(rel) && !/^\.\.[\\/]/.test(rel))
  throw new Error("Keep the owner setup credential outside the repository");
writeFileSync(path, randomBytes(24).toString("hex"), { flag: "wx", mode: 0o600 });
console.log("Saved a new candidate privately. GitHub and Supabase are unchanged.");
