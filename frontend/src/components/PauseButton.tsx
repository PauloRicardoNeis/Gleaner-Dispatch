// One pause or resume button, for everything (the header's kill switch) or for one plan.
// Pausing asks for an optional reason and needs no confirmation, because it is the safe
// direction. Resuming asks first, because it lets the dispatcher start runs again.
import { usePauseChange } from "../api/dispatchQueries";

interface PauseButtonProps {
  /** The plan to pause or resume; left out, the button is for everything. */
  planId?: string;
  /** How the plan is called in the questions, e.g. "Claude Max 5x". */
  planName?: string;
  /** True when it is paused now, so the button resumes. */
  paused: boolean;
  /** The header uses bigger buttons than the plan rows. */
  size: "large" | "small";
}

export function PauseButton({ planId, planName, paused, size }: PauseButtonProps) {
  const pauseChange = usePauseChange();
  const subject = planId != null ? `plan ${planName ?? planId}` : "everything";

  function pause() {
    // window.prompt returns null when the question is cancelled, and "" for an empty answer.
    const reason = window.prompt(`Pause ${subject}. Reason (optional):`, "");
    if (reason === null) {
      return;
    }
    pauseChange.mutate({ action: "pause", planId, reason: reason.trim() === "" ? undefined : reason.trim() });
  }

  function resume() {
    const question =
      planId != null
        ? `Resume ${subject}? The dispatcher may give it tasks again.`
        : "Resume dispatch? The dispatcher may start runs again. Plans paused one by one stay paused.";
    if (window.confirm(question)) {
      pauseChange.mutate({ action: "resume", planId });
    }
  }

  const sizeClass = size === "large" ? "pause-button" : "button-small";
  const kindClass = paused ? "button-resume" : "button-pause";
  const label = planId != null ? (paused ? "Resume plan" : "Pause plan") : paused ? "Resume" : "Pause everything";

  return (
    <>
      <button
        type="button"
        className={`${sizeClass} ${kindClass}`}
        disabled={pauseChange.isPending}
        onClick={paused ? resume : pause}
      >
        {label}
      </button>
      {pauseChange.isError && (
        <span className="inline-error" role="alert">
          {pauseChange.error.message}
        </span>
      )}
    </>
  );
}
