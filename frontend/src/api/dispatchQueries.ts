// Data-loading hooks for the dispatcher and the runs: the dispatch state, pause and resume, past
// decisions, the run list, one run, its transcript, cancel, and "run now".
//
// Same pattern as queries.ts. The difference: while a run is active, the run list, that run and
// its transcript reload every 5 seconds instead of every 60.
import { keepPreviousData, useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { hasActiveRun, isActiveRun } from "../lib/runs";
import { api, unwrap } from "./client";

const ACTIVE_REFRESH_MS = 5 * 1000;
const IDLE_REFRESH_MS = 60 * 1000;

/** How many runs the runs page lists (the backend allows up to 200). */
const RUN_LIST_LIMIT = 50;

/** GET /api/dispatch: mode, pauses, each plan's budget, and the latest pass's decisions. */
export function useDispatch() {
  return useQuery({
    queryKey: ["dispatch"],
    queryFn: async () => unwrap(await api.GET("/api/dispatch")),
  });
}

/** What the pause buttons send. No planId means everything. */
export interface PauseChange {
  action: "pause" | "resume";
  planId?: string;
  reason?: string;
}

/** POST /api/dispatch/pause or /resume. The answer is the new dispatch state, shown at once. */
export function usePauseChange() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async ({ action, planId, reason }: PauseChange) => {
      const body = { planId, reason };
      return action === "pause"
        ? unwrap(await api.POST("/api/dispatch/pause", { body }))
        : unwrap(await api.POST("/api/dispatch/resume", { body }));
    },
    onSuccess: (status) => {
      queryClient.setQueryData(["dispatch"], status);
      return queryClient.invalidateQueries({ queryKey: ["events"] });
    },
  });
}

/** POST /api/dispatch/mode: dry run or live. The answer is the new dispatch state, shown at once. */
export function useModeChange() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async (mode: "live" | "dry-run") => unwrap(await api.POST("/api/dispatch/mode", { body: { mode } })),
    onSuccess: (status) => {
      queryClient.setQueryData(["dispatch"], status);
      return queryClient.invalidateQueries({ queryKey: ["events"] });
    },
  });
}

/**
 * GET /api/dispatch/decisions?runId=: the dispatcher decision that started this run, or undefined
 * when none names it (see whyNow in lib/dispatch.ts). The answer never changes, so it is not reloaded.
 */
export function useRunDecision(runId: number | undefined) {
  return useQuery({
    queryKey: ["dispatch", "decisions", { runId }],
    queryFn: async () => unwrap(await api.GET("/api/dispatch/decisions", { params: { query: { runId: runId ?? 0, limit: 1 } } }))[0] ?? null,
    enabled: runId != null,
    staleTime: Infinity,
  });
}

/** GET /api/runs: the latest runs, newest first. Reloads every 5 s while one of them is active. */
export function useRuns() {
  return useQuery({
    queryKey: ["runs"],
    queryFn: async () => unwrap(await api.GET("/api/runs", { params: { query: { limit: RUN_LIST_LIMIT } } })),
    refetchInterval: (query) => (hasActiveRun(query.state.data) ? ACTIVE_REFRESH_MS : IDLE_REFRESH_MS),
  });
}

/** GET /api/runs/{id}: one run. Reloads every 5 s while it is active. */
export function useRun(id: number) {
  return useQuery({
    queryKey: ["runs", id],
    queryFn: async () => unwrap(await api.GET("/api/runs/{id}", { params: { path: { id } } })),
    refetchInterval: (query) =>
      query.state.data != null && isActiveRun(query.state.data) ? ACTIVE_REFRESH_MS : IDLE_REFRESH_MS,
  });
}

/**
 * GET /api/runs/{id}/transcript: the whole transcript as plain text (one JSON object per line).
 * Loaded only when `enabled`; reloads every 5 s while the run is `active`. `active` is part of the
 * key so that the transcript is loaded one last time when the run ends; the old text stays on
 * screen meanwhile.
 */
export function useTranscript(id: number, enabled: boolean, active: boolean) {
  return useQuery({
    queryKey: ["runs", id, "transcript", active],
    queryFn: async () =>
      unwrap(await api.GET("/api/runs/{id}/transcript", { params: { path: { id } }, parseAs: "text" })),
    enabled,
    placeholderData: keepPreviousData,
    refetchInterval: active ? ACTIVE_REFRESH_MS : false,
  });
}

/** POST /api/runs/{id}/cancel, then reload the runs, the tasks and the dispatch state. */
export function useCancelRun() {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async (id: number) => unwrap(await api.POST("/api/runs/{id}/cancel", { params: { path: { id } } })),
    onSuccess: () => reloadAfterRunChange(queryClient),
  });
}

/** POST /api/tasks/{id}/run-now with an optional executor, then reload what a new run changes. */
export function useRunNow(taskId: string) {
  const queryClient = useQueryClient();
  return useMutation({
    mutationFn: async (executorId: string | undefined) =>
      unwrap(await api.POST("/api/tasks/{id}/run-now", { params: { path: { id: taskId } }, body: { executorId } })),
    onSuccess: () => reloadAfterRunChange(queryClient),
  });
}

/** A run that starts or stops changes the run list, its task's status and its plan's "busy". */
function reloadAfterRunChange(queryClient: ReturnType<typeof useQueryClient>) {
  return Promise.all([
    queryClient.invalidateQueries({ queryKey: ["runs"] }),
    queryClient.invalidateQueries({ queryKey: ["tasks"] }),
    queryClient.invalidateQueries({ queryKey: ["dispatch"] }),
  ]);
}
