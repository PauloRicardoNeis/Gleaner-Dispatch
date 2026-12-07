// Pure helpers for the Backlog page: the filters and the groups of the table (by plan or by
// status, with "Needs you" pinned on top in both). Tested in backlog.test.ts.
import type { PlanView, TaskLane, TaskView } from "./model";
import { LANE_LABELS } from "./model";

export type GroupBy = "plan" | "status";
export type LaneFilter = "all" | TaskLane;

export interface BacklogFilters {
  lane: LaneFilter;
  /** "all" or a task kind in lower case. */
  kind: string;
  /** "all" or a plan id. */
  plan: string;
  text: string;
}

export const NO_FILTERS: BacklogFilters = { lane: "all", kind: "all", plan: "all", text: "" };

/** The lanes the status filter offers, in the order of the table. */
export const FILTER_LANES: readonly TaskLane[] = ["needs", "running", "ready", "waiting", "recurring", "paused", "disabled", "done"];

export function matches(view: TaskView, filters: BacklogFilters): boolean {
  // Finished tasks only show when asked for.
  if (filters.lane === "all" ? view.lane === "done" : view.lane !== filters.lane) {
    return false;
  }
  if (filters.kind !== "all" && (view.task.kind ?? "").toLowerCase() !== filters.kind) {
    return false;
  }
  if (filters.plan !== "all" && view.plan?.id !== filters.plan) {
    return false;
  }
  const text = filters.text.trim().toLowerCase();
  return text === "" || view.title.toLowerCase().includes(text) || view.id.toLowerCase().includes(text);
}

export interface BacklogGroup {
  key: string;
  label: string;
  /** A plan group has a capacity header; the others are plain. */
  plan: PlanView | null;
  rust: boolean;
  rows: TaskView[];
}

const STATUS_GROUP_LABELS: Record<TaskLane, string> = {
  ...LANE_LABELS,
  ready: "Ready, in dispatch order",
  recurring: "Recurring, fills leftover quota",
};

export function backlogGroups(views: TaskView[], plans: PlanView[], groupBy: GroupBy): BacklogGroup[] {
  const groups: BacklogGroup[] = [];
  const needs = views.filter((view) => view.lane === "needs");
  if (needs.length > 0) {
    groups.push({ key: "needs", label: LANE_LABELS.needs, plan: null, rust: true, rows: needs });
  }
  const rest = views.filter((view) => view.lane !== "needs");

  if (groupBy === "status") {
    for (const lane of FILTER_LANES.slice(1)) {
      const rows = rest.filter((view) => view.lane === lane);
      if (rows.length > 0) {
        groups.push({ key: lane, label: STATUS_GROUP_LABELS[lane], plan: null, rust: false, rows });
      }
    }
    return groups;
  }

  const queued = rest.filter((view) => view.lane !== "paused" && view.lane !== "disabled" && view.lane !== "done");
  for (const plan of plans) {
    groups.push({
      key: `plan-${plan.id}`,
      label: plan.name,
      plan,
      rust: false,
      rows: queued.filter((view) => view.plan?.id === plan.id),
    });
  }
  const unrouted = queued.filter((view) => view.plan == null || !plans.some((plan) => plan.id === view.plan?.id));
  if (unrouted.length > 0) {
    groups.push({ key: "unrouted", label: "No plan can take these", plan: null, rust: false, rows: unrouted });
  }
  for (const lane of ["paused", "disabled", "done"] as const) {
    const rows = rest.filter((view) => view.lane === lane);
    if (rows.length > 0) {
      groups.push({ key: lane, label: LANE_LABELS[lane], plan: null, rust: false, rows });
    }
  }
  return groups;
}
