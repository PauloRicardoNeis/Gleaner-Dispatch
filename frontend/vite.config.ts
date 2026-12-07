// Vite configuration: the dev server, the production build and the unit tests (Vitest).
//
// In development the browser talks to Vite on port 5173, and Vite forwards /api and /v3 to the
// backend, so the backend needs no CORS setup. Set GLEANER_BACKEND when it runs on another port.
import react from "@vitejs/plugin-react";
import { defineConfig } from "vitest/config";
import { demoApi } from "./mock/demoApi.ts";

const backend = process.env.GLEANER_BACKEND ?? "http://localhost:8080";
const proxy = { "/api": backend, "/v3": backend };

// `npm run dev:demo` starts Vite in the mode "demo": made-up data from mock/demoApi.ts instead of
// the backend. A mode, not an environment variable, so the script is the same on every system.
export default defineConfig(({ mode }) => {
  const demo = mode === "demo";
  return {
    plugins: demo ? [react(), demoApi()] : [react()],
    server: { proxy: demo ? {} : proxy },
    preview: { proxy },
    // One JavaScript file of about 0.7 MB (mostly the chart library) is fine for an app served from
    // localhost, so the default 500 kB warning is raised instead of splitting the bundle.
    build: { outDir: "dist", chunkSizeWarningLimit: 1000 },
    // Helpers are tested in Node; component tests (*.test.tsx) ask for jsdom on their first line.
    test: { environment: "node", include: ["src/**/*.test.{ts,tsx}"], setupFiles: ["src/test/setup.ts"] },
  };
});
