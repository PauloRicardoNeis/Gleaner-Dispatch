// Unit tests for the dispatch helpers. Run with `npm test`.
import { describe, expect, it } from "vitest";
import type { DispatchDecision } from "../api/client";
import { budgetSentence, decisionSentence, groupByTick, modeLabel, whyNow } from "./dispatch";

describe("decisionSentence", () => {
  it("describes a task that would run in dry-run mode", () => {
    const decision: DispatchDecision = {
      decision: "WOULD_RUN",
      taskTitle: "Write tests for billing",
      executorId: "claude-code-local",
      estimatePercent: 6,
      spendableBefore: 9,
    };
    expect(decisionSentence(decision)).toBe(
      "Would run 'Write tests for billing' on claude-code-local, estimate 6%, spendable 9%",
    );
  });

  it("describes a task that was started in live mode", () => {
    const decision: DispatchDecision = {
      decision: "LAUNCHED",
      taskTitle: "Tidy the README",
      executorId: "codex-local",
      estimatePercent: 3,
      spendableBefore: 12.34,
    };
    expect(decisionSentence(decision)).toBe("Started 'Tidy the README' on codex-local, estimate 3%, spendable 12.3%");
  });

  it("describes a skipped task with its reason", () => {
    const decision: DispatchDecision = {
      decision: "SKIPPED",
      taskTitle: "Big refactor",
      reason: "claude-code-local: plan claude-max has 3% spendable, the task needs 12%",
    };
    expect(decisionSentence(decision)).toBe(
      "Skipped 'Big refactor': claude-code-local: plan claude-max has 3% spendable, the task needs 12%",
    );
  });

  it("describes an idle pass", () => {
    expect(decisionSentence({ decision: "IDLE", reason: "everything is paused" })).toBe(
      "Nothing to do: everything is paused",
    );
    expect(decisionSentence({ decision: "IDLE" })).toBe("Nothing to do");
  });

  it("copes with missing fields", () => {
    expect(decisionSentence({ decision: "WOULD_RUN", taskId: "t-1" })).toBe("Would run 't-1' on an executor");
    expect(decisionSentence({ decision: "SKIPPED" })).toBe("Skipped 'a task'");
    expect(decisionSentence({ taskTitle: "X", reason: "something new" })).toBe("'X': something new");
  });
});

describe("budgetSentence", () => {
  it("names the window the budget is measured in", () => {
    const plan = {
      budgetPercent: 9,
      budgetReason: "spendable amount of window claude-max.seven_day",
      windows: [
        { kind: "five_hour", longest: false },
        { kind: "seven_day", longest: true },
      ],
    };
    expect(budgetSentence(plan)).toBe("Tasks may use up to 9% of the 7-day window now.");
  });

  it("says what blocks a plan without budget", () => {
    expect(budgetSentence({ budgetPercent: 0, budgetReason: "window claude-max.five_hour: no forecast yet" })).toBe(
      "Nothing to hand out now: window claude-max.five_hour: no forecast yet.",
    );
    expect(budgetSentence({})).toBe("Nothing to hand out now.");
  });
});

describe("groupByTick", () => {
  it("groups newest tick first and orders each tick's decisions by id", () => {
    const decisions: DispatchDecision[] = [
      { id: 5, tick: 2, at: "2026-11-30T12:15:00Z", mode: "DRY_RUN" },
      { id: 4, tick: 2, at: "2026-11-30T12:15:00Z", mode: "DRY_RUN" },
      { id: 3, tick: 1, at: "2026-11-30T12:00:00Z", mode: "DRY_RUN" },
    ];
    const groups = groupByTick(decisions);
    expect(groups.map((group) => group.tick)).toEqual([2, 1]);
    expect(groups[0]?.decisions.map((decision) => decision.id)).toEqual([4, 5]);
    expect(groups[0]?.at).toBe("2026-11-30T12:15:00Z");
  });
});

describe("modeLabel", () => {
  it("names the two modes", () => {
    expect(modeLabel("DRY_RUN")).toBe("Dry run");
    expect(modeLabel("LIVE")).toBe("Live");
    expect(modeLabel(undefined)).toBe("Unknown mode");
  });
});

describe("whyNow", () => {
  const decision: DispatchDecision = { id: 7, decision: "LAUNCHED", runId: 3, reason: "first executor in route 'code-default'" };

  it("gives the reason of the decision that started the run", () => {
    expect(whyNow("DISPATCHED", decision)).toBe("first executor in route 'code-default'");
    expect(whyNow("DISPATCHED", { ...decision, reason: " " })).toBe("ripe quota was open and it was next in line");
  });

  it("says plainly that a run was started by hand", () => {
    expect(whyNow("RUN_NOW", null)).toBe("started by hand with Run now");
  });

  it("does not guess when no decision names the run", () => {
    expect(whyNow("DISPATCHED", null)).toContain("older than the decision log keeps");
    expect(whyNow(undefined, undefined)).toContain("not recorded");
  });
});
