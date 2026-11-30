// A run's transcript, made readable: the assistant's text, each tool call with a one-line
// summary of its input, the runner's own steps and the final result. Lines that cannot be read
// are shown as they are. Everything is rendered as text (React escapes it), never as HTML.
//
// The transcript is loaded only after "Show transcript" is clicked, reloads every 5 seconds
// while the run is active, and only the last 500 lines are rendered.
import { useState } from "react";
import { ApiError } from "../api/client";
import { useTranscript } from "../api/dispatchQueries";
import { parseTranscript } from "../lib/transcript";
import { ErrorNotice } from "./ErrorNotice";

/** A long run prints thousands of lines; rendering them all would freeze the page. */
const MAX_LINES = 500;

interface RunTranscriptProps {
  runId: number;
  active: boolean;
  /** Where the full file is, for the note when lines were left out. */
  transcriptPath: string | null | undefined;
}

export function RunTranscript({ runId, active, transcriptPath }: RunTranscriptProps) {
  const [open, setOpen] = useState(false);
  const transcript = useTranscript(runId, open, active);
  // 404 means the run has not written anything yet; that is not worth a red box.
  const notYet = transcript.isError && transcript.error instanceof ApiError && transcript.error.status === 404;

  return (
    <section className="card">
      <div className="card-header">
        <h2>Transcript</h2>
        <span className="muted">
          What the agent said and did, and the runner's own steps.
          {open && active && " Reloads every 5 seconds while the run is active."}
        </span>
      </div>
      <button type="button" className="button-secondary" aria-expanded={open} onClick={() => setOpen(!open)}>
        {open ? "Hide transcript" : "Show transcript"}
      </button>
      {open && transcript.isPending && <p className="muted transcript-status">Loading the transcript…</p>}
      {open && notYet && <p className="empty transcript-status">No transcript yet. The run has not written anything.</p>}
      {open && transcript.isError && !notYet && <ErrorNotice what="the transcript" error={transcript.error} />}
      {open && transcript.isSuccess && <TranscriptEntries text={transcript.data} transcriptPath={transcriptPath} />}
    </section>
  );
}

interface TranscriptEntriesProps {
  text: string;
  transcriptPath: string | null | undefined;
}

function TranscriptEntries({ text, transcriptPath }: TranscriptEntriesProps) {
  const parsed = parseTranscript(text, MAX_LINES);

  if (parsed.totalLines === 0) {
    return <p className="empty transcript-status">The transcript is empty.</p>;
  }
  return (
    <>
      {parsed.totalLines > parsed.shownLines && (
        <p className="notice notice-info">
          <span>
            Showing the last {parsed.shownLines} of {parsed.totalLines} lines.
            {transcriptPath != null && (
              <>
                {" "}
                The full file is <code>{transcriptPath}</code>.
              </>
            )}
          </span>
        </p>
      )}
      <ol className="transcript">
        {parsed.entries.map((entry, index) => (
          // Entries have no id; the list only grows at the end, so the position is a stable key.
          <li key={index} className={`transcript-entry transcript-${entry.kind}`}>
            <span className="transcript-label">{entry.label}</span>
            <span className="transcript-text">{entry.text}</span>
          </li>
        ))}
      </ol>
    </>
  );
}
