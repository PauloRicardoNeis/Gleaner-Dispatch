// The coloured chip with a run's status: queued, running, succeeded, failed, timed out, cancelled.
import type { Run } from "../api/client";
import { runStatusLabel } from "../lib/runs";

interface RunStatusChipProps {
  status: Run["status"];
}

export function RunStatusChip({ status }: RunStatusChipProps) {
  return <span className={chipClass(status)}>{runStatusLabel(status)}</span>;
}

function chipClass(status: Run["status"]): string {
  switch (status) {
    case "RUNNING":
      return "badge badge-accent";
    case "SUCCEEDED":
      return "badge badge-success";
    case "FAILED":
    case "TIMED_OUT":
      return "badge badge-error";
    case "CANCELLED":
      return "badge badge-warning";
    default:
      return "badge";
  }
}
