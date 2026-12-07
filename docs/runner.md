# The runner and its executors

The runner is the part of the backend that does the work: it takes a task, starts a CLI agent on
it, watches the clock, and hands back a result. This page explains how it is built, what keeps an
unattended agent from doing damage, where its files go, and how to try it on your own computer.

Two tools are supported, each run headless with the sign-in you already have on this computer:
**Claude Code** (`claude -p`) and **Codex** (`codex exec`). The cloud agents and plain API calls
come later; a run on one of those fails at once with "no executor for type CODEX_CLOUD yet".

The Claude Code executor has made real runs. **The Codex executor has not made one yet**: it was
written against `codex --help` and tested with a fake program. See "What was confirmed and what is
a guess" for both.

Runs are started by the dispatcher in live mode (see [dispatch.md](dispatch.md)) and by the manual
trigger `POST /api/tasks/{id}/run-now`. In dry-run mode, the default, only the manual trigger starts
anything.

## How it is built

The spec splits the app into a **control plane** that decides and a **runner** that holds the
sign-ins and does the work. In the code that is two packages with a narrow door between them:

```
control plane                                   runner
dispatch/RunService  ── RunJob ──────────────►  runner/Runner
  keeps the run table,                            a small pool of worker threads,
  the task status and        ◄── RunResult ──     the time limit, cancel
  the event log              (via RunListener)        │
                                                      ▼
                                                runner/executors/AgentExecutor   (one per tool)
                                                  └─ CliAgentExecutor            (the flow of a local run)
                                                       ├─ ClaudeCodeExecutor
                                                       └─ CodexExecutor
```

- `RunJob` is everything the runner needs for one run: the prompt, the repository and branches, the
  delivery, the time limit, the executor's model, and the folders it may write to. Plain values
  only, so it can be sent as JSON to a runner on another machine later.
- `RunResult` is what comes back: status, a message for you, a result link, the branch, the exit code.
- `Runner` is the only class the control plane calls: `submit`, `cancel`, `isActive`, `pathsFor`.
  It never touches the database.
- `AgentExecutor` is the interface a tool implements. The runner picks the one whose `type()`
  matches the executor's `type` in `config/routes.yaml` (`claude_code`, `codex`).
- `CliAgentExecutor` holds everything that is the same for any CLI agent on this computer: the
  worktree and branch, committing, delivery, the outbox, the transcript, and the check of the
  settings against the agent's rule of forbidden arguments (at startup and for every run). `RunnerTools` runs its
  git and gh steps, `AgentProcess` the agent's process.
- `ClaudeCodeExecutor` and `CodexExecutor` add only what is their own: the command line (which is
  also where the agent is confined), the environment variables the agent gets, and how to read
  from its output whether it worked and what its answer was. To add another CLI agent, write one
  such class.
- `RunService` (control plane) is the only thing that writes the `run` table.

### The life of a run

| Step | Run status | Task status | Event |
|---|---|---|---|
| `RunService.start` (or run-now) | `queued`, with `trigger` `dispatched` (or `run_now`) | `ready` → `running` | `run_started` |
| A worker picks it up | `running` | | |
| The agent finishes and the work is delivered | `succeeded` | `done` (evergreen: back to `ready`) | `run_finished` |
| The agent fails, or changed nothing | `failed` | `failed` | `run_finished` |
| It runs longer than `max_minutes` | `timed_out` | `failed` | `run_finished` |
| You cancel it (`POST /api/runs/{id}/cancel`) | `cancelled` | `failed` | `run_finished` |
| Its plan, or everything, is paused | `cancelled` | back to `ready` | `run_finished` |
| It costs more than 1.5x its estimate | `cancelled`, message `Stopped: used X%, estimate was Y%` | `failed` | `run_stopped`, `run_finished` |

A failed task stays `failed` until you `resume` it (back to `ready`) or cancel it. That is on
purpose for a run you cancelled or that overran: otherwise the next tick would start it again. A
run stopped by a pause is different: nothing is wrong with the task, so it is `ready` again and
runs after the pause is lifted. An evergreen template never stays `failed`; it goes back to
`ready` and waits `every`. The run's `message` always says in a sentence or two what happened and
where the work is.

### Usage before and after, and what a run cost

Right before a run starts and right after it ends, the plan's usage is read **from its collector**
(`PlanUsageReader`, which calls the same collector the scheduler uses, with the same source order;
see [collectors.md](collectors.md)). The readings are stored as ordinary usage samples and copied
onto the run as `usageBefore` and `usageAfter`, one entry per window with the time of the reading.
If the plan has no working collector (you type its readings in by hand, or the provider is
switched off), the latest stored reading is used instead, however old it is.

Each run also stores

