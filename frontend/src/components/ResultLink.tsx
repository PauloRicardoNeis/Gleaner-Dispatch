// What a run delivered: a pull request address as a link that opens in a new tab, anything else
// (a branch name, an outbox file) as plain text. Only http and https addresses become links.
import { isHttpLink } from "../lib/runs";

interface ResultLinkProps {
  /** The run's resultLink, or its branch when there is no link. */
  result: string | null | undefined;
}

export function ResultLink({ result }: ResultLinkProps) {
  if (result == null || result === "") {
    return <span className="muted">none</span>;
  }
  if (isHttpLink(result)) {
    return (
      <a href={result} target="_blank" rel="noopener noreferrer">
        {result}
      </a>
    );
  }
  return <code>{result}</code>;
}
