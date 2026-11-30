# Gleaner Dispatch web dashboard

The browser side of Gleaner Dispatch: React + TypeScript, built with Vite. It only talks to the
backend's JSON API. It has five pages: **Usage**, **Forecast**, **Backlog**, **Runs** (what the
dispatcher decided, the runs with their transcripts) and **Settings**. The top bar of every page
has the pause switch: it shows the dispatch mode and stops or resumes all dispatching.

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
| `npm test` | Unit tests (Vitest) for the pure helpers in `src/lib` |
| `npm run build` | Type-checks, then writes the static site to `dist/` |
| `npm run preview` | Serves `dist/` on port 4173, with the same `/api` forwarding |
| `npm run generate:api` | Regenerates the API types from the backend (see below) |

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
   ├─ main.tsx             entry point: React, router, data cache (reloads every 60 s)
   ├─ App.tsx              which URL shows which page
   ├─ styles.css           the one stylesheet; light and dark follow the operating system
   ├─ api/                 generated types, the client, one data hook per endpoint
   ├─ pages/               one file per page
   ├─ components/          the parts of the pages: cards, meters, charts, forms, task rows
   └─ lib/                 pure helpers (time, labels, forecast, tasks, dispatch, runs,
                           transcript) and their tests
```

For a new endpoint: regenerate the API types, add a hook to `src/api/queries.ts` (or
`dispatchQueries.ts`), use it in the page.

## Refresh rates

Everything reloads every 60 seconds. While a run is queued or running, the run list, that run's
page and its open transcript reload every 5 seconds instead. The transcript is only loaded after
"Show transcript" is clicked, and only its last 500 lines are drawn.
