// Runs page: what the dispatcher sees and decided right now (per plan, with the plan pause
// buttons and the decision history), and the table of runs. The run list reloads every 5 seconds
// while a run is active; everything else every 60 seconds.
import { DispatchCard } from "../components/DispatchCard";
import { RunsCard } from "../components/RunsCard";
import { useNow } from "../lib/useNow";

export function RunsPage() {
  const nowMs = useNow();

  return (
    <>
      <div className="page-header">
        <h1>Runs</h1>
      </div>
      <div className="stack">
        <DispatchCard nowMs={nowMs} />
        <RunsCard nowMs={nowMs} />
      </div>
    </>
  );
}
