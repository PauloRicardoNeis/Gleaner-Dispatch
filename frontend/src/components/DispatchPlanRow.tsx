// One plan in the "Dispatch now" card: paused or not (with its own pause button), busy or not,
// the budget in percent with its reason in plain words, and each window's part in that budget.
import { Link } from "react-router";
import type { PlanDispatch } from "../api/client";
import { budgetSentence } from "../lib/dispatch";
import { formatPercent, windowKindLabel } from "../lib/labels";
import { PauseButton } from "./PauseButton";

interface DispatchPlanRowProps {
  plan: PlanDispatch;
  /** True while "pause everything" is on. */
  allPaused: boolean;
  /** The plan's queued or running run from the run list, if it has one. */
  activeRunId?: number;
}

export function DispatchPlanRow({ plan, allPaused, activeRunId }: DispatchPlanRowProps) {
  // plan.pause is the plan's own pause; plan.paused is also true under "pause everything".
  const ownPause = plan.pause != null;
  const budget = plan.budgetPercent ?? 0;
  // The run list reloads every 5 s while a run is active, so it knows first that a plan is busy.
  const busy = plan.busy === true || activeRunId != null;

  return (
    <li className="dispatch-plan" data-plan-id={plan.planId}>
      <div className="dispatch-plan-main">
        <div className="task-head">
          <strong>{plan.name ?? plan.planId}</strong>
          {ownPause && (
            <span className="badge badge-error" title={plan.pause?.reason ?? undefined}>
              Paused
            </span>
          )}
          {!ownPause && allPaused && <span className="badge badge-error">Paused with everything</span>}
          {!ownPause && !allPaused && <span className="badge badge-success">Gets tasks</span>}
          {busy ? (
            <span className="badge badge-accent" title="One run per plan at a time">
              Busy: a run is in progress
            </span>
          ) : (
            <span className="badge">Free</span>
          )}
          {activeRunId != null && <Link to={`/runs/${activeRunId}`}>run #{activeRunId}</Link>}
        </div>
        <p className="dispatch-budget">
          <span className={budget > 0 ? "dispatch-budget-value" : "dispatch-budget-value is-zero"}>
            {formatPercent(budget)}
          </span>{" "}
          budget. {budgetSentence(plan)}
          {ownPause && plan.pause?.reason != null && plan.pause.reason !== "" && ` Pause reason: ${plan.pause.reason}.`}
        </p>
        <ul className="task-facts muted dispatch-windows">
          {(plan.windows ?? []).map((window) => (
            <li key={window.windowId}>
              {windowKindLabel(window.kind)}: {window.open === true ? "open" : "closed"}
              {window.note != null && window.note !== "" && ` (${window.note})`}
            </li>
          ))}
        </ul>
      </div>
      <div className="task-actions">
        <PauseButton planId={plan.planId} planName={plan.name} paused={ownPause} size="small" />
      </div>
    </li>
  );
}
