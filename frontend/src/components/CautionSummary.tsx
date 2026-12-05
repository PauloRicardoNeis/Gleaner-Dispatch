// A plan's caution settings (the `caution:` block of config/plans.yaml) as four labelled values.
import type { Plan } from "../api/client";

interface CautionSummaryProps {
  caution: NonNullable<Plan["caution"]>;
}

export function CautionSummary({ caution }: CautionSummaryProps) {
  return (
    <dl className="caution" title="From the caution block of this plan in config/plans.yaml">
      <div>
        <dt>Trusts</dt>
        <dd>p{caution.percentile ?? 0} forecast</dd>
      </div>
      <div>
        <dt>Reserve at start</dt>
        <dd>{caution.startReserve ?? 0}%</dd>
      </div>
      <div>
        <dt>Floor at reset</dt>
        <dd>{caution.floor ?? 0}%</dd>
      </div>
      <div>
        <dt>Protected</dt>
        <dd>{(caution.protectedHours ?? 0) > 0 ? `last ${caution.protectedHours} h` : "none"}</dd>
      </div>
    </dl>
  );
}
