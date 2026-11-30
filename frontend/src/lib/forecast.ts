// Pure helpers for the forecast page: the state of a forecast in plain words, a plan's overall
// spendable amount, and the positions of the parts of the leftover bar. Tested in forecast.test.ts.
import type { Forecast, WindowStatus } from "../api/client";
import { windowKindLabel } from "./labels";
import { isStale } from "./time";

/** The four situations a forecast can be in; only "ok" allows spending. */
export type ForecastState = "ok" | "protected" | "cold_start" | "stale";

export function forecastState(forecast: Forecast): ForecastState {
  if (forecast.status === "COLD_START") {
    return "cold_start";
  }
  if (forecast.status === "STALE") {
    return "stale";
  }
  return forecast.inProtectedHours === true ? "protected" : "ok";
}

export function forecastStateLabel(state: ForecastState): string {
  switch (state) {
    case "ok":
      return "OK";
    case "protected":
      return "In protected hours";
    case "cold_start":
      return "Cold start";
    case "stale":
      return "Stale";
  }
}

/** What a plan may spend right now, and which window decides it. */
export interface PlanSpendable {
  percent: number;
  /** The window that decides the amount; null when the plan has no windows. */
  tightest: WindowStatus | null;
  /** One sentence on why the amount is what it is. */
  reason: string;
}

/**
 * A plan may spend what its tightest window allows. Nothing is spendable when a window has no
 * forecast yet, or only one older than 30 minutes (two scheduler ticks), as in the backend.
 */
export function planSpendable(windows: WindowStatus[], nowMs: number): PlanSpendable {
  let tightest: WindowStatus | null = null;
  for (const window of windows) {
    const forecast = window.forecast;
    if (forecast == null) {
      return { percent: 0, tightest: window, reason: `The ${windowKindLabel(window.kind)} has no forecast yet.` };
    }
    if (forecast.computedAt != null && isStale(forecast.computedAt, nowMs)) {
      const reason = `The forecast of the ${windowKindLabel(window.kind)} is out of date.`;
      return { percent: 0, tightest: window, reason };
    }
    if (tightest?.forecast == null || (forecast.spendablePercent ?? 0) < (tightest.forecast.spendablePercent ?? 0)) {
      tightest = window;
    }
  }
  if (tightest?.forecast == null) {
    return { percent: 0, tightest: null, reason: "This plan has no usage windows." };
  }
  const percent = tightest.forecast.spendablePercent ?? 0;
  const label = windowKindLabel(tightest.kind);
  if (percent > 0) {
    const reason = windows.length > 1 ? `Set by the ${label}, the tightest one.` : `Set by the ${label}.`;
    return { percent, tightest, reason };
  }
  return { percent: 0, tightest, reason: `Held back by the ${label}: ${zeroReason(forecastState(tightest.forecast))}.` };
}

function zeroReason(state: ForecastState): string {
  switch (state) {
    case "ok":
      return "the careful forecast is not above the reserve";
    case "protected":
      return "it is in its protected hours";
    case "cold_start":
      return "it is in cold start";
    case "stale":
      return "its latest reading is stale";
  }
}

/** A stretch of the leftover bar, in percent of the window (0 = nothing used, 100 = the limit). */
export interface BarSpan {
  from: number;
  to: number;
}

/** Where each part of the leftover bar sits on the 0 to 100 scale. */
export interface LeftoverBarParts {
  /** 0 to what is used now. */
  used: BarSpan;
  /** Where the owner's own use is expected to end at the reset: from the p90 to the p10 leftover. */
  endRange: BarSpan | null;
  /** The middle guess (p50) of where the owner's own use ends. */
  endMedian: number | null;
  /** What the app may spend now; it sits just before the reserve. */
  spendable: BarSpan | null;
  /** Kept back for the owner: the last stretch before 100. */
  reserve: BarSpan;
}

export function leftoverBarParts(forecast: Forecast): LeftoverBarParts {
  const used = clampPercent(forecast.usedPercent ?? 0);
  // A reserve larger than what is left cannot start before "used now".
  const reserveFrom = Math.max(used, 100 - clampPercent(forecast.reservePercent ?? 0));
  const spendablePercent = clampPercent(forecast.spendablePercent ?? 0);
  const { leftoverP10: p10, leftoverP50: p50, leftoverP90: p90 } = forecast;

  return {
    used: { from: 0, to: used },
    endRange: p10 != null && p90 != null ? { from: 100 - clampPercent(p90), to: 100 - clampPercent(p10) } : null,
    endMedian: p50 != null ? 100 - clampPercent(p50) : null,
    spendable: spendablePercent > 0 ? { from: Math.max(used, reserveFrom - spendablePercent), to: reserveFrom } : null,
    reserve: { from: reserveFrom, to: 100 },
  };
}

function clampPercent(value: number): number {
  return Math.min(100, Math.max(0, value));
}
