// The view model shared by Today, Plans, Backlog and Runs: each plan's ripe quota and state in
// plain words, each task's lane (needs you, running, ready, waiting, ...) with the plan it routes
// to, and each run's result. Pure functions, no React and no network; tested in model.test.ts.
//
// Words used on screen:
//   ripe     = quota the dispatcher may hand out now (it would be lost at the reset otherwise)
//   held     = nothing may be spent now, but the plan is healthy (protected hours, reserve)
//   learning = the forecast has too little history (cold start)
//   stale    = the latest reading is old; a new reading is needed (this one needs Paulo)
import type {
  DispatchStatus,
  PlanDispatch,
  PlanStatus,
  Route,
  Run,
  Task,
  UsageSample,
  WindowStatus,
} from "../api/client";
import type { TaskEstimate } from "../api/client";
import { planSpendable } from "./forecast";
import { formatPercent } from "./labels";
import { activeRunIdByTask, isActiveRun } from "./runs";
import { formatEvery, TIERS, tasksOfTier } from "./tasks";
import { formatDuration, STALE_AFTER_MS } from "./time";

// ---------------------------------------------------------------------------------------------
// Plans

export type PlanState = "ripe" | "held" | "learning" | "stale" | "paused" | "no_data";

/** How the status dot of a state looks; the same everywhere in the app. */
export type DotKind = "ripe" | "growing" | "needs" | "running" | "idle" | "muted";

export interface PlanView {
  id: string;
  name: string;
  provider: string;
  /** What may be spent now, in percent of the plan's longest window. */
  ripe: number;
  state: PlanState;
  /** One line under the big number: "ripe · lost at the reset in 3 d 7 h". */
  line: string;
  /** The longer reason, from the dispatcher when it gave one. */
  why: string;
  /** The window whose reset ends the ripe quota (the longest one), and when it resets. */
  window: WindowStatus | null;
  resetsAtMs: number | null;
  /** The newest reading over all windows of the plan. */
  latest: UsageSample | null;
  /** True when the latest reading is older than 30 minutes, or there is none. */
  needsReading: boolean;
  windows: WindowStatus[];
  status: PlanStatus;
  dispatch: PlanDispatch | null;
}

export function planDot(state: PlanState): DotKind {
  switch (state) {
    case "ripe":
      return "ripe";
    case "held":
      return "growing";
    case "stale":
      return "needs";
    case "paused":
      return "idle";
    case "learning":
    case "no_data":
      return "muted";
  }
}

/** The plan's longest window: costs and the dispatcher's budget are measured against it. */
function longestWindow(plan: PlanStatus, dispatch: PlanDispatch | null): WindowStatus | null {
  const windows = plan.windows ?? [];
  const longestId = dispatch?.windows?.find((window) => window.longest === true)?.windowId;
  const byDispatch = windows.find((window) => window.windowId === longestId);
  if (byDispatch != null) {
    return byDispatch;
  }
  // Without the dispatcher's answer: the window kinds sort well enough by their usual length.
  const order = ["seven_day", "weekly", "daily", "five_hour"];
  return [...windows].sort((a, b) => rankOf(order, a.kind) - rankOf(order, b.kind))[0] ?? null;
}

function rankOf(order: string[], kind: string | undefined): number {
  const index = order.indexOf(kind ?? "");
  return index === -1 ? order.length : index;
}

function newestSample(windows: WindowStatus[]): UsageSample | null {
  let newest: UsageSample | null = null;
  for (const window of windows) {
    const latest = window.latest;
    if (latest?.takenAt != null && (newest?.takenAt == null || latest.takenAt > newest.takenAt)) {
      newest = latest;
    }
  }
  return newest;
}

/** "Claude Max 5x" from "Claude Max 5x"; "ChatGPT Plus" from "ChatGPT Plus (Codex)". */
export function shortPlanName(name: string | undefined, id: string): string {
  if (name == null || name.trim() === "") {
    return id;
  }
  return name.replace(/\s*\([^)]*\)\s*$/, "").trim() || name;
}

export function planViews(
  plans: PlanStatus[],
  dispatch: DispatchStatus | undefined,
  nowMs: number,
): PlanView[] {
  return plans.map((plan) => planView(plan, dispatch, nowMs));
}

