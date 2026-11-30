// The plans card of the settings page: every plan from config/plans.yaml with its cost, its
// usage windows and its caution settings (how careful the app is with that plan's leftover).
import type { PlanStatus } from "../api/client";
import { windowKindLabel } from "../lib/labels";

interface PlansCardProps {
  plans: PlanStatus[];
}

export function PlansCard({ plans }: PlansCardProps) {
  return (
    <section className="card">
      <div className="card-header">
        <h2>Plans and caution</h2>
        <span className="muted">
          Spendable = the forecast at the trusted percentile minus a reserve that slides from "start" to "floor".
        </span>
      </div>
      {plans.length === 0 ? (
        <p className="empty">No plans yet. Add your subscriptions to config/plans.yaml and restart.</p>
      ) : (
        <div className="table-scroll">
          <table className="table">
            <thead>
              <tr>
                <th>Plan</th>
                <th>Provider</th>
                <th>Cost per month</th>
                <th>Windows</th>
                <th>Trusted percentile</th>
                <th>Reserve at start</th>
                <th>Floor at reset</th>
                <th>Protected hours</th>
              </tr>
            </thead>
            <tbody>
              {plans.map(({ plan, windows }) => (
                <tr key={plan?.id}>
                  <td>
                    {plan?.name} <code className="muted">{plan?.id}</code>
                  </td>
                  <td>{plan?.provider}</td>
                  <td>{plan?.monthlyCost != null ? `${plan.monthlyCost} ${plan.currency ?? ""}` : ""}</td>
                  <td>{(windows ?? []).map((window) => windowKindLabel(window.kind)).join(", ")}</td>
                  <td>p{plan?.caution?.percentile}</td>
                  <td>{plan?.caution?.startReserve}%</td>
                  <td>{plan?.caution?.floor}%</td>
                  <td>{plan?.caution?.protectedHours} h</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </section>
  );
}
