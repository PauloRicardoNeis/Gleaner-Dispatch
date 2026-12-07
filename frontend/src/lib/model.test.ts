// Unit tests for the shared view model: plan states and task lanes. Run with `npm test`.
import { describe, expect, it } from "vitest";
import type { DispatchStatus, PlanStatus, Route, Task } from "../api/client";
import { planView, runResult, taskViews, type PlanView } from "./model";

const NOW = Date.parse("2026-12-07T06:00:00Z");
const FRESH = "2026-12-07T05:55:00Z";
const RESET = "2026-12-10T12:00:00Z";

function plan(id: string, spendable: number, extra: Partial<NonNullable<PlanStatus["windows"]>[number]["forecast"]> = {}): PlanStatus {
  return {
    plan: { id, name: `${id} (note)` },
    windows: [
      {
        windowId: `${id}.seven_day`,
        kind: "seven_day",
        latest: { takenAt: FRESH, usedPercent: 40, resetsAt: RESET },
        forecast: { computedAt: FRESH, resetsAt: RESET, status: "OK", spendablePercent: spendable, ...extra },
      },
    ],
  };
}

describe("planView", () => {
  it("is ripe when the dispatcher may spend something", () => {
    const view = planView(plan("a", 12), undefined, NOW);
    expect(view.state).toBe("ripe");
    expect(view.ripe).toBe(12);
    expect(view.name).toBe("a");
    expect(view.line).toMatch(/^ripe · lost at the reset in 3 d/);
  });

  it("follows the dispatcher's budget over the forecast", () => {
    const dispatch: DispatchStatus = { plans: [{ planId: "a", budgetPercent: 0, budgetReason: "the 5-hour window is full" }] };
    const view = planView(plan("a", 12), dispatch, NOW);
    expect(view.state).toBe("held");
    expect(view.why).toBe("the 5-hour window is full");
  });

  it("is learning in cold start and stale with an old reading", () => {
    expect(planView(plan("a", 0, { status: "COLD_START", basisHours: 2.1 }), undefined, NOW).line).toBe("learning · 2.1 h of history");
    const old = plan("b", 10);
    old.windows![0]!.latest!.takenAt = "2026-12-07T04:00:00Z";
    expect(planView(old, undefined, NOW).state).toBe("stale");
  });
});

describe("taskViews", () => {
  const plans: PlanView[] = [planView(plan("a", 10), undefined, NOW), planView(plan("b", 0), undefined, NOW)];
  const routes: Route[] = [
    { id: "code-default", executors: [{ id: "x", planId: "a" }, { id: "y", planId: "b" }] },
    { id: "b-only", executors: [{ id: "y", planId: "b" }] },
  ];
  const task = (id: string, extra: Partial<Task>): Task => ({ id, title: id, kind: "CODE", tier: "BACKLOG", status: "READY", rank: 100, ...extra });

  it("lines tasks up on the first plan with room, and makes the rest wait", () => {
    const views = taskViews(
      [
        task("first", { rank: 1, estimate: { costPercent: 6 } }),
        task("second", { rank: 2, estimate: { costPercent: 6 } }),
        task("review", { status: "NEEDS_REVIEW" }),
        task("other", { rank: 3, routeId: "b-only", estimate: { costPercent: 1 } }),
      ],
      { plans, routes, runs: [], estimates: [], nowMs: NOW },
    );
    const byId = new Map(views.map((view) => [view.id, view]));
    expect(views[0]!.id).toBe("review");
    expect(byId.get("first")!.lane).toBe("ready");
    expect(byId.get("first")!.plan?.id).toBe("a");
    expect(byId.get("second")!.lane).toBe("waiting");
    expect(byId.get("other")!.lane).toBe("waiting");
    expect(byId.get("other")!.plan?.id).toBe("b");
  });

  it("puts a switched-off task in its own lane, out of the dispatch order", () => {
    const views = taskViews(
      [task("off", { rank: 1, enabled: false, estimate: { costPercent: 6 } }), task("on", { rank: 2, estimate: { costPercent: 6 } })],
      { plans, routes, runs: [], estimates: [], nowMs: NOW },
    );
    const byId = new Map(views.map((view) => [view.id, view]));
    expect(byId.get("off")!.lane).toBe("disabled");
    expect(byId.get("off")!.order).toBeNull();
    expect(byId.get("off")!.rowStatus).toBe("switched off");
    // It takes no quota, so the next task is first in line and gets the ripe room.
    expect(byId.get("on")!.lane).toBe("ready");
    expect(byId.get("on")!.order).toBe(1);
    expect(views.map((view) => view.id)).toEqual(["on", "off"]);
  });

  it("puts a task with an active run in the running lane", () => {
    const views = taskViews([task("t", { status: "RUNNING" })], {
      plans,
      routes,
      runs: [{ id: 4, taskId: "t", planId: "b", status: "RUNNING" }],
      estimates: [],
      nowMs: NOW,
    });
    expect(views[0]!.lane).toBe("running");
    expect(views[0]!.rowStatus).toBe("run #4");
    expect(views[0]!.plan?.id).toBe("b");
  });
});

describe("runResult", () => {
  it("names the outcome of a run", () => {
    expect(runResult({ status: "RUNNING" })).toBe("running");
    expect(runResult({ status: "SUCCEEDED" })).toBe("finished");
    expect(runResult({ status: "TIMED_OUT" })).toBe("failed");
    expect(runResult({ status: "CANCELLED" })).toBe("stopped");
  });
});
