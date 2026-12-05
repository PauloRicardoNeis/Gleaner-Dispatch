// Unit tests for the pure time helpers. Run with `npm test`.
import { describe, expect, it } from "vitest";
import {
  axisTicks,
  formatAgo,
  formatDuration,
  formatResetsIn,
  HOUR_MS,
  isStale,
  localInputToIso,
  MINUTE_MS,
} from "./time";

const NOW = Date.parse("2026-11-30T12:00:00Z");

describe("formatDuration", () => {
  it("shows hours and minutes", () => {
    expect(formatDuration(3 * HOUR_MS + 12 * MINUTE_MS)).toBe("3 h 12 min");
  });

  it("leaves out a zero part", () => {
    expect(formatDuration(2 * HOUR_MS)).toBe("2 h");
    expect(formatDuration(45 * MINUTE_MS)).toBe("45 min");
    expect(formatDuration(48 * HOUR_MS)).toBe("2 d");
  });

  it("shows days and hours, dropping the minutes", () => {
    expect(formatDuration(52 * HOUR_MS + 40 * MINUTE_MS)).toBe("2 d 4 h");
  });

  it("handles less than a minute and negative values", () => {
    expect(formatDuration(20_000)).toBe("less than a minute");
    expect(formatDuration(-5000)).toBe("less than a minute");
  });
});

describe("formatAgo", () => {
  it("says how long ago", () => {
    expect(formatAgo("2026-11-30T11:55:00Z", NOW)).toBe("5 min ago");
    expect(formatAgo("2026-11-28T09:00:00Z", NOW)).toBe("2 d 3 h ago");
  });

  it("says just now under a minute or for a clock that is slightly ahead", () => {
    expect(formatAgo("2026-11-30T11:59:30Z", NOW)).toBe("just now");
    expect(formatAgo("2026-11-30T12:00:05Z", NOW)).toBe("just now");
  });
});

describe("formatResetsIn", () => {
  it("counts down to the reset", () => {
    expect(formatResetsIn("2026-11-30T15:12:00Z", NOW)).toBe("resets in 3 h 12 min");
  });

  it("says when the reset time is behind us", () => {
    expect(formatResetsIn("2026-11-30T11:00:00Z", NOW)).toBe("reset time has passed");
  });
});

describe("isStale", () => {
  it("is fresh up to 30 minutes", () => {
    expect(isStale("2026-11-30T11:45:00Z", NOW)).toBe(false);
    expect(isStale("2026-11-30T11:30:00Z", NOW)).toBe(false);
  });

  it("is stale after 30 minutes", () => {
    expect(isStale("2026-11-30T11:29:00Z", NOW)).toBe(true);
  });
});

describe("localInputToIso", () => {
  it("returns undefined for an empty or invalid value", () => {
    expect(localInputToIso("")).toBeUndefined();
    expect(localInputToIso("  ")).toBeUndefined();
    expect(localInputToIso("not a date")).toBeUndefined();
  });

  it("reads the value as local time", () => {
    expect(localInputToIso("2026-11-30T09:00")).toBe(new Date(2026, 10, 30, 9, 0).toISOString());
  });
});

describe("axisTicks", () => {
  it("gives ticks inside the range, one step apart, on round local times", () => {
    const from = new Date(2026, 10, 29, 13, 30).getTime();
    const to = new Date(2026, 10, 30, 13, 30).getTime();

    const ticks = axisTicks(from, to, 6);

    expect(ticks.map((tick) => new Date(tick).getHours())).toEqual([18, 0, 6, 12]);
    expect(ticks.every((tick) => tick >= from && tick <= to)).toBe(true);
  });
});
