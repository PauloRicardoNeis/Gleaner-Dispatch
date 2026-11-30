// The usage of the run's plan when the run began and when it ended, one row per window.
// The numbers are the latest readings at those moments, so they can be one scheduler tick old.
import type { WindowUsage } from "../api/client";
import { formatPercent } from "../lib/labels";
import { usageRows } from "../lib/runs";

interface RunUsageTableProps {
  before: WindowUsage[] | null | undefined;
  after: WindowUsage[] | null | undefined;
}

export function RunUsageTable({ before, after }: RunUsageTableProps) {
  const rows = usageRows(before, after);

  if (rows.length === 0) {
    return <p className="empty">No usage readings were stored with this run.</p>;
  }
  return (
    <div className="table-scroll">
      <table className="table">
        <thead>
          <tr>
            <th>Window</th>
            <th>Used before</th>
            <th>Used after</th>
            <th>Change</th>
          </tr>
        </thead>
        <tbody>
          {rows.map((row) => (
            <tr key={row.windowId}>
              <td>
                <code>{row.windowId}</code>
              </td>
              <td>{row.before != null ? formatPercent(row.before) : "no reading"}</td>
              <td>{row.after != null ? formatPercent(row.after) : after == null ? "run not over" : "no reading"}</td>
              <td>{row.change != null ? `${row.change > 0 ? "+" : ""}${formatPercent(row.change)}` : ""}</td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}
