import { describe, expect, it } from "vitest";
import { backlogGroups, matches, NO_FILTERS } from "./backlog";
import type { PlanView, TaskLane, TaskView } from "./model";

const plan = (id: string): PlanView => ({ id, name: id.toUpperCase(), ripe: 10, state: "ripe" }) as PlanView;
const A = plan("a");
const B = plan("b");
const view = (id: string, lane: TaskLane, onPlan: PlanView | null, kind = "CODE"): TaskView =>
  ({ id, title: `Task ${id}`, lane, plan: onPlan, task: { id, kind } }) as TaskView;

const views = [
  view("1", "needs", A),
  view("2", "running", B),
  view("3", "ready", A),
  view("4", "waiting", B),
  view("5", "recurring", A, "CHAT"),
  view("6", "paused", A),
  view("7", "done", A),
  view("8", "disabled", A),
];

describe("backlogGroups", () => {
  it("pins Needs you, then one group per plan, then paused", () => {
    const groups = backlogGroups(views.filter((v) => matches(v, NO_FILTERS)), [A, B], "plan");
    expect(groups.map((group) => group.key)).toEqual(["needs", "plan-a", "plan-b", "paused", "disabled"]);
    expect(groups[1]!.rows.map((row) => row.id)).toEqual(["3", "5"]);
  });

  it("groups by status with Needs you first", () => {
    const groups = backlogGroups(views.filter((v) => matches(v, NO_FILTERS)), [A, B], "status");
    expect(groups.map((group) => group.key)).toEqual(["needs", "running", "ready", "waiting", "recurring", "paused", "disabled"]);
  });
});

describe("matches", () => {
  it("hides finished tasks unless asked for", () => {
    expect(matches(views[6]!, NO_FILTERS)).toBe(false);
    expect(matches(views[6]!, { ...NO_FILTERS, lane: "done" })).toBe(true);
  });

  it("filters by kind, plan and text", () => {
    expect(views.filter((v) => matches(v, { ...NO_FILTERS, kind: "chat" })).map((v) => v.id)).toEqual(["5"]);
    expect(views.filter((v) => matches(v, { ...NO_FILTERS, plan: "b" })).map((v) => v.id)).toEqual(["2", "4"]);
    expect(views.filter((v) => matches(v, { ...NO_FILTERS, text: "task 3" })).map((v) => v.id)).toEqual(["3"]);
  });
});
