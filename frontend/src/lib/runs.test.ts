// Unit tests for the run helpers. Run with `npm test`.
import { describe, expect, it } from "vitest";
import type { Run } from "../api/client";
import {
  activeRunIdByPlan,
  activeRunIdByTask,
  formatRunDuration,
  hasActiveRun,
  isHttpLink,
  runDuration,
  startStep,
  usageRows,
} from "./runs";

const NOW = Date.parse("2026-11-30T12:00:00Z");

describe("formatRunDuration", () => {
  it("shows seconds below a minute", () => {
    expect(formatRunDuration(0)).toBe("0 s");
    expect(formatRunDuration(42_900)).toBe("42 s");
  });

  it("shows minutes and seconds below ten minutes", () => {
    expect(formatRunDuration(185_000)).toBe("3 min 5 s");
    expect(formatRunDuration(120_000)).toBe("2 min");
  });

  it("drops the seconds from ten minutes on", () => {
    expect(formatRunDuration(12 * 60_000 + 30_000)).toBe("12 min");
    expect(formatRunDuration(62 * 60_000)).toBe("1 h 2 min");
  });

  it("treats a negative duration as zero", () => {
    expect(formatRunDuration(-5_000)).toBe("0 s");
  });
});

describe("runDuration", () => {
  it("measures a finished run from start to end", () => {
    const run: Run = { status: "SUCCEEDED", startedAt: "2026-11-30T11:00:00Z", endedAt: "2026-11-30T11:03:05Z" };
    expect(runDuration(run, NOW)).toBe("3 min 5 s");
  });

  it("measures an active run up to now", () => {
    const run: Run = { status: "RUNNING", startedAt: "2026-11-30T11:59:30Z" };
    expect(runDuration(run, NOW)).toBe("30 s");
  });

  it("says when a queued run has not started, and nothing when the times are missing", () => {
    expect(runDuration({ status: "QUEUED" }, NOW)).toBe("not started");
    expect(runDuration({ status: "FAILED" }, NOW)).toBe("");
  });
});

describe("isHttpLink", () => {
  it("accepts only http and https addresses", () => {
    expect(isHttpLink("https://github.com/example/app/pull/7")).toBe(true);
    expect(isHttpLink("http://localhost:3000/x")).toBe(true);
    expect(isHttpLink("gleaner/my-task-3")).toBe(false);
    expect(isHttpLink("javascript:alert(1)")).toBe(false);
    expect(isHttpLink("see https://example.com")).toBe(false);
    expect(isHttpLink(null)).toBe(false);
  });
});

describe("active runs", () => {
  const runs: Run[] = [
    { id: 5, taskId: "a", planId: "claude-max", status: "RUNNING" },
    { id: 4, taskId: "b", planId: "chatgpt-plus", status: "SUCCEEDED" },
    { id: 3, taskId: "a", planId: "claude-max", status: "QUEUED" },
  ];

  it("finds the newest active run of each plan", () => {
    expect(activeRunIdByPlan(runs)).toEqual(new Map([["claude-max", 5]]));
  });

  it("finds the newest active run of each task", () => {
    expect(activeRunIdByTask(runs)).toEqual(new Map([["a", 5]]));
    expect(activeRunIdByTask(undefined).size).toBe(0);
  });

  it("knows whether anything is active", () => {
    expect(hasActiveRun(runs)).toBe(true);
    expect(hasActiveRun([{ id: 1, status: "CANCELLED" }])).toBe(false);
    expect(hasActiveRun(undefined)).toBe(false);
  });
});

describe("usageRows", () => {
  it("puts before and after side by side with the change", () => {
    const before = [
      { windowId: "claude-max.five_hour", usedPercent: 10 },
      { windowId: "claude-max.seven_day", usedPercent: 40 },
    ];
    const after = [
      { windowId: "claude-max.five_hour", usedPercent: 14.5 },
      { windowId: "claude-max.seven_day", usedPercent: 41 },
    ];
    expect(usageRows(before, after)).toEqual([
      { windowId: "claude-max.five_hour", before: 10, after: 14.5, change: 4.5 },
      { windowId: "claude-max.seven_day", before: 40, after: 41, change: 1 },
    ]);
  });

  it("leaves the after side empty while the run is active", () => {
    expect(usageRows([{ windowId: "w", usedPercent: 10 }], null)).toEqual([
      { windowId: "w", before: 10, after: null, change: null },
    ]);
    expect(usageRows(null, undefined)).toEqual([]);
  });
});

describe("startStep", () => {
  it("says who started the run", () => {
    expect(startStep("DISPATCHED")).toBe("picked by the dispatcher");
    expect(startStep("RUN_NOW")).toBe("started by hand");
    expect(startStep(undefined)).toBe("created");
  });
});
