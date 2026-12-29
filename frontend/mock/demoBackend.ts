// The demo backend itself: made-up plans, tasks and runs (the scenario of the design boards) and
// the answers to the API calls the dashboard makes. POSTs change the in-memory data, so buttons
// work. Served by the Vite dev server in demo mode (demoApi.ts) and used as the backend of the
// component tests and of the component catalogue (Storybook, in the browser), so it must not use
// anything from Node. Never part of the built app. Everything is deterministic for a given start
// time: the visual tests fix the clock.

const MIN = 60 * 1000;
const HOUR = 60 * MIN;
const DAY = 24 * HOUR;

export type Json = Record<string, unknown>;

function iso(ms: number): string {
  return new Date(ms).toISOString();
}

/** All demo data, built relative to the moment the dev server started. */
function buildState(start: number) {
  let nextForecastId = 1;
  const tick = start - 3 * MIN;
  const chatReset = start + 3 * DAY + 7 * HOUR;
  const claudeReset = start + 2 * DAY + 5 * HOUR;
  const googleReset = start + 18 * HOUR;

  const forecast = (windowId: string, used: number, resetsAt: number, extra: Json): Json => ({
    id: nextForecastId++,
    windowId,
    computedAt: iso(tick),
    resetsAt: iso(resetsAt),
    usedPercent: used,
    status: "OK",
    inProtectedHours: false,
    cautionPercentile: 25,
    basis: "baseline",
    basisPairs: 140,
    basisHours: 160,
    basisCycles: 3,
    ...extra,
  });

  const plans: Json[] = [
    {
      plan: { id: "chatgpt-plus", provider: "openai", name: "ChatGPT Plus (Codex)", monthlyCost: 100, currency: "BRL", caution: { percentile: 25, startReserve: 10, floor: 3, protectedHours: 0 } },
      windows: [
        {
          windowId: "chatgpt-plus.five_hour",
          kind: "five_hour",
          latest: { id: 11, windowId: "chatgpt-plus.five_hour", takenAt: iso(tick), usedPercent: 12, resetsAt: iso(start + 3 * HOUR), source: "CLI" },
          forecast: forecast("chatgpt-plus.five_hour", 12, start + 3 * HOUR, { leftoverP10: 70, leftoverP50: 78, leftoverP90: 84, leftoverAtCaution: 74, reservePercent: 6, spendablePercent: 68 }),
        },
        {
          windowId: "chatgpt-plus.seven_day",
          kind: "seven_day",
          latest: { id: 12, windowId: "chatgpt-plus.seven_day", takenAt: iso(tick), usedPercent: 41, resetsAt: iso(chatReset), source: "CLI" },
          forecast: forecast("chatgpt-plus.seven_day", 41, chatReset, { leftoverP10: 39, leftoverP50: 44, leftoverP90: 48, leftoverAtCaution: 42.6, reservePercent: 4, spendablePercent: 38.6 }),
        },
      ],
    },
    {
      plan: { id: "claude-max", provider: "anthropic", name: "Claude Max 5x", monthlyCost: 550, currency: "BRL", caution: { percentile: 10, startReserve: 20, floor: 10, protectedHours: 6 } },
      windows: [
        {
          windowId: "claude-max.five_hour",
          kind: "five_hour",
          latest: { id: 21, windowId: "claude-max.five_hour", takenAt: iso(tick), usedPercent: 93, resetsAt: iso(start + 83 * MIN), source: "OAUTH_USAGE" },
          forecast: forecast("claude-max.five_hour", 93, start + 83 * MIN, { leftoverP10: 2, leftoverP50: 4, leftoverP90: 6, leftoverAtCaution: 2, reservePercent: 10, spendablePercent: 0 }),
        },
        {
          windowId: "claude-max.seven_day",
          kind: "seven_day",
          latest: { id: 22, windowId: "claude-max.seven_day", takenAt: iso(tick), usedPercent: 52, resetsAt: iso(claudeReset), source: "OAUTH_USAGE" },
          forecast: forecast("claude-max.seven_day", 52, claudeReset, { leftoverP10: 31, leftoverP50: 36, leftoverP90: 40, leftoverAtCaution: 31, reservePercent: 12.5, spendablePercent: 18.5, cautionPercentile: 10 }),
        },
      ],
    },
    {
      plan: { id: "google", provider: "google", name: "Google AI (plan to confirm)", monthlyCost: 25, currency: "BRL", caution: { percentile: 50, startReserve: 5, floor: 0, protectedHours: 0 } },
      windows: [
        {
          windowId: "google.daily",
          kind: "daily",
          latest: { id: 31, windowId: "google.daily", takenAt: iso(start - 20 * MIN), usedPercent: 20, resetsAt: iso(googleReset), source: "MANUAL" },
          forecast: forecast("google.daily", 20, googleReset, { status: "COLD_START", basisHours: 2.1, leftoverP10: undefined, spendablePercent: 0, reservePercent: 5 }),
        },
      ],
    },
  ];

  const dispatchPlans: Json[] = [
    { planId: "chatgpt-plus", name: "ChatGPT Plus (Codex)", paused: false, busy: false, budgetPercent: 38.6, budgetReason: "the 7-day window has 38.6% spendable", windows: [{ windowId: "chatgpt-plus.five_hour", kind: "five_hour", lengthMinutes: 300, longest: false, open: true }, { windowId: "chatgpt-plus.seven_day", kind: "seven_day", lengthMinutes: 10080, longest: true, open: true }] },
    { planId: "claude-max", name: "Claude Max 5x", paused: false, busy: true, budgetPercent: 0, budgetReason: "the 5-hour window has 0% spendable until it resets in 1 h 23 min", windows: [{ windowId: "claude-max.five_hour", kind: "five_hour", lengthMinutes: 300, longest: false, open: false }, { windowId: "claude-max.seven_day", kind: "seven_day", lengthMinutes: 10080, longest: true, open: true }] },
    { planId: "google", name: "Google AI (plan to confirm)", paused: false, busy: false, budgetPercent: 0, budgetReason: "the daily window is in cold start", windows: [{ windowId: "google.daily", kind: "daily", lengthMinutes: 1440, longest: true, open: false }] },
  ];

  const task = (id: string, title: string, kind: string, extra: Json): Json => ({
    id,
    title,
    kind,
    tier: "BACKLOG",
    rank: 100,
    status: "READY",
    enabled: true,
    needsReview: false,
    source: "YAML",
    file: `config/tasks/${id}.yaml`,
    createdAt: iso(start - 4 * DAY),
    updatedAt: iso(start - 4 * DAY),
    prompt: "",
    ...extra,
  });
  const repo = { repo: "~/code/gleaner-dispatch", baseBranch: "main" };
  const tasks: Json[] = [
    task("invoice-export-tests", "Write tests for the invoice export", "CODE", { status: "NEEDS_REVIEW", needsReview: true, routeId: "claude-first", estimate: { costPercent: 5, maxMinutes: 30 }, workspace: repo, delivery: "PULL_REQUEST", prompt: "Write tests for the invoice export.\nOpen a pull request when done." }),
    task("dead-code-web", "Find dead code in the web module", "CODE", { status: "RUNNING", routeId: "claude-first", rank: 10, estimate: { costPercent: 7, maxMinutes: 40 }, workspace: repo, delivery: "BRANCH", prompt: "List unused exports and dead branches\nin the web module. Report only." }),
    task("release-notes-dec", "Release notes for December", "CHAT", { tier: "SCHEDULED", deadline: iso(start + 30 * HOUR), estimate: { costPercent: 5, maxMinutes: 20 }, prompt: "Draft release notes from the merged\npull requests of December." }),
    task("billing-tests", "Unit tests for the billing module", "CODE", { rank: 20, estimate: { costPercent: 6, maxMinutes: 30 }, workspace: repo, delivery: "PULL_REQUEST", prompt: "Add unit tests for the billing module.\nCover proration and refunds.\nOpen a pull request when done." }),
    task("summarise-issues", "Summarise the open issues", "CHAT", { rank: 30, estimate: { costPercent: 2 }, prompt: "Summarise the open issues by theme." }),
    task("flaky-login", "Investigate the flaky login test", "CODE", { rank: 40, routeId: "claude-first", estimate: { costPercent: 4 }, workspace: repo, delivery: "BRANCH", prompt: "Find why the login test fails\nsometimes. Propose a fix." }),
    task("update-deps", "Update dependency versions", "CODE", { rank: 50, routeId: "claude-first", estimate: { costPercent: 3 }, workspace: repo, delivery: "PULL_REQUEST", prompt: "Update minor dependency versions\nand run the tests." }),
    task("scheduler-docs", "Explain the scheduler in the docs", "CHAT", { rank: 60, routeId: "claude-first", estimate: { costPercent: 4 }, prompt: "Write a docs page that explains\nthe 15-minute scheduler tick." }),
    task("random-file-review", "Random file review", "CODE", { tier: "EVERGREEN", every: "PT12H", estimate: { costPercent: 3 }, workspace: repo, delivery: "BRANCH", lastRunAt: iso(start - 4 * HOUR), prompt: "Pick a random file and suggest\none improvement." }),
    task("tidy-readme", "Tidy the README", "CODE", { status: "DONE", estimate: { costPercent: 3 }, workspace: repo, delivery: "BRANCH", prompt: "Tidy the README." }),
  ];

  const estimates: Json[] = tasks.map((t) => ({
    taskId: t.id,
    percent: (t.estimate as Json | undefined)?.costPercent ?? 5,
    learned: t.id === "billing-tests",
    runsCounted: t.id === "billing-tests" ? 3 : 0,
    source: t.id === "billing-tests" ? "learned" : "manual",
  }));

  const runs: Json[] = [
    { id: 3, trigger: "DISPATCHED", taskId: "dead-code-web", executorId: "claude-code-local", planId: "claude-max", status: "RUNNING", createdAt: iso(start - 99 * MIN), startedAt: iso(start - 89 * MIN), usageBefore: [{ windowId: "claude-max.seven_day", usedPercent: 49.9, takenAt: iso(start - 89 * MIN) }], branch: "gleaner/dead-code-3", estimatePercent: 7, costWindowId: "claude-max.seven_day", prompt: "List unused exports and dead branches\nin the web module. Report only." },
    { id: 2, trigger: "RUN_NOW", taskId: "random-file-review", executorId: "codex-local", planId: "chatgpt-plus", status: "FAILED", createdAt: iso(start - 4 * HOUR), startedAt: iso(start - 4 * HOUR), endedAt: iso(start - 4 * HOUR + 41 * 1000), message: "no changes", estimatePercent: 3, actualCostPercent: 0.4, exitCode: 1 },
    { id: 1, taskId: "tidy-readme", executorId: "claude-code-local", planId: "claude-max", status: "SUCCEEDED", createdAt: iso(start - 6 * HOUR), startedAt: iso(start - 6 * HOUR), endedAt: iso(start - 6 * HOUR + 6 * MIN), branch: "gleaner/tidy-readme-1", resultLink: "gleaner/tidy-readme-1", estimatePercent: 3, actualCostPercent: 3.2 },
  ];

  const samples = (windowId: string, used: number, spanMs: number): Json[] => {
    const out: Json[] = [];
    const count = 14;
    for (let i = 0; i <= count; i++) {
      const at = start - spanMs + (spanMs * i) / count;
      const value = Math.max(0, used * Math.pow(i / count, 1.15) + Math.sin(i) * 0.6);
      out.push({ id: i, windowId, takenAt: iso(at), usedPercent: Math.round(Math.min(used, value) * 10) / 10, source: i % 3 === 0 ? "MANUAL" : "CLI" });
    }
    return out;
  };

  const executors: Json[] = [
    { id: "claude-code-local", planId: "claude-max", type: "CLAUDE_CODE", location: "local", skills: ["code", "chat"] },
    { id: "codex-local", planId: "chatgpt-plus", type: "CODEX", location: "local", skills: ["code", "chat"] },
  ];
  const executor = (id: string): Json => executors.find((e) => e.id === id)!;
  const source = (collector: string, name: string, state: string, extra: Json): Json => ({
    collector,
    source: name,
    state,
    failedAttempts: 0,
    enabled: true,
    collectorEnabled: true,
    ...extra,
  });

  return {
    tick,
    plans,
    dispatch: { mode: "DRY_RUN", paused: false, lastDecisionAt: iso(tick), plans: dispatchPlans, decisions: [
      // The decision that started run 3. Run 2 was started by hand; run 1 is older than the record of how runs start.
      { id: 7, tick: 41, at: iso(start - 99 * MIN), mode: "LIVE", taskId: "dead-code-web", taskTitle: "Find dead code in the web module", executorId: "claude-code-local", planId: "claude-max", decision: "LAUNCHED", reason: "first executor in route 'claude-first'", spendableBefore: 12.5, estimatePercent: 7, runId: 3 },
    ] as Json[] },
    tasks,
    estimates,
    runs,
    executors,
    routes: [
      { id: "code-default", name: "Code tasks", executors: [executor("codex-local"), executor("claude-code-local")] },
      { id: "chat-default", name: "Chat tasks", executors: [executor("codex-local"), executor("claude-code-local")] },
      { id: "claude-first", name: "Claude first", executors: [executor("claude-code-local")] },
    ] as Json[],
    windows: [
      { id: "chatgpt-plus.five_hour", planId: "chatgpt-plus", kind: "five_hour", lengthMinutes: 300 },
      { id: "chatgpt-plus.seven_day", planId: "chatgpt-plus", kind: "seven_day", lengthMinutes: 10080 },
      { id: "claude-max.five_hour", planId: "claude-max", kind: "five_hour", lengthMinutes: 300 },
      { id: "claude-max.seven_day", planId: "claude-max", kind: "seven_day", lengthMinutes: 10080 },
      { id: "google.daily", planId: "google", kind: "daily", lengthMinutes: 1440 },
    ],
    samples: {
      "chatgpt-plus.seven_day": samples("chatgpt-plus.seven_day", 41, 3.7 * DAY),
      "chatgpt-plus.five_hour": samples("chatgpt-plus.five_hour", 12, 2 * HOUR),
      "claude-max.seven_day": samples("claude-max.seven_day", 52, 4.8 * DAY),
      "claude-max.five_hour": samples("claude-max.five_hour", 93, 3.6 * HOUR),
      "google.daily": samples("google.daily", 20, 5 * HOUR).slice(-3),
    } as Record<string, Json[]>,
    collectors: [
      source("claude", "oauth-usage", "WORKING", { lastGoodAt: iso(tick) }),
      source("claude", "manual", "WORKING", { lastGoodAt: iso(start - DAY) }),
      source("codex", "app-server", "BROKEN", { lastGoodAt: iso(start - 7 * HOUR), brokenSince: iso(start - 6 * HOUR), failedAttempts: 24, lastError: "sign-in expired, sign in to Codex again" }),
      source("codex", "session-logs", "WORKING", { lastGoodAt: iso(tick) }),
      source("google", "manual", "WORKING", { lastGoodAt: iso(start - 40 * MIN) }),
    ],
    events: [
      { id: 1, at: iso(tick), type: "tick", message: "Tick: 3 collectors, 4 samples" },
    ],
    transcript: [
      { type: "gleaner", event: "worktree", path: "~/.gleaner/worktrees/dead-code-3" },
      { type: "system", subtype: "init", model: "claude-opus" },
      { type: "assistant", message: { content: [{ type: "text", text: "Reading frontend/src to find unused exports." }] } },
      { type: "assistant", message: { content: [{ type: "tool_use", name: "Bash", input: { command: "rg -l export frontend/src | wc -l" } }] } },
      { type: "user", message: { content: [{ type: "tool_result", content: "42" }] } },
      { type: "assistant", message: { content: [{ type: "text", text: "42 files scanned. 3 unused exports found so far." }] } },
    ],
  };
}

