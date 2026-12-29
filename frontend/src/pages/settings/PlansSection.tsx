// The plans with their caution settings, and the form that edits one. Saving writes the change
// into config/plans.yaml (in place: comments stay) and the forecast follows at once.
import { Button, Group, Modal, NumberInput, Stack, Text, TextInput } from "@mantine/core";
import { useState } from "react";
import type { Plan, PlanStatus } from "../../api/client";
import { useStatus, useUpdatePlan } from "../../api/queries";
import { Notice } from "../../components/ui/parts";
import { formatPercent, windowKindLabel } from "../../lib/labels";
import { shortPlanName } from "../../lib/model";
import { isEmptyEdit, planFormValues, toPlanChanges, type PlanFormValues } from "../../lib/settings";

export function PlansSection() {
  const status = useStatus();
  const plans = status.data?.plans ?? [];
  const [editing, setEditing] = useState<string | null>(null);
  const edited = plans.find((plan) => plan.plan?.id === editing)?.plan ?? null;

  return (
    <section id="plans">
      <div className="s-head">
        <h2>Plans and caution</h2>
        <span className="muted">How careful the forecast is with each plan before it calls quota spare.</span>
        <code className="s-file mono s-head-right">config/plans.yaml</code>
      </div>
      {status.isPending && <Notice>Loading the plans…</Notice>}
      {status.isError && <Notice tone="rust">Could not load the plans: {status.error.message}</Notice>}
      {status.isSuccess && (
        <div className="s-scroll" tabIndex={0}>
          <div className="g-table s-plans">
            <div className="g-tr g-th">
              <span className="s-c-plan">Plan</span>
              <span className="s-c-prov">Provider</span>
              <span className="s-c-cost">Cost per month</span>
              <span className="s-c-win">Windows</span>
              <span className="s-c-num">Trusts</span>
              <span className="s-c-num">Reserve at start</span>
              <span className="s-c-num">Floor at reset</span>
              <span className="s-c-num">Protected</span>
              <span className="s-c-edit" />
            </div>
            {plans.map((plan) => (
              <PlanRow key={plan.plan?.id} plan={plan} onEdit={() => setEditing(plan.plan?.id ?? null)} />
            ))}
          </div>
        </div>
      )}
      <Modal opened={edited != null} onClose={() => setEditing(null)} title={`Edit ${edited?.name ?? "plan"}`} centered size="md">
        {edited != null && <PlanForm plan={edited} onClose={() => setEditing(null)} />}
      </Modal>
    </section>
  );
}

function PlanRow({ plan, onEdit }: { plan: PlanStatus; onEdit: () => void }) {
  const caution = plan.plan?.caution;
  const name = shortPlanName(plan.plan?.name, plan.plan?.id ?? "");
  return (
    <div className="g-tr">
      <span className="s-c-plan">
        <b>{name}</b>
      </span>
      <span className="s-c-prov muted">{plan.plan?.provider}</span>
      <span className="s-c-cost mono">{plan.plan?.monthlyCost != null ? `${plan.plan.monthlyCost} ${plan.plan.currency ?? ""}` : "—"}</span>
      <span className="s-c-win muted" title={(plan.windows ?? []).map((window) => window.windowId).join(", ")}>
        {(plan.windows ?? []).map((window) => windowKindLabel(window.kind).replace(" window", "")).join(" · ")}
      </span>
      <span className="s-c-num mono">p{caution?.percentile ?? 10}</span>
      <span className="s-c-num mono">{formatPercent(caution?.startReserve ?? 0)}</span>
      <span className="s-c-num mono">{formatPercent(caution?.floor ?? 0)}</span>
      <span className="s-c-num mono">{(caution?.protectedHours ?? 0) > 0 ? `last ${caution?.protectedHours} h` : "none"}</span>
      <span className="s-c-edit">
        <Button size="compact-xs" variant="default" onClick={onEdit} aria-label={`Edit ${name}`}>
          Edit
        </Button>
      </span>
    </div>
  );
}

/** Mounted fresh each time the form opens, so it starts from the plan as it is now. */
function PlanForm({ plan, onClose }: { plan: Plan; onClose: () => void }) {
  const update = useUpdatePlan(plan.id ?? "");
  const [values, setValues] = useState<PlanFormValues>(() => planFormValues(plan));
  const [error, setError] = useState<string | null>(null);
  const set = <K extends keyof PlanFormValues>(key: K, value: PlanFormValues[K]) => setValues((current) => ({ ...current, [key]: value }));

  function save() {
    setError(null);
    const edit = toPlanChanges(values, plan);
    if (edit.error != null) {
      setError(edit.error);
      return;
    }
    if (isEmptyEdit(edit.changes)) {
      onClose();
      return;
    }
    update.mutate(edit.changes, { onSuccess: onClose, onError: (failure) => setError(failure.message) });
  }

  return (
    <form
      onSubmit={(event) => {
        event.preventDefault();
        save();
      }}
    >
      <Stack gap="sm">
        <TextInput label="Name" value={values.name} onChange={(event) => set("name", event.currentTarget.value)} data-autofocus />
        <Group grow align="flex-start">
          <NumberInput label="Cost per month" min={0} decimalScale={2} value={values.monthlyCost} onChange={(value) => set("monthlyCost", value)} />
          <TextInput label="Currency" placeholder="BRL" value={values.currency} onChange={(event) => set("currency", event.currentTarget.value)} />
        </Group>
        <NumberInput
          label="Percentile to trust"
          description="Which forecast to believe: 10 is careful (9 times out of 10 at least this much is left), 50 is the middle guess."
          min={0}
          max={100}
          value={values.percentile}
          onChange={(value) => set("percentile", value)}
        />
        <Group grow align="flex-start">
          <NumberInput
            label="Reserve at start"
            description="Kept back when a window opens."
            suffix="%"
            min={0}
            max={100}
            decimalScale={1}
            value={values.startReserve}
            onChange={(value) => set("startReserve", value)}
          />
          <NumberInput
            label="Floor at reset"
            description="The reserve slides down to this."
            suffix="%"
            min={0}
            max={100}
            decimalScale={1}
            value={values.floor}
            onChange={(value) => set("floor", value)}
          />
        </Group>
        <NumberInput
          label="Protected hours"
          description="Nothing is spent in the last hours before the longest window resets. 0 switches this off."
          suffix=" h"
          min={0}
          decimalScale={1}
          value={values.protectedHours}
          onChange={(value) => set("protectedHours", value)}
        />
        <Text size="xs" c="dimmed">
          Saved into config/plans.yaml, where the comments stay as they are. The forecast follows at once.
        </Text>
        {error != null && (
          <Text size="sm" c="rust" role="alert">
            {error}
          </Text>
        )}
        <Group justify="flex-end" gap="xs">
          <Button variant="default" onClick={onClose}>
            Cancel
          </Button>
          <Button type="submit" loading={update.isPending}>
            Save plan
          </Button>
        </Group>
      </Stack>
    </form>
  );
}
