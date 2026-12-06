// Pure helpers for the Plans page: the sum that explains a ripe number, the readings of the
// current window with their change, and the axis labels of the usage chart. Tested in plans.test.ts.
import type { Forecast, UsageSample } from "../api/client";
import { formatClock } from "./time";

export interface RipeSum {
  /** Expected own use at the reset, at the plan's cautious percentile. */
  cautiousUse: number;
  /** Kept back for the owner. */
  reserve: number;
  ripe: number;
  percentile: number | null;
}

/** Limit 100% − cautious forecast of your own use − what is kept for you = ripe. */
export function ripeSum(forecast: Forecast): RipeSum | null {
  if (forecast.leftoverAtCaution == null) {
    return null;
  }
  return {
    cautiousUse: 100 - forecast.leftoverAtCaution,
    reserve: forecast.reservePercent ?? 0,
    ripe: forecast.spendablePercent ?? 0,
    percentile: forecast.cautionPercentile ?? null,
  };
}

/** Where your own use is expected to end at the reset, low to high: "52–61%". */
export function rangeAtReset(forecast: Forecast): { low: number; high: number } | null {
  const { leftoverP10: p10, leftoverP90: p90 } = forecast;
  if (p10 == null || p90 == null) {
    return null;
  }
  return { low: 100 - p90, high: 100 - p10 };
}

export interface Reading {
  sample: UsageSample;
  /** Change since the reading before it; null for the first one. */
  change: number | null;
}

/** Readings newest first, each with its change since the one before. `samples` is oldest first. */
export function readings(samples: UsageSample[]): Reading[] {
  const out: Reading[] = [];
  for (let index = 0; index < samples.length; index++) {
    const sample = samples[index]!;
    const before = index > 0 ? samples[index - 1]!.usedPercent : undefined;
    out.push({
      sample,
      change: before != null && sample.usedPercent != null ? sample.usedPercent - before : null,
    });
  }
  return out.reverse();
}

export interface AxisLabel {
  atMs: number;
  text: string;
}

/** Day names at local midnights for windows of a day or more, otherwise every hour. */
export function axisLabels(fromMs: number, toMs: number): AxisLabel[] {
  const spanHours = (toMs - fromMs) / 3_600_000;
  const labels: AxisLabel[] = [];
  if (spanHours >= 24) {
    const day = new Date(fromMs);
    day.setHours(24, 0, 0, 0);
    for (let at = day.getTime(); at < toMs; ) {
      labels.push({ atMs: at, text: new Date(at).toLocaleDateString(undefined, { weekday: "short" }) });
      const next = new Date(at);
      next.setDate(next.getDate() + 1);
      at = next.getTime();
    }
    // Long windows (a month) would crowd the axis: keep about seven labels.
    const step = Math.max(1, Math.ceil(labels.length / 8));
    return labels.filter((_, index) => index % step === 0);
  }
  const hour = new Date(fromMs);
  hour.setMinutes(60, 0, 0);
  const stepHours = spanHours > 8 ? 3 : 1;
  for (let at = hour.getTime(); at < toMs; at += stepHours * 3_600_000) {
    labels.push({ atMs: at, text: formatClock(at) });
  }
  return labels;
}
