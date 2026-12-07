// Unit tests for turning the task form into the POST /api/tasks body (a new task) and the
// PATCH /api/tasks/{id} body (an edit). Run with `npm test`.
import { describe, expect, it } from "vitest";
import type { Task } from "../api/client";
import { EMPTY_TASK_FORM, everyText, taskToFormValues, toTaskChanges, toTaskRequest, withKind } from "./taskForm";
import type { TaskFormValues } from "./taskForm";

const CODE_TASK: TaskFormValues = {
  ...EMPTY_TASK_FORM,
  title: "  Investigate the flaky login test ",
  prompt: "Find out why LoginTest fails one run in ten.",
  repo: "~/code/my-app",
};

describe("toTaskRequest", () => {
  it("sends only what was filled in, so the backend applies its defaults", () => {
    expect(toTaskRequest(CODE_TASK).request).toEqual({
      title: "Investigate the flaky login test",
      kind: "code",
      prompt: "Find out why LoginTest fails one run in ten.",
      tier: "backlog",
      needsReview: true,
      workspace: { repo: "~/code/my-app", baseBranch: undefined },
      delivery: undefined,
      routeId: undefined,
    });
  });

  it("converts numbers, the deadline and the optional fields", () => {
    const result = toTaskRequest({
      ...CODE_TASK,
      tier: "scheduled",
      rank: "30",
      baseBranch: "develop",
      delivery: "pull_request",
      costPercent: "4.5",
      maxMinutes: "40",
      routeId: "code-default",
      deadline: "2026-12-15",
      needsReview: false,
    });
    expect(result.request).toMatchObject({
      tier: "scheduled",
      rank: 30,
      workspace: { repo: "~/code/my-app", baseBranch: "develop" },
      delivery: "pull_request",
      estimate: { costPercent: 4.5, maxMinutes: 40 },
      routeId: "code-default",
      deadline: "2026-12-15T00:00:00Z",
      needsReview: false,
    });
  });

  it("leaves out the workspace and delivery for chat tasks", () => {
    const result = toTaskRequest({ ...CODE_TASK, kind: "chat", delivery: "branch" });
    expect(result.request?.workspace).toBeUndefined();
    expect(result.request?.delivery).toBeUndefined();
  });

  it("sends every only for evergreen tasks", () => {
    expect(toTaskRequest({ ...CODE_TASK, tier: "evergreen", every: "7d" }).request?.every).toBe("7d");
    expect(toTaskRequest({ ...CODE_TASK, tier: "backlog", every: "7d" }).request?.every).toBeUndefined();
  });

  it("sends enabled only when the task is switched off", () => {
    expect(toTaskRequest(CODE_TASK).request?.enabled).toBeUndefined();
    expect(toTaskRequest({ ...CODE_TASK, enabled: false }).request?.enabled).toBe(false);
  });

  it("reports the first problem instead of a request", () => {
    expect(toTaskRequest({ ...CODE_TASK, title: " " }).error).toBe("Give the task a title.");
    expect(toTaskRequest({ ...CODE_TASK, prompt: "" }).error).toContain("prompt");
    expect(toTaskRequest({ ...CODE_TASK, repo: "" }).error).toContain("repository");
    expect(toTaskRequest({ ...CODE_TASK, tier: "evergreen", every: "weekly" }).error).toContain("Every must be");
  });

  it("refuses a rank that is not a whole number instead of dropping it", () => {
    expect(toTaskRequest({ ...CODE_TASK, rank: "1o" }).error).toBe("Give the rank as a number.");
    expect(toTaskRequest({ ...CODE_TASK, rank: "2.5" }).error).toBe("Give the rank as a number.");
    expect(toTaskRequest({ ...CODE_TASK, rank: " 7 " }).request?.rank).toBe(7);
  });
});

describe("withKind", () => {
  it("gives a task that becomes a code task a delivery the control can show", () => {
    const chat: TaskFormValues = { ...CODE_TASK, kind: "chat", delivery: "file" };
    expect(withKind(chat, "code").delivery).toBe("branch");
    expect(withKind({ ...chat, delivery: "" }, "code").delivery).toBe("branch");
    expect(withKind({ ...CODE_TASK, delivery: "commit" }, "code").delivery).toBe("commit");
  });

  it("clears a code delivery when the task stops being a code task", () => {
    expect(withKind({ ...CODE_TASK, delivery: "pull_request" }, "asset")).toMatchObject({ kind: "asset", delivery: "" });
  });
});

