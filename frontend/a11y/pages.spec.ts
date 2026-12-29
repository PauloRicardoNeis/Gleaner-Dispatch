// Every page, at desktop and phone size, checked by axe-core against WCAG 2.2 level A and AA
// (the rules a machine can check: names, roles, contrast, structure, keyboard focus order hints).
// A page passes when axe finds nothing. Rules are never switched off here to get a pass.
//
// Before axe runs, each case checks that its page really rendered: the address did not change
// (no redirect), and its heading or landmark and a piece of the demo data (mock/demoBackend.ts)
// are on screen. Otherwise a missing route or an empty page would be scanned and pass.
import AxeBuilder from "@axe-core/playwright";
import { expect, test, type Locator, type Page } from "@playwright/test";

interface PageCase {
  name: string;
  path: string;
  /** What must be visible for this to be the intended page, with its data loaded. */
  shows: (page: Page) => Locator[];
}

const visible = (locator: Locator) => locator.filter({ visible: true }).first();
const heading = (page: Page, name: string, level = 1) => page.getByRole("heading", { name, exact: true, level });

const pages: PageCase[] = [
  {
    name: "today",
    path: "/",
    shows: (page) => [
      page.getByRole("main"),
      visible(page.getByRole("region", { name: "Needs you" }).getByText("Write tests for the invoice export")),
    ],
  },
  {
    name: "plans",
    path: "/plans",
    shows: (page) => [heading(page, "Plans"), visible(page.getByText("Claude Max 5x"))],
  },
  {
    name: "backlog",
    path: "/backlog",
    shows: (page) => [heading(page, "Backlog"), visible(page.getByRole("button", { name: /Unit tests for the billing module/ }))],
  },
  {
    name: "backlog, a task waiting for review",
    path: "/backlog?task=invoice-export-tests",
    shows: (page) => [
      heading(page, "Backlog"),
      // The task's row is the selected one, and its details offer Approve.
      visible(page.locator("[aria-current]").filter({ hasText: "Write tests for the invoice export" })),
      visible(page.getByRole("button", { name: /^Approve/ })),
    ],
  },
  {
    name: "backlog, new task form",
    path: "/backlog?new=1",
    shows: (page) => [
      heading(page, "Backlog"),
      page.getByRole("textbox", { name: "Title" }),
      visible(page.getByRole("button", { name: /Unit tests for the billing module/ })),
    ],
  },
  {
    name: "runs",
    path: "/runs",
    shows: (page) => [heading(page, "Runs"), visible(page.getByText("Find dead code in the web module"))],
  },
  {
    name: "a run",
    path: "/runs/3",
    shows: (page) => [heading(page, "Run #3"), visible(page.getByText("Find dead code in the web module"))],
  },
  {
    name: "settings",
    path: "/settings",
    shows: (page) => [
      heading(page, "Settings"),
      heading(page, "Usage collectors", 2),
      visible(page.getByText("sign-in expired, sign in to Codex again")),
    ],
  },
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

/** Fails unless the page is still at `path` and shows everything in `shows`. */
async function expectRendered(page: Page, path: string, shows: Locator[]) {
  await expect(page).toHaveURL((url) => url.pathname + url.search === path);
  for (const locator of shows) {
    await expect(locator).toBeVisible();
  }
}

for (const { name, path, shows } of pages) {
  for (const [screen, size] of Object.entries(screens)) {
    test(`${name} (${screen})`, async ({ page }) => {
      await page.setViewportSize(size);
      await page.goto(path);
      await settle(page);
      await expectRendered(page, path, shows(page));
      await check(page);
    });
  }
}

// The Settings page's own dialogs: each edit form, and the question before live mode.
const settingsDialogs = [
  { button: "Edit Claude Max 5x", dialog: "Edit Claude Max 5x", shows: "Percentile to trust" },
  { button: "Edit route Code tasks", dialog: "Edit route Code tasks", shows: "Executors, best first" },
  { button: "Edit executor codex-local", dialog: "Edit executor codex-local", shows: "Paid by" },
  { button: "Switch to live…", dialog: "Switch to live?", shows: "From the next tick on" },
];

for (const { button, dialog, shows } of settingsDialogs) {
  for (const [screen, size] of Object.entries(screens)) {
    test(`settings, "${button}" (${screen})`, async ({ page }) => {
      await page.setViewportSize(size);
      await page.goto("/settings");
      await settle(page);
      await page.getByRole("button", { name: button, exact: true }).click();
      await expect(page.getByRole("dialog", { name: dialog }).getByText(shows, { exact: false }).first()).toBeVisible();
      await check(page);
    });
  }
}

test("the command search (desktop)", async ({ page }) => {
  await page.goto("/");
  await settle(page);
  await page.keyboard.press("ControlOrMeta+k");
  const dialog = page.getByRole("dialog", { name: "Command search" });
  await expect(dialog.getByRole("combobox", { name: "Search or run a command" })).toBeFocused();
  await expect(dialog.getByRole("option", { name: /Approve: Write tests for the invoice export/ })).toBeVisible();
  await check(page);
});
