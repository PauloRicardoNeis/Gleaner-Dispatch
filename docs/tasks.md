# Tasks, routes and executors

The backlog is a set of YAML files in the config folder (`config/` by default, see
`gleaner.config-dir`):

```
config/
├─ routes.yaml          executors and routes
└─ tasks/
   ├─ my-task.yaml      one file per task or evergreen template
   └─ examples/         never read; copy a file up one level to use it
```

The files are the source of truth for what a task **is**. The database mirrors them and adds
what **happens** to a task: its status and, for evergreen templates, when it last ran.

The backend re-reads the files on startup and on every scheduler tick (15 minutes by default).
Nothing needs a restart.

## A task file

A one-off task in the backlog tier:

```yaml
id: tests-billing-module
title: Write unit tests for the billing module
tier: backlog            # scheduled | backlog | evergreen
rank: 20                 # lower runs first within the tier
kind: code               # code | chat | asset
prompt: |
  Add JUnit tests for src/main/java/app/billing. Aim for the untested
  branches listed in coverage/report.txt. Do not change production code.
workspace:
  repo: ~/code/my-app
  base_branch: main
delivery: pull_request   # branch | commit | pull_request | cloud_agent | file
estimate:
  cost_percent: 6        # share of a weekly window, refined from past runs
  max_minutes: 45
route: code-default      # which executors may take it
```

An evergreen template that files follow-up tasks:

```yaml
id: coverage-analysis
title: Analyse test coverage in my-app
tier: evergreen
kind: chat
every: 7d                # at most once a week, only from surplus
prompt: |
  Read the latest coverage report and list the 3 riskiest untested areas.
  For each, output a task in the YAML task format.
output:
  spawn_tasks:           # each task it outputs is added to the backlog
    tier: backlog
    route: code-default
    needs_review: true   # you approve spawned tasks before they run
```

### Follow-up tasks from a template

A task with `output.spawn_tasks` files new tasks from its answer. It must deliver a written
answer (`kind: chat`, delivery `file`).

1. When a run of it starts, a short instruction is added to the end of the prompt (the run's
   stored `prompt` shows it). It tells the agent to end its answer with one fenced YAML block
   that holds a list of tasks in exactly this shape:

   ````
   ```yaml
   - title: One line that says what to do
     kind: code               # code or chat
     prompt: |
       The full instructions for the agent that will do the task.
     workspace:               # code tasks only; left out, the template's workspace is used
       repo: /path/to/the/repository
       base_branch: main
     delivery: pull_request   # code tasks only
     estimate:
       cost_percent: 5
       max_minutes: 30
   ```
   ````

2. After a **successful** run the answer in `data/outbox` is read. Accepted: blocks marked
   `yaml` in a markdown answer (blocks with no language only when none is marked `yaml`), or an
   answer that is YAML as a whole. Inside: a list of tasks, several documents separated by
   `---`, a single task, or `tasks:` with a list.
3. Each task is filed like a task sent to `POST /api/tasks`: it gets a file in `config/tasks`,
   `source: api` and `parent: <the template's id>`. Tier, route and `needs_review` always come
   from the template's `output.spawn_tasks`, whatever the answer says. By default the new tasks
   wait as `needs_review` until you approve them.

The limits, because the answer is text written by a model:

- An entry that is not a valid task (no title, unknown kind, unknown key, a code task with no
  repository) is skipped with a `spawn_error` event that says why. The other entries are filed.
- At most `gleaner.dispatch.max-spawned-tasks` (5) tasks per run; the rest are dropped with
  one `spawn_error` event.
- A follow-up task can never be evergreen or file tasks itself: `every` and `output` in an
  entry make it invalid, and only the fields shown above (plus `id`, `rank`, `deadline`) are read.
- If the template already filed a task with the same title that is still open, it is not filed
  again (`spawn_skipped` event).
- An answer with no YAML task list writes one `spawn_error` event; the run still counts as
  succeeded. An empty list (`[]`) is fine and means "nothing to do".

Every filed task writes a `task_spawned` event.

A scheduled task (finite, with a soft deadline):

```yaml
title: Draft release notes for the December release
tier: scheduled
deadline: 2026-12-15
kind: chat
prompt: Read the git log since the last tag and write release notes.
```

### Every field

Only `title`, `kind` and `prompt` are required (plus `workspace.repo` for code tasks).
A key that is not in this table is an error, so typos are caught.

