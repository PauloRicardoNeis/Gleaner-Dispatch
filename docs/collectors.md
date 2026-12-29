# Usage collectors

On every scheduler tick (15 minutes by default) the backend reads how much of each usage window is
spent, straight from the providers, and stores one sample per window. Manual entry through the API
keeps working next to this.

None of the sources below is an official public API. They are the same tricks open-source usage
trackers use, and they can change without notice. That is why each provider has a list of sources
and why a broken source is reported in the event log.

**Nothing here has been run against a real sign-in yet.** It was built in a sandbox with no Claude
or Codex or Gemini account, from the public docs and from other trackers' source code, and tested against
fake servers and fixture files. Work through [the checklist](#how-to-verify-on-your-computer) once.

## How it works

Code: `backend/src/main/java/com/gleanerdispatch/runner/collectors/`. Start reading at
`CollectorsConfiguration`, which builds the collectors and lists their sources in order.

- A **collector** (`ProviderCollector`) belongs to one provider. It holds a list of **sources**
  (`UsageSource`), best first.
- On each tick it goes down the list and uses the first source that gives a reading. Each stored
  sample says which kind of source it came from (`oauth_usage`, `cli`, `logs`).
- A source that cannot work on this computer (no sign-in file, no `codex` program) is skipped
  quietly: one info line in the log, no events.
- A source that fails is retried on every tick, but only **one** `source_failure` event is written
  when it breaks and **one** `source_recovered` event when it works again. The failure event says
  when the last good reading was.
- Readings are matched to the windows of every plan in `config/plans.yaml` with that provider.
  A reading for a window kind the plan does not list is dropped.

| Collector | Plans it feeds (`provider:`) | Sources, best first | Sample `source` |
|---|---|---|---|
| `claude` | `anthropic` | 1. `cli-usage`: ask the `claude` CLI | `cli` |
| | | 2. `oauth-usage`: the usage endpoint, with the Claude Code sign-in | `oauth_usage` |
| | | 3. `statusline`: what Claude Code's status line last posted | `cli` |
| `codex` | `openai` | 1. `app-server`: ask the `codex` CLI | `cli` |
| | | 2. `session-logs`: newest rate limits in Codex's log files | `logs` |

`GET http://localhost:8080/api/collectors` shows each source's state (`UNKNOWN` before the first
tick, `ABSENT`, `WORKING`, `BROKEN`, or `OFF` when you switched it off), its last good reading
time and its last error. This state is kept in memory, so after a restart a source that is still
broken is reported once more.

### Switching a collector or a source off

Every collector and every source has a switch on the dashboard's Settings page (**Usage
collectors**, the **Use** column; the switch on a provider's own line is the whole collector).

- A **source** that is off is skipped, and its collector tries the next one.
- A **collector** that is off reads nothing: not on the tick, and not around runs either (see
  below), so its plans keep their last reading and their forecasts go stale.

A switch is stored in the database (the `setting` table), so it holds after a restart, and each
move writes a `settings` event that says who made it. `application.yaml` still decides which
collectors and sources exist at all (see "Settings" below); the page switches the ones that
exist. A source that was broken when it was switched off is not remembered as broken: switched
on again and still failing, it is reported once more.

| Endpoint | Purpose |
|---|---|
| `PATCH /api/collectors/{collector}` | Body `{"enabled": false}` switches the whole collector off, `true` on again |
| `PATCH /api/collectors/{collector}/sources/{source}` | The same for one source, e.g. `/api/collectors/claude/sources/oauth-usage` |

Both answer with the same list as `GET /api/collectors`, where `enabled` is the source's own
switch and `collectorEnabled` its collector's. An unknown collector or source gives 404.

### Readings between ticks

