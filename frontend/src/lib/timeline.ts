// Geometry of the three-day timeline on Today: where each day starts and where a plan's open
// quota sits, in percent of the timeline's width. Tested in timeline.test.ts.
import { HOUR_MS } from "./time";

export const TIMELINE_HOURS = 72;

export interface DayMark {
  atMs: number;
  /** 0 to 100. */
  left: number;
}

/** The local midnights after `nowMs` inside the timeline. */
export function dayMarks(nowMs: number, hours: number = TIMELINE_HOURS): DayMark[] {
  const endMs = nowMs + hours * HOUR_MS;
  const midnight = new Date(nowMs);
  midnight.setHours(24, 0, 0, 0);
  const marks: DayMark[] = [];
  for (let at = midnight.getTime(); at < endMs; ) {
    marks.push({ atMs: at, left: ((at - nowMs) / (endMs - nowMs)) * 100 });
    const next = new Date(at);
    next.setDate(next.getDate() + 1);
    at = next.getTime();
  }
  return marks;
}

export interface Span {
  left: number;
  width: number;
  /** True when the span goes on past the end of the timeline. */
  clipped: boolean;
}

/** A stretch of time as a span of the timeline, clamped to it; null when it is not in view. */
export function spanOf(fromMs: number, toMs: number, nowMs: number, hours: number = TIMELINE_HOURS): Span | null {
  const endMs = nowMs + hours * HOUR_MS;
  const from = Math.max(fromMs, nowMs);
  const to = Math.min(toMs, endMs);
  if (to <= from) {
    return null;
  }
  const total = endMs - nowMs;
  return { left: ((from - nowMs) / total) * 100, width: ((to - from) / total) * 100, clipped: toMs > endMs };
}
