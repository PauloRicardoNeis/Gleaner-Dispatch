// The opened part of a task row: the full prompt, the YAML file it lives in, and the remaining
// fields that do not fit on the row.
import type { Task } from "../api/client";
import { codeLabel } from "../lib/tasks";
import { formatDateTime } from "../lib/time";

interface TaskDetailProps {
  task: Task;
}

export function TaskDetail({ task }: TaskDetailProps) {
  return (
    <div className="task-detail">
      <h4>Prompt</h4>
      <pre className="task-prompt">{task.prompt}</pre>
      <dl className="detail-list">
        <div>
          <dt>File</dt>
          <dd>
            <code>config/tasks/{task.file}</code>
          </dd>
        </div>
        <div>
          <dt>Id</dt>
          <dd>
            <code>{task.id}</code>
          </dd>
        </div>
        <div>
          <dt>Written by</dt>
          <dd>{task.source === "API" ? "the API (this form or an agent)" : "hand (YAML file)"}</dd>
        </div>
        {task.workspace?.baseBranch != null && (
          <div>
            <dt>Base branch</dt>
            <dd>
              <code>{task.workspace.baseBranch}</code>
            </dd>
          </div>
        )}
        {task.parentTaskId != null && (
          <div>
            <dt>Filed by</dt>
            <dd>
              <code>{task.parentTaskId}</code>
            </dd>
          </div>
        )}
        {task.spawn != null && (
          <div>
            <dt>Files follow-up tasks</dt>
            <dd>
              into {codeLabel(task.spawn.tier)}, route {task.spawn.routeId ?? "default"}
              {task.spawn.needsReview === true ? ", waiting for review" : ""}
            </dd>
          </div>
        )}
        {task.createdAt != null && (
          <div>
            <dt>Created</dt>
            <dd>{formatDateTime(task.createdAt)}</dd>
          </div>
        )}
        {task.updatedAt != null && (
          <div>
            <dt>Last change</dt>
            <dd>{formatDateTime(task.updatedAt)}</dd>
          </div>
        )}
      </dl>
    </div>
  );
}
