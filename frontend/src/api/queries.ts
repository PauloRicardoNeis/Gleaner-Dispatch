// Data-loading hooks: one per backend endpoint the pages use.
//
// TanStack Query does the caching, the loading and error flags, and the automatic refresh every
// 60 seconds (set once in main.tsx). Pages call these hooks instead of calling fetch themselves.
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api, unwrap } from "./client";
import type { ExecutorChanges, Forecast, PlanChanges, RouteChanges, SampleRequest, TaskChanges, TaskEdit, TaskRequest, UsageSample } from "./client";

/** GET /api/status: every plan, its windows, the latest reading of each, the last tick. */
export function useStatus() {
  return useQuery({
    queryKey: ["status"],
    queryFn: async () => unwrap(await api.GET("/api/status")),
  });
}

/** GET /api/events: the last 100 events, newest first. */
export function useEvents() {
  return useQuery({
    queryKey: ["events"],
    queryFn: async () => unwrap(await api.GET("/api/events")),
  });
}

/** The samples of one window plus the time span that was asked for (the chart's x-axis). */
export interface SampleSeries {
  fromMs: number;
  toMs: number;
  samples: UsageSample[];
}

/** GET /api/usage/windows/{id}/samples for the last `rangeHours` hours, oldest first. */
export function useSamples(windowId: string, rangeHours: number) {
  return useQuery({
    queryKey: ["samples", windowId, rangeHours],
    queryFn: async (): Promise<SampleSeries> => {
      const toMs = Date.now();
      const fromMs = toMs - rangeHours * 60 * 60 * 1000;
      const samples = unwrap(
        await api.GET("/api/usage/windows/{windowId}/samples", {
          params: {
            path: { windowId },
            // 10000 is the backend's maximum; 30 days at one sample per 15 minutes is 2880.
            query: { since: new Date(fromMs).toISOString(), limit: 10000 },
          },
        }),
      );
      return { fromMs, toMs, samples };
    },
  });
}

/** POST /api/usage/samples, then reload everything so the new reading shows up. */
export function useRecordSample() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async (body: SampleRequest) => unwrap(await api.POST("/api/usage/samples", { body })),
    onSuccess: () => queryClient.invalidateQueries(),
  });
}

/** The forecasts of one window plus the time span that was asked for (the chart's x-axis). */
export interface ForecastSeries {
  fromMs: number;
  toMs: number;
  forecasts: Forecast[];
}

/** GET /api/usage/windows/{id}/forecasts for the last `rangeHours` hours, oldest first. */
export function useForecastHistory(windowId: string, rangeHours: number) {
  return useQuery({
    queryKey: ["forecasts", windowId, rangeHours],
    queryFn: async (): Promise<ForecastSeries> => {
      const toMs = Date.now();
      const fromMs = toMs - rangeHours * 60 * 60 * 1000;
      const forecasts = unwrap(
        await api.GET("/api/usage/windows/{windowId}/forecasts", {
          params: {
            path: { windowId },
            // One forecast per tick, like the samples: 30 days is 2880, the maximum is 10000.
            query: { since: new Date(fromMs).toISOString(), limit: 10000 },
          },
        }),
      );
      return { fromMs, toMs, forecasts };
    },
  });
}

/** GET /api/tasks: every task except removed ones, in tier, rank and creation order. */
export function useTasks() {
  return useQuery({
    queryKey: ["tasks"],
    queryFn: async () => unwrap(await api.GET("/api/tasks")),
  });
}

/** GET /api/routes: the routes of config/routes.yaml with their executors in order. */
export function useRoutes() {
  return useQuery({
    queryKey: ["routes"],
    queryFn: async () => unwrap(await api.GET("/api/routes")),
  });
}

/** GET /api/executors: the executors of config/routes.yaml, also those no route uses. */
export function useExecutors() {
  return useQuery({
    queryKey: ["executors"],
    queryFn: async () => unwrap(await api.GET("/api/executors")),
  });
}

/** PATCH /api/routes/{id} or /api/executors/{id} (the backend edits routes.yaml), then reload what routes decide. */
function useRoutesFileEdit<T>(send: (changes: T) => Promise<unknown>) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: send,
    onSuccess: () =>
      Promise.all([
        queryClient.invalidateQueries({ queryKey: ["routes"] }),
        queryClient.invalidateQueries({ queryKey: ["executors"] }),
        queryClient.invalidateQueries({ queryKey: ["events"] }),
      ]),
  });
}

