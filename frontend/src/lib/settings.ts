// Pure helpers of the Settings page: what each edit form sends (only what changed, after a check
// that it can be saved), and the usage sources grouped by collector. Tested in settings.test.ts.
import type { Executor, ExecutorChanges, Plan, PlanChanges, Route, RouteChanges, SourceStatus } from "../api/client";

/** What Mantine's NumberInput holds: a number, or the text while the field is empty or half typed. */
type NumberField = number | string;

/** An edit that can be sent, or the reason it cannot. */
export type EditResult<T> = { changes: T; error?: undefined } | { changes?: undefined; error: string };

/** True when an edit would change nothing, so the form can just close. */
export function isEmptyEdit(changes: object): boolean {
  return Object.keys(changes).length === 0;
}

// ---------------------------------------------------------------- plans

export interface PlanFormValues {
  name: string;
  monthlyCost: NumberField;
  currency: string;
  percentile: NumberField;
  startReserve: NumberField;
  floor: NumberField;
  protectedHours: NumberField;
}

export function planFormValues(plan: Plan): PlanFormValues {
  return {
    name: plan.name ?? "",
    monthlyCost: plan.monthlyCost ?? "",
    currency: plan.currency ?? "",
    percentile: plan.caution?.percentile ?? 10,
    startReserve: plan.caution?.startReserve ?? 0,
    floor: plan.caution?.floor ?? 0,
    protectedHours: plan.caution?.protectedHours ?? 0,
  };
}

/** A number field's value when it holds a number in the range, otherwise null. */
function numberIn(value: NumberField, min: number, max: number): number | null {
  return typeof value === "number" && Number.isFinite(value) && value >= min && value <= max ? value : null;
}

/**
 * The body of PATCH /api/plans/{id}: the settings that differ from the plan as it is. A cost or a
 * currency the plan has cannot be emptied here (the file keeps the key); one it never had may stay empty.
 */
export function toPlanChanges(values: PlanFormValues, plan: Plan): EditResult<PlanChanges> {
  const changes: PlanChanges = {};

  const name = values.name.trim();
  if (name === "") {
    return { error: "The name must not be blank." };
  }
  if (name !== (plan.name ?? "")) {
    changes.name = name;
  }

  if (values.monthlyCost === "") {
    if (plan.monthlyCost != null) {
      return { error: "Type a cost per month. To take the cost away, edit plans.yaml." };
    }
  } else {
    const cost = numberIn(values.monthlyCost, 0, Number.MAX_VALUE);
    if (cost == null) {
      return { error: "The cost per month must be a number, 0 or more." };
    }
    if (cost !== plan.monthlyCost) {
      changes.monthlyCost = cost;
    }
  }

  const currency = values.currency.trim();
  if (currency === "" && (plan.currency ?? "") !== "") {
    return { error: "The currency must not be blank." };
  }
  if (currency !== (plan.currency ?? "")) {
    changes.currency = currency;
  }

  const percent: [keyof NonNullable<PlanChanges["caution"]>, NumberField, string][] = [
    ["percentile", values.percentile, "The percentile to trust"],
    ["startReserve", values.startReserve, "The reserve at the start"],
    ["floor", values.floor, "The floor at the reset"],
  ];
  const caution: NonNullable<PlanChanges["caution"]> = {};
  for (const [key, value, label] of percent) {
    const number = numberIn(value, 0, 100);
    if (number == null) {
      return { error: `${label} must be a number from 0 to 100.` };
    }
    if (number !== plan.caution?.[key]) {
      caution[key] = number;
    }
  }
  const hours = numberIn(values.protectedHours, 0, Number.MAX_VALUE);
  if (hours == null) {
    return { error: "The protected hours must be a number, 0 or more." };
  }
  if (hours !== plan.caution?.protectedHours) {
    caution.protectedHours = hours;
  }
  if (!isEmptyEdit(caution)) {
    changes.caution = caution;
  }
  return { changes };
}

// ---------------------------------------------------------------- routes

export interface RouteFormValues {
  name: string;
  /** The executors the route tries, best first. */
  executorIds: string[];
}

export function routeFormValues(route: Route): RouteFormValues {
  return {
    name: route.name ?? "",
    executorIds: (route.executors ?? []).map((executor) => executor.id ?? ""),
  };
}

/** The list with the entry at `index` moved one place up (-1) or down (+1); unchanged at either end. */
export function moved<T>(list: readonly T[], index: number, by: -1 | 1): T[] {
  const target = index + by;
  const copy = [...list];
  if (index < 0 || index >= copy.length || target < 0 || target >= copy.length) {
    return copy;
  }
  [copy[index], copy[target]] = [copy[target]!, copy[index]!];
  return copy;
}

