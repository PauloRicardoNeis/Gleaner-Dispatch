// The row of buttons that filters the backlog by status. Each button shows how many tasks it has.
import type { Task } from "../api/client";
import { countByStatus, FILTER_STATUSES, statusLabel } from "../lib/tasks";
import type { TaskStatus } from "../lib/tasks";

interface StatusFilterProps {
  tasks: Task[];
  /** null = all statuses. */
  value: TaskStatus | null;
  onChange: (status: TaskStatus | null) => void;
}

export function StatusFilter({ tasks, value, onChange }: StatusFilterProps) {
  const counts = countByStatus(tasks);

  return (
    <div className="filter-bar" role="group" aria-label="Filter by status">
      <button type="button" className="range-button" aria-pressed={value === null} onClick={() => onChange(null)}>
        All <span className="filter-count">{tasks.length}</span>
      </button>
      {FILTER_STATUSES.map((status) => (
        <button
          key={status}
          type="button"
          className="range-button"
          aria-pressed={value === status}
          onClick={() => onChange(status)}
        >
          {statusLabel(status)} <span className="filter-count">{counts.get(status) ?? 0}</span>
        </button>
      ))}
    </div>
  );
}
