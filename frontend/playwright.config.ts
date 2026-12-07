// Visual tests: Playwright photographs every story of the component catalogue (Storybook) at
// desktop and phone size, in the dark theme and the light draft, and compares each picture
// with the one kept in visual/screenshots/. See visual/README.md.
import { defineConfig } from "@playwright/test";

export default defineConfig({
  testDir: "visual",
  // Pictures are made and compared on Linux only, in the Playwright container of the version in
  // package.json, so that the browser and the font rendering are the same everywhere they run.
  snapshotPathTemplate: "{testDir}/screenshots/{arg}{ext}",
  fullyParallel: true,
  forbidOnly: !!process.env.CI,
  retries: 0,
  reporter: process.env.CI ? [["list"], ["html", { open: "never" }]] : "list",
  expect: {
    toHaveScreenshot: {
      // Exact pictures: a difference of a single pixel fails. Animations are stopped and the
      // caret hidden by Playwright, so nothing moves between two runs.
      maxDiffPixels: 0,
      animations: "disabled",
      caret: "hide",
    },
  },
  use: {
    baseURL: "http://127.0.0.1:6007",
    trace: "off",
  },
  webServer: {
    command: "npx vite preview --outDir storybook-static --port 6007 --strictPort --host 127.0.0.1",
    url: "http://127.0.0.1:6007/iframe.html",
    reuseExistingServer: !process.env.CI,
  },
});
