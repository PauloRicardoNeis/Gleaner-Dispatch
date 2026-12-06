// "Record a reading": the plan's window, the percent used, and the time (now by default).
// Saving updates the chart, the forecast and the ripe number at once (the queries reload).
import { Button, Group, Modal, NumberInput, Select, Stack, Text } from "@mantine/core";
import { useState } from "react";
import { useRecordSample, useStatus } from "../../api/queries";
import { windowKindLabel } from "../../lib/labels";
import { shortPlanName } from "../../lib/model";

export function RecordReading({ opened, planId, onClose }: { opened: boolean; planId?: string; onClose: () => void }) {
  return (
    <Modal opened={opened} onClose={onClose} title="Record a reading" centered size="sm">
      {opened && <ReadingForm planId={planId} onClose={onClose} />}
    </Modal>
  );
}

/** Mounted fresh each time the form opens, so it starts empty with the right window chosen. */
function ReadingForm({ planId, onClose }: { planId?: string; onClose: () => void }) {
  const status = useStatus();
  const record = useRecordSample();
  const options = (status.data?.plans ?? []).flatMap((plan) =>
    (plan.windows ?? []).map((window) => ({
      value: window.windowId ?? "",
      label: `${shortPlanName(plan.plan?.name, plan.plan?.id ?? "")} · ${windowKindLabel(window.kind).toLowerCase()}`,
      planId: plan.plan?.id,
    })),
  );
  const [chosen, setChosen] = useState<string | null>(null);
  const windowId = chosen ?? (options.find((option) => planId == null || option.planId === planId) ?? options[0])?.value ?? null;
  const [used, setUsed] = useState<number | string>("");

  const valid = windowId != null && typeof used === "number" && used >= 0 && used <= 100;

  function save() {
    if (!valid) {
      return;
    }
    record.mutate({ windowId, usedPercent: used, source: "MANUAL" }, { onSuccess: onClose });
  }

  return (
    <form
      onSubmit={(event) => {
        event.preventDefault();
        save();
      }}
    >
      <Stack gap="sm">
        <Select label="Window" data={options} value={windowId} onChange={setChosen} allowDeselect={false} />
        <NumberInput
          label="Used so far"
          description="As the provider shows it, from 0 to 100."
          suffix="%"
          min={0}
          max={100}
          decimalScale={1}
          value={used}
          onChange={setUsed}
          data-autofocus
        />
        <Text size="xs" c="dimmed">
          The time is now.
        </Text>
        {record.isError && (
          <Text size="sm" c="rust">
            {record.error.message}
          </Text>
        )}
        <Group justify="flex-end" gap="xs">
          <Button variant="default" onClick={onClose}>
            Cancel
          </Button>
          <Button type="submit" disabled={!valid} loading={record.isPending}>
            Save reading
          </Button>
        </Group>
      </Stack>
    </form>
  );
}