export function planView(plan: PlanStatus, dispatch: DispatchStatus | undefined, nowMs: number): PlanView {
  const id = plan.plan?.id ?? "";
  const windows = plan.windows ?? [];
  const planDispatch = dispatch?.plans?.find((candidate) => candidate.planId === id) ?? null;
  const window = longestWindow(plan, planDispatch);
  const latest = newestSample(windows);
  const spendable = planSpendable(windows, nowMs);
  const ripe = Math.max(0, planDispatch?.budgetPercent ?? spendable.percent);
  const resetsAt = window?.forecast?.resetsAt ?? window?.latest?.resetsAt;
  const resetsAtMs = resetsAt != null ? Date.parse(resetsAt) : null;
  const needsReading = latest?.takenAt == null || nowMs - Date.parse(latest.takenAt) > STALE_AFTER_MS;
  const paused = planDispatch?.paused === true || dispatch?.paused === true;
  const forecast = window?.forecast ?? null;
  const resetIn = resetsAtMs != null && resetsAtMs > nowMs ? formatDuration(resetsAtMs - nowMs) : null;
  const why = planDispatch?.budgetReason ?? spendable.reason;

  let state: PlanState;
  let line: string;
  if (latest == null) {
    state = "no_data";
    line = "no reading yet";
  } else if (paused) {
    state = "paused";
    line = planDispatch?.paused === true ? "paused by you" : "everything is paused";
  } else if (needsReading) {
    state = "stale";
    line = `reading is ${formatDuration(nowMs - Date.parse(latest.takenAt ?? ""))} old`;
  } else if (forecast?.status === "COLD_START") {
    state = "learning";
    line = forecast.basisHours != null ? `learning · ${round1(forecast.basisHours)} h of history` : "learning your pattern";
  } else if (ripe > 0) {
    state = "ripe";
    line = resetIn != null ? `ripe · lost at the reset in ${resetIn}` : "ripe";
  } else {
    state = "held";
    line = forecast?.inProtectedHours === true ? "held · protected hours before the reset" : "held · nothing spare yet";
  }

  return {
    id,
    name: shortPlanName(plan.plan?.name, id),
    provider: plan.plan?.provider ?? "",
    ripe,
    state,
    line,
    why,
    window,
    resetsAtMs,
    latest,
    needsReading,
    windows,
    status: plan,
    dispatch: planDispatch,
  };
}

function round1(value: number): number {
  return Math.round(value * 10) / 10;
}

// ---------------------------------------------------------------------------------------------
// Tasks

/** "disabled": `enabled: false` in its file; listed, but the dispatcher never takes it. */
export type TaskLane = "needs" | "running" | "ready" | "waiting" | "recurring" | "paused" | "disabled" | "done";

export const LANE_LABELS: Record<TaskLane, string> = {
  needs: "Needs you",
  running: "Running",
  ready: "Ready",
  waiting: "Waiting for quota",
  recurring: "Recurring",
  paused: "Paused",
  disabled: "Switched off",
  done: "Done",
};

export function laneDot(lane: TaskLane): DotKind {
  switch (lane) {
    case "needs":
      return "needs";
    case "running":
      return "running";
    case "ready":
      return "ripe";
    case "waiting":
      return "growing";
    case "recurring":
      return "idle";
    case "paused":
    case "disabled":
    case "done":
      return "muted";
  }
}

export interface TaskView {
  task: Task;
  id: string;
  title: string;
  lane: TaskLane;
  /** Place in dispatch order over all open tasks, from 1; null for tasks that are not queued. */
  order: number | null;
  /** Place in line on its plan ("2nd in line on ChatGPT Plus"), from 1. */
  placeOnPlan: number | null;
  /** Short status text for a table row: "ready", "waits · 07:20", "run #3". */
  rowStatus: string;
  /** Longer status text for the inspector. */
  statusText: string;
  /** Why it routes where it does, or why it waits. */
  why: string;
  /** Estimated cost in percent of the plan's longest window; null when unknown. */
  cost: number | null;
  costLearned: boolean;
  /** "once" or "every 12 h". */
  repeats: string;
  /** The plan it would run on now, or null when the route has no executor with a known plan. */
  plan: PlanView | null;
  routeId: string | null;
  routeName: string;
  /** The active run of this task, if any. */
  runId: number | null;
}

/** The route of a task that names none, by kind (gleaner.backlog.default-routes). */
export function defaultRouteId(kind: Task["kind"]): string {
  return `${(kind ?? "code").toLowerCase()}-default`;
}

export interface TaskContext {
  plans: PlanView[];
  routes: Route[];
  runs: Run[];
  estimates: TaskEstimate[];
  nowMs: number;
}

/**
 * Every task with its lane and route, in dispatch order: needs you, running, then the open tasks
 * tier by tier as the dispatcher takes them, then paused, then finished.
 */
