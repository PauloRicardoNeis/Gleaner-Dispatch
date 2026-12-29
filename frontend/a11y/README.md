# Accessibility checks

`npm run a11y` (Playwright with `--config playwright.a11y.config.ts`; there is no default
`playwright.config.ts`, so always go through the script) starts the dashboard on the demo data
(`npm run dev:demo`, port 5199), opens every
page at desktop (1280 × 800) and phone (390 × 844) size, plus the command search and the
Settings page's dialogs (its edit forms and the question before live mode), and runs
[axe-core](https://github.com/dequelabs/axe-core) on each against WCAG 2.2 levels A and AA. A
page passes when axe reports nothing. Before the scan, each case checks that its page really
rendered: the address is unchanged (no redirect) and its heading or landmark and some of the demo
data are on screen, so a missing route or an empty page fails instead of passing. The **Accessibility** workflow runs it on every pull
request that touches `frontend/`.

Needs a Chromium for Playwright: either `npx playwright install chromium` once, or run it in the
container CI uses:

```sh
docker run --rm -v "$PWD":/work -w /work --ipc=host mcr.microsoft.com/playwright:v1.63.0-noble npm run a11y
```

A failure lists, per rule, the elements and what is wrong with them (for contrast: the two
colours and the ratio). Fix the page; do not switch the rule off.

What a machine cannot check, and was not checked: whether names and labels make sense when
read aloud, the order a screen reader reads things in, whether every action works by keyboard
alone, and how the pages behave zoomed to 200 % or with large text.