type State = ReturnType<typeof buildState>;

/** The sources as the backend lists them: one that is switched off (itself or its collector) says so and no more. */
function collectorsNow(state: State): Json[] {
  return state.collectors.map((c) =>
    c.enabled === true && c.collectorEnabled === true ? c : { ...c, state: "OFF", brokenSince: undefined, failedAttempts: 0, lastError: undefined },
  );
}

function handle(state: State, method: string, path: string, query: URLSearchParams, body: Json): [number, unknown] | null {
  const find = (id: string) => state.tasks.find((t) => t.id === id);
  let m: RegExpMatchArray | null;
  if (method === "GET") {
    if (path === "/api/status") return [200, { lastTickAt: state.tick ? new Date(state.tick).toISOString() : null, plans: state.plans }];
    if (path === "/api/dispatch") return [200, state.dispatch];
    if (path === "/api/dispatch/decisions") {
      const runId = query.get("runId");
      return [200, runId == null ? state.dispatch.decisions : state.dispatch.decisions.filter((d) => String(d.runId) === runId)];
    }
    if (path === "/api/tasks") return [200, state.tasks.filter((t) => t.status !== "REMOVED")];
    if (path === "/api/estimates") return [200, state.estimates];
    if (path === "/api/routes") return [200, state.routes];
    if (path === "/api/executors") return [200, state.executors];
    if (path === "/api/runs") return [200, state.runs];
    if (path === "/api/usage/windows") return [200, state.windows];
    if (path === "/api/collectors") return [200, collectorsNow(state)];
    if (path === "/api/events") return [200, state.events];
    if (path === "/api/forecasts") return [200, []];
    if ((m = path.match(/^\/api\/usage\/windows\/([^/]+)\/samples$/))) {
      const since = Date.parse(query.get("since") ?? "") || 0;
      return [200, (state.samples[decodeURIComponent(m[1]!)] ?? []).filter((s) => Date.parse(String(s.takenAt)) >= since)];
    }
    if ((m = path.match(/^\/api\/usage\/windows\/([^/]+)\/forecasts$/))) return [200, []];
    if ((m = path.match(/^\/api\/runs\/(\d+)\/transcript$/))) {
      return [200, state.transcript.map((line) => JSON.stringify(line)).join("\n")];
    }
    if ((m = path.match(/^\/api\/runs\/(\d+)$/))) {
      const run = state.runs.find((r) => r.id === Number(m![1]));
      return run != null ? [200, run] : [404, { detail: "No such run" }];
    }
    if ((m = path.match(/^\/api\/tasks\/([^/]+)$/))) {
      const t = find(decodeURIComponent(m[1]!));
      return t != null ? [200, t] : [404, { detail: "No such task" }];
    }
    return null;
  }
  if (method === "POST" || method === "PATCH") {
    if (path === "/api/dispatch/pause" || path === "/api/dispatch/resume") {
      const pause = path.endsWith("pause");
      if (body.planId != null) {
        const plan = state.dispatch.plans.find((p) => p.planId === body.planId);
        if (plan != null) plan.paused = pause;
      } else {
        state.dispatch.paused = pause;
      }
      return [200, state.dispatch];
    }
    if (path === "/api/dispatch/mode") {
      const mode = String(body.mode ?? "").toUpperCase().replace("-", "_");
      if (mode !== "LIVE" && mode !== "DRY_RUN") return [400, { detail: `mode must be one of dry_run, live, got '${String(body.mode)}'` }];
      state.dispatch.mode = mode;
      return [200, state.dispatch];
    }
    if ((m = path.match(/^\/api\/plans\/([^/]+)$/)) && method === "PATCH") {
      const id = decodeURIComponent(m[1]!);
      const plan = state.plans.map((p) => p.plan as Json).find((p) => p.id === id);
      if (plan == null) return [404, { detail: `Unknown plan '${id}'` }];
      for (const key of ["name", "monthlyCost", "currency"]) {
        if (body[key] != null) plan[key] = body[key];
      }
      plan.caution = { ...(plan.caution as Json), ...(body.caution as Json | undefined) };
      const dispatched = state.dispatch.plans.find((p) => p.planId === id);
      if (dispatched != null) dispatched.name = plan.name;
      return [200, plan];
    }
    if ((m = path.match(/^\/api\/routes\/([^/]+)$/)) && method === "PATCH") {
      const id = decodeURIComponent(m[1]!);
      const route = state.routes.find((r) => r.id === id);
      if (route == null) return [404, { detail: `Unknown route '${id}'. Routes are defined in config/routes.yaml.` }];
      if (body.name != null) route.name = body.name;
      if (Array.isArray(body.executorIds)) {
        const unknown = body.executorIds.filter((e) => !state.executors.some((known) => known.id === e));
        if (unknown.length > 0) return [400, { detail: `route '${id}' lists unknown executor(s) [${unknown.join(", ")}]` }];
        if (body.executorIds.length === 0) return [400, { detail: `route '${id}' needs at least one executor` }];
        // The same objects as in state.executors, so an edit of an executor shows in its routes too.
        route.executors = body.executorIds.map((e) => state.executors.find((known) => known.id === e)!);
      }
      return [200, route];
    }
    if ((m = path.match(/^\/api\/executors\/([^/]+)$/)) && method === "PATCH") {
      const id = decodeURIComponent(m[1]!);
      const found = state.executors.find((e) => e.id === id);
      if (found == null) return [404, { detail: `Unknown executor '${id}'. Executors are defined in config/routes.yaml.` }];
      if (body.planId != null) {
        if (!state.plans.some((p) => (p.plan as Json).id === body.planId)) return [400, { detail: `executor '${id}' uses plan '${String(body.planId)}', which is not in plans.yaml` }];
        found.planId = body.planId;
      }
      if (Array.isArray(body.skills)) found.skills = body.skills;
      // An empty model goes back to the tool's default.
      if (body.model === "") delete found.model;
      else if (body.model != null) found.model = body.model;
      return [200, found];
    }
    if ((m = path.match(/^\/api\/collectors\/([^/]+)(?:\/sources\/([^/]+))?$/)) && method === "PATCH") {
      const collector = decodeURIComponent(m[1]!);
      const sources = state.collectors.filter((c) => c.collector === collector);
      if (sources.length === 0) return [404, { detail: `Unknown collector '${collector}'. GET /api/collectors lists the ones this app has.` }];
      const on = body.enabled === true;
      if (m[2] == null) {
        for (const each of sources) each.collectorEnabled = on;
      } else {
        const one = sources.find((c) => c.source === decodeURIComponent(m![2]!));
        if (one == null) return [404, { detail: `Collector '${collector}' has no source '${decodeURIComponent(m[2])}'.` }];
        one.enabled = on;
      }
      return [200, collectorsNow(state)];
    }
    if (path === "/api/usage/samples") {
      const windowId = String(body.windowId);
      const sample = { id: Date.now(), windowId, takenAt: new Date().toISOString(), usedPercent: Number(body.usedPercent), source: "MANUAL" };
      (state.samples[windowId] ??= []).push(sample);
      for (const plan of state.plans) {
        for (const window of plan.windows as Json[]) {
          if (window.windowId === windowId) window.latest = sample;
        }
      }
      return [201, sample];
    }
    if (path === "/api/tasks") {
      const id = String(body.title ?? "task").toLowerCase().replace(/[^a-z0-9]+/g, "-").slice(0, 40);
      const created = { ...body, id, kind: String(body.kind ?? "code").toUpperCase(), tier: String(body.tier ?? "backlog").toUpperCase(), status: body.needsReview ? "NEEDS_REVIEW" : "READY", rank: body.rank ?? 100, source: "API", createdAt: new Date().toISOString() };
      state.tasks.push(created);
      state.estimates.push({ taskId: id, percent: (body.estimate as Json | undefined)?.costPercent ?? 5, learned: false });
      return [201, created];
    }
    if ((m = path.match(/^\/api\/tasks\/([^/]+)\/(approve|pause|resume|cancel|run-now)$/))) {
      const t = find(decodeURIComponent(m[1]!));
      if (t == null) return [404, { detail: "No such task" }];
      const next: Record<string, string> = { approve: "READY", pause: "PAUSED", resume: "READY", cancel: "CANCELLED" };
      if (m[2] === "run-now") {
        const run = { id: state.runs.length + 1, trigger: "RUN_NOW", taskId: t.id, planId: "chatgpt-plus", executorId: "codex-local", status: "RUNNING", createdAt: new Date().toISOString(), startedAt: new Date().toISOString(), estimatePercent: 5 };
        state.runs.unshift(run);
        t.status = "RUNNING";
        return [200, run];
      }
      t.status = next[m[2]!];
      return [200, t];
    }
    if ((m = path.match(/^\/api\/tasks\/([^/]+)$/)) && method === "PATCH") {
      const t = find(decodeURIComponent(m[1]!));
      if (t == null) return [404, { detail: "No such task" }];
      if (t.status === "RUNNING") return [409, { detail: `Cannot edit task '${t.id}' while it runs.` }];
      // A rough JSON Merge Patch: null takes a field away, words come back in upper case as from the backend.
      for (const [key, value] of Object.entries(body)) {
        if (value == null) delete t[key];
        else t[key] = ["kind", "tier", "delivery"].includes(key) ? String(value).toUpperCase() : typeof value === "object" ? { ...(t[key] as Json | undefined), ...(value as Json) } : value;
      }
      return [200, t];
    }
    if ((m = path.match(/^\/api\/runs\/(\d+)\/cancel$/))) {
      const run = state.runs.find((r) => r.id === Number(m![1]));
      if (run == null) return [404, { detail: "No such run" }];
      run.status = "CANCELLED";
      run.endedAt = new Date().toISOString();
      const t = find(String(run.taskId));
      if (t != null) t.status = "PAUSED";
      return [200, run];
    }
  }
  return null;
}

/** One API call: the HTTP status and the body, or null when the demo backend has no such call. */
export type DemoBackend = (method: string, path: string, query: URLSearchParams, body: Json) => [number, unknown] | null;

/** A fresh demo backend, its data built relative to `start`. Each one has its own data. */
export function createDemoBackend(start: number = Date.now()): DemoBackend {
  const state = buildState(start);
  return (method, path, query, body) => handle(state, method, path, query, body);
}
