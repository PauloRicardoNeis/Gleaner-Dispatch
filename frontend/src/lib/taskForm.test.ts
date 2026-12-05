// Unit tests for turning the "Add task" form into the POST /api/tasks body. Run with `npm test`.
import { describe, expect, it } from "vitest";
import { EMPTY_TASK_FORM, toTaskRequest } from "./taskForm";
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

  it("reports the first problem instead of a request", () => {
    expect(toTaskRequest({ ...CODE_TASK, title: " " }).error).toBe("Give the task a title.");
    expect(toTaskRequest({ ...CODE_TASK, prompt: "" }).error).toContain("prompt");
    expect(toTaskRequest({ ...CODE_TASK, repo: "" }).error).toContain("repository");
    expect(toTaskRequest({ ...CODE_TASK, tier: "evergreen", every: "weekly" }).error).toContain("Every must be");
  });
});
