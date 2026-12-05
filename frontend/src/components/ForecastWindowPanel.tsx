// One usage window on the forecast page: its state in plain words, the leftover bar, the four
// numbers that matter (used, leftover at the reset, reserve, spendable), the sentence the backend
// gives as the basis, and the forecast history chart.
import type { Forecast, WindowStatus } from "../api/client";
import { useForecastHistory } from "../api/queries";
import { forecastState, forecastStateLabel } from "../lib/forecast";
import type { ForecastState } from "../lib/forecast";
import { formatPercent, windowKindLabel } from "../lib/labels";
import type { ChartRange } from "../lib/ranges";
import { formatAgo, formatDateTime, formatResetsIn } from "../lib/time";
import { ErrorNotice } from "./ErrorNotice";
import { ForecastHistoryChart } from "./ForecastHistoryChart";
import { LeftoverBar } from "./LeftoverBar";

interface ForecastWindowPanelProps {
  planName: string;
  window: WindowStatus;
  range: ChartRange;
  nowMs: number;
}

export function ForecastWindowPanel({ planName, window, range, nowMs }: ForecastWindowPanelProps) {
  const kindLabel = windowKindLabel(window.kind);
  const forecast = window.forecast;

  return (
    <section className="window">
      <div className="window-title">
        <h3>{kindLabel}</h3>
        {forecast != null ? <StateBadge state={forecastState(forecast)} /> : <span className="badge">No forecast</span>}
      </div>

      {forecast != null ? (
        <>
          <LeftoverBar forecast={forecast} label={`${planName}, ${kindLabel}`} />
          <ForecastNumbers forecast={forecast} />
          {forecast.basis != null && <p className="forecast-basis">{capitalise(forecast.basis)}.</p>}
          <p className="window-meta muted">
            {forecast.resetsAt != null && <span>{capitalise(formatResetsIn(forecast.resetsAt, nowMs))}</span>}
            {forecast.computedAt != null && (
              <span title={formatDateTime(forecast.computedAt)}>· forecast made {formatAgo(forecast.computedAt, nowMs)}</span>
            )}
          </p>
        </>
      ) : (
        <p className="empty">
          {window.latest == null
            ? "No readings yet. Record one on the Usage page or wait for the next tick."
            : "No forecast yet. One is made on the next tick (every 15 minutes), as soon as the window's reset time is known."}
        </p>
      )}

      {window.windowId != null && <ForecastHistory windowId={window.windowId} range={range} />}
    </section>
  );
}

function StateBadge({ state }: { state: ForecastState }) {
  const className = state === "ok" ? "badge badge-success" : state === "protected" ? "badge" : "badge badge-warning";
  return <span className={className}>{forecastStateLabel(state)}</span>;
}

/** Used now, leftover at the reset, reserve, spendable now. */
function ForecastNumbers({ forecast }: { forecast: Forecast }) {
  const { leftoverP10: p10, leftoverP50: p50, leftoverP90: p90 } = forecast;
  return (
    <dl className="stats">
      <div className="stat">
        <dt>Used now</dt>
        <dd>{formatPercent(forecast.usedPercent ?? 0)}</dd>
      </div>
      <div className="stat">
        <dt>Left at the reset</dt>
        <dd>{p50 != null ? formatPercent(p50) : "unknown"}</dd>
        {p10 != null && p90 != null && (
          <dd className="stat-note muted">
            likely {formatPercent(p10)} to {formatPercent(p90)}
          </dd>
        )}
      </div>
      <div className="stat">
        <dt>Reserve</dt>
        <dd>{formatPercent(forecast.reservePercent ?? 0)}</dd>
      </div>
      <div className="stat stat-main">
        <dt>Spendable now</dt>
        <dd>{formatPercent(forecast.spendablePercent ?? 0)}</dd>
      </div>
    </dl>
  );
}

interface ForecastHistoryProps {
  windowId: string;
  range: ChartRange;
}

/** Loads the forecast history of one window and shows the chart, or says why there is none. */
function ForecastHistory({ windowId, range }: ForecastHistoryProps) {
  const history = useForecastHistory(windowId, range.hours);

  if (history.isPending) {
    return <p className="chart-placeholder muted">Loading history…</p>;
  }
  if (history.isError) {
    return <ErrorNotice what="the forecast history of this window" error={history.error} />;
  }
  if (history.data.forecasts.length === 0) {
    return <p className="chart-placeholder muted">No forecasts in the last {range.words}.</p>;
  }
  return <ForecastHistoryChart series={history.data} range={range} />;
}

function capitalise(text: string): string {
  return text.charAt(0).toUpperCase() + text.slice(1);
}