| Key | Values | Default | Meaning |
| --- | --- | --- | --- |
| `id` | lower-case letters, digits, `-`, `_` (max 64) | the file name without `.yaml` | Name of the task in the API and in the run log. Must be unique. |
| `title` | text | required | One line for lists. |
| `tier` | `scheduled`, `backlog`, `evergreen` | `backlog` | Priority tier, see "Dispatch order" below. |
| `rank` | whole number | `100` | Lower runs first within the tier. |
| `kind` | `code`, `chat`, `asset` | required | What the task produces: changes to a repo, a text answer, or files (an image, a report, a data file) delivered to the outbox. |
| `prompt` | text, usually a `\|` block | required | The instructions given to the agent. |
| `workspace.repo` | path | required for `code` | The repository (or folder) the agent works in. |
| `workspace.base_branch` | branch name | `main` | The branch new work starts from. |
| `delivery` | `branch`, `commit`, `pull_request`, `cloud_agent`, `file` | `branch` for code, `file` otherwise | How the result reaches you. Code tasks use one of the first four; chat and asset tasks always use `file` (the outbox). |
| `estimate.cost_percent` | number, above 0 up to 100 | `5` | Your guess of the cost of one run, as a share of a weekly window. The dispatcher refines it from past runs without changing the file, see [dispatch.md](dispatch.md). |
| `estimate.max_minutes` | whole number, at least 1 | `30` | Wall-clock limit for one run. |
| `route` | a route id from `routes.yaml` | `code-default` for code, `chat-default` for chat, `asset-default` for asset | Which executors may take the task. |
| `deadline` | `2026-12-15` or `2026-12-15T18:00:00Z` | none | Soft deadline. A bare date means 00:00 UTC that day. Within 48 hours of it (or past it) a `scheduled` task jumps to the front of the queue. |
| `every` | a number and `m`, `h`, `d` or `w`: `90m`, `12h`, `7d`, `2w` | none (always due) | Evergreen only: the shortest time between two runs. |
| `output.spawn_tasks.tier` | `scheduled`, `backlog` | `backlog` | Tier of the follow-up tasks this task files. |
| `output.spawn_tasks.route` | a route id | the default route for the spawned task's kind | Route of the follow-up tasks. |
| `output.spawn_tasks.needs_review` | `true`, `false` | `true` | Whether follow-up tasks wait for your approval. |
| `needs_review` | `true`, `false` | `false` | `true`: the task starts as `needs_review` and waits for `approve`. Tasks filed through the API get `true` unless they ask otherwise. |
| `enabled` | `true`, `false` | `true` | `false`: the task is loaded and listed but never dispatched. All example files have it. |
| `parent` | a task id | none | The evergreen task that filed this one. |
| `source` | `yaml`, `api` | `yaml` | Who wrote the file. The API writes `api`. |

The defaults in the table are settings under `gleaner.backlog` in
`backend/src/main/resources/application.yaml`.

### The examples never run by accident

Two things protect them. Only files directly inside `config/tasks/` are read, so
`config/tasks/examples/` is ignored. And every example has `enabled: false`, so even a copy
does nothing until you remove that line.

## Status

Status is not in the file. It lives in the database and survives every reload.

| Status | Meaning | How it gets there |
| --- | --- | --- |
| `needs_review` | Waits for your approval | New task with `needs_review: true` |
| `ready` | May be dispatched | New task; `approve`; `resume` |
| `running` | A run is in progress | The dispatcher |
| `done` | Finished | The dispatcher (never for evergreen: those go back to `ready`) |
| `failed` | The last run failed | The dispatcher; `resume` retries it |
| `cancelled` | You said no | `cancel` |
| `paused` | Set aside | `pause`; `resume` puts it back |
| `removed` | Its file is gone | Deleting the file |

What a reload does:

- **New file**: the task is added as `ready` (or `needs_review`).
- **Changed file**: the definition is updated; status and last run are kept.
- **Deleted file**: the task becomes `removed`. The row stays, because runs point at it. If the
  file comes back, the task starts over as `ready` (or `needs_review`).
- **File with a mistake**: the file is skipped and the task keeps its last good definition. The
  problem is logged and written once to the event log as a `config_error` (see `GET /api/events`),
  and again only when the file changes. Other files are not affected.

Since status is only in the database, deleting `data/gleaner.db` makes every task `ready` again,
finished ones included. Delete the files of finished tasks first if you ever do that.

## Dispatch order

The dispatcher asks for candidates: tasks that are `ready`, enabled and on a route that exists.
They come in this order:

