// The "Run now" question under a ready task: it says what will happen, lets you pick an executor
// from the task's route (default: the first one), and starts the run with
// POST /api/tasks/{id}/run-now. Afterwards it links to the new run.
import { useState } from "react";
import { Link } from "react-router";
import type { Task } from "../api/client";
import { useRunNow } from "../api/dispatchQueries";
import { useRoutes } from "../api/queries";

interface RunNowPanelProps {
  task: Task;
  onClose: () => void;
}

export function RunNowPanel({ task, onClose }: RunNowPanelProps) {
  // "" = let the backend take the first executor of the route.
  const [executorId, setExecutorId] = useState("");
  const routes = useRoutes();
  const runNow = useRunNow(task.id ?? "");
  const executors = (routes.data ?? []).find((route) => route.id === task.routeId)?.executors ?? [];

  if (runNow.isSuccess) {
    return (
      <div className="task-detail run-now" role="status">
        <p>
          Run #{runNow.data.id} was started on {runNow.data.executorId}.{" "}
          <Link to={`/runs/${runNow.data.id}`}>Open run #{runNow.data.id}</Link>
        </p>
        <div className="form-buttons">
          <button type="button" className="button-small" onClick={onClose}>
            Close
          </button>
        </div>
      </div>
    );
  }

  return (
    <div className="task-detail run-now">
      <p>
        <strong>Start "{task.title}" now?</strong> This starts a real agent run at once and uses quota, whatever the
        forecast says and also in dry-run mode.
      </p>
      <label className="field run-now-field">
        <span>Executor</span>
        <select name="executorId" value={executorId} onChange={(event) => setExecutorId(event.target.value)}>
          <option value="">First on route {task.routeId ?? "(none)"}</option>
          {executors.map((executor) => (
            <option key={executor.id} value={executor.id}>
              {executor.id} (plan {executor.planId})
            </option>
          ))}
        </select>
      </label>
      <div className="form-buttons">
        <button
          type="button"
          className="button-small button-small-primary"
          disabled={runNow.isPending}
          onClick={() => runNow.mutate(executorId === "" ? undefined : executorId)}
        >
          {runNow.isPending ? "Starting…" : "Start run"}
        </button>
        <button type="button" className="button-small" disabled={runNow.isPending} onClick={onClose}>
          Do not run
        </button>
      </div>
      {runNow.isError && (
        <p className="inline-error" role="alert">
          {runNow.error.message}
        </p>
      )}
    </div>
  );
}
