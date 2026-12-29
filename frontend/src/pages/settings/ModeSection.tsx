// Dry run or live: what the dispatcher does now, and the switch between the two. Switching to
// live asks first, because from the next tick on real agents start and spend real quota. The
// way back needs no question: dry run only stops new runs from starting.
import { Button, Group, Modal, Stack, Text } from "@mantine/core";
import { useState } from "react";
import { useModeChange } from "../../api/dispatchQueries";
import { useModel } from "../../api/useModel";
import { Notice, StatusDot } from "../../components/ui/parts";
import { modeLabel } from "../../lib/dispatch";

export function ModeSection() {
  const model = useModel();
  const change = useModeChange();
  const [asking, setAsking] = useState(false);
  const mode = model.dispatch?.mode;
  const live = mode === "LIVE";

  return (
    <section id="mode">
      <div className="s-head">
        <h2>Dispatch mode</h2>
        <span className="muted">Whether the dispatcher really starts runs. A switch counts from the next tick on.</span>
      </div>
      {mode == null ? (
        <Notice>Loading the mode…</Notice>
      ) : (
        <div className="s-mode">
          <span className="s-mode-now">
            <StatusDot kind={live ? "ripe" : "idle"} />
            <b>{modeLabel(mode)}</b>
          </span>
          <span className="muted s-mode-what">
            {live
              ? "The dispatcher starts real agents, which spend real quota."
              : "Nothing runs. The dispatcher only writes down what it would start."}
          </span>
          {live ? (
            <Button variant="default" loading={change.isPending} onClick={() => change.mutate("dry-run")}>
              Switch to dry run
            </Button>
          ) : (
            <Button variant="default" onClick={() => setAsking(true)}>
              Switch to live…
            </Button>
          )}
        </div>
      )}
      {live && <p className="s-note muted">Switching to dry run does not stop runs that are going. Pause all does.</p>}
      {change.isError && <Notice tone="rust">Could not switch: {change.error.message}</Notice>}

      <Modal opened={asking} onClose={() => setAsking(false)} title="Switch to live?" centered size="sm">
        <Stack gap="sm">
          <Text size="sm">
            From the next tick on, the dispatcher starts real agents on your plans. They spend real quota and change real
            repositories.
          </Text>
          <Text size="sm" c="dimmed">
            Tasks that wait for review, are paused or switched off still do not run. Pause all stops everything at once.
          </Text>
          <Group justify="flex-end" gap="xs">
            <Button variant="default" onClick={() => setAsking(false)} data-autofocus>
              Cancel
            </Button>
            <Button
              loading={change.isPending}
              onClick={() => change.mutate("live", { onSettled: () => setAsking(false) })}
            >
              Switch to live
            </Button>
          </Group>
        </Stack>
      </Modal>
    </section>
  );
}