/** A code task as GET /api/tasks/{id} sends it: every default spelled out. */
const STORED: Task = {
  id: "fix-login",
  title: "Fix the login test",
  tier: "SCHEDULED",
  rank: 30,
  kind: "CODE",
  prompt: "Find out why LoginTest fails.\n",
  workspace: { repo: "~/code/my-app", baseBranch: "main" },
  delivery: "PULL_REQUEST",
  estimate: { costPercent: 4, maxMinutes: 30 },
  routeId: "code-default",
  needsReview: false,
  enabled: true,
  deadline: "2026-12-15T18:00:00Z",
  status: "READY",
  file: "fix-login.yaml",
};

describe("taskToFormValues", () => {
  it("fills the form with what the task is now", () => {
    expect(taskToFormValues(STORED)).toEqual({
      title: "Fix the login test",
      kind: "code",
      prompt: "Find out why LoginTest fails.\n",
      tier: "scheduled",
      rank: "30",
      repo: "~/code/my-app",
      baseBranch: "main",
      delivery: "pull_request",
      costPercent: "4",
      maxMinutes: "30",
      routeId: "code-default",
      deadline: "2026-12-15",
      every: "",
      needsReview: false,
      enabled: true,
    });
  });

  it("writes every the way the YAML files do", () => {
    expect(taskToFormValues({ ...STORED, tier: "EVERGREEN", every: "PT168H" }).every).toBe("7d");
    expect(everyText("PT12H")).toBe("12h");
    expect(everyText("PT1H30M")).toBe("90m");
    expect(everyText("P2D")).toBe("2d");
    expect(everyText("nonsense")).toBe("");
  });
});

describe("toTaskChanges", () => {
  const form = taskToFormValues(STORED);

  it("sends nothing when nothing changed", () => {
    expect(toTaskChanges(form, STORED).changes).toEqual({});
  });

  it("sends only the fields that changed, so a rank change is just the rank", () => {
    expect(toTaskChanges({ ...form, rank: "5" }, STORED).changes).toEqual({ rank: 5 });
    expect(toTaskChanges({ ...form, title: " New title ", enabled: false }, STORED).changes).toEqual({ title: "New title", enabled: false });
  });

  it("keeps a deadline's time of day unless its date changes", () => {
    expect(toTaskChanges({ ...form, title: "Other" }, STORED).changes?.deadline).toBeUndefined();
    expect(toTaskChanges({ ...form, deadline: "2026-12-20" }, STORED).changes).toEqual({ deadline: "2026-12-20T00:00:00Z" });
  });

  it("sends null for an emptied field, which takes it back to its default", () => {
    expect(toTaskChanges({ ...form, deadline: "", routeId: "", rank: "" }, STORED).changes).toEqual({
      deadline: null,
      routeId: null,
      rank: null,
    });
    expect(toTaskChanges({ ...form, costPercent: "" }, STORED).changes).toEqual({ estimate: { costPercent: null, maxMinutes: 30 } });
    expect(toTaskChanges({ ...form, baseBranch: "develop" }, STORED).changes).toEqual({
      workspace: { repo: "~/code/my-app", baseBranch: "develop" },
    });
  });

  it("drops the workspace and delivery of a task that stops being a code task", () => {
    expect(toTaskChanges({ ...form, kind: "chat" }, STORED).changes).toEqual({ kind: "chat", workspace: null, delivery: null });
    expect(toTaskChanges(withKind(form, "asset"), STORED).changes).toEqual({ kind: "asset", workspace: null, delivery: null });
  });

  it("sends a code delivery for a chat task that becomes a code task", () => {
    const chat: Task = { ...STORED, kind: "CHAT", workspace: undefined, delivery: "FILE" };
    const form = withKind({ ...taskToFormValues(chat), repo: "~/code/my-app" }, "code");
    expect(toTaskChanges(form, chat).changes).toEqual({
      kind: "code",
      workspace: { repo: "~/code/my-app", baseBranch: null },
      delivery: "branch",
    });
    // Even a form that still holds "file" never sends it for a code task: the backend picks its default.
    expect(toTaskChanges({ ...form, delivery: "file" }, chat).changes).toEqual({
      kind: "code",
      workspace: { repo: "~/code/my-app", baseBranch: null },
    });
  });

  it("refuses a rank that is not a number instead of resetting it", () => {
    expect(toTaskChanges({ ...form, rank: "1o" }, STORED).error).toBe("Give the rank as a number.");
  });

  it("drops every when a template stops being evergreen", () => {
    const template: Task = { ...STORED, tier: "EVERGREEN", every: "PT24H", deadline: undefined };
    expect(toTaskChanges({ ...taskToFormValues(template), tier: "backlog" }, template).changes).toEqual({ tier: "backlog", every: null });
  });

  it("checks the form like a new task", () => {
    expect(toTaskChanges({ ...form, title: "" }, STORED).error).toBe("Give the task a title.");
    expect(toTaskChanges({ ...form, repo: " " }, STORED).error).toContain("repository");
  });
});
