import { describe, expect, it } from "vitest";
import { dayMarks, spanOf } from "./timeline";

const HOUR = 60 * 60 * 1000;

describe("dayMarks", () => {
  it("marks each local midnight inside the next 72 hours", () => {
    const now = new Date(2026, 11, 7, 6, 0).getTime(); // Mon 06:00 local
    const marks = dayMarks(now);
    expect(marks).toHaveLength(3);
    expect(marks[0]!.atMs).toBe(new Date(2026, 11, 8, 0, 0).getTime());
    expect(marks[0]!.left).toBeCloseTo((18 / 72) * 100);
  });
});

describe("spanOf", () => {
  const now = Date.parse("2026-12-07T06:00:00Z");

  it("runs from now to the reset", () => {
    expect(spanOf(now, now + 36 * HOUR, now)).toEqual({ left: 0, width: 50, clipped: false });
  });

  it("is clipped at the end of the timeline", () => {
    expect(spanOf(now + 12 * HOUR, now + 100 * HOUR, now)).toEqual({ left: (12 / 72) * 100, width: (60 / 72) * 100, clipped: true });
  });

  it("is null for a stretch that already ended", () => {
    expect(spanOf(now - 5 * HOUR, now - HOUR, now)).toBeNull();
  });
});
