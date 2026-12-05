// The collapsible decision history of the runs page: the last 200 decisions from
// GET /api/dispatch/decisions, grouped by dispatcher pass, newest pass first.
// Nothing is loaded until it is opened.
import { useState } from "react";
import { useDecisionHistory } from "../api/dispatchQueries";
import { groupByTick, modeLabel } from "../lib/dispatch";
import { formatDateTime } from "../lib/time";
import { DecisionList } from "./DecisionList";
import { ErrorNotice } from "./ErrorNotice";

export function DecisionHistory() {
  const [open, setOpen] = useState(false);
  const history = useDecisionHistory(open);

  return (
    <div className="history-block">
      <button type="button" className="task-title" aria-expanded={open} onClick={() => setOpen(!open)}>
        <span className="task-caret" aria-hidden="true">
          {open ? "▾" : "▸"}
        </span>
        Decision history
      </button>
      {open && history.isPending && <p className="muted">Loading the history…</p>}
      {open && history.isError && <ErrorNotice what="the decision history" error={history.error} />}
      {open && history.isSuccess && history.data.length === 0 && <p className="empty">No decisions yet.</p>}
      {open && history.isSuccess && history.data.length > 0 && (
        <div className="history-scroll">
          {groupByTick(history.data).map((group) => (
            <section key={group.tick} className="history-tick">
              <h4>
                {group.at != null ? formatDateTime(group.at) : `Pass ${group.tick}`}
                <span className="muted"> · {modeLabel(group.mode).toLowerCase()}</span>
              </h4>
              <DecisionList decisions={group.decisions} />
            </section>
          ))}
          <p className="muted history-note">
            The last {history.data.length} decisions. The backend keeps 14 days (<code>keep-decisions</code>).
          </p>
        </div>
      )}
    </div>
  );
}