export function taskViews(tasks: Task[], context: TaskContext): TaskView[] {
  const { plans, routes, runs, estimates, nowMs } = context;
  const runByTask = activeRunIdByTask(runs);
  const estimateByTask = new Map(estimates.map((estimate) => [estimate.taskId ?? "", estimate]));

  // Dispatch order first: tiers in order, inside a tier by deadline and rank.
  const ordered: Task[] = [];
  for (const { tier } of TIERS) {
    ordered.push(...tasksOfTier(tasks, tier, nowMs));
  }
  for (const task of tasks) {
    if (!ordered.includes(task)) {
      ordered.push(task);
    }
  }

  // Ripe quota still free on each plan, used up as tasks are lined up in order.
  const freeOnPlan = new Map(plans.map((plan) => [plan.id, plan.state === "ripe" ? plan.ripe : 0]));
  const placeOnPlan = new Map<string, number>();
  let order = 0;

  const views = ordered.map((task): TaskView => {
    const id = task.id ?? "";
    const estimate = estimateByTask.get(id);
    const cost = estimate?.percent ?? task.estimate?.costPercent ?? null;
    const routeId = task.routeId ?? defaultRouteId(task.kind);
    const route = routes.find((candidate) => candidate.id === routeId) ?? null;
    const runId = runByTask.get(id) ?? null;
    const runPlanId = runId != null ? runs.find((run) => run.id === runId)?.planId : undefined;
    const routePlans = (route?.executors ?? [])
      .map((executor) => plans.find((plan) => plan.id === executor.planId))
      .filter((plan): plan is PlanView => plan != null);
    // The first executor whose plan has room wins; otherwise the task waits for the first one.
    const roomy = routePlans.find((plan) => (freeOnPlan.get(plan.id) ?? 0) >= (cost ?? 0) && (freeOnPlan.get(plan.id) ?? 0) > 0);
    const plan = (runPlanId != null ? plans.find((candidate) => candidate.id === runPlanId) : undefined) ?? roomy ?? routePlans[0] ?? null;
    const recurring = task.tier === "EVERGREEN" || task.every != null;

    let lane: TaskLane;
    switch (task.status) {
      case "NEEDS_REVIEW":
      case "FAILED":
        lane = "needs";
        break;
      case "RUNNING":
        lane = "running";
        break;
      case "PAUSED":
        lane = "paused";
        break;
      case "DONE":
      case "CANCELLED":
      case "REMOVED":
        lane = "done";
        break;
      default:
        // A switched-off task is never dispatched, so it is not lined up for quota either.
        lane = task.enabled === false ? "disabled" : recurring ? "recurring" : roomy != null ? "ready" : "waiting";
    }
    if (runId != null) {
      lane = "running";
    }

    let taskOrder: number | null = null;
    let place: number | null = null;
    if (lane === "ready" || lane === "waiting" || lane === "recurring") {
      order += 1;
      taskOrder = order;
      if (plan != null) {
        place = (placeOnPlan.get(plan.id) ?? 0) + 1;
        placeOnPlan.set(plan.id, place);
      }
      if (lane === "ready" && roomy != null) {
        freeOnPlan.set(roomy.id, (freeOnPlan.get(roomy.id) ?? 0) - (cost ?? 0));
      }
    }

    const { rowStatus, statusText, why } = describeTask(task, lane, plan, cost, place, runId);
    return {
      task,
      id,
      title: task.title ?? id,
      lane,
      order: taskOrder,
      placeOnPlan: place,
      rowStatus,
      statusText,
      why,
      cost,
      costLearned: estimate?.learned === true,
      repeats: task.every != null ? formatEvery(task.every) : recurring ? "repeats" : "once",
      plan,
      routeId,
      routeName: route?.name ?? routeId,
      runId,
    };
  });

  const rank: Record<TaskLane, number> = { needs: 0, running: 1, ready: 2, waiting: 2, recurring: 2, paused: 3, disabled: 3, done: 4 };
  return views.sort((a, b) => rank[a.lane] - rank[b.lane]);
}

function ordinal(value: number): string {
  const tens = value % 100;
  if (tens >= 11 && tens <= 13) {
    return `${value}th`;
  }
  switch (value % 10) {
    case 1:
      return `${value}st`;
    case 2:
      return `${value}nd`;
    case 3:
      return `${value}rd`;
    default:
      return `${value}th`;
  }
}

