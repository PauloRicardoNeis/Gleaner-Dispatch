# Gleaner Dispatch web dashboard

The browser side of Gleaner Dispatch: React + TypeScript, built with Vite and Mantine. It only
talks to the backend's JSON API. It has five pages, built from the UI design spec
(https://claude.ai/artifact/H5JodJdHUQof1E35Dk9hav) and its boards:

| Page | Address | What it answers |
| --- | --- | --- |
| **Today** (home) | `/` | What can I spend, and does anything need me? |
| **Plans** | `/plans` | Why is this much ripe? (usage and forecast per plan) |
| **Backlog** | `/backlog` | What is queued, in what order, and where will it run? |
| **Runs** | `/runs`, `/runs/:id` | What did the dispatcher do, and what did it cost? |
| **Settings** | `/settings` | How is the app set up, and how do I change it? |

The top bar of every page has the command search (⌘K or Ctrl+K), the dry-run indicator and
Pause all. Every page also works on a phone: the panes stack, filters become chips, details open
under the selected row.

Keys: ⌘K search, G then T/P/B/R/S go to a page, R record a reading, P pause or resume. On the
working pages J/K move, and the status bar lists the page's own keys (A approve, E edit, N new task,
G group, S stop a run, / filter). No key acts on the page while a dialog is open over it: pages
register their keys with `usePageKeys` (`src/components/frame/usePageKeys.ts`), never with
Mantine's `useHotkeys` directly, and ESLint enforces that.

There are two ways to run it:

| Mode | Processes | Address | Use it for |
| --- | --- | --- | --- |
| Dev mode | backend + Vite dev server | http://localhost:5173 | Changing the dashboard: edits show up at once |
| Single jar | backend only | http://localhost:8080 | Just using the app; no Node at run time |

## Dev mode: two processes

You need **Node 22** (it brings `npm`).

```bash
# terminal 1
cd backend
./gradlew bootRun

# terminal 2
cd frontend
npm install        # first time only
npm run dev
```

Open http://localhost:5173. The dev server forwards `/api` and `/v3` to the backend on
http://localhost:8080, so there is nothing to configure. If the backend runs on another port:
`GLEANER_BACKEND=http://localhost:8091 npm run dev`.

## Demo mode: no backend needed

```bash
npm run dev:demo
```

Serves made-up plans, tasks and runs (the scenario of the design boards, `mock/demoBackend.ts`)
from `mock/demoApi.ts` inside the Vite dev server, so the dashboard can be seen without the Java
backend or any real quota. Buttons work against that in-memory data. Never part of the built app.

## Component catalogue and visual tests

```bash
npm run storybook          # the catalogue at http://localhost:6006
npm run build-storybook    # a static copy in storybook-static/
```

Storybook shows every page (frame included) and the small shared parts, on the same demo data,
answered inside the browser (`.storybook/demoFetch.ts`), so no backend is needed. The toolbar's
**Scheme** switches between dark (the app) and a light draft that the app does not use (see the
comment in `src/theme/tokens.css`). Stories live in `src/stories/`.

Every story is also a visual test: photographed at desktop and phone size, dark and light, and
compared with the pictures in `visual/screenshots/`. How to run them and how to update the
pictures: [visual/README.md](visual/README.md).

## Single-jar mode: the backend serves the dashboard

```bash
cd backend
./gradlew build -PwithFrontend     # needs Node 22 on the PATH, only for this build
java -jar build/libs/gleaner-dispatch-0.1.0-SNAPSHOT.jar
```

Open http://localhost:8080. The API stays at `/api`, the API docs at `/swagger-ui.html`.

What `-PwithFrontend` does (see the end of `backend/build.gradle.kts`): it runs `npm ci` and
`npm run build` here, then copies `frontend/dist` into the jar as static files. The class
`api/SpaForwardController.java` in the backend makes page addresses such as `/backlog` work when
you open or reload them directly. When you add a page to `src/App.tsx`, add its address there too.

Without the flag the backend builds exactly as before and needs no Node. One thing to know: if a
`frontend/dist` folder already exists (from an earlier `npm run build`), a plain `./gradlew build`
or `bootRun` copies it into the app as it is, without rebuilding it. Delete `frontend/dist` if you
do not want that.

## Commands