Around a run the app does not wait for the next tick. `PlanUsageReader` asks the collector of the
run's plan for a reading right before the run starts, every 2 minutes while it is going
(`gleaner.dispatch.overrun-check-interval`) and right after it ends. It calls the same collector,
so the sources are tried in the same order, a broken source is reported the same way, and the
readings are stored as ordinary samples. A collector reads every plan of its provider in one go;
all of those readings are kept. A plan with no collector gets no extra readings: the run then
carries the latest stored one, however old. See "Usage before and after" in
[runner.md](runner.md).

## Claude

### 1. `claude` itself (`cli-usage`)

The app starts the installed `claude` CLI and asks it for its usage over the control protocol
Claude Code's agent SDK uses: one JSON object per line on stdin and stdout.

```
claude -p --safe-mode --no-session-persistence --strict-mcp-config        --input-format stream-json --output-format stream-json --verbose
we send:  {"type":"control_request","request_id":"gleaner-usage","request":{"subtype":"get_usage","skip_behaviors":true}}
it sends: {"type":"control_response","response":{"subtype":"success","request_id":"gleaner-usage",
           "response":{"rate_limits_available":true,"rate_limits":{"five_hour":{...},"seven_day":{...},...}}}}
```

No prompt is sent, so no model is called and no quota is spent (the answer reports
`total_cost_usd: 0`). Claude Code reads its own sign-in and **renews it when it has expired**, so
no token passes through this app and readings do not stop when the saved token runs out. This is
how T3 Code reads Claude limits too. `--safe-mode` keeps your hooks, plugins and MCP servers from
running on each check; it does not change the sign-in. (`--bare` would, so it is not used.)

`rate_limits` has the same shape as the usage endpoint's answer below and is read by the same
parser. When `rate_limits_available` is false (Claude Code signed in with an API key, not a plan)
the source fails with a message saying so. One check takes about 2 seconds on Windows (7 the first
time, while `claude` renews an expired sign-in). The process is always stopped afterwards, also on
timeout. Around a run the collector is asked every 2 minutes, so `claude` is started that often
while one is going.

The protocol is not a documented public API (the SDK calls `get_usage` experimental). If a
Claude Code update changes it, this source breaks and the next one is used.

The `claude` started here must use your own sign-in. A backend started from inside a Claude Code
or Claude desktop session inherits that session's environment, which can point `claude` at the
session's sign-in instead; start the backend from a plain terminal or as a service.

### 2. The usage endpoint (`oauth-usage`)

`GET https://api.anthropic.com/api/oauth/usage` with two headers:
`Authorization: Bearer <access token>` and `anthropic-beta: oauth-2025-04-20`.

The access token is the one Claude Code saved when you signed in:

- Linux and Windows: the file `~/.claude/.credentials.json`, key `claudeAiOauth.accessToken`,
  with `claudeAiOauth.expiresAt` (milliseconds since 1970).
- macOS: the Keychain entry `Claude Code-credentials`, read by running
  `security find-generic-password -s "Claude Code-credentials" -w`, which prints the same JSON.
  macOS may ask once whether `security` may read that entry. The file is tried first if it exists.

The token is read fresh on each tick and is never stored, logged, or put in an error message.

The answer looks like this (some entries can be `null`):

```json
{
  "five_hour":        { "utilization": 42.0, "resets_at": "2026-11-30T05:00:00+00:00" },
  "seven_day":        { "utilization": 61.5, "resets_at": "2026-12-04T12:00:00+00:00" },
  "seven_day_opus":   null,
  "seven_day_sonnet": { "utilization": 7.0,  "resets_at": "2026-12-04T12:00:00+00:00" }
}
```

Each key becomes the window `<plan id>.<key>`, for example `claude-max.five_hour`. To also track
`seven_day_sonnet` or `seven_day_opus`, add a window of that kind to the plan in `plans.yaml`; no
code change is needed. `extra_usage` (pay-as-you-go credits) is ignored.

**Expired token.** Claude Code's token is short-lived (about 8 hours) and only the `claude` CLI
renews it; the Claude desktop app keeps its own sign-in and never writes this file. This app does
not renew it either. When `cli-usage` works it renews the file as a side effect, so this source
mostly matters when `claude` is not on the backend's `PATH`. When the token has expired you get one
`source_failure` event saying "Open Claude Code once so it refreshes the token".

