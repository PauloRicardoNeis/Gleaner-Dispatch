// Pure helpers for the dispatch part of the runs page: a readable sentence per decision, a plain
// sentence for a plan's budget, and the decision history grouped by tick. Tested in dispatch.test.ts.
import type { DispatchDecision, DispatchStatus, PlanDispatch } from "../api/client";
import { formatPercent, windowKindLabel } from "./labels";

/** "DRY_RUN" → "Dry run", "LIVE" → "Live". */
export function modeLabel(mode: DispatchStatus["mode"]): string {
  switch (mode) {
    case "DRY_RUN":
      return "Dry run";
    case "LIVE":
      return "Live";
    default:
      return "Unknown mode";
  }
}

/** The short word on the chip in front of a decision. */
export function outcomeLabel(outcome: DispatchDecision["decision"]): string {
  switch (outcome) {
    case "WOULD_RUN":
      return "Would run";
    case "LAUNCHED":
      return "Started";
    case "SKIPPED":
      return "Skipped";
    case "IDLE":
      return "Idle";
    default:
      return "Unknown";
  }
}

/**
 * One decision as a sentence, for example
 * "Would run 'Write tests' on claude-code-local, estimate 6%, spendable 9%" or
 * "Skipped 'Big refactor': plan claude-max has 3% spendable, the task needs 12%".
 * Fields the backend left out are simply not mentioned.
 */
export function decisionSentence(decision: DispatchDecision): string {
  const task = `'${decision.taskTitle ?? decision.taskId ?? "a task"}'`;
  const reason = decision.reason ?? "";

  switch (decision.decision) {
    case "WOULD_RUN":
    case "LAUNCHED": {
      const verb = decision.decision === "WOULD_RUN" ? "Would run" : "Started";
      const parts = [`${verb} ${task} on ${decision.executorId ?? "an executor"}`];
      if (decision.estimatePercent != null) {
        parts.push(`estimate ${formatPercent(decision.estimatePercent)}`);
      }
      if (decision.spendableBefore != null) {
        parts.push(`spendable ${formatPercent(decision.spendableBefore)}`);
      }
      return parts.join(", ");
    }
    case "SKIPPED":
      return reason !== "" ? `Skipped ${task}: ${reason}` : `Skipped ${task}`;
    case "IDLE":
      return reason !== "" ? `Nothing to do: ${reason}` : "Nothing to do";
    default:
      return reason !== "" ? `${task}: ${reason}` : task;
  }
}

/** A plan's budget in plain words: how much may be handed out now, or what blocks the plan. */
export function budgetSentence(plan: PlanDispatch): string {
  const budget = plan.budgetPercent ?? 0;
  const reason = plan.budgetReason ?? "";
  if (budget <= 0) {
    return reason !== "" ? `Nothing to hand out now: ${reason}.` : "Nothing to hand out now.";
  }
  const longest = (plan.windows ?? []).find((window) => window.longest === true);
  const windowName = longest != null ? `the ${windowKindLabel(longest.kind).toLowerCase()}` : "its longest window";
  return `Tasks may use up to ${formatPercent(budget)} of ${windowName} now.`;
}

/**
 * The "Why now" line of a run, from the dispatcher decision that started it. The backend records
 * the run's id on that decision, so the match is exact. A run that no decision names was started
 * by hand ("Run now"), before decisions recorded their run, or so long ago that its decision has
 * been deleted; nothing is guessed from times.
 */
export function whyNow(decision: DispatchDecision | null | undefined): string {
  if (decision == null) {
    return "no dispatcher decision names this run: started by hand, or before decisions recorded their run";
  }
  const reason = decision.reason?.trim() ?? "";
  return reason !== "" ? reason : "ripe quota was open and it was next in line";
}

/** The decisions of one dispatcher pass. */
export interface DecisionTick {
  tick: number;
  at: string | undefined;
  mode: DispatchDecision["mode"];
  decisions: DispatchDecision[];
}

/**
 * Groups decisions by pass. The backend sends them newest first; the groups keep that order, and
 * inside a group the decisions are put back in the order the tasks were looked at (by id).
 */
export function groupByTick(decisions: DispatchDecision[]): DecisionTick[] {
  const groups: DecisionTick[] = [];
  for (const decision of decisions) {
    const tick = decision.tick ?? 0;
    let group = groups.find((candidate) => candidate.tick === tick);
    if (group === undefined) {
      group = { tick, at: decision.at, mode: decision.mode, decisions: [] };
      groups.push(group);
    }
    group.decisions.push(decision);
  }
  for (const group of groups) {
    group.decisions.sort((a, b) => (a.id ?? 0) - (b.id ?? 0));
  }
  return groups;
}
