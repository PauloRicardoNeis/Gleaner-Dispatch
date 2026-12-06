// The usage and forecast chart of one window: what was used so far (line), where your own use
// is expected to end at the reset (shaded range, dashed middle guess), and the ripe quota as a
// bar at the reset. Hand-drawn SVG: no grid lines, days marked by labels only.
import { useElementSize } from "@mantine/hooks";
import type { Forecast, UsageSample } from "../../api/client";
import { formatPercent } from "../../lib/labels";
import { axisLabels, rangeAtReset } from "../../lib/plans";
import { formatClock, formatDayClock } from "../../lib/time";

const PAD = { left: 28, right: 64, top: 26, bottom: 44 };

export function UsageChart({
  fromMs,
  toMs,
  nowMs,
  samples,
  forecast,
  height = 240,
}: {
  fromMs: number;
  toMs: number;
  nowMs: number;
  samples: UsageSample[];
  forecast: Forecast | null;
  height?: number;
}) {
  const { ref, width } = useElementSize();
  const w = Math.max(width, 280);
  const plotW = w - PAD.left - PAD.right;
  const plotH = height - PAD.top - PAD.bottom;
  const x = (ms: number) => PAD.left + ((ms - fromMs) / (toMs - fromMs)) * plotW;
  const y = (percent: number) => PAD.top + (1 - Math.min(100, Math.max(0, percent)) / 100) * plotH;

  const points = samples
    .filter((sample) => sample.takenAt != null && sample.usedPercent != null)
    .map((sample) => ({ ms: Date.parse(sample.takenAt!), used: sample.usedPercent! }))
    .filter((point) => point.ms >= fromMs && point.ms <= toMs);
  const last = points[points.length - 1];
  const usedNow = forecast?.usedPercent ?? last?.used ?? null;
  const nowX = x(Math.min(Math.max(nowMs, fromMs), toMs));
  const range = forecast != null ? rangeAtReset(forecast) : null;
  const median = forecast?.leftoverP50 != null ? 100 - forecast.leftoverP50 : null;
  const ripe = forecast?.spendablePercent ?? 0;
  const ripeFrom = forecast?.leftoverAtCaution != null ? 100 - forecast.leftoverAtCaution : null;
  const resetX = x(toMs);
  const labels = axisLabels(fromMs, toMs);

  return (
    <div ref={ref} className="p-chart">
      {width > 0 && (
        <svg width={w} height={height} role="img" aria-label={chartLabel(usedNow, range, ripe)}>
          {/* the plan limit */}
          <line x1={PAD.left} x2={resetX} y1={y(100)} y2={y(100)} className="p-limit" />
          <text x={PAD.left} y={y(100) - 8} className="p-t mono">
            100% plan limit
          </text>

          {/* the forecast range and its middle guess, from now to the reset */}
          {range != null && usedNow != null && nowMs < toMs && (
            <>
              <polygon
                className="p-range"
                points={`${nowX},${y(usedNow)} ${resetX},${y(range.high)} ${resetX},${y(range.low)}`}
              />
              {median != null && <line className="p-median" x1={nowX} y1={y(usedNow)} x2={resetX} y2={y(median)} />}
              <text x={resetX - 4} y={y(range.low) + 16} className="p-t p-t-dim" textAnchor="end">
                forecast {Math.round(range.low)}–{Math.round(range.high)}%
              </text>
            </>
          )}

          {/* the ripe quota at the reset */}
          {ripe > 0 && ripeFrom != null && (
            <>
              <rect className="p-ripe" x={resetX - 3} width={6} y={y(ripeFrom + ripe)} height={Math.max(2, y(ripeFrom) - y(ripeFrom + ripe))} />
              <text x={resetX - 12} y={y(ripeFrom + ripe) + 30} className="p-t p-t-acc mono" textAnchor="end">
                ripe {formatPercent(ripe)}
              </text>
              <text x={resetX - 12} y={y(ripeFrom + ripe) + 46} className="p-t p-t-dim" textAnchor="end">
                lost at the reset
              </text>
            </>
          )}

          {/* what was used so far */}
          {points.length > 1 && (
            <polyline className="p-used" points={points.map((point) => `${x(point.ms)},${y(point.used)}`).join(" ")} />
          )}

          {/* now */}
          {nowMs >= fromMs && nowMs <= toMs && (
            <>
              <line className="p-now" x1={nowX} x2={nowX} y1={y(100)} y2={PAD.top + plotH} />
              <text x={nowX + 8} y={y(100) + 14} className="p-t p-t-acc mono">
                now {formatClock(nowMs)}
              </text>
            </>
          )}
          {usedNow != null && (
            <>
              <circle cx={nowX} cy={y(usedNow)} r={4.5} className="p-dot" />
              <text x={nowX - 16} y={y(usedNow) - 10} className="p-t mono" textAnchor="end">
                {formatPercent(usedNow)}
              </text>
            </>
          )}

          {/* x axis: labels only, no grid */}
          <line className="p-axis" x1={PAD.left} x2={resetX} y1={PAD.top + plotH} y2={PAD.top + plotH} />
          <text x={PAD.left} y={height - 22} className="p-t p-t-dim mono">
            start
          </text>
          {labels
            .filter((label) => x(label.atMs) > PAD.left + 60 && x(label.atMs) < resetX - 30)
            .map((label) => (
              <text key={label.atMs} x={x(label.atMs)} y={height - 22} className="p-t p-t-dim mono" textAnchor="middle">
                {label.text}
              </text>
            ))}
          <text x={resetX} y={height - 6} className="p-t p-t-dim mono" textAnchor="end">
            reset {formatDayClock(toMs)}
          </text>
        </svg>
      )}
    </div>
  );
}

function chartLabel(used: number | null, range: { low: number; high: number } | null, ripe: number): string {
  const parts = [used != null ? `${formatPercent(used)} used so far` : "no readings"];
  if (range != null) {
    parts.push(`your own use is expected to end between ${Math.round(range.low)} and ${Math.round(range.high)}% at the reset`);
  }
  if (ripe > 0) {
    parts.push(`${formatPercent(ripe)} ripe`);
  }
  return parts.join(", ");
}