### 3. Claude Code's status line (`statusline`)

When the usage endpoint fails (expired token, changed endpoint, missing `user:profile` scope),
the Claude collector falls back to what Claude Code itself reports. Claude Code can run a command
for its status line and pipes it a JSON object; for Pro, Max and Ultra subscribers that object has
`rate_limits` after the session's first answer
(<https://code.claude.com/docs/en/statusline>):

```json
{ "rate_limits": {
    "five_hour": { "used_percentage": 23.5, "resets_at": 1796014800 },
    "seven_day": { "used_percentage": 41.2, "resets_at": 1796385600 } } }
```

To feed it to Gleaner, set the status line in `~/.claude/settings.json` (this replaces any status
line you already have). On macOS and Linux:

```json
{
  "statusLine": {
    "type": "command",
    "command": "curl -s --max-time 2 -X POST --data-binary @- -H 'Content-Type: application/json' http://127.0.0.1:8080/api/collectors/claude/statusline"
  }
}
```

On Windows, Claude Code runs the command through Git Bash if it is installed, otherwise through
PowerShell, where the curl line above does not work (`curl` is another command there and `@-`
is PowerShell syntax). Use a small PowerShell script instead, which works through either. Save
this as `C:\Users\<you>\.claude\gleaner-statusline.ps1`:

```powershell
# Sends Claude Code's status line JSON to Gleaner and prints Gleaner's answer as the status line.
$stdin = [Console]::OpenStandardInput()
$body = New-Object System.IO.MemoryStream
$stdin.CopyTo($body)
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8
try {
    Invoke-RestMethod -Method Post -Uri http://127.0.0.1:8080/api/collectors/claude/statusline `
        -ContentType 'application/json' -Body $body.ToArray() -TimeoutSec 2
} catch {
    # Gleaner is not running: print nothing, Claude Code carries on.
}
```

and point the status line at it, with forward slashes (Git Bash drops backslashes) and no quotes:

```json
{
  "statusLine": {
    "type": "command",
    "command": "powershell -NoProfile -ExecutionPolicy Bypass -File C:/Users/<you>/.claude/gleaner-statusline.ps1"
  }
}
```

`-ExecutionPolicy Bypass` applies to this one script run only; without it, Windows' default
policy refuses to run any `.ps1` file. The script sends the bytes Claude Code gives it unchanged,
so folder names with accents cannot turn into invalid JSON on the way.

To try it without Claude Code, send the recorded object (from the repository root). Unix shells:

```sh
curl -s -X POST --data-binary @backend/src/test/resources/collectors/claude-statusline.json \
  -H 'Content-Type: application/json' http://127.0.0.1:8080/api/collectors/claude/statusline
```

PowerShell:

```powershell
Get-Content backend\src\test\resources\collectors\claude-statusline.json -Raw |
    powershell -NoProfile -ExecutionPolicy Bypass -File $HOME\.claude\gleaner-statusline.ps1
