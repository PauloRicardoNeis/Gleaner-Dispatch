// One window drawn as a bar from 0 to 100 percent: what is used now, where the owner's own use is
// expected to end at the reset (a range with a dot for the middle guess), what the app may spend
// now, and the reserve kept back at the end. Everything right of the range marker is leftover.
import { leftoverBarParts } from "../lib/forecast";
import type { BarSpan } from "../lib/forecast";
import type { Forecast } from "../api/client";
import { formatPercent } from "../lib/labels";

interface LeftoverBarProps {
  forecast: Forecast;
  /** Read by screen readers, e.g. "Claude Max 5x, 7-day window". */
  label: string;
}

export function LeftoverBar({ forecast, label }: LeftoverBarProps) {
  const parts = leftoverBarParts(forecast);

  return (
    <div className="leftover" role="img" aria-label={`${label}: ${describe(forecast)}`}>
      <div className="leftover-marker-row">
        {parts.endRange !== null && (
          <div
            className="leftover-range"
            style={spanStyle(parts.endRange)}
            title={`Your own use should end between ${formatPercent(parts.endRange.from)} and ${formatPercent(parts.endRange.to)}`}
          />
        )}
        {parts.endMedian !== null && <div className="leftover-median" style={{ left: `${parts.endMedian}%` }} />}
      </div>
      <div className="leftover-track">
        <div
          className="leftover-part leftover-used"
          style={spanStyle(parts.used)}
          title={`Used now: ${formatPercent(parts.used.to)}`}
        />
        {parts.spendable !== null && (
          <div
            className="leftover-part leftover-spendable"
            style={spanStyle(parts.spendable)}
            title={`Spendable now: ${formatPercent(forecast.spendablePercent ?? 0)}`}
          />
        )}
        <div
          className="leftover-part leftover-reserve"
          style={spanStyle(parts.reserve)}
          title={`Reserve: ${formatPercent(forecast.reservePercent ?? 0)}`}
        />
      </div>
      <div className="leftover-scale muted" aria-hidden="true">
        <span>0%</span>
        <span>50%</span>
        <span>100%</span>
      </div>
    </div>
  );
}

/** The key to the bar's colours; shown once per plan card. */
export function LeftoverLegend() {
  return (
    <ul className="legend muted">
      <li>
        <span className="swatch swatch-used" /> used now
      </li>
      <li>
        <span className="swatch swatch-range" /> where your own use should end (dot: most likely); right of it is
        leftover
      </li>
      <li>
        <span className="swatch swatch-spendable" /> spendable now
      </li>
      <li>
        <span className="swatch swatch-reserve" /> reserve kept for you
      </li>
    </ul>
  );
}

function spanStyle(span: BarSpan) {
  return { left: `${span.from}%`, width: `${Math.max(0, span.to - span.from)}%` };
}

function describe(forecast: Forecast): string {
  const parts = [`${formatPercent(forecast.usedPercent ?? 0)} used`];
  if (forecast.leftoverP10 != null && forecast.leftoverP50 != null && forecast.leftoverP90 != null) {
    parts.push(
      `leftover at the reset between ${formatPercent(forecast.leftoverP10)} and ${formatPercent(forecast.leftoverP90)}, most likely ${formatPercent(forecast.leftoverP50)}`,
    );
  }
  parts.push(`reserve ${formatPercent(forecast.reservePercent ?? 0)}`);
  parts.push(`spendable now ${formatPercent(forecast.spendablePercent ?? 0)}`);
  return parts.join(", ");
}
