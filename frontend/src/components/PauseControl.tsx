// The kill switch in the top bar, on every page: the dispatch mode (dry run or live), whether
// dispatch is running or paused, and the button that pauses or resumes everything.
// PausedBanner is the line under the top bar while everything is paused.
import { useDispatch } from "../api/dispatchQueries";
import { modeLabel } from "../lib/dispatch";
import { formatDateTime } from "../lib/time";
import { PauseButton } from "./PauseButton";

export function PauseControl() {
  const dispatch = useDispatch();

  if (dispatch.isPending) {
    return (
      <div className="pause-control">
        <span className="muted">Loading dispatch…</span>
      </div>
    );
  }
  if (dispatch.isError) {
    return (
      <div className="pause-control" role="alert">
        <span className="badge badge-error" title={dispatch.error.message}>
          Dispatch state unknown
        </span>
      </div>
    );
  }

  const paused = dispatch.data.paused === true;
  const live = dispatch.data.mode === "LIVE";
  return (
    <div className="pause-control" role="group" aria-label="Dispatch">
      <span
        className={live ? "badge badge-accent" : "badge"}
        title={live ? "Live: picked tasks are started" : "Dry run: decisions are only written down, nothing is started"}
      >
        {modeLabel(dispatch.data.mode)}
      </span>
      <span className={paused ? "badge badge-error" : "badge badge-success"} data-testid="dispatch-state">
        {paused ? "Paused" : "Running"}
      </span>
      <PauseButton paused={paused} size="large" />
    </div>
  );
}

export function PausedBanner() {
  const dispatch = useDispatch();
  if (!dispatch.isSuccess || dispatch.data.paused !== true) {
    return null;
  }

  const pause = dispatch.data.pause;
  return (
    <div className="paused-banner" role="status">
      <div className="paused-banner-inner">
        <strong>Dispatch is paused.</strong>{" "}
        <span>
          No new runs are started
          {pause?.pausedAt != null && ` since ${formatDateTime(pause.pausedAt)}`}
          {pause?.reason != null && pause.reason !== "" && `. Reason: ${pause.reason}`}
        </span>
      </div>
    </div>
  );
}
