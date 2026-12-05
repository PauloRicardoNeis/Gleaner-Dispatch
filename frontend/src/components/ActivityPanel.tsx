// The side panel of the usage page: when the scheduler last ticked, and the most recent events
// (ticks and collector failures) from GET /api/events.
import { useEvents } from "../api/queries";
import { formatAgo, formatDateTime } from "../lib/time";
import { ErrorNotice } from "./ErrorNotice";

/** The backend returns up to 100 events; the panel shows the newest ones. */
const MAX_EVENTS_SHOWN = 20;

interface ActivityPanelProps {
  /** From /api/status; null or undefined when the scheduler has not ticked yet. */
  lastTickAt: string | null | undefined;
  nowMs: number;
}

export function ActivityPanel({ lastTickAt, nowMs }: ActivityPanelProps) {
  return (
    <aside className="card activity">
      <div className="card-header">
        <h2>Activity</h2>
      </div>
      <dl className="last-tick">
        <dt className="muted">Last tick</dt>
        {lastTickAt != null ? (
          <dd>
            {formatAgo(lastTickAt, nowMs)} <span className="muted">({formatDateTime(lastTickAt)})</span>
          </dd>
        ) : (
          <dd>No tick yet</dd>
        )}
      </dl>
      <h3>Recent events</h3>
      <EventList />
    </aside>
  );
}

function EventList() {
  const events = useEvents();

  if (events.isPending) {
    return <p className="muted">Loading events…</p>;
  }
  if (events.isError) {
    return <ErrorNotice what="the events" error={events.error} />;
  }
  if (events.data.length === 0) {
    return <p className="empty">No events yet. The first tick writes one.</p>;
  }
  return (
    <ul className="event-list">
      {events.data.slice(0, MAX_EVENTS_SHOWN).map((event) => (
        <li key={event.id} className="event">
          <div className="event-head">
            <span className="badge">{event.type}</span>
            <time className="muted" dateTime={event.at}>
              {event.at != null ? formatDateTime(event.at) : ""}
            </time>
          </div>
          <p>{event.message}</p>
        </li>
      ))}
    </ul>
  );
}
