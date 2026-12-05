// One usage window of a plan: the latest reading as a meter, when and where it was read,
// and the usage-over-time chart for the selected range.
//
// Note on `!= null`: the backend sends missing values as JSON null, while the generated types say
// "optional" (undefined). `!= null` is true for neither, so it covers both.
import type { UsageSample, WindowStatus } from "../api/client";
import { useSamples } from "../api/queries";
import { formatPercent, sourceLabel, windowKindLabel } from "../lib/labels";
import type { ChartRange } from "../lib/ranges";
import { formatAgo, formatDateTime, formatResetsIn, isStale } from "../lib/time";
import { ErrorNotice } from "./ErrorNotice";
import { UsageChart } from "./UsageChart";
import { UsageMeter } from "./UsageMeter";

interface WindowPanelProps {
  planName: string;
  window: WindowStatus;
  range: ChartRange;
  nowMs: number;
}

export function WindowPanel({ planName, window, range, nowMs }: WindowPanelProps) {
  const kindLabel = windowKindLabel(window.kind);
  const latest = window.latest;

  return (
    <section className="window">
      <div className="window-title">
        <h3>{kindLabel}</h3>
        <code className="muted">{window.windowId}</code>
      </div>

      {latest?.usedPercent != null && latest.takenAt != null && window.windowId != null ? (
        <>
          <LatestReading
            meterLabel={`${planName}, ${kindLabel}`}
            usedPercent={latest.usedPercent}
            takenAt={latest.takenAt}
            resetsAt={latest.resetsAt}
            source={latest.source}
            nowMs={nowMs}
          />
          <WindowChart windowId={window.windowId} range={range} />
        </>
      ) : (
        <p className="empty">No readings yet. Record one below or wait for the next tick.</p>
      )}
    </section>
  );
}

interface LatestReadingProps {
  meterLabel: string;
  usedPercent: number;
  takenAt: string;
  resetsAt: string | null | undefined;
  source: UsageSample["source"];
  nowMs: number;
}

/** The big percentage, the meter, and the line saying how old the reading is. */
function LatestReading({ meterLabel, usedPercent, takenAt, resetsAt, source, nowMs }: LatestReadingProps) {
  return (
    <>
      <div className="window-reading">
        <span className="window-percent">{formatPercent(usedPercent)}</span>
        <span className="muted">used</span>
        <span className="window-reset">
          {resetsAt != null ? formatResetsIn(resetsAt, nowMs) : "reset time unknown"}
        </span>
      </div>
      <UsageMeter usedPercent={usedPercent} label={meterLabel} />
      <p className="window-meta muted">
        <span title={formatDateTime(takenAt)}>
          Read {formatAgo(takenAt, nowMs)} · {sourceLabel(source)}
        </span>
        {isStale(takenAt, nowMs) && (
          <span className="badge badge-warning" title="The latest reading is more than 30 minutes old">
            ⚠ Stale
          </span>
        )}
      </p>
    </>
  );
}

interface WindowChartProps {
  windowId: string;
  range: ChartRange;
}

/** Loads the samples of one window and shows the chart, or says why there is none. */
function WindowChart({ windowId, range }: WindowChartProps) {
  const samples = useSamples(windowId, range.hours);

  if (samples.isPending) {
    return <p className="chart-placeholder muted">Loading chart…</p>;
  }
  if (samples.isError) {
    return <ErrorNotice what="the readings of this window" error={samples.error} />;
  }
  if (samples.data.samples.length === 0) {
    return <p className="chart-placeholder muted">No readings in the last {range.words}.</p>;
  }
  return <UsageChart series={samples.data} range={range} />;
}
