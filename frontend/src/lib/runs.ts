// Pure helpers for runs: which statuses are still active, readable status names, how long a run
// took, whether a result is a web link, and the usage before and after side by side.
// Tested in runs.test.ts.
import type { Run, WindowUsage } from "../api/client";
import { formatDuration, MINUTE_MS } from "./time";

/** True while the run still occupies its plan (queued or running). */
/** The first step of a run in its inspector: who started it. Old runs did not record it. */
export function startStep(trigger: Run["trigger"]): string {
  switch (trigger) {
    case "DISPATCHED":
      return "picked by the dispatcher";
    case "RUN_NOW":
      return "started by hand";
    default:
      return "created";
  }
}

export function isActiveRun(run: Run): boolean {
  return run.status === "QUEUED" || run.status === "RUNNING";
}

export function hasActiveRun(runs: Run[] | undefined): boolean {
  return (runs ?? []).some(isActiveRun);
}

export function runStatusLabel(status: Run["status"]): string {
  switch (status) {
    case "QUEUED":
      return "Queued";
    case "RUNNING":
      return "Running";
    case "SUCCEEDED":
      return "Succeeded";
    case "FAILED":
      return "Failed";
    case "TIMED_OUT":
      return "Timed out";
    case "CANCELLED":
      return "Cancelled";
    default:
      return "Unknown";
  }
}

/** 42_000 → "42 s", 185_000 → "3 min 5 s"; ten minutes or more as formatDuration ("1 h 2 min"). */
export function formatRunDuration(durationMs: number): string {
  const totalSeconds = Math.floor(Math.max(0, durationMs) / 1000);
  if (totalSeconds < 60) {
    return `${totalSeconds} s`;
  }
  if (durationMs < 10 * MINUTE_MS) {
    const seconds = totalSeconds % 60;
    const minutes = Math.floor(totalSeconds / 60);
    return seconds > 0 ? `${minutes} min ${seconds} s` : `${minutes} min`;
  }
  return formatDuration(durationMs);
}

/**
 * How long the run has worked: from its start to its end, or to now while it is active.
 * "not started" while it is queued, "" when the times are missing.
 */
export function runDuration(run: Run, nowMs: number): string {
  if (run.startedAt == null) {
    return run.status === "QUEUED" ? "not started" : "";
  }
  const endMs = run.endedAt != null ? Date.parse(run.endedAt) : nowMs;
  return formatRunDuration(endMs - Date.parse(run.startedAt));
}

/** True for a result that can be opened in the browser (a pull request URL). */
export function isHttpLink(text: string | null | undefined): boolean {
  return text != null && /^https?:\/\/\S+$/.test(text);
}

/** The newest active run of each task, by task id. `runs` is newest first, as the backend sends it. */
export function activeRunIdByTask(runs: Run[] | undefined): Map<string, number> {
  const byTask = new Map<string, number>();
  for (const run of runs ?? []) {
    if (isActiveRun(run) && run.taskId != null && run.id != null && !byTask.has(run.taskId)) {
      byTask.set(run.taskId, run.id);
    }
  }
  return byTask;
}

/** The newest active run of each plan, by plan id. `runs` is newest first. */
export function activeRunIdByPlan(runs: Run[] | undefined): Map<string, number> {
  const byPlan = new Map<string, number>();
  for (const run of runs ?? []) {
    if (isActiveRun(run) && run.planId != null && run.id != null && !byPlan.has(run.planId)) {
      byPlan.set(run.planId, run.id);
    }
  }
  return byPlan;
}

/** One usage window of a run's plan: the used percent when the run began and when it ended. */
export interface UsageRow {
  windowId: string;
  before: number | null;
  after: number | null;
  /** after minus before; null unless both are known. */
  change: number | null;
}

/** Puts usageBefore and usageAfter side by side, one row per window. */
export function usageRows(before: WindowUsage[] | null | undefined, after: WindowUsage[] | null | undefined): UsageRow[] {
  const windowIds: string[] = [];
  for (const usage of [...(before ?? []), ...(after ?? [])]) {
    if (usage.windowId != null && !windowIds.includes(usage.windowId)) {
      windowIds.push(usage.windowId);
    }
  }
  return windowIds.map((windowId) => {
    const beforePercent = (before ?? []).find((usage) => usage.windowId === windowId)?.usedPercent ?? null;
    const afterPercent = (after ?? []).find((usage) => usage.windowId === windowId)?.usedPercent ?? null;
    const change = beforePercent != null && afterPercent != null ? afterPercent - beforePercent : null;
    return { windowId, before: beforePercent, after: afterPercent, change };
  });
}
