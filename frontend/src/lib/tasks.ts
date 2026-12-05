// Pure helpers for the backlog page: tiers in dispatch order, which buttons fit which status,
// and readable names for the codes the backend sends. Tested in tasks.test.ts.
import type { Task } from "../api/client";
import { formatDuration, HOUR_MS, MINUTE_MS } from "./time";

export type Tier = NonNullable<Task["tier"]>;
export type TaskStatus = NonNullable<Task["status"]>;
export type TaskAction = "approve" | "pause" | "resume" | "cancel";

/** The tiers in the order the dispatcher takes them. */
export const TIERS: readonly { tier: Tier; label: string; hint: string }[] = [
  { tier: "SCHEDULED", label: "Scheduled", hint: "Finite tasks with a soft deadline. They run first." },
  { tier: "BACKLOG", label: "Backlog", hint: "Finite tasks without a deadline, by rank." },
  { tier: "EVERGREEN", label: "Evergreen", hint: "Templates that run again and again, last in line." },
];

/** The statuses the filter offers, in the order of a task's life. */
export const FILTER_STATUSES: readonly TaskStatus[] = [
  "NEEDS_REVIEW",
  "READY",
  "RUNNING",
  "PAUSED",
  "FAILED",
  "DONE",
  "CANCELLED",
];

/** A scheduled task whose deadline is closer than this (or passed) jumps to the front. */
const DEADLINE_PROMOTION_MS = 48 * HOUR_MS;

/** True for a scheduled task that the dispatcher moves to the front because its deadline is near. */
export function isDeadlineNear(task: Task, nowMs: number): boolean {
  return task.tier === "SCHEDULED" && task.deadline != null && Date.parse(task.deadline) - nowMs < DEADLINE_PROMOTION_MS;
}

/**
 * The tasks of one tier in dispatch order: scheduled tasks with a near deadline first (earliest
 * deadline first), then by rank (lowest first), then by creation time.
 */
export function tasksOfTier(tasks: Task[], tier: Tier, nowMs: number): Task[] {
  return tasks
    .filter((task) => task.tier === tier)
    .sort((a, b) => {
      const aNear = isDeadlineNear(a, nowMs);
      const bNear = isDeadlineNear(b, nowMs);
      if (aNear !== bNear) {
        return aNear ? -1 : 1;
      }
      if (aNear && bNear && a.deadline !== b.deadline) {
        return Date.parse(a.deadline ?? "") - Date.parse(b.deadline ?? "");
      }
      if ((a.rank ?? 0) !== (b.rank ?? 0)) {
        return (a.rank ?? 0) - (b.rank ?? 0);
      }
      return (a.createdAt ?? "").localeCompare(b.createdAt ?? "");
    });
}

/** How many tasks have each status, for the numbers on the filter buttons. */
export function countByStatus(tasks: Task[]): Map<TaskStatus, number> {
  const counts = new Map<TaskStatus, number>();
  for (const task of tasks) {
    if (task.status != null) {
      counts.set(task.status, (counts.get(task.status) ?? 0) + 1);
    }
  }
  return counts;
}

/** Task titles by task id, for places that only know the id (the runs). */
export function taskTitles(tasks: Task[] | undefined): Map<string, string> {
  const titles = new Map<string, string>();
  for (const task of tasks ?? []) {
    if (task.id != null && task.title != null) {
      titles.set(task.id, task.title);
    }
  }
  return titles;
}

/** The buttons that work for a task in this status (the backend answers 409 for the others). */
export function actionsFor(status: Task["status"]): TaskAction[] {
  switch (status) {
    case "NEEDS_REVIEW":
      return ["approve", "cancel"];
    case "READY":
      return ["pause", "cancel"];
    case "PAUSED":
      return ["resume", "cancel"];
    case "FAILED":
      return ["resume", "cancel"];
    default:
      return [];
  }
}

export function actionLabel(action: TaskAction, status: Task["status"]): string {
  switch (action) {
    case "approve":
      return "Approve";
    case "pause":
      return "Pause";
    case "resume":
      return status === "FAILED" ? "Retry" : "Resume";
    case "cancel":
      return "Cancel";
  }
}

export function statusLabel(status: Task["status"]): string {
  switch (status) {
    case "NEEDS_REVIEW":
      return "Needs review";
    case "READY":
      return "Ready";
    case "RUNNING":
      return "Running";
    case "DONE":
      return "Done";
    case "FAILED":
      return "Failed";
    case "CANCELLED":
      return "Cancelled";
    case "PAUSED":
      return "Paused";
    case "REMOVED":
      return "Removed";
    default:
      return "Unknown";
  }
}

/** "PULL_REQUEST" → "pull request", "CODE" → "code". */
export function codeLabel(code: string | undefined): string {
  return code != null ? code.toLowerCase().replaceAll("_", " ") : "";
}

/** The backend sends `every` as an ISO-8601 duration: "PT168H" → "every 7 d". Unreadable → as sent. */
export function formatEvery(isoDuration: string): string {
  const match = /^P(?:(\d+)D)?(?:T(?:(\d+)H)?(?:(\d+)M)?(?:[\d.]+S)?)?$/.exec(isoDuration);
  if (match === null) {
    return `every ${isoDuration}`;
  }
  const hours = Number(match[1] ?? 0) * 24 + Number(match[2] ?? 0);
  const minutes = Number(match[3] ?? 0);
  return `every ${formatDuration(hours * HOUR_MS + minutes * MINUTE_MS)}`;
}
