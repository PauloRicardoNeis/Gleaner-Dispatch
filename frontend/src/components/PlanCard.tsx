// One card per plan (subscription): its name, provider and cost, then one panel per usage window.
import type { PlanStatus } from "../api/client";
import type { ChartRange } from "../lib/ranges";
import { WindowPanel } from "./WindowPanel";

interface PlanCardProps {
  planStatus: PlanStatus;
  range: ChartRange;
  nowMs: number;
}

export function PlanCard({ planStatus, range, nowMs }: PlanCardProps) {
  const plan = planStatus.plan;
  const planName = plan?.name ?? plan?.id ?? "Plan";
  const windows = planStatus.windows ?? [];

  return (
    <section className="card">
      <div className="card-header">
        <h2>{planName}</h2>
        <span className="muted">
          {plan?.provider}
          {plan?.monthlyCost != null && ` · ${plan.monthlyCost} ${plan.currency ?? ""} per month`}
        </span>
      </div>
      {windows.length === 0 ? (
        <p className="empty">This plan has no usage windows in config/plans.yaml.</p>
      ) : (
        <div className="window-grid">
          {windows.map((window) => (
            <WindowPanel key={window.windowId} planName={planName} window={window} range={range} nowMs={nowMs} />
          ))}
        </div>
      )}
    </section>
  );
}