/** The body of PATCH /api/routes/{id}: the name and the executor order, each only when it changed. */
export function toRouteChanges(values: RouteFormValues, route: Route): EditResult<RouteChanges> {
  const before = routeFormValues(route);
  const changes: RouteChanges = {};
  const name = values.name.trim();
  if (name === "") {
    return { error: "The name must not be blank." };
  }
  if (name !== before.name) {
    changes.name = name;
  }
  if (values.executorIds.length === 0) {
    return { error: "A route needs at least one executor." };
  }
  if (values.executorIds.join("\n") !== before.executorIds.join("\n")) {
    changes.executorIds = values.executorIds;
  }
  return { changes };
}

// ---------------------------------------------------------------- executors

/** The task kinds an executor may do, as routes.yaml writes them, with the dashboard's words for them. */
export const SKILLS: readonly { value: string; label: string }[] = [
  { value: "code", label: "Code" },
  { value: "chat", label: "Chat" },
  { value: "asset", label: "Files" },
];

/** "Code · Chat" for [code, chat]; "Anything" for an executor that lists no skills. */
export function skillsText(skills: readonly string[] | undefined): string {
  if (skills == null || skills.length === 0) {
    return "Anything";
  }
  return skills.map((skill) => SKILLS.find((known) => known.value === skill)?.label ?? skill).join(" · ");
}

export interface ExecutorFormValues {
  planId: string;
  skills: string[];
  /** Empty for the tool's own default. */
  model: string;
}

export function executorFormValues(executor: Executor): ExecutorFormValues {
  return { planId: executor.planId ?? "", skills: [...(executor.skills ?? [])], model: executor.model ?? "" };
}

/**
 * The body of PATCH /api/executors/{id}. Skills are sent in the order of SKILLS, so ticking the
 * boxes in another order is no change. An emptied model is sent as "", which the backend reads
 * as "back to the tool's default".
 */
export function toExecutorChanges(values: ExecutorFormValues, executor: Executor): EditResult<ExecutorChanges> {
  const before = executorFormValues(executor);
  const changes: ExecutorChanges = {};
  if (values.planId === "") {
    return { error: "Choose the plan that pays for this executor's runs." };
  }
  if (values.planId !== before.planId) {
    changes.planId = values.planId;
  }
  const known = SKILLS.map((skill) => skill.value);
  const order = (skills: string[]) => [...skills].sort((a, b) => known.indexOf(a) - known.indexOf(b));
  const skills = order(values.skills);
  if (skills.join("\n") !== order(before.skills).join("\n")) {
    changes.skills = skills;
  }
  const model = values.model.trim();
  if (model !== before.model) {
    changes.model = model;
  }
  return { changes };
}

// ---------------------------------------------------------------- collectors

/** One provider's collector with its sources in the order they are tried. */
export interface CollectorGroup {
  collector: string;
  /** False when the whole collector is switched off. */
  enabled: boolean;
  sources: SourceStatus[];
}

/** The sources of GET /api/collectors grouped by collector, in the order the backend lists them. */
export function collectorGroups(sources: readonly SourceStatus[]): CollectorGroup[] {
  const groups: CollectorGroup[] = [];
  for (const source of sources) {
    const name = source.collector ?? "";
    let group = groups.find((candidate) => candidate.collector === name);
    if (group == null) {
      group = { collector: name, enabled: source.collectorEnabled !== false, sources: [] };
      groups.push(group);
    }
    group.sources.push(source);
  }
  return groups;
}

// ---------------------------------------------------------------- where the settings live

/** Each file that holds settings: what is in it, and when a change to it counts. */
export const CONFIG_FILES: readonly { path: string; holds: string; takesEffect: string }[] = [
  { path: "config/plans.yaml", holds: "plans, windows and caution", takesEffect: "at once · by hand: a restart" },
  { path: "config/routes.yaml", holds: "executors and routes", takesEffect: "at the next tick" },
  { path: "config/tasks/*.yaml", holds: "one file per task or evergreen template; the Backlog writes these too", takesEffect: "at the next tick" },
  { path: "backend/src/main/resources/application.yaml", holds: "technical settings: port, tick, task defaults, what the switches start as", takesEffect: "after a restart" },
  { path: "data/gleaner.db", holds: "readings, runs, history and this page's switches (a database, not for editing)", takesEffect: "" },
];
