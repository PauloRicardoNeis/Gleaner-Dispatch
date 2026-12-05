// Line chart of one window's used percent over time (Recharts).
// The x-axis always spans the whole selected range, so gaps in the readings stay visible.
import { CartesianGrid, Line, LineChart, ResponsiveContainer, Tooltip, XAxis, YAxis } from "recharts";
import type { SampleSeries } from "../api/queries";
import { formatPercent, sourceLabel } from "../lib/labels";
import type { ChartRange } from "../lib/ranges";
import { axisTicks, formatDateTime } from "../lib/time";

/** One dot on the line. */
interface ChartPoint {
  timeMs: number;
  usedPercent: number;
  source: string;
}

interface UsageChartProps {
  series: SampleSeries;
  range: ChartRange;
}

/** With only a few readings, draw each one as a dot; a long series is clearer as a plain line. */
const MAX_POINTS_WITH_DOTS = 40;

export function UsageChart({ series, range }: UsageChartProps) {
  const points = toChartPoints(series);
  const showDots = points.length <= MAX_POINTS_WITH_DOTS;

  return (
    <div className="chart">
      <ResponsiveContainer width="100%" height="100%">
        <LineChart data={points} margin={{ top: 8, right: 12, bottom: 0, left: 0 }}>
          <CartesianGrid vertical={false} stroke="var(--grid)" />
          <XAxis
            dataKey="timeMs"
            type="number"
            scale="time"
            domain={[series.fromMs, series.toMs]}
            ticks={axisTicks(series.fromMs, series.toMs, range.tickStepHours)}
            tickFormatter={range.formatTick}
            tick={{ fill: "var(--text-muted)", fontSize: 12 }}
            tickLine={false}
            axisLine={{ stroke: "var(--border)" }}
            minTickGap={16}
          />
          <YAxis
            domain={[0, 100]}
            ticks={[0, 25, 50, 75, 100]}
            tickFormatter={(value: number) => `${value}%`}
            tick={{ fill: "var(--text-muted)", fontSize: 12 }}
            tickLine={false}
            axisLine={false}
            width={44}
          />
          <Tooltip content={<ChartTooltip />} cursor={{ stroke: "var(--text-muted)", strokeDasharray: "3 3" }} />
          <Line
            dataKey="usedPercent"
            type="linear"
            stroke="var(--accent)"
            strokeWidth={2}
            dot={showDots ? { r: 3, fill: "var(--accent)", stroke: "var(--surface)", strokeWidth: 1 } : false}
            activeDot={{ r: 5, fill: "var(--accent)", stroke: "var(--surface)", strokeWidth: 2 }}
            isAnimationActive={false}
          />
        </LineChart>
      </ResponsiveContainer>
    </div>
  );
}

/** Keeps the samples that have both a time and a value, as chart points. */
function toChartPoints(series: SampleSeries): ChartPoint[] {
  const points: ChartPoint[] = [];
  for (const sample of series.samples) {
    if (sample.takenAt != null && sample.usedPercent != null) {
      points.push({
        timeMs: Date.parse(sample.takenAt),
        usedPercent: sample.usedPercent,
        source: sourceLabel(sample.source),
      });
    }
  }
  return points;
}

/** Recharts calls this with the point under the mouse. */
interface ChartTooltipProps {
  active?: boolean;
  payload?: ReadonlyArray<{ payload: ChartPoint }>;
}

function ChartTooltip({ active, payload }: ChartTooltipProps) {
  const point = payload?.[0]?.payload;
  if (!active || point === undefined) {
    return null;
  }
  return (
    <div className="chart-tooltip">
      <strong>{formatPercent(point.usedPercent)} used</strong>
      <span>{formatDateTime(point.timeMs)}</span>
      <span>{point.source}</span>
    </div>
  );
}
