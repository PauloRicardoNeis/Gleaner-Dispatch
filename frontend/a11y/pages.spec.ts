// Every page, at desktop and phone size, checked by axe-core against WCAG 2.2 level A and AA
// (the rules a machine can check: names, roles, contrast, structure, keyboard focus order hints).
// A page passes when axe finds nothing. Rules are never switched off here to get a pass.
import AxeBuilder from "@axe-core/playwright";
import { expect, test, type Page } from "@playwright/test";

const pages: [string, string][] = [
  ["today", "/"],
  ["plans", "/plans"],
  ["backlog", "/backlog"],
  ["backlog, a task waiting for review", "/backlog?task=invoice-export-tests"],
  ["backlog, new task form", "/backlog?new=1"],
  ["runs", "/runs"],
  ["a run", "/runs/3"],
  ["settings", "/settings"],
];

const screens = {
  desktop: { width: 1280, height: 800 },
  phone: { width: 390, height: 844 },
} as const;

async function check(page: Page) {
  const results = await new AxeBuilder({ page })
    .withTags(["wcag2a", "wcag2aa", "wcag21a", "wcag21aa", "wcag22a", "wcag22aa"])
    .analyze();
  const found = results.violations.map((v) => ({
    rule: v.id,
    impact: v.impact,
    help: v.help,
    where: v.nodes.slice(0, 5).map((n) => `${n.target.join(" ")}: ${n.failureSummary?.split("\n").slice(1, 3).join(" ").trim()}`),
  }));
  expect(found, JSON.stringify(found, null, 2)).toEqual([]);
}

async function settle(page: Page) {
  await page.emulateMedia({ reducedMotion: "reduce" });
  // The page has loaded its data when nothing says it is loading any more.
  await page.waitForLoadState("networkidle");
  await page.evaluate(() => document.fonts.ready);
}

for (const [name, path] of pages) {
  for (const [screen, size] of Object.entries(screens)) {
    test(`${name} (${screen})`, async ({ page }) => {
      await page.setViewportSize(size);
      await page.goto(path);
      await settle(page);
      await check(page);
    });
  }
}

test("the command search (desktop)", async ({ page }) => {
  await page.goto("/");
  await settle(page);
  await page.keyboard.press("ControlOrMeta+k");
  await page.getByRole("dialog").waitFor();
  await check(page);
});
