// One picture per story, colour scheme and screen size. The list of stories comes from the
// built catalogue (storybook-static/index.json), so a new story is photographed without
// touching this file; its first picture has to be made with --update-snapshots (see README).
import { expect, test } from "@playwright/test";
import { readFileSync } from "node:fs";

interface Entry {
  id: string;
  type: string;
  title: string;
  name: string;
}

const index = JSON.parse(readFileSync("storybook-static/index.json", "utf8")) as { entries: Record<string, Entry> };
const stories = Object.values(index.entries).filter((entry) => entry.type === "story");

/** The moment the demo data and every "3 minutes ago" are computed from. */
const NOW = new Date("2026-12-01T15:00:00Z");

const screens = {
  desktop: { width: 1280, height: 800 },
  phone: { width: 390, height: 844 },
} as const;

for (const story of stories) {
  for (const scheme of ["dark", "light"] as const) {
    for (const [screen, size] of Object.entries(screens)) {
      test(`${story.id} ${scheme} ${screen}`, async ({ page }) => {
        await page.setViewportSize(size);
        await page.emulateMedia({ reducedMotion: "reduce", colorScheme: scheme });
        await page.clock.setFixedTime(NOW);
        await page.goto(`/iframe.html?id=${story.id}&viewMode=story&globals=scheme:${scheme}`);
        await page.locator("#storybook-root > :not(style)").first().waitFor();
        // The pinned fonts (packages @fontsource/ibm-plex-*, served with the catalogue) are all
        // loaded before the picture, whether or not this story uses them: never a fallback font.
        const faces = await page.evaluate(async () => {
          const all = [...document.fonts];
          await Promise.all(all.map((face) => face.load().catch(() => face)));
          return all.map((face) => `${face.family} ${face.weight} ${face.status}`);
        });
        expect(faces.filter((face) => face.includes("IBM Plex Sans")).length).toBeGreaterThan(0);
        expect(faces.filter((face) => face.includes("IBM Plex Mono")).length).toBeGreaterThan(0);
        expect(faces.filter((face) => !face.endsWith("loaded"))).toEqual([]);
        // Every request to the demo backend has been answered and drawn.
        await page.waitForFunction(() => {
          const client = (window as unknown as { __gleanerQueries?: { isFetching(): number; isMutating(): number } }).__gleanerQueries;
          return client != null && client.isFetching() === 0 && client.isMutating() === 0;
        });
        await expect(page).toHaveScreenshot(`${story.id}--${scheme}-${screen}.png`, { fullPage: true });
      });
    }
  }
}
