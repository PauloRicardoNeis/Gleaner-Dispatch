// The task form as data: what the fields hold, how a new task becomes the body of
// POST /api/tasks (empty optional fields are left out so the backend applies its defaults),
// and how an edit becomes the body of PATCH /api/tasks/{id} (only the fields that changed;
// an emptied field is sent as null, which takes it back to its default).
// Tested in taskForm.test.ts.
import type { Task, TaskEdit, TaskRequest } from "../api/client";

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
  /** False: the task is listed but never dispatched. */
  enabled: boolean;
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
  enabled: true,
};

/** How a code task can be delivered. Chat and asset tasks always go to the outbox as a file. */
export const CODE_DELIVERIES: readonly { value: string; label: string }[] = [
  { value: "branch", label: "Branch" },
  { value: "commit", label: "Commit" },
  { value: "pull_request", label: "Pull request" },
  { value: "cloud_agent", label: "Cloud agent" },
];

/**
 * The form after the kind is changed. A delivery that does not fit the new kind is replaced:
 * a code task gets "branch" (what the backend picks when none is given), a chat or asset
 * task gets none, so the backend uses "file". So the form never holds a delivery the backend
 * refuses, and the delivery control always shows a choice.
 */
export function withKind(values: TaskFormValues, kind: TaskFormValues["kind"]): TaskFormValues {
  return { ...values, kind, delivery: kind === "code" ? (codeDeliveryOf(values.delivery) ?? "branch") : "" };
}

/** The delivery if it is one a code task can have, else undefined (the backend's default). */
export function codeDeliveryOf(delivery: string): string | undefined {
  const text = optionalText(delivery);
  return CODE_DELIVERIES.some((choice) => choice.value === text) ? text : undefined;
}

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
  if (values.rank.trim() !== "" && !/^-?\d+$/.test(values.rank.trim())) {
    return { error: "Give the rank as a number." };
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
  if (!values.enabled) {
    request.enabled = false;
  }
  const rank = optionalNumber(values.rank);
  if (rank !== undefined) {
    request.rank = rank;
  }
  if (values.kind === "code") {
    request.workspace = { repo, baseBranch: optionalText(values.baseBranch) };
    request.delivery = codeDeliveryOf(values.delivery);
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

/** The form filled in with what a task is now, for editing it. */
export function taskToFormValues(task: Task): TaskFormValues {
  return {
    title: task.title ?? "",
    kind: (task.kind ?? "CODE").toLowerCase() as TaskFormValues["kind"],
    prompt: task.prompt ?? "",
    tier: (task.tier ?? "BACKLOG").toLowerCase() as TaskFormValues["tier"],
    rank: task.rank != null ? String(task.rank) : "",
    repo: task.workspace?.repo ?? "",
    baseBranch: task.workspace?.baseBranch ?? "",
    delivery: (task.delivery ?? "").toLowerCase(),
    costPercent: task.estimate?.costPercent != null ? String(task.estimate.costPercent) : "",
    maxMinutes: task.estimate?.maxMinutes != null ? String(task.estimate.maxMinutes) : "",
    routeId: task.routeId ?? "",
    deadline: task.deadline != null ? task.deadline.slice(0, 10) : "",
    every: task.every != null ? everyText(task.every) : "",
    needsReview: task.needsReview === true,
    enabled: task.enabled !== false,
  };
}

/** Either the changes to send (possibly none), or the first problem found in the form. */
export type TaskEditResult = { changes: TaskEdit; error?: undefined } | { changes?: undefined; error: string };

/**
 * What an edit changes: the form is checked like a new task, then compared field by field
 * with the task as it is, and only the fields that differ are sent. So a rank change sends
 * only the rank (the backend then keeps the comments of a hand-written file), and a deadline
 * with a time of day stays as it is unless its date is changed.
 */
export function toTaskChanges(values: TaskFormValues, task: Task): TaskEditResult {
  const checked = toTaskRequest(values);
  if (checked.error != null) {
    return { error: checked.error };
  }
  const wanted = editableFields(values);
  const current = editableFields(taskToFormValues(task));
  const changes: Record<string, unknown> = {};
  for (const key of Object.keys(wanted) as (keyof EditableFields)[]) {
    if (JSON.stringify(wanted[key]) !== JSON.stringify(current[key])) {
      changes[key] = wanted[key];
    }
  }
  return { changes: changes as TaskEdit };
}

/** Every field the form can change, as the API reads it; an empty field is null (the default). The form has no spawn settings. */
type EditableFields = Record<Exclude<keyof TaskEdit, "spawn">, unknown>;

function editableFields(values: TaskFormValues): EditableFields {
  const code = values.kind === "code";
  return {
    title: values.title.trim(),
    kind: values.kind,
    prompt: values.prompt.trim(),
    tier: values.tier,
    rank: optionalNumber(values.rank) ?? null,
    workspace: code ? { repo: values.repo.trim(), baseBranch: optionalText(values.baseBranch) ?? null } : null,
    delivery: code ? (codeDeliveryOf(values.delivery) ?? null) : null,
    estimate: { costPercent: optionalNumber(values.costPercent) ?? null, maxMinutes: optionalNumber(values.maxMinutes) ?? null },
    routeId: optionalText(values.routeId) ?? null,
    // A bare date means 00:00 UTC that day, as in the YAML files.
    deadline: values.deadline !== "" ? `${values.deadline}T00:00:00Z` : null,
    every: values.tier === "evergreen" ? (optionalText(values.every) ?? null) : null,
    needsReview: values.needsReview,
    enabled: values.enabled,
  };
}

/** The backend sends `every` as an ISO-8601 duration; the form and the YAML write "7d", "12h", "90m". */
export function everyText(isoDuration: string): string {
  const match = /^P(?:(\d+)D)?(?:T(?:(\d+)H)?(?:(\d+)M)?)?$/.exec(isoDuration);
  if (match === null) {
    return "";
  }
  const minutes = (Number(match[1] ?? 0) * 24 + Number(match[2] ?? 0)) * 60 + Number(match[3] ?? 0);
  if (minutes === 0) {
    return "";
  }
  if (minutes % (24 * 60) === 0) {
    return `${minutes / (24 * 60)}d`;
  }
  return minutes % 60 === 0 ? `${minutes / 60}h` : `${minutes}m`;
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
