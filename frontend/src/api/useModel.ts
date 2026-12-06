// One hook that loads what every page needs and turns it into the view model of lib/model.ts:
// the plans with their ripe quota, the tasks in dispatch order with their lane, and the runs.
// TanStack Query shares the requests, so several components calling this load each URL once.
import { useMemo } from "react";
import { planViews, taskViews, type PlanView, type TaskView } from "../lib/model";
import { useNow } from "../lib/useNow";
import type { DispatchStatus, Run } from "./client";
import { useDispatch, useRuns } from "./dispatchQueries";
import { useEstimates, useRoutes, useStatus, useTasks } from "./queries";

export interface AppModel {
  /** True until the plans and the tasks have loaded once. */
  loading: boolean;
  /** The first error among the requests, if any. */
  error: Error | null;
  nowMs: number;
  plans: PlanView[];
  tasks: TaskView[];
  runs: Run[];
  dispatch: DispatchStatus | undefined;
  lastTickAt: string | undefined;
}

export function useModel(): AppModel {
  const nowMs = useNow();
  const status = useStatus();
  const dispatch = useDispatch();
  const tasks = useTasks();
  const routes = useRoutes();
  const runs = useRuns();
  const estimates = useEstimates();

  const plans = useMemo(
    () => planViews(status.data?.plans ?? [], dispatch.data, nowMs),
    [status.data, dispatch.data, nowMs],
  );
  const views = useMemo(
    () =>
      taskViews(tasks.data ?? [], {
        plans,
        routes: routes.data ?? [],
        runs: runs.data ?? [],
        estimates: estimates.data ?? [],
        nowMs,
      }),
    [tasks.data, plans, routes.data, runs.data, estimates.data, nowMs],
  );

  return {
    loading: status.isPending || tasks.isPending,
    error: status.error ?? tasks.error ?? dispatch.error ?? runs.error ?? null,
    nowMs,
    plans,
    tasks: views,
    runs: runs.data ?? [],
    dispatch: dispatch.data,
    lastTickAt: status.data?.lastTickAt,
  };
}
