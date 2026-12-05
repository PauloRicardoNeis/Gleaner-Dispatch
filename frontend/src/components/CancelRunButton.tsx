// The Cancel button of an active run. It asks first: the agent's processes are killed and the
// task goes to "failed" until it is retried.
import { useCancelRun } from "../api/dispatchQueries";

interface CancelRunButtonProps {
  runId: number;
  /** How the run is called in the question, e.g. the task's title. */
  title: string;
}

export function CancelRunButton({ runId, title }: CancelRunButtonProps) {
  const cancelRun = useCancelRun();

  function cancel() {
    if (window.confirm(`Cancel run #${runId} of "${title}"? The agent is stopped and its task is marked failed.`)) {
      cancelRun.mutate(runId);
    }
  }

  return (
    <>
      <button type="button" className="button-small" disabled={cancelRun.isPending} onClick={cancel}>
        Cancel run
      </button>
      {cancelRun.isError && (
        <span className="inline-error" role="alert">
          {cancelRun.error.message}
        </span>
      )}
    </>
  );
}
