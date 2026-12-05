// A red box for a failed request. When the backend cannot be reached at all (it is not running,
// or the dev proxy answers 5xx for it), it says how to start it instead of showing a raw error.
import { ApiError } from "../api/client";

interface ErrorNoticeProps {
  /** What was being loaded, e.g. "the usage status". */
  what: string;
  error: unknown;
}

export function ErrorNotice({ what, error }: ErrorNoticeProps) {
  const backendDown = !(error instanceof ApiError) || error.status >= 500;
  return (
    <div className="notice notice-error" role="alert">
      <strong>Could not load {what}.</strong>
      {backendDown ? (
        <span>
          The backend is not answering. Start it with <code>./gradlew bootRun</code> in <code>backend/</code>; this
          page retries every minute.
        </span>
      ) : (
        <span>{error.message}</span>
      )}
    </div>
  );
}
