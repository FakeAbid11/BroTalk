import { defineConfig } from "vite";
import react from "@vitejs/plugin-react";
import { fileURLToPath } from "node:url";
export default defineConfig({
  root: fileURLToPath(new URL(".", import.meta.url)),
  envDir: "../../",
  plugins: [react()],
  worker: { format: "es" },
  server: { port: 1420, strictPort: true },
  build: { outDir: "../../dist", emptyOutDir: true },
  clearScreen: false,
});