- `estimatePercent`: what it was expected to cost when it started (see "Estimates learned from
  runs" in [dispatch.md](dispatch.md)),
- `costWindowId`: the plan's longest window, which costs are a percentage of,
- `actualCostPercent`: how far that window rose between the two readings.

The cost is left empty rather than guessed when the readings do not bracket the run: one is
missing, the first is more than 5 minutes older than the start of the run, the second is more than
5 minutes older than its end or not newer than the first, usage went down (the window reset), or
nothing rose at all. On a plan without a working collector that means "never measured".

### The 1.5x stop

While a run is active, the plan's usage is read every `gleaner.dispatch.overrun-check-interval`
(2 minutes). If the plan's longest window has risen, since the reading at the start of the run, by
more than `overrun-factor` (1.5) times the run's estimate, the run is cancelled. Its message
starts with `Stopped: used 9.4%, estimate was 6%`, a `run_stopped` event is written, and the task
is left `failed` for you to look at (raise the estimate, split the task, or `resume` it).

**Your own use counts too.** The meter shows what was spent on the plan, not by whom. If you work
on the same plan while a run is going, your usage raises the meter as well and can stop the run.
That errs on the safe side: the app backs off when the plan is being used faster than expected.

A run cannot be checked when the rise cannot be measured (same rules as for the cost above); it
is then only held by its time limit. If no window of the plan has a known length, the window that
rose most is compared with the limit. Reading usage every 2 minutes only happens while a run is
active.

If the app stops while a run is in progress, the agent is killed with it. On the next start the run
is marked `failed` with "interrupted by restart" and its task goes to `failed`.

### What a CLI executor does

The steps are the same for Claude Code and Codex; `<agent>` below is `claude -p` or `codex exec`.

For a **code task** (delivery `branch`, `commit` or `pull_request`):

1. `git fetch origin` in your repository, if it has an `origin` remote. A failed fetch is not fatal.
2. `git worktree add` a fresh folder, `data/worktrees/run-<id>`, on a new branch
   `gleaner/<task-id>-<run-id>` cut from the task's `base_branch`. For `pull_request` the branch
   starts from `origin/<base>` when that exists, so the pull request holds only the agent's
   commits; otherwise from your local base branch.
3. Run `<agent>` in that folder, with the prompt on its standard input.
4. Commit anything the agent left uncommitted (message `Gleaner: <task title>`). If the branch has
   no new commit at all, the run fails with "agent made no changes".
5. Deliver:
   - `branch`: the branch stays in your repository for you to review.
   - `commit`: the same as `branch` for now. (A commit has to live on some branch, and it must not
     be yours.)
   - `pull_request`: push that one branch to `origin` and run `gh pr create --draft`. If there is
     no `origin`, the push fails, or `gh` is not installed, the work stays on the branch and the
     message says what is missing. The run still counts as succeeded, because the work is done and
     running it again would only spend quota twice.
   - `cloud_agent`: not supported yet; the run fails cleanly.
6. Remove the worktree folder. The branch stays.

For a **chat task** (delivery `file`): run `<agent>` in an empty folder (`data/scratch/run-<id>`),
read-only, and write the final answer to `data/outbox/<task-id>-run-<id>.md`.

Where the two differ:

| | Claude Code | Codex (as asked for; see the table of what was confirmed) |
|---|---|---|
| What confines a code task | A permission mode and a list of allowed tools and commands | Codex's own sandbox, asked for with `--sandbox workspace-write`: the agent's commands are meant to write only in the folder it works in, the worktree. What the sandbox really allows was not verified, see below |
| What confines a chat task | Only read-only tools exist for it | Codex's sandbox, asked for with `--sandbox read-only` |
| Commits | The agent may commit itself (`git commit` is on the list); the runner commits what is left | The runner commits what is left. In a worktree git's own files live in your repository's `.git` folder, outside the folder the sandbox is asked to allow, so the agent probably cannot commit itself (not tried) |
| The final answer | The `result` line at the end of its output | A file it is told to write (`--output-last-message`), kept outside the folder it works in and deleted after the run |
| Whether it worked | Exit code and the `result` line's `is_error` | Exit code |
| A turn limit | `max-turns` | None; only the task's `max_minutes` |
| Web access in a chat task | WebSearch and WebFetch | None by default |

For an **asset task** (delivery `file`): run `<agent>` in an empty folder (`data/scratch/run-<id>`)
where it may write files, and nowhere else. The prompt gets one paragraph added that says so: the
files it leaves in the folder are the delivery. Afterwards the runner copies every regular file it
left, with its sub-folders, to `data/outbox/<task-id>-run-<id>/` (the folder appears whole or not
at all), and writes the agent's closing message to `data/outbox/<task-id>-run-<id>.md`.

- Links the agent leaves are never followed, delivered or cleaned up through (one could point
  anywhere on your computer). That holds for symbolic links and for Windows junctions (`mklink /J`,
  which anyone may make and which Java's own file walk goes straight into): the runner does not
  look inside a linked folder, removes the link and never what it points at, and delivers nothing
  whose real place on disk is outside the scratch folder. The run's message lists what was left
  out (the first 20 names, then a count).
- No files means a failed run. More than 200 files, 500 MB, or 5,000 entries counting sub-folders
  and left-out entries, is not delivered either. The limits are applied while the folder is read,
  so a folder with a million files is given up on at the 201st, not listed first.
- An existing outbox folder is never overwritten.
- **One rule for the scratch folder: it is deleted only after its files were delivered, or when it
  holds no file to keep.** Otherwise it stays, whatever went wrong: the agent failed after making
  files, the run was cancelled or ran out of time, the outbox could not be written (disk full, a
  path that cannot be made), a file has a name this system cannot handle, or there was too much
  to deliver. The run's message says where it is ("kept in ..."), and the transcript has a
  `scratch_kept` event. Nothing is delivered in part: a file that cannot be copied fails the whole
  delivery, with a message that names the file.
- The agent's closing message is an extra. If the files arrived but the note could not be written,
  the run still succeeds and its message says so.

**Processes the agent leaves running.** When the agent's process ends by itself, in any kind of
task, the runner stops whatever it started that is still running before it goes on to commit or
collect, so nothing changes the folder while it is read. To know what to stop, it notes the
agent's child processes every half second while the agent runs (`ProcessTree.Offspring`). That is
a best effort, not a fence: a process whose starter ended before a look saw it is missed. (Windows
remembers who started a process, so there the agent's own children are always found; the gap is
only further down the tree.) The transcript has a `leftover_processes_stopped` event when any
were found.

## Guardrails

| Guardrail from the spec | What the code does | Where |
|---|---|---|
| One worktree and fresh branch per run; never on main | The agent works in `data/worktrees/run-<id>` on `gleaner/<task>-<run>`. The only commands run in your own checkout are `fetch`, `worktree add/remove` and deleting an empty run branch; your working tree, index and current branch are never touched. A job whose branch equals the base branch is refused. | `CliAgentExecutor.runCodeTask` |
| Never push to main | The only push is `git push origin refs/heads/<run branch>:refs/heads/<run branch>`. The agent itself has no permission to push. | `openDraftPullRequest` |
| Headless mode with an allowlist | Claude Code: `--permission-mode acceptEdits` plus `--allowedTools`. In headless mode nobody can approve anything, so whatever is not on the list is refused, and the run's message counts the refusals. Codex: `--sandbox workspace-write` plus `-c approval_policy=never`, so nothing is asked and what the sandbox does not allow is meant to fail. The sandbox mode is fixed in the code, not a setting. The runner asks for the sandbox; Codex enforces it, and that was not verified. | `ClaudeCodeExecutor.command`, `CodexExecutor.command` |
| No "skip permissions" | Refused at startup, even if someone puts them in the settings. Claude Code: `--dangerously-skip-permissions` and the `bypassPermissions` mode. Codex: every argument that sets, widens or switches off the sandbox or the approvals, or moves the agent to another folder; the list is under "Settings". | `CliAgentExecutor.refuseForbidden`, `ClaudeCodeExecutor.forbiddenArgument`, `CodexArguments` |
| No API keys or .env files | The agent's process gets only the environment variables on the shared `env-passthrough` list (PATH, HOME and the like) and the few on its own. Nothing is copied into the worktree: it holds only what git tracks, so untracked files such as `.env` are simply not there. | `CliAgentExecutor.runAgent` |
| Wall-clock timeout | `max_minutes` of the task. When it passes, the agent's whole process tree is stopped (frozen so nothing new can start, then killed while frozen) and the run ends as `timed_out`. | `Runner`, `ProcessTree` |
| Stop at 1.5x the cost estimate | Usage is read every 2 minutes while a run is active; a run during which the plan's longest window rose by more than 1.5 times its estimate is cancelled. See "The 1.5x stop". | `RunService.stopOverruns` |
| One run per plan | `RunService.start` refuses a second run on a plan with an active one (HTTP 409 for run-now). | `RunService` |
| Output is a branch or draft PR; nothing merges | Pull requests are always opened with `--draft`. There is no code that merges. | `openDraftPullRequest` |
| Asset tasks write only in their own folder | An asset task runs in an empty scratch folder. Claude Code may edit files only under it (`Edit(./**)`, no Bash); Codex gets `workspace-write` there, with the temporary folders and any extra writable folders from your Codex settings taken away (not verified, see below). The runner copies only regular files out; links and junctions are never followed, delivered or deleted through, and an existing delivery is never overwritten. Work that was not delivered is never deleted. | `asset-allowed-tools`, `CodexExecutor.ASSET_SANDBOX`, `CliAgentExecutor.runAssetTask`, `AssetFiles`, `AssetDelivery`, `FileTrees` |
| Untrusted input runs read-only | Chat tasks run in an empty folder: Claude Code has web tools but none that write or run, Codex is started with its `read-only` sandbox (not verified). Code tasks have no web access by default. | `chat-tools`, `allowed-tools`, `CodexExecutor.command` |
| Kill switch | "Pause everything" cancels every active run and "pause one plan" cancels that plan's run; the tasks go back to `ready`. `POST /api/runs/{id}/cancel` stops one run. | `PauseService`, `RunService.cancelBecausePaused` |
| Audit | The `run` row keeps the prompt as sent, both usage readings and the result link; the transcript keeps every line the agent printed and every git command the runner ran. | `RunRepository`, `Transcript` |

Not built: containers.

Things to know that the guardrails do **not** cover:

- **Your own Claude Code settings still apply.** A headless run reads `~/.claude/settings.json` and
  the repository's `.claude/settings.json`, including their allow rules, hooks and MCP servers. If
  your user settings allow `Bash` for everything, so does the agent. Claude Code's `--bare` flag
  would switch all of that off, but it also ignores the subscription sign-in, so it cannot be used
  here. `--setting-sources` and `--strict-mcp-config` can narrow it; add them under `extra-args`.
- **`acceptEdits` allows more than editing.** Besides file edits inside the worktree it lets the
  agent run `mkdir`, `touch`, `rm`, `rmdir`, `mv`, `cp` and `sed` there.
- **The agent can read outside the worktree only if a rule lets it.** The default list has a bare
  `Read`, which allows reading any file your user can read. Narrow it (for example `Read(./**)`)
  if that matters to you; this has not been tried.
- **Your own Codex settings still apply too.** A `codex exec` run reads `~/.codex/config.toml`
  (or `CODEX_HOME`), with its MCP servers, hooks, rules and profiles. The runner's settings cannot
  widen the sandbox, but that file can: the sandbox mode and the approval policy on the command
  line should win over what the file says about those two (not verified), while other keys in it,
  such as `sandbox_workspace_write.writable_roots` or `network_access`, are yours and are not
  overridden. The one exception is an asset task: there the runner overrides `writable_roots` and
  the two temporary-folder keys itself (see "The command line"), so your file is not meant
  to widen where an asset run's commands write (not verified). An MCP server you configured is
  started for the agent as well.
  `--ignore-user-config` switches the file off; add it under `codex.extra-args` if you want that.
  This has not been tried.
- **Codex's sandbox is Codex's own, and nothing about it was verified.** The runner asks for it
  with `--sandbox` and trusts it. The help text only names the modes. From Codex's documentation
  as remembered, not checked: `workspace-write` lets commands write in the working folder and
  probably in the temporary folders too, and gives them no network; `read-only` still lets the
  agent *read* any file your user can read; and how the sandbox is enforced differs by system
  (Seatbelt on macOS, Landlock on Linux, a newer sandbox on Windows that may need a one-time
  setup). **Whether it is enforced at all on Windows when started this way was not checked.**
  Until a real run has shown it, treat a Codex code task as able to write wherever your user can.
- **git and gh run with the daemon's full environment**, because they need your SSH agent or
  credential helper. They are the runner's own steps, not the agent's.
- **Commit signing is switched off** for the commit the runner makes (`commit.gpgsign=false`),
  because nobody is there to type a passphrase. Your commit hooks do run.

## Files under data/

```
data/
├─ gleaner.db                       the database (runs are in the "run" table)
├─ worktrees/run-<id>/              code tasks: where the agent works. Removed after delivery,
│                                   kept after a failure, a timeout or a cancel.
├─ scratch/run-<id>/                chat and asset tasks: the empty folder the agent runs in. Removed,
│                                   except when it holds files of an asset run that were not delivered
│                                   (failure, cancel, timeout, too much, or the outbox could not be written).
├─ transcripts/run-<id>.jsonl       the audit trail of one run, kept for good
├─ outbox/<task-id>-run-<id>.md     chat tasks: the final answer; asset tasks: the agent's closing note
└─ outbox/<task-id>-run-<id>/       asset tasks: the files the agent made
```

A transcript has one JSON object per line. Lines with `"type":"gleaner"` are the runner's own
steps (the command line, each git command with its output, the exit code); every other line is
what the agent printed, untouched (both agents are asked for JSON lines: `--output-format
stream-json` and `--json`); its error output is wrapped as `{"type":"stderr","text":...}`.
`GET /api/runs/{id}/transcript` returns the file, also while the run is still going.

To clean up after a failed run, look at the folder first, then:

```
cd ~/code/my-app
git worktree remove --force /full/path/to/data/worktrees/run-7
git branch -D gleaner/my-task-7
```

## Settings

All under `gleaner.runner` in `backend/src/main/resources/application.yaml`, each with a comment.
The ones you are most likely to change:

| Setting | Default | Meaning |
|---|---|---|
| `claude-code.command` | `claude` | The program to start. Use a full path if the daemon's PATH does not have it. A list adds fixed first arguments, for example `[node, C:/path/to/cli.js]`. |
| `claude-code.allowed-tools` | Read, Edit, Write, Glob, Grep, and `Bash(...)` for git status, diff, log, add, commit | What a code task may do without asking. Add `Bash(./gradlew test *)` or `Bash(npm test *)` to let the agent run your tests. |
| `claude-code.permission-mode` | `acceptEdits` | Permission mode for code tasks. |
| `claude-code.max-turns` | `40` | The agent stops after this many turns. |
| `claude-code.chat-tools`, `chat-allowed-tools`, `chat-permission-mode` | read-only tools, `dontAsk` | The same for chat tasks. |
| `claude-code.asset-tools`, `asset-allowed-tools`, `asset-permission-mode` | `Read,Write,Edit,Glob,Grep,WebSearch,WebFetch`; allowed `Edit(./**),WebSearch,WebFetch`; `dontAsk` | The same for asset tasks: file edits are allowed only inside the run's own folder. |
| `claude-code.extra-args` | none | Extra arguments, one list item each. |
| `claude-code.env-passthrough` | `CLAUDE_CONFIG_DIR`, `CLAUDE_CODE_GIT_BASH_PATH` | Variables only Claude Code needs, added to the shared `env-passthrough` below. `ANTHROPIC_API_KEY` is deliberately not on it: with that variable set, Claude Code bills the API instead of your subscription. |
| `codex.command` | `codex` | The program to start, as for Claude Code. On Windows see below. |
| `codex.extra-args` | none | Extra arguments for `codex exec`, one list item each. Some are refused, see below. |
| `codex.env-passthrough` | `CODEX_HOME` | The same for Codex. `OPENAI_API_KEY` and `CODEX_API_KEY` are deliberately not on it, so a run cannot be billed to the API by accident. |
| `env-passthrough` | PATH, HOME, ... | The environment variables every agent gets: what the operating system and any program need. An agent gets these, the few on its own list, and nothing else. |
| `max-concurrent-runs` | `2` | Worker threads. More jobs wait as `queued`. |
| `kill-grace` | `PT5S` | How long a stop waits for the killed processes to be gone. (Agents are killed, not asked to stop: see `ProcessTree`.) |
| `gh-command`, `git-command`, `tool-timeout` | `gh`, `git`, `PT5M` | The helper programs, and the limit for one git or gh command. |

The executor's `model` in `config/routes.yaml` becomes `--model`, for both agents.

Codex has no setting for the sandbox on purpose: a code task is always started with
`workspace-write`, a chat task with `read-only`, and an asset task with `workspace-write` narrowed
to its own folder. The settings cannot change that either. These
are refused at startup when they appear in `codex.extra-args` or after the program in
`codex.command`:

- the flags `--sandbox` / `-s`, `--ask-for-approval` / `-a`, `--approve-for-me`,
  `--dangerously-bypass-approvals-and-sandbox`, `--dangerously-bypass-hook-trust`, `--yolo`,
  `--full-auto`, `--add-dir`, `--cd` / `-C`, `--worktree` and `--trust`, also cut short (`--sand`);
- any `-c` / `--config` override whose key, or a part of whose dotted key, starts with `sandbox`,
  `approval`, `permission` or `default_permission`, whatever the value: `sandbox_mode`,
  `sandbox_workspace_write.network_access`, `approval_policy`, `approvals_reviewer` and so on.

The arguments are read by flag name and by key, the way a command line parser reads them, not
searched for words, so a value written with TOML escapes does not get past. The list is made from
`codex --help` of version 0.169.1; a flag that a later version adds is not on it. To let a Codex
task write somewhere else or use the network, change `~/.codex/config.toml` yourself; the runner
will not do it for you.

## On Windows

Starting and stopping programs works differently on Windows. The runner handles the differences
in two classes, `Programs` and `ProcessTree`; this is what they do and what follows for you.

| Difference | What the runner does |
|---|---|
| Windows only finds `claude` by itself when the file is `claude.exe`. Tools installed with npm are `claude.cmd`. | It walks the PATH itself and tries `.exe`, `.cmd` and `.bat`, in that order. |
| A Windows program gets one command-line string and splits it itself. Java joins arguments without escaping quotes, so a task title like `say "a b" now` would arrive as two arguments. | It quotes every argument by the rules Windows programs split by, so git and gh get titles and prompts exactly as written. |
| A `.cmd` or `.bat` file is run by `cmd.exe`, which reads `& \| % " < > ^` and line breaks as syntax. | It refuses to pass an argument containing one of those to a batch file; the run fails with a message that says so. Task text can never become a command. |
| Variable names ignore case, and the search path is really called `Path`. | `env-passthrough` matches names without regard to case. |
| A process cannot be frozen before it is killed, and "ask to stop" is already a kill. | It kills the tree, then sweeps: anything started by a killed process is killed too, until nothing new turns up. The agent gets no chance to clean up. |

What follows:

- `git-command` and `gh-command` should be real programs (`git.exe`, `gh.exe`), which is what their
  installers give you. As batch files they would fail on the first title with a quote in it.
- Claude Code installed with npm (`claude.cmd`) works as long as no setting that ends up on its
  command line (`allowed-tools`, `extra-args`, the executor's `model`) contains one of the
  characters above. To avoid `cmd.exe` altogether, use the native installer (`claude.exe`), or set
  `claude-code.command` to `[node, <path to cli.js>]`.
- Codex installed with npm is `codex.cmd` too, and the same rule holds for `codex.extra-args` and
  the executor's `model`. To avoid `cmd.exe`, set `codex.command` to node and the script the batch
  file starts:
  `[node, "C:/Users/you/AppData/Roaming/npm/node_modules/@openai/codex/bin/codex.js"]`
  (`npm root -g` prints the folder that holds `@openai`).
- One argument of every Codex run is not a setting: the path of the answer file, which is in your
  temporary folder (`TEMP`). If that path contains `&`, `^`, `!` or `%`, for example because your
  user name does, **every** Codex run through `codex.cmd` fails with "is a batch file, and the
  argument ... cannot be passed to one safely". The fix is the same: point `codex.command` at node
  and the script.
- Claude Code on Windows needs Git Bash. If it is not in the usual place, set
  `CLAUDE_CODE_GIT_BASH_PATH`; it is on the `env-passthrough` list.

The tests run the same fake programs on Windows as on Linux. **No real Claude Code or Codex run has
been made on Windows yet**, so whether the sign-in is found with the `env-passthrough` variables
there is still open, and so is whether Codex's Windows sandbox works when started this way.

## The command line

### Claude Code

For a code task, with the default settings (the prompt is written to the program's standard input,
never put on the command line, and no shell is involved):

```
claude -p --output-format stream-json --verbose --permission-mode acceptEdits
  --allowedTools "Read,Edit,Write,Glob,Grep,Bash(git status *),Bash(git diff *),Bash(git log *),Bash(git add *),Bash(git commit *)"
  --max-turns 40 [--model <model>] [extra args]
```

For a chat task:

```
claude -p --output-format stream-json --verbose --permission-mode dontAsk
  --tools "Read,Glob,Grep,WebSearch,WebFetch" --allowedTools "WebSearch,WebFetch"
  --max-turns 40 [--model <model>] [extra args]
```

For an asset task:

```
claude -p --output-format stream-json --verbose --permission-mode dontAsk
  --tools "Read,Write,Edit,Glob,Grep,WebSearch,WebFetch" --allowedTools "Edit(./**),WebSearch,WebFetch"
  --max-turns 40 [--model <model>] [extra args]
```

`Edit(./**)` is Claude Code's permission rule for "file edits under the current folder"; it covers
the Write tool too. Anything else that changes files is refused, because nobody is there to approve it.

### Codex

For a code task (again the prompt goes to standard input: `codex exec` reads it from there when
none is given as an argument):

```
codex exec --json --color never --sandbox workspace-write -c approval_policy=never
  [--model <model>] --output-last-message <temporary file> [extra args]
```

For a chat task:

```
codex exec --json --color never --sandbox read-only -c approval_policy=never
  --skip-git-repo-check [--model <model>] --output-last-message <temporary file> [extra args]
```

For an asset task:

```
codex exec --json --color never --sandbox workspace-write -c approval_policy=never
  -c sandbox_workspace_write.writable_roots=[]
  -c sandbox_workspace_write.exclude_tmpdir_env_var=true
  -c sandbox_workspace_write.exclude_slash_tmp=true
  --skip-git-repo-check [--model <model>] --output-last-message <temporary file> [extra args]
```

By itself `workspace-write` also lets the agent's commands write in the system's temporary folders
(`/tmp` and `$TMPDIR`) and in every folder your `~/.codex/config.toml` lists under
`sandbox_workspace_write.writable_roots`. Files written there would not be delivered and not be
cleaned up, so for an asset task the three overrides take all of that away: its commands are
meant to write in its own empty folder and nowhere else. A tool the agent runs that insists on a
temporary folder will fail there; that is the price. Code tasks keep Codex's defaults, because
builds and tests commonly need a temporary folder. `codex.extra-args` cannot undo the overrides:
every `-c` whose key starts with `sandbox` is refused at startup, and so is `--add-dir`.

`--skip-git-repo-check` is there because a chat or asset task's empty folder is not a git repository.

### What was confirmed and what is a guess

**Claude Code.** Checked on 2026-11-30 against the Claude Code documentation
([CLI reference](https://code.claude.com/docs/en/cli-reference),
[Run Claude Code programmatically](https://code.claude.com/docs/en/headless),
[permission modes](https://code.claude.com/docs/en/permission-modes)) and by running the two
command lines above once each through this app with Claude Code 2.1.332 on Linux, in a sandbox.

| Item | Status |
|---|---|
| `-p` with the prompt on standard input | In the docs ("non-interactive mode reads stdin") and worked in the real run. |
| `--output-format stream-json` together with `--verbose` | In the docs as a pair, and worked. That `--verbose` is *required* was not re-tested. |
| `--permission-mode acceptEdits` and `dontAsk` | In the docs, and worked: in the real run the agent wrote a file and committed it, and a `curl` command was refused. |
| `--allowedTools` as one comma-separated argument with `Bash(git commit *)`-style rules | In the docs (same form in their example), and worked. |
| `--tools` to limit which built-in tools exist | In the docs, and worked: the chat run's first line listed exactly those five tools. |
| `--max-turns` | In the CLI reference, and the program accepts it, but `claude --help` does not list it. What the output looks like when the limit is hit was not tried; the hint in the run's message looks for `max_turns` in the result's `subtype`, which is a guess. |
| `--model` | In the docs; worked with the alias `haiku`. |
| The last output line is `{"type":"result","subtype":...,"is_error":...,"result":...,"num_turns":...,"permission_denials":[...]}` | Seen in the real run. The docs describe it only loosely, so the field names may change between versions. |
| Exit code 0 on success, non-zero on failure | In the docs. The failure path was only tested with the fake program. |
| Claude Code needs no chance to clean up when a run is stopped | Not relied on any more: a stopped run's whole process tree is frozen and killed (SIGKILL), because a process woken up to stop can still start children that escape. Timeout and cancel were only tested with the fake program. |
| The sign-in is found with only the `env-passthrough` variables | Worked in the Linux sandbox. **Not checked on macOS** (sign-in in the Keychain) **or Windows.** If a run fails with a sign-in error, compare `env` with the list. |
| `gh pr create --draft --base --head --title --body` | Flags checked against `gh pr create --help`. No real pull request was opened; reading the URL from gh's output was only tested with a fake `gh`. |
| `--permission-prompts none` | In the docs, needs Claude Code 2.1.259 or later, so it is not passed by default. It tells the agent not to retry refused calls; add it under `extra-args` if you like. |
| How your user and project settings, hooks and MCP servers change a headless run | From the docs only; not tried. |
| WebSearch and WebFetch in a chat task | Listed as available in the real run; no search was actually made. |

**Codex.** Checked on 2026-12-06 against `codex --help` and `codex exec --help` of Codex CLI
0.169.1 on Windows. **Nothing was really run**: no `codex exec` was started, because that would
have spent quota. Everything below that is not in the help text comes from a look at the text
inside the program file or is a guess, and says so.

| Item | Status |
|---|---|
| `codex exec` is the headless mode | In the help: "Run Codex non-interactively". |
| The prompt on standard input | In the help: without a prompt argument "instructions are read from stdin". Not run. |
| `--json` prints events as JSON lines | In the help. Not run. |
| `--sandbox workspace-write` and `read-only` | In the help as possible values, described only as "the sandbox policy to use when executing model-generated shell commands". Not run. |
| An asset task can write in its scratch folder and nowhere else (`sandbox_workspace_write.writable_roots=[]`, `exclude_tmpdir_env_var=true`, `exclude_slash_tmp=true`) | **Not confirmed.** Added on 2026-12-07 after a review. The help of Codex CLI 0.174.0 does not mention the keys; the three names stand next to each other inside the program file (`writable_roots`, `network_access`, `exclude_tmpdir_env_var`, `exclude_slash_tmp`) and are in Codex's configuration reference as remembered. That a `-c` override wins over `config.toml` and over a profile (`--profile`) for these keys, that `[]` arrives as an empty TOML list (through `codex.cmd` too), and that the sandbox then really refuses the temporary folders, were not tried: no `codex exec` was started. The answer file (`--output-last-message`) is in the temporary folder; that Codex writes it itself, outside the sandbox, is the same guess as for a chat task. |
| A code task can write in its worktree and nowhere else | **Not confirmed.** It is what the flag asks for. The help does not say what `workspace-write` allows; from memory of the documentation it also allows the temporary folders. Not run on any system. |
| A code task has no network | From memory of the documentation; not in the help. Not run. |
| A chat task can change nothing | **Not confirmed.** It is what `read-only` asks for. Not run. |
| The sandbox is enforced on Windows | **Not checked at all.** The install has a `codex-windows-sandbox-setup.exe`, which suggests a setup step; whether a run started by the runner is sandboxed without it is unknown. |
| The command line wins over `~/.codex/config.toml` for the sandbox mode and the approval policy | Assumed, as is usual for a flag and a `-c` override. Not run. |
| `-c approval_policy=never` | `-c key=value` is in the help. `--ask-for-approval` exists only on plain `codex`, not on `codex exec`, hence the config key; that the key is spelled `approval_policy` was checked only by finding the word inside the program file. An unquoted `never` is used because the help says a value that is not TOML is taken as a plain string (and a quote could not be passed to `codex.cmd`). Not run. |
| `--output-last-message <file>` holds the final answer | In the help: "file where the last message from the agent should be written". That the file is written by Codex itself and so also under the `read-only` sandbox is a guess. Not run. |
| `--skip-git-repo-check` | In the help. That Codex refuses to start outside a git repository without it was not tried. |
| `--color never`, `--model` | In the help. |
| Exit code 0 on success, non-zero on failure | **A guess.** The help says nothing about exit codes. The failure path was only tested with the fake program. |
| The events `{"type":"error","message":...}` and `{"type":"turn.failed","error":{"message":...}}`, read for the reason of a failure | The names `turn.failed`, `turn.completed`, `item.completed` and `agent_message` are found inside the program file; the field names are from memory. If they are wrong, the run's message falls back to the last lines of the error output; nothing else depends on them. |
| The arguments refused at startup | The flag names are from the two help texts, except `--yolo` and `--full-auto`, which are older names refused to be safe (`yolo` is inside the program file, `full-auto` is not). The config keys `sandbox_mode`, `sandbox_permissions`, `approval_policy`, `approvals_reviewer`, `default_permissions`, `writable_roots` and `network_access` are found inside the program file. That Codex accepts a long flag cut short is not known; it is refused in case it does. Whether there are other ways to widen the sandbox from the command line is not known. |
| The agent cannot commit in a worktree under `workspace-write` | A guess from how git worktrees are laid out, and only as good as the sandbox. Either way the runner commits what is left. |
| The sign-in is found with only the `env-passthrough` variables | **Not checked on any system.** If a run fails with a sign-in error, compare `env` with the list. |
| How a run is stopped (timeout, cancel) | Only tested with the fake Claude program; Codex goes through the same code. How Codex itself reacts to being stopped was not tried. |
| Whether runs show up in the Codex usage collector | Not tried. Runs are not started with `--ephemeral`, so they leave session files like any other Codex session. |

## Try it on your computer

You need `git`, and `claude` signed in (`claude` once in a terminal, then `/login`). For draft pull
requests also `gh auth login`. To try Codex instead, have `codex` signed in (`codex login`) and
name the `codex-local` executor in step 4.

1. Pick a repository you can afford to experiment with, with a clean idea of what `main` is.
   Check that the `claude-code-local` executor in `config/routes.yaml` points at your Claude plan.

2. Write a small task, `config/tasks/try-runner.yaml`:

   ```yaml
   id: try-runner
   title: Add a hello file
   kind: code
   prompt: |
     Create a file named HELLO.md with one line saying hello. Commit it.
   workspace:
     repo: ~/code/my-app
     base_branch: main
   delivery: branch          # start with branch; try pull_request once this works
   estimate:
     max_minutes: 5
   ```

3. Start the backend (`cd backend && ./gradlew bootRun`) and wait for "Backlog loaded".

4. Start the run. This skips the forecast, but the task must be `ready` and the plan free:

   ```
   curl -X POST http://localhost:8080/api/tasks/try-runner/run-now
   ```

   The answer is the new run, with its `id`, `branch` and `transcriptPath`. To try another
   executor, send `-H 'Content-Type: application/json' -d '{"executorId": "codex-local"}'`.

5. Follow it:

   ```
   curl http://localhost:8080/api/runs/1                 # status and, at the end, the message
   curl http://localhost:8080/api/runs/1/transcript      # everything so far
   curl -X POST http://localhost:8080/api/runs/1/cancel  # if you want to stop it
   ```

6. Look at the result in your repository. Your own checkout has not moved:

   ```
   cd ~/code/my-app
   git status                        # exactly as you left it
   git log --stat main..gleaner/try-runner-1
   ```

7. To run it again: `curl -X POST http://localhost:8080/api/tasks/try-runner/resume` after a
   failure, or write a new task; a finished task stays `done`.

A chat task works the same way (`kind: chat`, no workspace); its answer lands in
`data/outbox/`.

If the message says tool calls were refused, the transcript shows which (search for
`permission_denials`), and `allowed-tools` is where to allow them. (Codex runs have no such count;
what its sandbox refused shows up in the transcript as failed commands.)

## The API

| Call | Answer |
|---|---|
| `GET /api/runs?limit=20` | The latest runs, newest first (limit 1 to 200). |
| `GET /api/runs/{id}` | One run. 404 if there is none. |
| `GET /api/runs/{id}/transcript` | The transcript as plain text. 404 if the run has none yet. |
| `POST /api/runs/{id}/cancel` | Stops the run; answers with the run as it is at that moment (it becomes `CANCELLED` a moment later). 409 if it is already over. |
| `POST /api/tasks/{id}/run-now` | Starts the task now. Optional body `{"executorId": "..."}`; default is the first executor of the task's route. 201 with the run; 404 unknown task; 400 unknown executor; 409 if the task is not `ready` or the plan has an active run. |
