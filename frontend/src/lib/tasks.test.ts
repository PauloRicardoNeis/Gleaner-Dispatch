// Unit tests for the backlog helpers. Run with `npm test`.
import { describe, expect, it } from "vitest";
import type { Task } from "../api/client";
import {
  actionLabel,
  actionsFor,
  codeLabel,
  countByStatus,
  formatEvery,
  isDeadlineNear,
  tasksOfTier,
  taskTitles,
} from "./tasks";

const NOW = Date.parse("2026-11-30T12:00:00Z");

function ids(tasks: Task[]): (string | undefined)[] {
  return tasks.map((task) => task.id);
}

describe("tasksOfTier", () => {
  it("keeps one tier and sorts by rank, then by creation time", () => {
    const tasks: Task[] = [
      { id: "c", tier: "BACKLOG", rank: 30, createdAt: "2026-11-01T00:00:00Z" },
      { id: "x", tier: "EVERGREEN", rank: 1 },
      { id: "b", tier: "BACKLOG", rank: 10, createdAt: "2026-11-02T00:00:00Z" },
      { id: "a", tier: "BACKLOG", rank: 10, createdAt: "2026-11-01T00:00:00Z" },
    ];
    expect(ids(tasksOfTier(tasks, "BACKLOG", NOW))).toEqual(["a", "b", "c"]);
  });

  it("puts scheduled tasks with a near deadline first, earliest deadline first", () => {
    const tasks: Task[] = [
      { id: "far", tier: "SCHEDULED", rank: 1, deadline: "2026-12-15T00:00:00Z" },
      { id: "tomorrow", tier: "SCHEDULED", rank: 50, deadline: "2026-12-01T12:00:00Z" },
      { id: "overdue", tier: "SCHEDULED", rank: 90, deadline: "2026-11-29T00:00:00Z" },
      { id: "none", tier: "SCHEDULED", rank: 5 },
    ];
    expect(ids(tasksOfTier(tasks, "SCHEDULED", NOW))).toEqual(["overdue", "tomorrow", "far", "none"]);
  });
});

describe("isDeadlineNear", () => {
  it("is true within 48 hours and only for scheduled tasks", () => {
    expect(isDeadlineNear({ tier: "SCHEDULED", deadline: "2026-12-02T11:00:00Z" }, NOW)).toBe(true);
    expect(isDeadlineNear({ tier: "SCHEDULED", deadline: "2026-12-02T13:00:00Z" }, NOW)).toBe(false);
    expect(isDeadlineNear({ tier: "BACKLOG", deadline: "2026-12-01T00:00:00Z" }, NOW)).toBe(false);
    expect(isDeadlineNear({ tier: "SCHEDULED" }, NOW)).toBe(false);
  });
});

describe("actionsFor", () => {
  it("offers the buttons the backend accepts for each status", () => {
    expect(actionsFor("NEEDS_REVIEW")).toEqual(["approve", "cancel"]);
    expect(actionsFor("READY")).toEqual(["pause", "cancel"]);
    expect(actionsFor("PAUSED")).toEqual(["resume", "cancel"]);
    expect(actionsFor("FAILED")).toEqual(["resume", "cancel"]);
  });

  it("offers nothing for running and finished tasks", () => {
    expect(actionsFor("RUNNING")).toEqual([]);
    expect(actionsFor("DONE")).toEqual([]);
    expect(actionsFor("CANCELLED")).toEqual([]);
  });

  it("calls resume a retry for a failed task", () => {
    expect(actionLabel("resume", "FAILED")).toBe("Retry");
    expect(actionLabel("resume", "PAUSED")).toBe("Resume");
  });
});

describe("countByStatus", () => {
  it("counts the tasks of each status", () => {
    const counts = countByStatus([{ status: "READY" }, { status: "READY" }, { status: "DONE" }, {}]);
    expect(counts.get("READY")).toBe(2);
    expect(counts.get("DONE")).toBe(1);
    expect(counts.get("PAUSED")).toBeUndefined();
  });
});

describe("labels", () => {
  it("writes codes in lower case with spaces", () => {
    expect(codeLabel("PULL_REQUEST")).toBe("pull request");
    expect(codeLabel(undefined)).toBe("");
  });

  it("turns an ISO duration into words", () => {
    expect(formatEvery("PT168H")).toBe("every 7 d");
    expect(formatEvery("PT12H")).toBe("every 12 h");
    expect(formatEvery("PT1H30M")).toBe("every 1 h 30 min");
    expect(formatEvery("P2D")).toBe("every 2 d");
    expect(formatEvery("soon")).toBe("every soon");
  });
});

describe("taskTitles", () => {
  it("maps ids to titles and skips tasks without one", () => {
    const tasks: Task[] = [{ id: "a", title: "First" }, { id: "b" }];
    expect(taskTitles(tasks)).toEqual(new Map([["a", "First"]]));
    expect(taskTitles(undefined).size).toBe(0);
  });
});
