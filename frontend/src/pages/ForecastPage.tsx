// Forecast page: per plan, how much quota is expected to be left unused at each window's reset
// and how much of it the app may spend now. Data comes from GET /api/status (the latest forecast
// of every window) and reloads every 60 seconds.
import { useState } from "react";
import type { PlanStatus } from "../api/client";
import { useStatus } from "../api/queries";
import { ErrorNotice } from "../components/ErrorNotice";
import { ForecastPlanCard } from "../components/ForecastPlanCard";
import { RangePicker } from "../components/RangePicker";
import { CHART_RANGES, DEFAULT_CHART_RANGE } from "../lib/ranges";
import { useNow } from "../lib/useNow";

export function ForecastPage() {
  // The history charts start on 7 days: the weekly windows are the ones that decide most.
  const [range, setRange] = useState(CHART_RANGES[1] ?? DEFAULT_CHART_RANGE);
  const status = useStatus();
  const nowMs = useNow();

  return (
    <>
      <div className="page-header">
        <h1>Forecast</h1>
        <RangePicker value={range} onChange={setRange} />
      </div>

      {status.isPending && <p className="muted">Loading…</p>}
      {status.isError && <ErrorNotice what="the forecast" error={status.error} />}
      {status.isSuccess && (
        <div className="stack">
          {(status.data.plans ?? []).length === 0 && (
            <p className="card empty">No plans yet. Add your subscriptions to config/plans.yaml and restart.</p>
          )}
          {hasColdStart(status.data.plans ?? []) && (
            <p className="notice notice-info">
              <strong>Some windows are still in cold start.</strong>
              <span>
                The forecast learns your normal use from the readings. Until a window has 24 hours of readings (at
                least 12 pairs), nothing of it is spendable; a rough range may already be shown. Nothing to do but
                keep the app running.
              </span>
            </p>
          )}
          {(status.data.plans ?? []).map((planStatus) => (
            <ForecastPlanCard key={planStatus.plan?.id} planStatus={planStatus} range={range} nowMs={nowMs} />
          ))}
        </div>
      )}
    </>
  );
}

/** True when a window has no forecast yet or its forecast says cold start. */
function hasColdStart(plans: PlanStatus[]): boolean {
  return plans.some((planStatus) =>
    (planStatus.windows ?? []).some((window) => window.forecast == null || window.forecast.status === "COLD_START"),
  );
}
