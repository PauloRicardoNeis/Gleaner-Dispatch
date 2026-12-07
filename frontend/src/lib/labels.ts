// Readable names for the codes the backend sends (window kinds, sample sources).
import type { UsageSample } from "../api/client";

/** "five_hour" → "5-hour window". Unknown kinds are shown as they are, with spaces. */
export function windowKindLabel(kind: string | undefined): string {
  switch (kind) {
    case "five_hour":
      return "5-hour window";
    case "seven_day":
      return "7-day window";
    case "daily":
      return "Daily window";
    default:
      return kind != null ? kind.replaceAll("_", " ") : "Window";
  }
}

/** 37 → "37%", 37.25 → "37.3%". */
export function formatPercent(value: number): string {
  return `${Math.round(value * 10) / 10}%`;
}

/** Where a reading came from, in words. */
export function sourceLabel(source: UsageSample["source"]): string {
  switch (source) {
    case "OAUTH_USAGE":
      return "provider usage API";
    case "CLI":
      return "CLI";
    case "LOGS":
      return "local logs";
    case "STATUSLINE":
      return "Claude Code status line";
    case "OWN_RUNS":
      return "own runs";
    case "MANUAL":
      return "manual entry";
    default:
      return "unknown source";
  }
}
