// Unit tests for the readable names of backend codes. Run with `npm test`.
import { describe, expect, it } from "vitest";
import type { UsageSample } from "../api/client";
import { sourceLabel } from "./labels";

describe("sourceLabel", () => {
  it("names every source the backend sends", () => {
    const sources: Record<NonNullable<UsageSample["source"]>, string> = {
      OAUTH_USAGE: "provider usage API",
      CLI: "CLI",
      LOGS: "local logs",
      STATUSLINE: "Claude Code status line",
      OWN_RUNS: "own runs",
      MANUAL: "manual entry",
    };
    for (const [source, label] of Object.entries(sources)) {
      expect(sourceLabel(source as UsageSample["source"])).toBe(label);
    }
  });

  it("says so when the source is missing", () => {
    expect(sourceLabel(undefined)).toBe("unknown source");
  });
});