function describeTask(
  task: Task,
  lane: TaskLane,
  plan: PlanView | null,
  cost: number | null,
  place: number | null,
  runId: number | null,
): { rowStatus: string; statusText: string; why: string } {
  const planName = plan?.name ?? "no plan";
  const inLine = place != null ? `${ordinal(place)} in line on ${planName}` : `on ${planName}`;
  switch (lane) {
    case "needs":
      return task.status === "FAILED"
        ? { rowStatus: "failed", statusText: "the last run failed", why: "failed runs wait for you to retry or cancel them" }
        : { rowStatus: "needs approval", statusText: "needs your approval", why: "needs your approval before it can use any quota" };
    case "running":
      return {
        rowStatus: runId != null ? `run #${runId}` : "running",
        statusText: runId != null ? `running, run #${runId}` : "running",
        why: `running now on ${planName}`,
      };
    case "ready":
      return {
        rowStatus: "ready",
        statusText: `ready, ${inLine}`,
        why: plan != null ? `${formatPercent(plan.ripe)} ripe on ${planName}, lost at the reset otherwise` : "ready",
      };
    case "waiting":
      return {
        rowStatus: "waits for quota",
        statusText: `waiting for quota, ${inLine}`,
        why: plan == null ? "its route has no executor with a known plan" : waitReason(plan, cost),
      };
    case "recurring":
      return {
        rowStatus: task.every != null ? formatEvery(task.every) : "recurring",
        statusText: `recurring, ${inLine}`,
        why: "fills whatever ripe quota is left before a reset",
      };
    case "paused":
      return { rowStatus: "paused", statusText: "paused by you", why: "paused tasks are skipped until you resume them" };
    case "disabled":
      return {
        rowStatus: "switched off",
        statusText: "switched off (enabled: false), never dispatched",
        why: "its file says enabled: false; switch it on to let the dispatcher take it",
      };
    case "done":
      return {
        rowStatus: (task.status ?? "done").toLowerCase(),
        statusText: (task.status ?? "done").toLowerCase(),
        why: "finished; it will not run again",
      };
  }
}

function waitReason(plan: PlanView, cost: number | null): string {
  if (plan.state === "ripe" && cost != null) {
    return `needs ${formatPercent(cost)}, more than what is left of the ${formatPercent(plan.ripe)} ripe on ${plan.name}`;
  }
  return `${plan.name}: ${plan.line}`;
}

/** Percent of a plan's ripe quota that open tasks have lined up (ready ones only). */
export function linedUp(views: TaskView[], planId: string): number {
  return views
    .filter((view) => view.lane === "ready" && view.plan?.id === planId)
    .reduce((sum, view) => sum + (view.cost ?? 0), 0);
}

// ---------------------------------------------------------------------------------------------
// Runs

export type RunResult = "running" | "finished" | "failed" | "stopped";

export function runResult(run: Run): RunResult {
  if (isActiveRun(run)) {
    return "running";
  }
  switch (run.status) {
    case "SUCCEEDED":
      return "finished";
    case "CANCELLED":
      return "stopped";
    default:
      return "failed";
  }
}

export function runDot(result: RunResult): DotKind {
  switch (result) {
    case "running":
      return "running";
    case "finished":
      return "growing";
    case "failed":
      return "needs";
    case "stopped":
      return "muted";
  }
}

/** "finished · branch", "failed · no changes", "running". */
export function runResultText(run: Run): string {
  const result = runResult(run);
  switch (result) {
    case "running":
      return run.status === "QUEUED" ? "queued" : "running";
    case "finished":
      return run.branch != null || run.resultLink != null ? "finished · delivered" : "finished";
    case "failed":
      return run.status === "TIMED_OUT" ? "failed · timed out" : run.message != null ? `failed · ${run.message}` : "failed";
    case "stopped":
      return "stopped";
  }
}

/** The cost of a run so far, in percent of its plan's longest window; null when unknown. */
export function runCost(run: Run, plans: PlanView[]): number | null {
  if (run.actualCostPercent != null) {
    return run.actualCostPercent;
  }
  if (!isActiveRun(run)) {
    return null;
  }
  const windowId = run.costWindowId ?? plans.find((plan) => plan.id === run.planId)?.window?.windowId;
  const before = run.usageBefore?.find((usage) => usage.windowId === windowId)?.usedPercent;
  const plan = plans.find((candidate) => candidate.id === run.planId);
  const now = plan?.windows.find((window) => window.windowId === windowId)?.latest?.usedPercent;
  return before != null && now != null ? Math.max(0, now - before) : null;
}
