// Pure helpers for showing times: durations, "ago" texts, staleness, chart axis ticks.
// No React and no network in here, so everything is covered by time.test.ts.

const MINUTE_MS = 60 * 1000;
const HOUR_MS = 60 * MINUTE_MS;
const DAY_MS = 24 * HOUR_MS;

/** A reading older than this is flagged as stale. */
export const STALE_AFTER_MS = 30 * MINUTE_MS;

/** 11_520_000 → "3 h 12 min". Shows the two largest units; below one minute → "less than a minute". */
export function formatDuration(durationMs: number): string {
  const totalMinutes = Math.floor(Math.max(0, durationMs) / MINUTE_MS);
  const days = Math.floor(totalMinutes / (24 * 60));
  const hours = Math.floor(totalMinutes / 60) % 24;
  const minutes = totalMinutes % 60;

  if (days > 0) {
    return hours > 0 ? `${days} d ${hours} h` : `${days} d`;
  }
  if (hours > 0) {
    return minutes > 0 ? `${hours} h ${minutes} min` : `${hours} h`;
  }
  if (minutes > 0) {
    return `${minutes} min`;
  }
  return "less than a minute";
}

/** "5 min ago", "2 d 3 h ago", or "just now" for anything under a minute (or in the future). */
export function formatAgo(isoTime: string, nowMs: number): string {
  const ageMs = nowMs - Date.parse(isoTime);
  if (ageMs < MINUTE_MS) {
    return "just now";
  }
  return `${formatDuration(ageMs)} ago`;
}

/** "resets in 3 h 12 min"; "reset time has passed" once the window has rolled over. */
export function formatResetsIn(resetsAtIso: string, nowMs: number): string {
  const remainingMs = Date.parse(resetsAtIso) - nowMs;
  if (remainingMs <= 0) {
    return "reset time has passed";
  }
  return `resets in ${formatDuration(remainingMs)}`;
}

/** True when the reading was taken more than 30 minutes ago. */
export function isStale(takenAtIso: string, nowMs: number): boolean {
  return nowMs - Date.parse(takenAtIso) > STALE_AFTER_MS;
}

/** "30 Nov, 09:15" in the browser's language and time zone. */
export function formatDateTime(isoOrMs: string | number): string {
  return new Date(isoOrMs).toLocaleString(undefined, {
    day: "numeric",
    month: "short",
    hour: "2-digit",
    minute: "2-digit",
    hourCycle: "h23",
  });
}

/** "09:15" in the browser's time zone. */
export function formatClock(isoOrMs: string | number): string {
  return new Date(isoOrMs).toLocaleTimeString(undefined, { hour: "2-digit", minute: "2-digit", hourCycle: "h23" });
}

/** "30 Nov" in the browser's time zone. */
export function formatDay(isoOrMs: string | number): string {
  return new Date(isoOrMs).toLocaleDateString(undefined, { day: "numeric", month: "short" });
}

/**
 * The value of an <input type="datetime-local"> ("2026-11-30T09:00", local time, no zone) as the
 * ISO instant the backend expects ("2026-11-30T12:00:00.000Z"). Empty or invalid input → undefined.
 */
export function localInputToIso(value: string): string | undefined {
  if (value.trim() === "") {
    return undefined;
  }
  const date = new Date(value);
  return Number.isNaN(date.getTime()) ? undefined : date.toISOString();
}

/**
 * Evenly spaced x-axis positions between two instants, aligned to local midnight so that labels
 * land on round times (00:00, 06:00, ... or whole days).
 */
export function axisTicks(fromMs: number, toMs: number, stepHours: number): number[] {
  const stepMs = stepHours * HOUR_MS;
  const midnight = new Date(fromMs);
  midnight.setHours(0, 0, 0, 0);

  const ticks: number[] = [];
  for (let tick = midnight.getTime(); tick <= toMs; tick += stepMs) {
    if (tick >= fromMs) {
      ticks.push(tick);
    }
  }
  return ticks;
}

export { DAY_MS, HOUR_MS, MINUTE_MS };

/** 5_340_000 → "1:29" (hours and minutes), for elapsed times of runs. */
export function formatHoursMinutes(durationMs: number): string {
  const totalMinutes = Math.floor(Math.max(0, durationMs) / MINUTE_MS);
  return `${Math.floor(totalMinutes / 60)}:${String(totalMinutes % 60).padStart(2, "0")}`;
}

/** "Thu 12:57" in the browser's time zone. */
export function formatDayClock(isoOrMs: string | number): string {
  const date = new Date(isoOrMs);
  return `${date.toLocaleDateString(undefined, { weekday: "short" })} ${formatClock(isoOrMs)}`;
}

/** True when both instants fall on the same local day. */
export function sameDay(aMs: number, bMs: number): boolean {
  return new Date(aMs).toDateString() === new Date(bMs).toDateString();
}
