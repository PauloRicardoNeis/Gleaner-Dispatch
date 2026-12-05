// The decisions of one dispatcher pass as a readable list: a chip with the outcome, then a
// sentence such as "Would run 'Write tests' on claude-code-local, estimate 6%, spendable 9%".
import type { DispatchDecision } from "../api/client";
import { decisionSentence, outcomeLabel } from "../lib/dispatch";

interface DecisionListProps {
  decisions: DispatchDecision[];
}

export function DecisionList({ decisions }: DecisionListProps) {
  return (
    <ul className="decision-list">
      {decisions.map((decision) => (
        <li key={decision.id} className="decision">
          <span className={outcomeBadgeClass(decision.decision)}>{outcomeLabel(decision.decision)}</span>
          <span>
            {decisionSentence(decision)}
            {picked(decision) && decision.reason != null && <span className="muted"> ({decision.reason})</span>}
          </span>
        </li>
      ))}
    </ul>
  );
}

/** For a picked task the sentence has the numbers; the reason (why this executor) follows in grey. */
function picked(decision: DispatchDecision): boolean {
  return decision.decision === "WOULD_RUN" || decision.decision === "LAUNCHED";
}

function outcomeBadgeClass(outcome: DispatchDecision["decision"]): string {
  switch (outcome) {
    case "WOULD_RUN":
      return "badge badge-accent";
    case "LAUNCHED":
      return "badge badge-success";
    case "SKIPPED":
      return "badge badge-warning";
    default:
      return "badge";
  }
}
