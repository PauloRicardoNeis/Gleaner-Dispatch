// The "Runs" card of the runs page: loads the run list (GET /api/runs, every 5 s while a run is
// active) and the task titles, and shows the table.
import { useRuns } from "../api/dispatchQueries";
import { useTasks } from "../api/queries";
import { hasActiveRun } from "../lib/runs";
import { taskTitles } from "../lib/tasks";
import { ErrorNotice } from "./ErrorNotice";
import { RunsTable } from "./RunsTable";

interface RunsCardProps {
  nowMs: number;
}

export function RunsCard({ nowMs }: RunsCardProps) {
  const runs = useRuns();
  const tasks = useTasks();
  const active = hasActiveRun(runs.data);

  return (
    <section className="card">
      <div className="card-header">
        <h2>Runs</h2>
        <span className="muted">
          {active ? "A run is active: this list reloads every 5 seconds." : "Newest first. Click a run for its details."}
        </span>
      </div>
      {runs.isPending && <p className="muted">Loading runs…</p>}
      {runs.isError && <ErrorNotice what="the runs" error={runs.error} />}
      {runs.isSuccess && runs.data.length === 0 && (
        <p className="empty">
          No runs yet. In live mode the dispatcher starts them; "Run now" on the Backlog page starts one by hand.
        </p>
      )}
      {runs.isSuccess && runs.data.length > 0 && (
        // The clock ticks every 30 s; the time of the last reload keeps an active run's duration fresher.
        <RunsTable runs={runs.data} titles={taskTitles(tasks.data)} nowMs={Math.max(nowMs, runs.dataUpdatedAt)} />
      )}
    </section>
  );
}
