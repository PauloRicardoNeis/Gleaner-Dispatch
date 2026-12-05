// Forecast history of one window (Recharts): the leftover range (p10 to p90) as a band, the middle
// guess (p50) as a line, the spendable amount as a second line, and a dashed line where forecasts were
// scored after their reset (what was really left). All values share the one 0 to 100 percent axis.
import { Area, CartesianGrid, ComposedChart, Line, ResponsiveContainer, Tooltip, XAxis, YAxis } from "recharts";
import type { ForecastSeries } from "../api/queries";
import { formatPercent } from "../lib/labels";
import type { ChartRange } from "../lib/ranges";
import { axisTicks, formatDateTime } from "../lib/time";

/** One forecast as the chart needs it. Missing values are left out so the lines show a gap. */
interface HistoryPoint {
  timeMs: number;
  /** [p10, p90] */
  band?: [number, number];
  p50?: number;
  spendable?: number;
  actual?: number;
}

interface ForecastHistoryChartProps {
  series: ForecastSeries;
  range: ChartRange;
}

/** With only a few forecasts (a new install), draw each one as a dot so the chart is not empty. */
const MAX_POINTS_WITH_DOTS = 40;

export function ForecastHistoryChart({ series, range }: ForecastHistoryChartProps) {
  const points = toHistoryPoints(series);
  const hasActual = points.some((point) => point.actual !== undefined);
  const showDots = points.length <= MAX_POINTS_WITH_DOTS;

  return (
    <figure className="history">
      <div className="chart">
        <ResponsiveContainer width="100%" height="100%">
          <ComposedChart data={points} margin={{ top: 8, right: 12, bottom: 0, left: 0 }}>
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
            <Tooltip content={<HistoryTooltip />} cursor={{ stroke: "var(--text-muted)", strokeDasharray: "3 3" }} />
            <Area
              dataKey="band"
              type="linear"
              stroke="none"
              fill="var(--accent)"
              fillOpacity={0.18}
              activeDot={false}
              isAnimationActive={false}
            />
            <Line
              dataKey="p50"
              type="linear"
              stroke="var(--accent)"
              strokeWidth={2}
              dot={showDots ? { r: 3, fill: "var(--accent)", stroke: "var(--surface)", strokeWidth: 1 } : false}
              activeDot={{ r: 4, fill: "var(--accent)", stroke: "var(--surface)", strokeWidth: 2 }}
              isAnimationActive={false}
            />
            <Line
              dataKey="spendable"
              type="linear"
              stroke="var(--series-spendable)"
              strokeWidth={2}
              dot={showDots ? { r: 3, fill: "var(--series-spendable)", stroke: "var(--surface)", strokeWidth: 1 } : false}
              activeDot={{ r: 4, fill: "var(--series-spendable)", stroke: "var(--surface)", strokeWidth: 2 }}
              isAnimationActive={false}
            />
            <Line
              dataKey="actual"
              type="linear"
              stroke="var(--text)"
              strokeWidth={1.5}
              strokeDasharray="4 3"
              dot={false}
              activeDot={{ r: 4, fill: "var(--text)", stroke: "var(--surface)", strokeWidth: 2 }}
              isAnimationActive={false}
            />
          </ComposedChart>
        </ResponsiveContainer>
      </div>
      <figcaption>
        <ul className="legend muted">
          <li>
            <span className="swatch swatch-band" /> leftover at the reset, p10 to p90
          </li>
          <li>
            <span className="swatch swatch-line" /> middle guess (p50)
          </li>
          <li>
            <span className="swatch swatch-line swatch-line-spendable" /> spendable
          </li>
          {hasActual && (
            <li>
              <span className="swatch swatch-dashed" /> what was really left at that reset
            </li>
          )}
        </ul>
      </figcaption>
    </figure>
  );
}

/** Keeps the forecasts that have a time, as chart points. */
function toHistoryPoints(series: ForecastSeries): HistoryPoint[] {
  const points: HistoryPoint[] = [];
  for (const forecast of series.forecasts) {
    if (forecast.computedAt == null) {
      continue;
    }
    const { leftoverP10: p10, leftoverP90: p90 } = forecast;
    points.push({
      timeMs: Date.parse(forecast.computedAt),
      band: p10 != null && p90 != null ? [p10, p90] : undefined,
      p50: forecast.leftoverP50 ?? undefined,
      spendable: forecast.spendablePercent ?? undefined,
      actual: forecast.actualLeftover ?? undefined,
    });
  }
  return points;
}

/** Recharts calls this with the point under the mouse. */
interface HistoryTooltipProps {
  active?: boolean;
  payload?: ReadonlyArray<{ payload: HistoryPoint }>;
}

function HistoryTooltip({ active, payload }: HistoryTooltipProps) {
  const point = payload?.[0]?.payload;
  if (!active || point === undefined) {
    return null;
  }
  return (
    <div className="chart-tooltip">
      <strong>{point.p50 !== undefined ? `${formatPercent(point.p50)} left at the reset` : "No range yet"}</strong>
      {point.band !== undefined && (
        <span>
          likely {formatPercent(point.band[0])} to {formatPercent(point.band[1])}
        </span>
      )}
      {point.spendable !== undefined && <span>{formatPercent(point.spendable)} spendable</span>}
      {point.actual !== undefined && <span>{formatPercent(point.actual)} was really left</span>}
      <span>{formatDateTime(point.timeMs)}</span>
    </div>
  );
}
