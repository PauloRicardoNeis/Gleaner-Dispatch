// Usage page: one card per plan with the latest reading and a chart per window, a form to record
// a reading by hand, and the scheduler's recent activity. Data reloads every 60 seconds.
import { useState } from "react";
import { useStatus } from "../api/queries";
import { ActivityPanel } from "../components/ActivityPanel";
import { ErrorNotice } from "../components/ErrorNotice";
import { ManualReadingForm } from "../components/ManualReadingForm";
import { PlanCard } from "../components/PlanCard";
import { RangePicker } from "../components/RangePicker";
import { DEFAULT_CHART_RANGE } from "../lib/ranges";
import { useNow } from "../lib/useNow";

export function UsagePage() {
  const [range, setRange] = useState(DEFAULT_CHART_RANGE);
  const status = useStatus();
  const nowMs = useNow();

  return (
    <>
      <div className="page-header">
        <h1>Usage</h1>
        <RangePicker value={range} onChange={setRange} />
      </div>

      {status.isPending && <p className="muted">Loading…</p>}
      {status.isError && <ErrorNotice what="the usage status" error={status.error} />}
      {status.isSuccess && (
        <div className="usage-layout">
          <div className="usage-main">
            {(status.data.plans ?? []).length === 0 && (
              <p className="card empty">No plans yet. Add your subscriptions to config/plans.yaml and restart.</p>
            )}
            {(status.data.plans ?? []).map((planStatus) => (
              <PlanCard key={planStatus.plan?.id} planStatus={planStatus} range={range} nowMs={nowMs} />
            ))}
            <ManualReadingForm plans={status.data.plans ?? []} />
          </div>
          <ActivityPanel lastTickAt={status.data.lastTickAt} nowMs={nowMs} />
        </div>
      )}
    </>
  );
}