/** PATCH /api/routes/{id}: a route's name and the executors it tries, in order. */
export function useUpdateRoute(id: string) {
  return useRoutesFileEdit(async (changes: RouteChanges) =>
    unwrap(await api.PATCH("/api/routes/{id}", { params: { path: { id } }, body: changes })),
  );
}

/** PATCH /api/executors/{id}: an executor's plan, skills and model. */
export function useUpdateExecutor(id: string) {
  return useRoutesFileEdit(async (changes: ExecutorChanges) =>
    unwrap(await api.PATCH("/api/executors/{id}", { params: { path: { id } }, body: changes })),
  );
}

/**
 * PATCH /api/plans/{id} (the backend edits plans.yaml and works the forecasts out again), then
 * reload everything: the plan's name and its spendable amounts show on every page.
 */
export function useUpdatePlan(id: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async (changes: PlanChanges) =>
      unwrap(await api.PATCH("/api/plans/{id}", { params: { path: { id } }, body: changes })),
    onSuccess: () => queryClient.invalidateQueries(),
  });
}

/** GET /api/collectors: how each usage source is doing, and whether it is switched on. */
export function useCollectors() {
  return useQuery({
    queryKey: ["collectors"],
    queryFn: async () => unwrap(await api.GET("/api/collectors")),
  });
}

/** Which switch to move: a whole collector, or one of its sources when `source` is given. */
export interface CollectorSwitch {
  collector: string;
  source?: string;
  enabled: boolean;
}

/** PATCH /api/collectors/{collector}[/sources/{source}]. The answer is every source's new state, shown at once. */
export function useCollectorSwitch() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async ({ collector, source, enabled }: CollectorSwitch) =>
      source == null
        ? unwrap(await api.PATCH("/api/collectors/{collector}", { params: { path: { collector } }, body: { enabled } }))
        : unwrap(
            await api.PATCH("/api/collectors/{collector}/sources/{source}", {
              params: { path: { collector, source } },
              body: { enabled },
            }),
          ),
    onSuccess: (sources) => {
      queryClient.setQueryData(["collectors"], sources);
      return queryClient.invalidateQueries({ queryKey: ["events"] });
    },
  });
}

/** The URL of each status button of a task. */
const TASK_ACTION_PATHS = {
  approve: "/api/tasks/{id}/approve",
  pause: "/api/tasks/{id}/pause",
  resume: "/api/tasks/{id}/resume",
  cancel: "/api/tasks/{id}/cancel",
} as const;

/** POST /api/tasks/{id}/approve, pause, resume or cancel, then reload the task list. */
export function useTaskAction(id: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async (action: keyof typeof TASK_ACTION_PATHS) =>
      unwrap(await api.POST(TASK_ACTION_PATHS[action], { params: { path: { id } } })),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: ["tasks"] }),
  });
}

/**
 * PATCH /api/tasks/{id} with the fields that changed (the backend rewrites the task's file), then
 * reload the task list. See toTaskChanges in lib/taskForm.ts for what the body holds.
 */
export function useUpdateTask(id: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async (changes: TaskEdit) =>
      // The cast only widens what openapi-typescript drops: a workspace may be null (see TaskEdit).
      unwrap(await api.PATCH("/api/tasks/{id}", { params: { path: { id } }, body: changes as TaskChanges })),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: ["tasks"] }),
  });
}

/** POST /api/tasks: files a task (the backend writes its YAML file), then reload the task list. */
export function useCreateTask() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async (body: TaskRequest) => unwrap(await api.POST("/api/tasks", { body })),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: ["tasks"] }),
  });
}

/** GET /api/estimates: the cost estimate of every open task, learned from past runs where possible. */
export function useEstimates() {
  return useQuery({
    queryKey: ["estimates"],
    queryFn: async () => unwrap(await api.GET("/api/estimates")),
  });
}

/** GET /api/usage/windows: every usage window with its length. */
export function useWindows() {
  return useQuery({
    queryKey: ["windows"],
    queryFn: async () => unwrap(await api.GET("/api/usage/windows")),
    staleTime: 5 * 60 * 1000,
  });
}