1. `scheduled` tasks whose deadline is less than 48 hours away or already passed, earliest deadline first.
2. The other `scheduled` tasks, then `backlog`, then `evergreen`.
3. Within a tier by `rank`, lowest first; ties go to the task that was created first.

An evergreen template is only a candidate when `every` has passed since its last run. After a
run it goes back to `ready`, whether the run worked or not, and waits `every` again.

## routes.yaml

```yaml
executors:
  - id: claude-code-local
    plan: claude-max           # a plan id from plans.yaml: runs here spend this plan's quota
    type: claude_code          # claude_code | codex | codex_cloud | api
    location: local            # which runner holds the sign-in; only "local" for now
    skills: [code, chat]       # task kinds it can do
    model: some-model-name     # optional; leave out for the tool's default

routes:
  - id: code-default
    name: Code tasks           # optional
    executors: [claude-code-local, codex-local]   # tried in this order; the first with room wins
```

| Key | Values | Default | Meaning |
| --- | --- | --- | --- |
| `executors[].id` | slug | required | Name used in routes and in the run log. |
| `executors[].plan` | a plan id from `plans.yaml` | required | The plan whose quota this executor spends. |
| `executors[].type` | `claude_code`, `codex`, `codex_cloud`, `api` | required | The tool it wraps. |
| `executors[].location` | text | `local` | The runner that holds the sign-in. |
| `executors[].skills` | list of `code`, `chat`, `asset` | empty, meaning anything | Task kinds it can do. |
| `executors[].model` | text | none | Model to ask for. |
| `routes[].id` | slug | required | What a task writes in `route:`. |
| `routes[].name` | text | the id | Label for lists. |
| `routes[].executors` | list of executor ids | required, at least one | Order in which executors are tried. |

### Changing it on the dashboard

The Settings page (**Routes and executors**) edits this file for you: a route's name and the
executors it tries, in order, and an executor's plan, skills and model. So does the API
(`PATCH /api/routes/{id}`, `PATCH /api/executors/{id}`, see "The API"). An edit changes only the
values that differ, in their place: comments, blank lines and the way each list is written stay
as they are. It counts from the next dispatcher pass on, and writes a `settings` event.

Ids, an executor's `type` and `location`, and adding or removing routes and executors are done
in the file by hand. A file that has a mistake is never overwritten: the edit is refused (409)
until you fix it.

An executor on an unknown plan, or a route that lists an unknown executor, is skipped with a
`config_error` event; the rest of the file still loads. An executor or route that is deleted
from the file is switched off, not deleted from the database. A task whose route is gone stays
in the list but is never dispatched, and its file is reported as a `config_error`.

## The API

Field names are camelCase versions of the YAML keys (`costPercent`, `baseBranch`, `routeId`).
In requests, words such as tier and delivery are written as in the YAML (`backlog`,
`pull_request`). In responses they are upper case (`BACKLOG`, `PULL_REQUEST`), and `every` is
an ISO-8601 duration (`PT168H` for `7d`).

| Endpoint | Purpose |
| --- | --- |
| `GET /api/tasks?status=&tier=` | Tasks in tier, rank and creation order. Without `status`, everything except `removed`. |
| `GET /api/tasks/{id}` | One task |
| `GET /api/tasks/{id}/estimate` | What the dispatcher expects one run to cost, and where the number comes from |
| `POST /api/tasks` | File a task. Writes `config/tasks/<id>.yaml`. Starts as `needs_review` unless `"needsReview": false`. |
| `POST /api/tasks/{id}/approve` | `needs_review` to `ready` |
| `POST /api/tasks/{id}/cancel` | To `cancelled` (not while running) |
| `POST /api/tasks/{id}/pause` | `ready` to `paused` |
| `POST /api/tasks/{id}/resume` | `paused` or `failed` to `ready` |
| `PATCH /api/tasks/{id}` | Edit a task: the body holds only the fields to change, see "Editing a task" below. Rewrites the task's file. |
| `GET /api/routes` | Routes with their executors in order |
| `GET /api/executors` | Executors |
| `PATCH /api/routes/{id}` | Edit a route in `routes.yaml`: `{"name": "Code", "executorIds": ["codex-local", "claude-code-local"]}`, either field alone is fine. The list replaces the route's executors, in that order. 400 for no executor, one listed twice or one that does not exist. |
| `PATCH /api/executors/{id}` | Edit an executor in `routes.yaml`: `{"planId": "claude-max", "skills": ["code", "chat"], "model": "some-model"}`, any of them alone is fine. An empty `skills` list means "anything"; an empty `model` goes back to the tool's default. 400 for an unknown plan or task kind. |

