// The form that records a reading by hand: POST /api/usage/samples with source MANUAL.
// After a successful save every query reloads, so the meters and charts show the new reading.
import { useState } from "react";
import type { FormEvent } from "react";
import type { PlanStatus } from "../api/client";
import { useRecordSample } from "../api/queries";
import { windowKindLabel } from "../lib/labels";
import { localInputToIso } from "../lib/time";

interface ManualReadingFormProps {
  plans: PlanStatus[];
}

export function ManualReadingForm({ plans }: ManualReadingFormProps) {
  const [windowId, setWindowId] = useState("");
  const [usedPercent, setUsedPercent] = useState("");
  const [resetsAt, setResetsAt] = useState("");
  const recordSample = useRecordSample();

  function handleSubmit(event: FormEvent) {
    event.preventDefault();
    recordSample.mutate(
      { windowId, usedPercent: Number(usedPercent), resetsAt: localInputToIso(resetsAt) },
      { onSuccess: () => setUsedPercent("") },
    );
  }

  return (
    <section className="card">
      <div className="card-header">
        <h2>Record a reading</h2>
        <span className="muted">Type in what the provider's usage page shows right now.</span>
      </div>
      <form className="reading-form" onSubmit={handleSubmit}>
        <label className="field">
          <span>Window</span>
          <select value={windowId} onChange={(event) => setWindowId(event.target.value)} required>
            <option value="" disabled>
              Choose a window
            </option>
            {plans.map((planStatus) => (
              <optgroup key={planStatus.plan?.id} label={planStatus.plan?.name ?? planStatus.plan?.id ?? "Plan"}>
                {(planStatus.windows ?? []).map((window) => (
                  <option key={window.windowId} value={window.windowId}>
                    {windowKindLabel(window.kind)}
                  </option>
                ))}
              </optgroup>
            ))}
          </select>
        </label>
        <label className="field field-narrow">
          <span>Used %</span>
          <input
            type="number"
            min={0}
            max={100}
            step="any"
            inputMode="decimal"
            placeholder="0 to 100"
            value={usedPercent}
            onChange={(event) => setUsedPercent(event.target.value)}
            required
          />
        </label>
        <label className="field">
          <span>Resets at (optional)</span>
          <input type="datetime-local" value={resetsAt} onChange={(event) => setResetsAt(event.target.value)} />
        </label>
        <button type="submit" className="button-primary" disabled={recordSample.isPending}>
          {recordSample.isPending ? "Saving…" : "Record reading"}
        </button>
      </form>
      {recordSample.isSuccess && (
        <p className="notice notice-success" role="status">
          Reading saved.
        </p>
      )}
      {recordSample.isError && (
        <p className="notice notice-error" role="alert">
          <strong>The reading was not saved.</strong> <span>{recordSample.error.message}</span>
        </p>
      )}
    </section>
  );
}
