// Visual tests: Playwright photographs every story of the component catalogue (Storybook) at
// desktop and phone size, in the dark theme and the light draft, and compares each picture
// with the one kept in visual/screenshots/. See visual/README.md.
//
// Named for its suite, and always given with --config (npm run test:visual), so a bare
// `playwright test` never picks up this suite in place of another one, or the reverse.
import { defineConfig } from "@playwright/test";

export default defineConfig({
  testDir: "visual",
  // Pictures are made and compared on Linux only, in the Playwright container of the version in
  // package.json, so that the browser and the font rendering are the same everywhere they run.
  // The folder must match screenshotsDir in visual/catalogue.ts.
  snapshotPathTemplate: "{testDir}/screenshots/{arg}{ext}",
  fullyParallel: true,
  forbidOnly: !!process.env.CI,
  retries: 0,
  reporter: process.env.CI ? [["list"], ["html", { open: "never" }]] : "list",
  expect: {
    toHaveScreenshot: {
      // Strict pictures. `threshold` is how far a pixel's colour may move before it counts as
      // different; with Playwright's default (0.2) a button, a text colour or a whole page can
      // change shade and no pixel counts. 0.01 lets through only a step of one or two levels
      // out of 255 (the browser's rounding at the edge of a rounded corner differs that much
      // from run to run), and counts anything a person could see. The few pixels allowed are for
      // antialiasing at glyph edges, far fewer than any real change (one changed digit is
      // dozens). Animations are stopped and the caret hidden by Playwright, so nothing moves
      // between two runs.
      threshold: 0.01,
      maxDiffPixels: 4,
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
