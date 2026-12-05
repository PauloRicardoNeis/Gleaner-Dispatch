// The "Dispatch now" card of the runs page: a note about dry-run mode, every plan as the
// dispatcher sees it, what the latest pass decided, and the decision history.
// Data comes from GET /api/dispatch; the run list says which run keeps a plan busy.
import { useDispatch, useRuns } from "../api/dispatchQueries";
import { activeRunIdByPlan } from "../lib/runs";
import { formatAgo, formatDateTime } from "../lib/time";
import { DecisionHistory } from "./DecisionHistory";
import { DecisionList } from "./DecisionList";
import { DispatchPlanRow } from "./DispatchPlanRow";
import { ErrorNotice } from "./ErrorNotice";

interface DispatchCardProps {
  nowMs: number;
}

export function DispatchCard({ nowMs }: DispatchCardProps) {
  const dispatch = useDispatch();
  const activeRuns = activeRunIdByPlan(useRuns().data);

  return (
    <section className="card">
      <div className="card-header">
        <h2>Dispatch now</h2>
        {dispatch.isSuccess && (
          <span className="muted">
            {dispatch.data.lastDecisionAt != null
              ? `Last pass ${formatAgo(dispatch.data.lastDecisionAt, nowMs)} (${formatDateTime(dispatch.data.lastDecisionAt)}). A pass runs on every scheduler tick.`
              : "The dispatcher has not run yet. The first tick comes 10 seconds after startup."}
          </span>
        )}
      </div>

      {dispatch.isPending && <p className="muted">Loading…</p>}
      {dispatch.isError && <ErrorNotice what="the dispatch state" error={dispatch.error} />}
      {dispatch.isSuccess && (
        <>
          {dispatch.data.mode !== "LIVE" && (
            <p className="notice notice-info notice-flush">
              <strong>Dry run: nothing is started.</strong>
              <span>
                The dispatcher only writes down what it would run. To let it start runs, set{" "}
                <code>gleaner.dispatch.mode: live</code> in <code>backend/src/main/resources/application.yaml</code> and
                restart the backend. "Run now" on the Backlog page starts a run in either mode.
              </span>
            </p>
          )}

          <ul className="dispatch-plans">
            {(dispatch.data.plans ?? []).map((plan) => (
              <DispatchPlanRow
                key={plan.planId}
                plan={plan}
                allPaused={dispatch.data.paused === true}
                activeRunId={activeRuns.get(plan.planId ?? "")}
              />
            ))}
          </ul>
          {(dispatch.data.plans ?? []).length === 0 && (
            <p className="empty">No plans yet. Add your subscriptions to config/plans.yaml and restart.</p>
          )}

          <h3 className="section-title">Latest pass</h3>
          {(dispatch.data.decisions ?? []).length === 0 ? (
            <p className="empty">No decisions yet.</p>
          ) : (
            <DecisionList decisions={dispatch.data.decisions ?? []} />
          )}

          <DecisionHistory />
        </>
      )}
    </section>
  );
}
