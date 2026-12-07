// One picture per story, colour scheme and screen size (see catalogue.ts for the list).
import { expect, test } from "@playwright/test";
import { shots } from "./catalogue";

/** The moment the demo data and every "3 minutes ago" are computed from. */
const NOW = new Date("2026-12-01T15:00:00Z");

for (const shot of shots()) {
  test(`${shot.storyId} ${shot.scheme} ${shot.screen}`, async ({ page }) => {
    await page.setViewportSize(shot.size);
    await page.emulateMedia({ reducedMotion: "reduce", colorScheme: shot.scheme });
    await page.clock.setFixedTime(NOW);
    await page.goto(`/iframe.html?id=${shot.storyId}&viewMode=story&globals=scheme:${shot.scheme}`);
    await page.locator("#storybook-root > :not(style)").first().waitFor();
    // Storybook is done with the story: drawn, and its play function (which opens a dialog, for
    // example) finished, without an error.
    await page.waitForFunction(
      () => (window as unknown as { __STORYBOOK_PREVIEW__?: { currentRender?: { phase?: string } } }).__STORYBOOK_PREVIEW__?.currentRender?.phase === "finished",
    );
    await expect(page.locator("body")).not.toHaveClass(/sb-show-errordisplay/);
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
    // The whole page, or with a dialog open the screen it covers (its overlay is as tall as the
    // screen, so a whole-page picture would show the page below it undimmed).
    const dialogOpen = await page.getByRole("dialog").isVisible();
    await expect(page).toHaveScreenshot(shot.file, { fullPage: !dialogOpen });
  });
}
