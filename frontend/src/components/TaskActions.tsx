// The status buttons of one task: approve, pause, resume, cancel. Only the ones that fit the
// task's status are shown; cancel asks first because it cannot be undone from the dashboard.
import type { Task } from "../api/client";
import { useTaskAction } from "../api/queries";
import { actionLabel, actionsFor } from "../lib/tasks";
import type { TaskAction } from "../lib/tasks";

interface TaskActionsProps {
  taskId: string;
  title: string;
  status: Task["status"];
}

export function TaskActions({ taskId, title, status }: TaskActionsProps) {
  const taskAction = useTaskAction(taskId);
  const actions = actionsFor(status);

  function run(action: TaskAction) {
    if (action === "cancel" && !window.confirm(`Cancel "${title}"? It will not run, and this cannot be undone here.`)) {
      return;
    }
    taskAction.mutate(action);
  }

  return (
    <div className="task-actions">
      {actions.map((action) => (
        <button
          key={action}
          type="button"
          className={action === "approve" ? "button-small button-small-primary" : "button-small"}
          disabled={taskAction.isPending}
          onClick={() => run(action)}
        >
          {actionLabel(action, status)}
        </button>
      ))}
      {taskAction.isError && (
        <span className="inline-error" role="alert">
          {taskAction.error.message}
        </span>
      )}
    </div>
  );
}
