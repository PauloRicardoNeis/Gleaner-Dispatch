// One card per plan on the forecast page: what the plan may spend right now (its tightest
// window), its caution settings, then one panel per usage window.
import type { PlanStatus } from "../api/client";
import { planSpendable } from "../lib/forecast";
import { formatPercent } from "../lib/labels";
import type { ChartRange } from "../lib/ranges";
import { CautionSummary } from "./CautionSummary";
import { ForecastWindowPanel } from "./ForecastWindowPanel";
import { LeftoverLegend } from "./LeftoverBar";

interface ForecastPlanCardProps {
  planStatus: PlanStatus;
  range: ChartRange;
  nowMs: number;
}

export function ForecastPlanCard({ planStatus, range, nowMs }: ForecastPlanCardProps) {
  const plan = planStatus.plan;
  const planName = plan?.name ?? plan?.id ?? "Plan";
  const windows = planStatus.windows ?? [];
  const spendable = planSpendable(windows, nowMs);

  return (
    <section className="card">
      <div className="card-header">
        <h2>{planName}</h2>
        <span className="muted">{plan?.provider}</span>
      </div>

      <div className="plan-summary">
        <div className="plan-spendable">
          <span className="muted">Spendable now</span>
          <strong className={spendable.percent > 0 ? "plan-spendable-value" : "plan-spendable-value is-zero"}>
            {formatPercent(spendable.percent)}
          </strong>
          <span className="muted">{spendable.reason}</span>
        </div>
        {plan?.caution != null && <CautionSummary caution={plan.caution} />}
      </div>

      {windows.length === 0 ? (
        <p className="empty">This plan has no usage windows in config/plans.yaml.</p>
      ) : (
        <>
          <div className="window-grid">
            {windows.map((window) => (
              <ForecastWindowPanel
                key={window.windowId}
                planName={planName}
                window={window}
                range={range}
                nowMs={nowMs}
              />
            ))}
          </div>
          <LeftoverLegend />
        </>
      )}
    </section>
  );
}
