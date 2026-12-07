// Accessibility checks: Playwright opens every page of the dashboard on the demo data
// (`npm run dev:demo`) and runs axe-core, the automated WCAG checker, on it. See a11y/README.md.
import { defineConfig } from "@playwright/test";

export default defineConfig({
  testDir: "a11y",
  fullyParallel: true,
  forbidOnly: !!process.env.CI,
  retries: 0,
  reporter: "list",
  use: {
    baseURL: "http://127.0.0.1:5199",
    trace: "off",
  },
  webServer: {
    command: "npx vite --mode demo --port 5199 --strictPort --host 127.0.0.1",
    url: "http://127.0.0.1:5199/",
    reuseExistingServer: !process.env.CI,
  },
});
