// The "Add task" form: POST /api/tasks, which writes config/tasks/<id>.yaml. Fields left empty
// get the backend's defaults. A problem found by the browser or reported by the API is shown
// under the form. The conversion from fields to the request body is in lib/taskForm.ts.
import { useState } from "react";
import type { FormEvent } from "react";
import { useCreateTask, useRoutes } from "../api/queries";
import { CODE_DELIVERIES, EMPTY_TASK_FORM, toTaskRequest } from "../lib/taskForm";
import type { TaskFormValues } from "../lib/taskForm";

interface AddTaskFormProps {
  onClose: () => void;
}

export function AddTaskForm({ onClose }: AddTaskFormProps) {
  const [values, setValues] = useState<TaskFormValues>(EMPTY_TASK_FORM);
  const [formError, setFormError] = useState<string | null>(null);
  const routes = useRoutes();
  const createTask = useCreateTask();

  /** Changes one field, keeping the others. */
  function set<K extends keyof TaskFormValues>(field: K, value: TaskFormValues[K]) {
    setValues((current) => ({ ...current, [field]: value }));
  }

  function handleSubmit(event: FormEvent) {
    event.preventDefault();
    const result = toTaskRequest(values);
    if (result.error !== undefined) {
      setFormError(result.error);
      return;
    }
    setFormError(null);
    createTask.mutate(result.request, { onSuccess: () => setValues(EMPTY_TASK_FORM) });
  }

  const isCode = values.kind === "code";
  const error = formError ?? (createTask.isError ? createTask.error.message : null);

  return (
    <section className="card">
      <div className="card-header">
        <h2>Add task</h2>
        <span className="muted">Only title, kind and prompt are required. Empty fields get the defaults.</span>
      </div>
      <form className="task-form" onSubmit={handleSubmit} noValidate>
        <label className="field field-wide">
          <span>Title</span>
          <input name="title" value={values.title} onChange={(event) => set("title", event.target.value)} required />
        </label>
        <label className="field">
          <span>Kind</span>
          <select
            name="kind"
            value={values.kind}
            onChange={(event) => set("kind", event.target.value as TaskFormValues["kind"])}
          >
            <option value="code">Code (changes to a repo)</option>
            <option value="chat">Chat (a text answer)</option>
            <option value="asset">Asset (a single file)</option>
          </select>
        </label>
        <label className="field">
          <span>Tier</span>
          <select
            name="tier"
            value={values.tier}
            onChange={(event) => set("tier", event.target.value as TaskFormValues["tier"])}
          >
            <option value="scheduled">Scheduled (has a deadline)</option>
            <option value="backlog">Backlog</option>
            <option value="evergreen">Evergreen (runs again and again)</option>
          </select>
        </label>
        <label className="field field-full">
          <span>Prompt: the instructions for the agent</span>
          <textarea
            name="prompt"
            rows={6}
            value={values.prompt}
            onChange={(event) => set("prompt", event.target.value)}
            required
          />
        </label>
        {isCode && (
          <>
            <label className="field field-wide">
              <span>Repository (path)</span>
              <input
                name="repo"
                placeholder="~/code/my-app"
                value={values.repo}
                onChange={(event) => set("repo", event.target.value)}
                required
              />
            </label>
            <label className="field">
              <span>Base branch</span>
              <input
                name="baseBranch"
                placeholder="main"
                value={values.baseBranch}
                onChange={(event) => set("baseBranch", event.target.value)}
              />
            </label>
            <label className="field">
              <span>Delivery</span>
              <select name="delivery" value={values.delivery} onChange={(event) => set("delivery", event.target.value)}>
                <option value="">Default (branch)</option>
                {CODE_DELIVERIES.map((delivery) => (
                  <option key={delivery.value} value={delivery.value}>
                    {delivery.label}
                  </option>
                ))}
              </select>
            </label>
          </>
        )}
        <label className="field">
          <span>Route</span>
          <select name="routeId" value={values.routeId} onChange={(event) => set("routeId", event.target.value)}>
            <option value="">Default for this kind</option>
            {(routes.data ?? []).map((route) => (
              <option key={route.id} value={route.id}>
                {route.name ?? route.id}
              </option>
            ))}
          </select>
        </label>
        <label className="field field-narrow">
          <span>Rank</span>
          <input
            name="rank"
            type="number"
            step={1}
            placeholder="100"
            value={values.rank}
            onChange={(event) => set("rank", event.target.value)}
          />
        </label>
        <label className="field field-narrow">
          <span>Cost %</span>
          <input
            name="costPercent"
            type="number"
            min={0}
            max={100}
            step="any"
            inputMode="decimal"
            placeholder="5"
            value={values.costPercent}
            onChange={(event) => set("costPercent", event.target.value)}
          />
        </label>
        <label className="field field-narrow">
          <span>Max minutes</span>
          <input
            name="maxMinutes"
            type="number"
            min={1}
            step={1}
            placeholder="30"
            value={values.maxMinutes}
            onChange={(event) => set("maxMinutes", event.target.value)}
          />
        </label>
        <label className="field">
          <span>Deadline (optional)</span>
          <input
            name="deadline"
            type="date"
            value={values.deadline}
            onChange={(event) => set("deadline", event.target.value)}
          />
        </label>
        {values.tier === "evergreen" && (
          <label className="field field-narrow">
            <span>Every</span>
            <input
              name="every"
              placeholder="7d"
              value={values.every}
              onChange={(event) => set("every", event.target.value)}
            />
          </label>
        )}
        <label className="check field-full">
          <input
            name="needsReview"
            type="checkbox"
            checked={values.needsReview}
            onChange={(event) => set("needsReview", event.target.checked)}
          />
          <span>Needs review: the task waits for your approval before it can run</span>
        </label>
        <div className="form-buttons field-full">
          <button type="submit" className="button-primary" disabled={createTask.isPending}>
            {createTask.isPending ? "Adding…" : "Add task"}
          </button>
          <button type="button" className="button-secondary" onClick={onClose}>
            Close
          </button>
        </div>
      </form>
      {error !== null && (
        <p className="notice notice-error" role="alert">
          <strong>The task was not added.</strong> <span>{error}</span>
        </p>
      )}
      {error === null && createTask.isSuccess && (
        <p className="notice notice-success" role="status">
          Added "{createTask.data.title}" as <code>config/tasks/{createTask.data.file}</code>.
        </p>
      )}
    </section>
  );
}
