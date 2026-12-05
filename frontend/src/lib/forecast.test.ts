// Unit tests for the forecast helpers. Run with `npm test`.
import { describe, expect, it } from "vitest";
import type { Forecast, WindowStatus } from "../api/client";
import { forecastState, forecastStateLabel, leftoverBarParts, planSpendable } from "./forecast";

const NOW = Date.parse("2026-11-30T12:00:00Z");
const FRESH = "2026-11-30T11:55:00Z";

/** The worked example from docs/forecast.md: 40% used, p10 22%, reserve 13.2%, spendable 8.8%. */
const WORKED_EXAMPLE: Forecast = {
  computedAt: FRESH,
  usedPercent: 40,
  leftoverP10: 22,
  leftoverP50: 33,
  leftoverP90: 41,
  reservePercent: 13.2,
  spendablePercent: 8.8,
  inProtectedHours: false,
  status: "OK",
};

function window(kind: string, forecast: Forecast | undefined): WindowStatus {
  return { windowId: `plan.${kind}`, kind, forecast };
}

describe("forecastState", () => {
  it("is ok only outside the protected hours", () => {
    expect(forecastState(WORKED_EXAMPLE)).toBe("ok");
    expect(forecastState({ ...WORKED_EXAMPLE, inProtectedHours: true })).toBe("protected");
  });

  it("puts cold start and stale before the protected hours", () => {
    expect(forecastState({ status: "COLD_START", inProtectedHours: true })).toBe("cold_start");
    expect(forecastState({ status: "STALE" })).toBe("stale");
  });

  it("has a plain label for every state", () => {
    expect(forecastStateLabel("ok")).toBe("OK");
    expect(forecastStateLabel("cold_start")).toBe("Cold start");
  });
});

describe("planSpendable", () => {
  it("takes the tightest window", () => {
    const tight = window("five_hour", { ...WORKED_EXAMPLE, spendablePercent: 3 });
    const result = planSpendable([window("seven_day", WORKED_EXAMPLE), tight], NOW);
    expect(result.percent).toBe(3);
    expect(result.tightest).toBe(tight);
    expect(result.reason).toBe("Set by the 5-hour window, the tightest one.");
  });

  it("is zero when a window has no forecast", () => {
    const result = planSpendable([window("seven_day", WORKED_EXAMPLE), window("five_hour", undefined)], NOW);
    expect(result.percent).toBe(0);
    expect(result.reason).toBe("The 5-hour window has no forecast yet.");
  });

  it("is zero when a forecast is older than 30 minutes", () => {
    const old = { ...WORKED_EXAMPLE, computedAt: "2026-11-30T11:00:00Z" };
    const result = planSpendable([window("seven_day", old)], NOW);
    expect(result.percent).toBe(0);
    expect(result.reason).toBe("The forecast of the 7-day window is out of date.");
  });

  it("says which window holds the plan back", () => {
    const cold = window("daily", { computedAt: FRESH, status: "COLD_START", spendablePercent: 0 });
    expect(planSpendable([cold], NOW).reason).toBe("Held back by the Daily window: it is in cold start.");
  });

  it("handles a plan without windows", () => {
    expect(planSpendable([], NOW)).toEqual({ percent: 0, tightest: null, reason: "This plan has no usage windows." });
  });
});

describe("leftoverBarParts", () => {
  it("places the worked example on the 0 to 100 scale", () => {
    const parts = leftoverBarParts(WORKED_EXAMPLE);
    expect(parts.used).toEqual({ from: 0, to: 40 });
    expect(parts.endRange).toEqual({ from: 59, to: 78 });
    expect(parts.endMedian).toBe(67);
    expect(parts.reserve.from).toBeCloseTo(86.8);
    expect(parts.spendable?.from).toBeCloseTo(78);
    expect(parts.spendable?.to).toBeCloseTo(86.8);
  });

  it("has no range and nothing spendable without history", () => {
    const parts = leftoverBarParts({ usedPercent: 10, reservePercent: 15, spendablePercent: 0, status: "COLD_START" });
    expect(parts.endRange).toBeNull();
    expect(parts.endMedian).toBeNull();
    expect(parts.spendable).toBeNull();
    expect(parts.reserve).toEqual({ from: 85, to: 100 });
  });

  it("never starts the reserve before what is already used", () => {
    const parts = leftoverBarParts({ usedPercent: 95, reservePercent: 12, spendablePercent: 0 });
    expect(parts.reserve).toEqual({ from: 95, to: 100 });
  });
});