| Command | What it does |
| --- | --- |
| `npm run dev` | Dev server with live reload on port 5173 |
| `npm run typecheck` | Compiles the TypeScript without producing files (like `javac` with no output) |
| `npm run lint` | ESLint, the standard Vite React + TypeScript rules |
| `npm test` | Unit tests (Vitest): the pure helpers in `src/lib` and the theme's contrast in `src/theme` in Node, and component tests (`*.test.tsx`) in jsdom against the demo data |
| `npm run build` | Type-checks, then writes the static site to `dist/` |
| `npm run preview` | Serves `dist/` on port 4173, with the same `/api` forwarding |
| `npm run generate:api` | Regenerates the API types from the backend (see below) |
| `npm run storybook` | The component catalogue on port 6006 (see "Component catalogue and visual tests") |
| `npm run build-storybook` | The catalogue as static files in `storybook-static/`, which the visual tests use |
| `npm run test:visual` | The visual tests (Playwright, `playwright.visual.config.ts`); Linux container only, see `visual/README.md` |
| `npm run a11y` | Accessibility checks of every page with axe-core (see [a11y/README.md](a11y/README.md)) |

## The typed API client

The backend describes its API as OpenAPI at `/v3/api-docs` (springdoc builds it from the
controllers and records). Two files are derived from it and kept in Git:

- `openapi.json`: a snapshot of that description
- `src/api/schema.d.ts`: TypeScript types generated from the snapshot; never edit it by hand

After changing a controller or a record in the backend:

```bash
cd backend && ./gradlew bootRun     # in one terminal
cd frontend && npm run generate:api # in another
npm run typecheck                   # shows every place in the frontend the change affects
```

`generate:api` downloads the description from the running backend, saves the snapshot, and
regenerates the types. If the backend is not running it regenerates from the existing snapshot.

`src/api/client.ts` wraps the types in a small `fetch` client, so `api.GET("/api/status")` only
compiles for URLs and parameters that exist. `src/api/queries.ts` has one hook per endpoint
(`src/api/dispatchQueries.ts` for the dispatcher and the runs); pages use those hooks.

Known rough edge: springdoc marks every response field as optional, and the backend sends missing
values as `null`. The code therefore checks fields with `!= null` before using them.

## Layout

```
frontend/
├─ openapi.json            snapshot of the backend's API description
├─ scripts/generate-api.mjs
└─ src/
   ├─ main.tsx             entry point: Mantine, React, router, data cache (reloads every 60 s)
   ├─ App.tsx              which URL shows which page
   ├─ theme/               the visual system: Mantine theme, CSS variables, shared component styles
   ├─ api/                 generated types, the client, one data hook per endpoint, and
   │                       useModel.ts, which every page uses for plans, tasks and runs
   ├─ components/frame/    top bar, command search, record-a-reading form, global keys
   ├─ components/ui/       page bar, panes, status bar, filters, inspector, dot, meter, stat tile
   ├─ pages/               one file per page, its parts and CSS in a folder of the same name
   ├─ test/                setup of the component tests; renders the app on the demo data
   └─ lib/                 pure helpers and their tests; model.ts turns the API's data into
                           what the pages show (ripe quota per plan, each task's lane and plan)
```

For a new endpoint: regenerate the API types, add a hook to `src/api/queries.ts` (or
`dispatchQueries.ts`), use it in the page.

## The Settings page

Everything on it can be changed there; each section is a file in `src/pages/settings/`:

| Section | What you change | Where it goes |
| --- | --- | --- |
| Dispatch mode | Dry run or live. Switching to live asks first. | `POST /api/dispatch/mode`; stored in the database |
| Usage collectors | A switch per collector and per source | `PATCH /api/collectors/…`; stored in the database |
| Plans and caution | A plan's name, cost and the four caution settings | `PATCH /api/plans/{id}`; written into `config/plans.yaml` |
| Routes and executors | A route's name and executor order; an executor's plan, skills and model | `PATCH /api/routes/{id}`, `/api/executors/{id}`; written into `config/routes.yaml` |

The backend edits the YAML files in place, so comments and layout stay as they are. A form sends
only what changed (`src/lib/settings.ts` works that out and checks the values first), and shows
the backend's own sentence when it refuses, for example when a file has a mistake.

## Refresh rates

Everything reloads every 60 seconds. While a run is queued or running, the run list, that run's
page and its transcript reload every 5 seconds instead. The full run page draws only the last 500
lines of the transcript.
