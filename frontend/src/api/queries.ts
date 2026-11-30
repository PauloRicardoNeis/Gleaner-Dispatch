// Data-loading hooks: one per backend endpoint the pages use.
//
// TanStack Query does the caching, the loading and error flags, and the automatic refresh every
// 60 seconds (set once in main.tsx). Pages call these hooks instead of calling fetch themselves.
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { api, unwrap } from "./client";
import type { SampleRequest, UsageSample } from "./client";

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