```

The recorded object's reset times (30 November 2026) are in the past by now, so Gleaner answers
just `Gleaner` and keeps nothing; edit `resets_at` to a future Unix time to see the numbers.

`POST /api/collectors/claude/statusline` keeps the rate limits and answers with a short text that
becomes the status line, for example `Gleaner · 5h 24% · 7d 41%`. If Gleaner is not running,
the command prints nothing and the status line is empty; Claude Code carries on.

How it is used:

- Only `used_percentage` (a number from 0 up, capped at 100), `resets_at` (seconds since 1970)
  and `session_id` are read. Everything else Claude Code sends (folder, model, cost) is ignored
  and never stored or logged; the session id is held in memory only, to tell sessions apart (see
  below). Bodies over 256 KiB (counted in bytes) are refused with 413 without being read further,
  anything that is not a JSON object with 400, and any content type other than
  `application/json` with 415 (so a web page cannot post fake numbers to it without a CORS
  preflight, which the app does not allow). A window whose `resets_at` is there but is not a
  usable time is left out; the other windows of the same post are kept.
- With `claude.statusline-enabled: false` (or the Claude collector switched off) the endpoint does
  not exist: posts get 404 and nothing is kept.
- Readings are kept in memory only. On the next tick the collector asks the usage endpoint first;
  only if that fails does it use the status line, and only readings younger than
  `statusline-max-age` (30 minutes). A window whose reset time has passed is left out.
- How old a reading is: Claude Code's object has no time for its `rate_limits`. They come from the
  session's last answer, but Claude Code also redraws the status line without a new answer (a new
  or resumed session, a mode change, a reset time passing), and an idle session then sends its old
  numbers again. So Gleaner dates a reading by when that session's numbers last changed, not by
  when the post arrived: repeating the same numbers does not make them younger, and a quiet
  session's old numbers never replace a busier session's newer ones. The price: when you keep
  working but the percentages do not move (light use, whole-number rounding), the reading still
  ages out after `statusline-max-age`. Limit: the first post of a session after Gleaner starts is
  dated on arrival, even if that session has been idle for hours.
- Each kind becomes `<plan id>.<kind>` exactly like the endpoint's, so `five_hour` and
  `seven_day` land in the same windows. Samples carry the source `STATUSLINE`.
- This source only knows what was true when Claude Code last drew its status line, so it is a
  stopgap: if you are not using Claude Code, it has nothing new.

Not verified: no real Claude Code has posted to this endpoint. The tests use a recorded object in
the documented shape (`src/test/resources/collectors/claude-statusline.json`). The endpoint has no
sign-in, like the rest of the local API; it listens on 127.0.0.1 only.

Not built: running `claude` and reading its `/usage` screen. The status line gives the same numbers
without driving a terminal program.

## Codex

### 1. `codex app-server`

The app starts `codex app-server` as a child process and talks to it over stdin and stdout, one
JSON object per line (JSON-RPC without the `"jsonrpc"` field):

```
we send:   {"id":1,"method":"initialize","params":{"clientInfo":{"name":"gleaner-dispatch","title":"Gleaner Dispatch","version":"0.1.0"}}}
it sends:  {"id":1,"result":{...}}
we send:   {"method":"initialized","params":{}}
we send:   {"id":2,"method":"account/rateLimits/read","params":{}}
it sends:  {"id":2,"result":{"rateLimits":{"primary":{"usedPercent":25,"windowDurationMins":300,"resetsAt":1796014800},
                                             "secondary":{"usedPercent":40,"windowDurationMins":10080,"resetsAt":1796385600}}}}
```

Then the process is stopped (also on timeout, 20 seconds by default). Codex uses its own sign-in
from `~/.codex`; no token passes through this app.

"primary" and "secondary" are only slots. A window is recognised by its length: 300 minutes is
`five_hour`, 10080 is `seven_day`; any other length is matched against `length-minutes` of the
plan's windows. `resetsAt` is in seconds since 1970.

### 2. Session logs (fallback)

While you use Codex it writes `~/.codex/sessions/YYYY/MM/DD/rollout-*.jsonl`. After each model
answer there is a line of type `token_count` that carries `rate_limits` (same content, spelled
`used_percent`, `window_minutes`, `resets_at`). The app takes the newest one from files changed in
the last 30 minutes (`logs-max-age`). Older than that, it is not trusted and nothing is stored. A
window whose reset time has already passed is left out. The sample's time is the time of the log
line, and the same line is not stored twice.

This source only knows what was true when Codex last ran, so it is a stopgap for when the
app-server call breaks.

## Gemini

`POST https://cloudcode-pa.googleapis.com/v1internal:retrieveUserQuota`, the call Gemini CLI itself
makes to show its quota. Headers: `Authorization: Bearer <access token>` and
`Content-Type: application/json`. Body: `{"project": "<Code Assist project id>"}`. It only reads;
no prompt is sent and no quota is spent.

