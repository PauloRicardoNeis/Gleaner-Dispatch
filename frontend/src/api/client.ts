// The typed HTTP client for the backend's JSON API.
//
// `paths` is generated from the backend's OpenAPI description (see schema.d.ts), so a call such as
// api.GET("/api/status") only compiles for URLs and parameters that exist, and its result has the
// shape of the Java record the controller returns.
import createClient from "openapi-fetch";
import type { components, paths } from "./schema";

// Every request says it comes from the dashboard, so the event log can tell who paused or resumed.
export const api = createClient<paths>({ headers: { "X-Gleaner-Client": "dashboard" } });

// Short names for the Java records that the pages use.
export type Status = components["schemas"]["Status"];
export type PlanStatus = components["schemas"]["PlanStatus"];
export type WindowStatus = components["schemas"]["WindowStatus"];
export type UsageSample = components["schemas"]["UsageSample"];
export type SampleRequest = components["schemas"]["SampleRequest"];
export type GleanerEvent = components["schemas"]["Event"];
export type Forecast = components["schemas"]["Forecast"];
export type Plan = components["schemas"]["Plan"];
export type Task = components["schemas"]["Task"];
export type TaskRequest = components["schemas"]["TaskRequest"];
export type TaskChanges = components["schemas"]["TaskChanges"];
/**
 * The body of PATCH /api/tasks/{id} as it is really sent. openapi-typescript drops the "or null"
 * of a field that holds an object, so the workspace is widened here: a task that stops being a
 * code task sends `workspace: null`.
 */
export type TaskEdit = Omit<TaskChanges, "workspace"> & { workspace?: TaskChanges["workspace"] | null };
export type Route = components["schemas"]["Route"];
export type SourceStatus = components["schemas"]["SourceStatus"];
export type Executor = components["schemas"]["Executor"];
export type DispatchStatus = components["schemas"]["DispatchStatus"];
export type PlanDispatch = components["schemas"]["PlanDispatch"];
export type WindowBudget = components["schemas"]["WindowBudget"];
export type DispatchDecision = components["schemas"]["DispatchDecision"];
export type Run = components["schemas"]["Run"];
export type WindowUsage = components["schemas"]["WindowUsage"];
export type TaskEstimate = components["schemas"]["TaskEstimate"];
export type UsageWindow = components["schemas"]["UsageWindow"];
// The bodies of the Settings page's edits and switches.
export type PlanChanges = components["schemas"]["PlanChanges"];
export type RouteChanges = components["schemas"]["RouteChanges"];
export type ExecutorChanges = components["schemas"]["ExecutorChanges"];

/** A request that reached the backend (or the dev proxy) and came back with an error status. */
export class ApiError extends Error {
  readonly status: number;

  constructor(status: number, message: string) {
    super(message);
    this.name = "ApiError";
    this.status = status;
  }
}

/** What openapi-fetch returns for every call: the body on success, or the error body. */
interface ApiResult<T> {
  data?: T;
  error?: unknown;
  response: Response;
}

/** Returns the body of a successful call, or throws an ApiError with the backend's message. */
export function unwrap<T>(result: ApiResult<T>): T {
  if (result.response.ok && result.data !== undefined) {
    return result.data;
  }
  throw new ApiError(result.response.status, errorMessage(result.error, result.response.status));
}

/** The backend answers errors as RFC 9457 problem details: { "detail": "..." }. */
function errorMessage(body: unknown, status: number): string {
  if (typeof body === "object" && body !== null && "detail" in body && typeof body.detail === "string") {
    return body.detail;
  }
  return `The backend answered HTTP ${status}.`;
}
