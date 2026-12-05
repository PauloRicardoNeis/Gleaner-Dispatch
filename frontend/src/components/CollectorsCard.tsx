// The collectors card of the settings page: every usage source of every provider and its state
// (working, broken with the last error, or not set up on this computer), from GET /api/collectors.
import type { SourceStatus } from "../api/client";
import { useCollectors } from "../api/queries";
import { formatAgo, formatDateTime } from "../lib/time";
import { useNow } from "../lib/useNow";
import { ErrorNotice } from "./ErrorNotice";

export function CollectorsCard() {
  const collectors = useCollectors();
  const nowMs = useNow();

  return (
    <section className="card">
      <div className="card-header">
        <h2>Usage collectors</h2>
        <span className="muted">Each provider tries its sources from top to bottom on every tick.</span>
      </div>
      {collectors.isPending && <p className="muted">Loading collectors…</p>}
      {collectors.isError && <ErrorNotice what="the collectors" error={collectors.error} />}
      {collectors.isSuccess && collectors.data.length === 0 && (
        <p className="empty">Nothing to show yet. The first tick, 10 seconds after startup, fills this in.</p>
      )}
      {collectors.isSuccess && collectors.data.length > 0 && (
        <div className="table-scroll">
          <table className="table">
            <thead>
              <tr>
                <th>Collector</th>
                <th>Source</th>
                <th>State</th>
                <th>Last good reading</th>
                <th>Problem</th>
              </tr>
            </thead>
            <tbody>
              {collectors.data.map((source) => (
                <tr key={`${source.collector}/${source.source}`}>
                  <td>{source.collector}</td>
                  <td>
                    <code>{source.source}</code>
                  </td>
                  <td>
                    <StateBadge state={source.state} />
                  </td>
                  <td title={source.lastGoodAt != null ? formatDateTime(source.lastGoodAt) : undefined}>
                    {source.lastGoodAt != null ? formatAgo(source.lastGoodAt, nowMs) : "never"}
                  </td>
                  <td>{problemText(source, nowMs)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </section>
  );
}

function StateBadge({ state }: { state: SourceStatus["state"] }) {
  switch (state) {
    case "WORKING":
      return <span className="badge badge-success">Working</span>;
    case "BROKEN":
      return <span className="badge badge-error">Broken</span>;
    case "ABSENT":
      return (
        <span className="badge" title="No sign-in or command-line tool for this source on this computer">
          Not set up
        </span>
      );
    default:
      return <span className="badge">Not tried yet</span>;
  }
}

function problemText(source: SourceStatus, nowMs: number): string {
  if (source.state === "ABSENT") {
    return "No sign-in or tool for it on this computer; skipped quietly.";
  }
  if (source.state !== "BROKEN") {
    return "";
  }
  const since = source.brokenSince != null ? `Broken since ${formatAgo(source.brokenSince, nowMs)}` : "Broken";
  return `${since}, ${source.failedAttempts ?? 0} failed attempts. ${source.lastError ?? ""}`;
}
