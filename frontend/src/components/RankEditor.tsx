// The rank of one task as a small number field. Type a new rank and press Enter (or the Save
// button that appears): PATCH /api/tasks/{id} writes it into the task's YAML file.
import { useState } from "react";
import type { FormEvent } from "react";
import { useSetRank } from "../api/queries";

interface RankEditorProps {
  taskId: string;
  rank: number;
}

export function RankEditor({ taskId, rank }: RankEditorProps) {
  // null = the field shows the saved rank; a string = the owner is typing a new one.
  const [draft, setDraft] = useState<string | null>(null);
  const setRank = useSetRank(taskId);
  const changed = draft !== null && draft.trim() !== "" && Number(draft) !== rank;

  function handleSubmit(event: FormEvent) {
    event.preventDefault();
    if (changed) {
      setRank.mutate(Number(draft), { onSuccess: () => setDraft(null) });
    }
  }

  return (
    <form className="rank-editor" onSubmit={handleSubmit}>
      <label>
        <span className="muted">Rank</span>
        <input
          type="number"
          step={1}
          value={draft ?? String(rank)}
          onChange={(event) => setDraft(event.target.value)}
          title="Lower runs first within the tier"
        />
      </label>
      {changed && (
        <button type="submit" className="button-small button-small-primary" disabled={setRank.isPending}>
          {setRank.isPending ? "Saving…" : "Save"}
        </button>
      )}
      {setRank.isError && (
        <span className="inline-error" role="alert">
          {setRank.error.message}
        </span>
      )}
    </form>
  );
}
