import { describe, expect, it } from "vitest";
import { axisLabels, readings, ripeSum, rangeAtReset } from "./plans";

describe("ripeSum", () => {
  it("explains the ripe number as limit minus cautious use minus reserve", () => {
    expect(ripeSum({ leftoverAtCaution: 42.6, reservePercent: 4, spendablePercent: 38.6, cautionPercentile: 25 })).toEqual({
      cautiousUse: 57.4,
      reserve: 4,
      ripe: 38.6,
      percentile: 25,
    });
  });

  it("is null without a cautious forecast (cold start)", () => {
    expect(ripeSum({ status: "COLD_START" })).toBeNull();
  });
});

describe("rangeAtReset", () => {
  it("turns the leftover range into a use range", () => {
    expect(rangeAtReset({ leftoverP10: 39, leftoverP90: 48 })).toEqual({ low: 52, high: 61 });
  });
});

describe("readings", () => {
  it("lists newest first with the change since the reading before", () => {
    const list = readings([
      { takenAt: "2026-12-06T10:00:00Z", usedPercent: 33.5 },
      { takenAt: "2026-12-06T21:00:00Z", usedPercent: 38.6 },
      { takenAt: "2026-12-07T03:00:00Z", usedPercent: 41 },
    ]);
    expect(list.map((reading) => reading.sample.usedPercent)).toEqual([41, 38.6, 33.5]);
    expect(list[0]!.change).toBeCloseTo(2.4);
    expect(list[2]!.change).toBeNull();
  });
});

describe("axisLabels", () => {
  it("names the days of a weekly window", () => {
    const from = new Date(2026, 11, 3, 12, 0).getTime();
    const labels = axisLabels(from, from + 7 * 24 * 3_600_000);
    expect(labels).toHaveLength(7);
  });

  it("uses hours for a 5-hour window", () => {
    const from = new Date(2026, 11, 3, 12, 30).getTime();
    expect(axisLabels(from, from + 5 * 3_600_000)).toHaveLength(5);
  });
});
