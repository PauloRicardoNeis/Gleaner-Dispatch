# Visual tests

Every story of the component catalogue (Storybook, `npm run storybook`) is photographed at two
sizes (desktop 1280 × 800, phone 390 × 844) in two colour schemes (dark, which is the app's, and
the light draft), and compared pixel for pixel with the pictures in `screenshots/` (any change
of colour counts; only a few antialiased pixels are let through, see
`playwright.visual.config.ts`). The pictures
are part of the repository: a change that alters how a page looks must change its pictures in the
same commit, and the pull request shows the before and after.

What makes the pictures repeatable:

- **Data**: the demo backend (`mock/demoBackend.ts`), answered inside the browser
  (`.storybook/demoFetch.ts`), built fresh for every story.
- **Time**: the clock is fixed at 2026-12-01 15:00 UTC, so "3 minutes ago" and countdowns never
  move.
- **Fonts**: IBM Plex Sans and Mono come from the `@fontsource` packages, at the versions in
  `package-lock.json`, served with the catalogue. Every face is loaded before a picture, and the
  test fails if one is missing, so a system font never stands in.
- **Motion**: animations are stopped and the system's "reduce motion" is on.
- **Dialogs**: a story that shows a dialog opens it in its `play` function, with the key a person
  would press; the picture is taken once Storybook says the story (play function included) has
  finished.
- **Browser and system**: the tests run only on Linux, in the Playwright container
  `mcr.microsoft.com/playwright:v<version>-noble`, the version being that of `@playwright/test` in
  `package.json` (CI checks they match). The pictures in `screenshots/` were made in that same
  container. Running the tests elsewhere (your Windows or macOS) will show differences in text
  rendering; that is expected, not a bug.

## Running them

With Docker, from `frontend/`:

```sh
npm ci
npm run build-storybook
docker run --rm -v "$PWD":/work -w /work --ipc=host mcr.microsoft.com/playwright:v1.63.0-noble npm run test:visual
```

The suite has its own config, `playwright.visual.config.ts`, which `npm run test:visual` passes
with `--config`; a bare `npx playwright test` is not how to run it.

On a difference, `playwright-report/` shows the expected picture, the new one and the
difference. In CI, the **Visual** workflow uploads that report as the artifact
`visual-differences`.

## After a change that should look different

Make new pictures with the same command plus `-- --update-snapshots`
(`npm run test:visual -- --update-snapshots`), look at them (they are plain PNG files), and commit
them with the change. A new story needs the same: its first pictures are made by
`--update-snapshots`.

Without Docker: push the change, let the **Visual** workflow fail, and download its artifact
`visual-new-pictures`. It holds the whole `visual/screenshots/` folder as the same container
drew it in that run. Look at the pictures, copy them over the folder, and commit.

A removed or renamed story leaves its pictures behind; `screenshots.spec.ts` fails on any picture
that no story, scheme and screen size calls for, so delete them in the same change.

When you upgrade `@playwright/test`, change the container version in the command above and in
`.github/workflows/visual.yml`, and make all pictures again.