The access token is the one Gemini CLI saved when you signed in with Google: the file
`~/.gemini/oauth_creds.json`, keys `access_token` and `expiry_date` (milliseconds since 1970). It
is read fresh on each tick and never stored, logged, or put in an error message. A token that is not
a plain bearer token (for example one with a line break in it) is refused before any call, with a
message that quotes none of it. If you use Gemini CLI with an API key or Vertex AI instead, that
file does not exist and the collector stays quiet.

When a call fails, the error (in the log, the `source_failure` event and `GET /api/collectors`)
names the call and the HTTP status, plus Google's error code such as `PERMISSION_DENIED` when the
answer has one. Nothing else from the answer is shown, since a server or proxy could echo the
request, token included. Redirects are not followed, so the token only ever goes to `base-url`.

The project id is, in this order: the `gemini.project` setting, the `GOOGLE_CLOUD_PROJECT` or
`GOOGLE_CLOUD_PROJECT_ID` environment variable (Gemini CLI reads the same two), or the
`cloudaicompanionProject` that `POST /v1internal:loadCodeAssist` returns for your account (the free
tier gets a project Google manages). A looked-up project is kept for the sign-in it was found with
(a one-way fingerprint of the file's `refresh_token`, which stays the same while Gemini CLI
refreshes the access token). It is looked up again when you sign in to Gemini CLI again, perhaps
with another account, and after the quota call answers HTTP 403 or 404.

The answer is a list of buckets, one per model and kind of limit:

```json
{ "buckets": [
  { "modelId": "gemini-2.5-pro",   "tokenType": "REQUESTS", "remainingFraction": 0.82,
    "remainingAmount": "820", "resetTime": "2026-12-01T00:00:00Z" },
  { "modelId": "gemini-2.5-flash", "tokenType": "REQUESTS", "remainingFraction": 0.97, "resetTime": "..." } ] }
```

Each model becomes the window `<plan id>.<model id>` (for example `google.gemini-2.5-pro`), with
used = 100 × (1 − remainingFraction). A bucket without `remainingFraction` but with
`remainingAmount` `"0"` is used up (100%); one with only a positive amount, or with neither, is
skipped, since there is no total to compare the amount with. A model with several buckets keeps its most used one. On top
of that, the window `<plan id>.daily` (1440 minutes, the one in the default `plans.yaml`) gets the
**most used bucket of all models**, so the app never thinks there is more left than the tightest
model has. To track a model on its own, add a window with its id as `kind` to the plan.

