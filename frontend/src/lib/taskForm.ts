// The "Add task" form as data: what the fields hold, and how they become the body of
// POST /api/tasks. Empty optional fields are left out so the backend applies its defaults.
// Tested in taskForm.test.ts.
import type { TaskRequest } from "../api/client";

/** Every field of the form as the browser holds it: text inputs are strings. */
export interface TaskFormValues {
  title: string;
  kind: "code" | "chat" | "asset";
  prompt: string;
  tier: "scheduled" | "backlog" | "evergreen";
  rank: string;
  repo: string;
  baseBranch: string;
  delivery: string;
  costPercent: string;
  maxMinutes: string;
  routeId: string;
  /** From <input type="date">: "2026-12-15" or empty. */
  deadline: string;
  /** "7d", "12h", ... or empty. */
  every: string;
  needsReview: boolean;
}

export const EMPTY_TASK_FORM: TaskFormValues = {
  title: "",
  kind: "code",
  prompt: "",
  tier: "backlog",
  rank: "",
  repo: "",
  baseBranch: "",
  delivery: "",
  costPercent: "",
  maxMinutes: "",
  routeId: "",
  deadline: "",
  every: "",
  needsReview: true,
};

/** How a code task can be delivered. Chat and asset tasks always go to the outbox as a file. */
export const CODE_DELIVERIES: readonly { value: string; label: string }[] = [
  { value: "branch", label: "Branch" },
  { value: "commit", label: "Commit" },
  { value: "pull_request", label: "Pull request" },
  { value: "cloud_agent", label: "Cloud agent" },
];

/** Either the request to send, or the first problem found in the form. */
export type TaskFormResult = { request: TaskRequest; error?: undefined } | { request?: undefined; error: string };

export function toTaskRequest(values: TaskFormValues): TaskFormResult {
  const title = values.title.trim();
  const prompt = values.prompt.trim();
  const repo = values.repo.trim();
  const every = values.every.trim();

  if (title === "") {
    return { error: "Give the task a title." };
  }
  if (prompt === "") {
    return { error: "Write the prompt: the instructions for the agent." };
  }
  if (values.kind === "code" && repo === "") {
    return { error: "A code task needs the repository it works in." };
  }
  if (every !== "" && !/^\d+[mhdw]$/.test(every)) {
    return { error: "Every must be a number and a unit (m, h, d or w), for example 12h or 7d." };
  }

  const request: TaskRequest = {
    title,
    kind: values.kind,
    prompt,
    tier: values.tier,
    needsReview: values.needsReview,
  };
  const rank = optionalNumber(values.rank);
  if (rank !== undefined) {
    request.rank = rank;
  }
  if (values.kind === "code") {
    request.workspace = { repo, baseBranch: optionalText(values.baseBranch) };
    request.delivery = optionalText(values.delivery);
  }
  const costPercent = optionalNumber(values.costPercent);
  const maxMinutes = optionalNumber(values.maxMinutes);
  if (costPercent !== undefined || maxMinutes !== undefined) {
    request.estimate = { costPercent, maxMinutes };
  }
  request.routeId = optionalText(values.routeId);
  if (values.deadline !== "") {
    // A bare date means 00:00 UTC that day, as in the YAML files.
    request.deadline = `${values.deadline}T00:00:00Z`;
  }
  if (values.tier === "evergreen" && every !== "") {
    request.every = every;
  }
  return { request };
}

function optionalText(value: string): string | undefined {
  const trimmed = value.trim();
  return trimmed === "" ? undefined : trimmed;
}

function optionalNumber(value: string): number | undefined {
  const trimmed = value.trim();
  if (trimmed === "") {
    return undefined;
  }
  const parsed = Number(trimmed);
  return Number.isNaN(parsed) ? undefined : parsed;
}