File a task (this is what another agent sends):

```bash
curl -X POST localhost:8080/api/tasks \
  -H 'Content-Type: application/json' \
  -d '{
    "title": "Investigate the flaky login test",
    "kind": "code",
    "tier": "backlog",
    "rank": 30,
    "prompt": "Find out why LoginTest fails one run in ten.",
    "workspace": {"repo": "~/code/my-app", "baseBranch": "main"},
    "delivery": "pull_request",
    "estimate": {"costPercent": 4, "maxMinutes": 40},
    "routeId": "code-default"
  }'
```

Only `title`, `kind` and `prompt` are required (and `workspace.repo` for code). Other fields:
`id` (made from the title when left out), `deadline`, `every`, `needsReview`, `enabled`, `parentTaskId`,
and `spawn` with `tier`, `routeId`, `needsReview`.

### Editing a task

`PATCH /api/tasks/{id}` takes a [JSON Merge Patch](https://www.rfc-editor.org/rfc/rfc7396): the
fields of the `POST` body that you want to change, and nothing else.

```bash
curl -X PATCH localhost:8080/api/tasks/investigate-the-flaky-login-test \
  -H 'Content-Type: application/json' \
  -d '{"title": "Fix the flaky login test", "workspace": {"baseBranch": "develop"}, "deadline": null}'
```

- A field you leave out stays as it is. A nested object (`workspace`, `estimate`, `spawn`) is
  merged field by field, so `{"workspace": {"baseBranch": "develop"}}` keeps the repository.
- `null` takes a field back to its default, the same as leaving the key out of the file:
  `"deadline": null` removes the deadline, `"routeId": null` goes back to the default route,
  `"spawn": null` stops a template from filing tasks.
- Editable: `title`, `kind`, `prompt`, `tier`, `rank`, `workspace`, `delivery`, `estimate`,
  `routeId`, `deadline`, `every`, `spawn`, `needsReview` and `enabled`.
- The result is checked exactly like a new task (400 with the field named, for example
  `workspace.repo is required for a code task` after `{"kind": "code"}` on a chat task). An
  unknown field is a 400 too, so typos are caught.

Where an edit goes: what a task **is** lives in its file, so an edit is written to the file and
the database follows at once, just as when you edit the file by hand. The next sync reads the
same file and keeps the edit. This works for tasks filed through the API and for hand-written
files alike, and `source` stays what it was.

- The changes are applied to what the file says at that moment, not to the copy in the
  database. So if you changed the file by hand a second ago and the sync has not run yet, your
  hand edit is kept, and two edits sent at once cannot undo each other.
- A file that has a mistake right now is never overwritten: the edit is refused with 409 and
  the file stays as it is. Fix the file first, then edit again.
- The file is written in one step (to a temporary `.tmp` file next to it, then renamed over the
  old one), so a sync or a crash never sees half a file.
- While an edit is checked and written, the task cannot start a run. A run that starts right
  after the edit gets the new definition.

- A change of `rank` alone rewrites only the `rank:` line; comments and the rest of the file stay.
- Any other change writes the whole file again, in the layout the API uses for new files: every
  field is spelled out (defaults included) and **comments in the file are lost**. If a file's
  comments matter to you, edit that file by hand instead.
- An edit that changes nothing writes nothing.

What cannot be edited:

| What | Answer | Why |
| --- | --- | --- |
| `id` (or anything other than the task's own id in the body) | 400 | The id names the file, the runs and the follow-up tasks that point at it. File a new task instead. |
| `parentTaskId` | 400 | It records which template filed the task. |
| `source` | 400 | It says who wrote the file first, and is not part of the body. Like any unknown field, it is refused. |
| A task that is `running` | 409 | The run already has the definition. Wait for it to end, or cancel the run. |
| A `removed` task, or one whose file is gone | 409 | There is no file to write to. |
| A task whose file has a mistake now | 409 | The file would be overwritten with what the database last knew. Fix the file first. |

Status is not part of the definition: an edit keeps the task's status and last run. Changing
`needsReview` only decides how the task starts if its file is ever added again; a task waiting
for review still needs `approve`.

Errors are JSON problem details: 400 for a bad or missing field (the `detail` names it, for
example `title must not be blank`), 404 for an
unknown task, 409 when the id is taken or the action does not fit the task's status (approving a
task that is not waiting, editing one that runs).
