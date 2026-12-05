// The time ranges the usage charts can show, and how each one labels its x-axis.
import { formatClock, formatDay } from "./time";

export interface ChartRange {
  /** Shown on the range picker button. */
  label: string;
  /** Used in sentences: "No readings in the last 24 hours". */
  words: string;
  hours: number;
  /** Distance between x-axis ticks. */
  tickStepHours: number;
  formatTick: (timeMs: number) => string;
}

export const CHART_RANGES: readonly ChartRange[] = [
  { label: "24 h", words: "24 hours", hours: 24, tickStepHours: 6, formatTick: formatClock },
  { label: "7 d", words: "7 days", hours: 7 * 24, tickStepHours: 48, formatTick: formatDay },
  { label: "30 d", words: "30 days", hours: 30 * 24, tickStepHours: 7 * 24, formatTick: formatDay },
];

export const DEFAULT_CHART_RANGE: ChartRange = CHART_RANGES[0]!;