**Expired token.** The token lasts about an hour and this app does not refresh it (that would mean
borrowing Gemini CLI's own OAuth client). When it has expired you get one `source_failure` event
saying "Open Gemini CLI once so it refreshes the token". Starting `gemini --acp` renews it without
sending a prompt, but there is no `get_usage`-style query to ask Gemini CLI for its quota, so the
Claude approach does not carry over.

**No Code Assist tier.** By December 2026 Google no longer served Gemini CLI on the free
"Gemini Code Assist for individuals" tier: `loadCodeAssist` lists it under `ineligibleTiers` with
reason `UNSUPPORTED_CLIENT` and names no project. The source then fails with a message naming that
code (never Google's free text). Unless you have a paid Code Assist project to set in
`gemini.project`, there is no Gemini CLI quota to read; switch the collector off with
`gemini.enabled: false`.

## Settings

In `backend/src/main/resources/application.yaml`, under `gleaner.collectors`. Each can also be set
with an environment variable, e.g. `GLEANER_COLLECTORS_CODEX_BINARY=/opt/codex/bin/codex`.
These are read on startup. A collector or source that is `false` here does not exist in the
running app, so it is not on the Settings page either; to switch one off and on without a
restart, leave it `true` here and use the page (see "Switching a collector or a source off").

| Key | Default | Meaning |
|---|---|---|
| `claude.enabled` | `true` | Switch the Claude collector off with `false` |
| `claude.cli-enabled` | `true` | Ask the `claude` CLI first; `false` removes that source |
| `claude.binary` | `claude` | Name to look up on the `PATH`, or a full path |
| `claude.cli-args` | see application.yaml | Arguments after the binary (comma-separated) |
| `claude.base-url` | `https://api.anthropic.com` | Where the usage endpoint lives |
| `claude.credentials-file` | `~/.claude/.credentials.json` | Claude Code's sign-in file |
| `claude.keychain-service` | `Claude Code-credentials` | macOS Keychain entry; empty = never ask the Keychain |
| `claude.user-agent` | `gleaner-dispatch` | `User-Agent` header (see checklist step 3) |
| `claude.timeout` | `PT20S` | Limit for the HTTP call, or one whole `claude` conversation |
| `claude.statusline-enabled` | `true` | Accept status line posts and use them as the fallback; `false` makes the endpoint answer 404 |
| `claude.statusline-max-age` | `PT30M` | Ignore status line readings whose numbers last changed longer ago than this |
| `codex.enabled` | `true` | Switch the Codex collector off with `false` |
| `codex.binary` | `codex` | Name to look up on the `PATH`, or a full path |
| `codex.app-server-args` | `app-server` | Arguments after the binary (comma-separated) |
| `codex.home` | `~/.codex` | Codex's folder; also passed to the process as `CODEX_HOME` |
| `codex.timeout` | `PT20S` | Limit for one whole app-server call |
| `codex.logs-enabled` | `true` | Use the session-log fallback |
| `codex.logs-max-age` | `PT30M` | Ignore log readings older than this |
| `gemini.enabled` | `true` | Switch the Gemini collector off with `false` |
| `gemini.base-url` | `https://cloudcode-pa.googleapis.com` | Where the Code Assist API lives |
| `gemini.credentials-file` | `~/.gemini/oauth_creds.json` | Gemini CLI's Google sign-in file |
| `gemini.project` | empty | Code Assist project id; empty = environment, then `loadCodeAssist` |
| `gemini.user-agent` | `gleaner-dispatch` | `User-Agent` header |
| `gemini.timeout` | `PT20S` | Limit for each HTTP call |

In tests (`application-test.yaml`) all collectors are off, and `claude.binary` names a program that
does not exist, so a test that switches the Claude collector on can never start the real CLI.

## How to verify on your computer

1. **Look at the raw Claude answer.** On Linux (needs `jq`; this prints usage, not the token):

   ```bash
   curl -s https://api.anthropic.com/api/oauth/usage \
     -H "Authorization: Bearer $(jq -r .claudeAiOauth.accessToken ~/.claude/.credentials.json)" \
     -H "anthropic-beta: oauth-2025-04-20"
   ```

   On macOS replace the `$(...)` part with
   `$(security find-generic-password -s "Claude Code-credentials" -w | jq -r .claudeAiOauth.accessToken)`.
   Expect JSON with `five_hour` and `seven_day`, and `utilization` close to what `/usage` shows in
   Claude Code. If you get HTTP 401, open Claude Code once and try again.
2. **Look at the raw Codex answer.** Paste this in a terminal; expect two lines back, the second
   with `rateLimits`:

   ```bash
   printf '%s\n' \
     '{"id":1,"method":"initialize","params":{"clientInfo":{"name":"gleaner-dispatch","title":"Gleaner Dispatch","version":"0.1.0"}}}' \
     '{"method":"initialized","params":{}}' \
     '{"id":2,"method":"account/rateLimits/read","params":{}}' \
     | (cat; sleep 5) | codex app-server
   ```

   Compare `usedPercent` with `/status` inside Codex.
3. **Start the backend** (`cd backend && ./gradlew bootRun`), wait about 15 seconds for the first
   tick, then open `http://localhost:8080/api/collectors`. Every source you are signed in to
   should say `WORKING`. If the Claude source says `BROKEN` with `HTTP 429`, set
   `gleaner.collectors.claude.user-agent` to `claude-code/<your Claude Code version>` (some
   trackers send that) and restart.
4. **Check the stored numbers.** `http://localhost:8080/api/status` should show a `latest` reading
   per window with `source` `OAUTH_USAGE` (Claude) or `CLI` (Codex), and percentages that match
   the providers' own screens.
5. **Check the failure path.** Stop the backend, set `GLEANER_COLLECTORS_CODEX_BINARY` to a script
   that just exits (for example `/bin/false`), use Codex for a minute so a fresh log exists, and
   start again. After the first tick `http://localhost:8080/api/events` should show one
   `source_failure` for `codex/app-server`, and the Codex samples should have source `LOGS`. Leave
   it for a second tick: there must be no second `source_failure`.
6. **Check the expired-token message.** Leave Claude Code closed for a day with the backend
   running. The event log should show one `source_failure` asking you to open Claude Code, and
   one `source_recovered` after you do.

If a step fails, the error text in `/api/collectors` and the fixture files in
`backend/src/test/resources/collectors/` (what the code expects each answer to look like) are the
places to compare against.

## What was checked and what is a guess

Checked against public sources (docs and other trackers' code), not against a live account:

- Claude endpoint, both headers, the credentials file keys, `expiresAt` in milliseconds, the
  Keychain entry name, and the response keys: burnrate's `providers/claude.rs`
  (<https://docs.rs/crate/burnrate/0.1.8/source/src/providers/claude.rs>).
- Codex app-server start-up, line-per-message framing, no `"jsonrpc"` field, `initialize` then
  `initialized`: OpenAI's app-server docs (<https://developers.openai.com/codex/app-server>).
  `account/rateLimits/read` and its `usedPercent` / `windowDurationMins` / `resetsAt` (seconds):
  the app-server README in the Codex repo, and CodexBar and burnrate, which make the same call.
- Session log `token_count` lines with `rate_limits`: a write-up of the log format
  (<https://lin-guanguo.github.io/llm-memory-research/agent-cli/codex-session-file-schema/>) and
  abtop's Codex collector.

- Gemini: the `retrieveUserQuota` and `loadCodeAssist` URLs (`<endpoint>/v1internal:<method>`,
  POST, JSON), the bucket fields (`modelId`, `tokenType`, `remainingFraction`, `remainingAmount`,
  `resetTime`), `cloudaicompanionProject`, the client metadata and the project environment
  variables: Gemini CLI's own `code_assist` modules, read from a published copy of its core
  package (<https://cdn.jsdelivr.net/npm/@office-ai/aioncli-core@0.30.6/dist/src/code_assist/types.d.ts>).
  The credentials file and its keys: CodexBar's Gemini provider
  (<https://www.mintlify.com/steipete/codexbar/providers/gemini>), which makes the same call.
- Claude Code status line `rate_limits` (`used_percentage`, `resets_at` in seconds, only for
  subscribers, only after the first answer): <https://code.claude.com/docs/en/statusline>.

Guesses and open points:

- Whether the Claude endpoint needs a `claude-code/...` User-Agent. burnrate sends one; this app
  sends `gleaner-dispatch` by default. See checklist step 3.
- burnrate also checks that the token has the `user:profile` scope. This app does not check; a
  token without it would show up as an HTTP error from the endpoint.
- Gemini: that the buckets reset daily (the `daily` window assumes 24 hours); that a free-tier
  account gets its project from `loadCodeAssist` without onboarding first; and whether Google
  minds a `gleaner-dispatch` User-Agent. None was tried against a real account.
- `resets_in_seconds` in older Codex logs is supported from memory of older formats; no current
  source confirms it.
- On Windows, `codex` installed through npm is a `.cmd` file; the code looks for `codex.exe` and
  `codex.cmd` on the `PATH`, but this has not been run on Windows.
