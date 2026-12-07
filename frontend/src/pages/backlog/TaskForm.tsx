// The new and edit task form, in the Backlog's inspector (N for new, E to edit the selected task).
// ⌘Enter saves, Esc cancels. The estimate box shows, as you type, what the task would cost and
// which plan would take it now.
//
// Editing sends only the fields that changed (PATCH /api/tasks/{id}); the backend writes them to
// the task's file. A running task cannot be edited, so its form is read-only.
import { Button, Checkbox, Group, NativeSelect, NumberInput, SegmentedControl, Stack, Text, Textarea, TextInput } from "@mantine/core";
import { useState } from "react";
import { useCreateTask, useRoutes, useUpdateTask } from "../../api/queries";
import { useModel } from "../../api/useModel";
import { Kbd, Meter } from "../../components/ui/parts";
import { InspectorSection, KV } from "../../components/ui/panes";
import { formatPercent } from "../../lib/labels";
import { defaultRouteId, type TaskView } from "../../lib/model";
import { CODE_DELIVERIES, codeDeliveryOf, EMPTY_TASK_FORM, taskToFormValues, toTaskChanges, toTaskRequest, withKind, type TaskFormValues } from "../../lib/taskForm";

/** The backend's default cost of one run (gleaner.backlog.default-cost-percent). */
const DEFAULT_COST = 5;

export function TaskForm({
  mode,
  task,
  initialTitle,
  onClose,
}: {
  mode: "new" | "edit";
  task: TaskView | null;
  initialTitle: string;
  onClose: (createdId?: string) => void;
}) {
  const editing = mode === "edit" && task != null;
  const [values, setValues] = useState<TaskFormValues>(() => (editing ? taskToFormValues(task.task) : { ...EMPTY_TASK_FORM, title: initialTitle, delivery: "pull_request" }));
  const [error, setError] = useState<string | null>(null);
  const create = useCreateTask();
  const update = useUpdateTask(task?.id ?? "");
  const routes = useRoutes();
  const model = useModel();
  const set = <K extends keyof TaskFormValues>(key: K, value: TaskFormValues[K]) => setValues((current) => ({ ...current, [key]: value }));

  // The estimate: the cost typed in or the default, on the first plan of the route with room.
  const cost = Number(values.costPercent) > 0 ? Number(values.costPercent) : (task?.cost ?? DEFAULT_COST);
  const routeId = values.routeId !== "" ? values.routeId : defaultRouteId(values.kind.toUpperCase() as "CODE");
  const routePlans = (routes.data?.find((route) => route.id === routeId)?.executors ?? [])
    .map((executor) => model.plans.find((plan) => plan.id === executor.planId))
    .filter((plan) => plan != null);
  const roomy = routePlans.find((plan) => plan.state === "ripe" && plan.ripe >= cost);
  const target = roomy ?? routePlans[0] ?? null;

  function save() {
    setError(null);
    if (editing) {
      const edit = toTaskChanges(values, task.task);
      if (edit.error != null) {
        setError(edit.error);
        return;
      }
      if (Object.keys(edit.changes).length === 0) {
        onClose();
        return;
      }
      update.mutate(edit.changes, { onSuccess: () => onClose(), onError: (failure) => setError(failure.message) });
      return;
    }
    const result = toTaskRequest(values);
    if (result.error != null) {
      setError(result.error);
      return;
    }
    create.mutate(result.request, {
      onSuccess: (created) => onClose(created.id),
      onError: (failure) => setError(failure.message),
    });
  }

  // The backend refuses to edit a task while it runs.
  const ro = editing && task.task.status === "RUNNING";
  return (
    <form
      className="b-form"
      onSubmit={(event) => {
        event.preventDefault();
        save();
      }}
      onKeyDown={(event) => {
        if (event.key === "Enter" && (event.metaKey || event.ctrlKey)) {
          event.preventDefault();
          save();
        } else if (event.key === "Escape") {
          event.preventDefault();
          onClose();
        }
      }}
    >
      <InspectorSection>
        <div className="g-insp-id">{editing ? `Edit task ${task.order != null ? String(task.order).padStart(2, "0") : task.id}` : "New task"}</div>
        <Stack gap="sm" mt={10}>
          <TextInput
            label="Title"
            value={values.title}
            onChange={(event) => set("title", event.currentTarget.value)}
            error={error === "Give the task a title." ? error : undefined}
            readOnly={ro}
            data-autofocus
            autoFocus={!ro}
          />
          <div>
            <Text size="sm" fw={500} mb={4}>
              Kind
            </Text>
            <SegmentedControl
              fullWidth
              disabled={ro}
              value={values.kind}
              onChange={(value) => setValues((current) => withKind(current, value as TaskFormValues["kind"]))}
              data={[
                { value: "code", label: "Code" },
                { value: "chat", label: "Chat" },
                { value: "asset", label: "Asset" },
              ]}
            />
            <Text size="xs" c="dimmed" mt={4}>
              Code changes a repository. Chat returns a text answer. Asset makes a single file.
            </Text>
          </div>
          <Textarea
            label="Instructions"
            classNames={{ input: "mono" }}
            autosize
            minRows={4}
            maxRows={12}
            value={values.prompt}
            readOnly={ro}
            onChange={(event) => set("prompt", event.currentTarget.value)}
          />
        </Stack>
      </InspectorSection>

      <InspectorSection label="Schedule">
        <Stack gap="sm">
          <div>
            <Text size="sm" fw={500} mb={4}>
              Type
            </Text>
            <SegmentedControl
              fullWidth
              disabled={ro}
              value={values.tier}
              onChange={(value) => set("tier", value as TaskFormValues["tier"])}
              data={[
                { value: "backlog", label: "Backlog" },
                { value: "scheduled", label: "Scheduled" },
                { value: "evergreen", label: "Evergreen" },
              ]}
            />
            <Text size="xs" c="dimmed" mt={4}>
              Backlog runs once when quota is spare. Scheduled has a deadline. Evergreen runs again and again.
            </Text>
          </div>
          {values.tier === "scheduled" && (
            <TextInput type="date" label="Deadline (optional)" value={values.deadline} readOnly={ro} onChange={(event) => set("deadline", event.currentTarget.value)} />
          )}
          {values.tier === "evergreen" && (
            <TextInput
              label="Every"
              placeholder="12h"
              description="For example 12h or 7d, when ripe quota is left."
              value={values.every}
              readOnly={ro}
              onChange={(event) => set("every", event.currentTarget.value)}
            />
          )}
          <Checkbox
            label="Needs review"
            description={
              editing ? "Whether it starts by waiting for your approval. Its current status stays; use Approve for that." : 'It waits under "Needs you" until you approve it.'
            }
            checked={values.needsReview}
            disabled={ro}
            onChange={(event) => set("needsReview", event.currentTarget.checked)}
          />
          <Checkbox
            label="Enabled"
            description="Off: the task stays in the list but is never run."
            checked={values.enabled}
            disabled={ro}
            onChange={(event) => set("enabled", event.currentTarget.checked)}
          />
        </Stack>
      </InspectorSection>

      <InspectorSection label="Where it runs and delivers">
        <Stack gap="sm">
          <NativeSelect
            label="Route"
            disabled={ro}
            value={values.routeId}
            onChange={(event) => set("routeId", event.currentTarget.value)}
            data={[{ value: "", label: "Default for this kind" }, ...(routes.data ?? []).map((route) => ({ value: route.id ?? "", label: route.name ?? route.id ?? "" }))]}
          />
          {values.kind === "code" ? (
            <>
              <Group gap="sm" grow align="flex-start">
                <TextInput label="Repository" placeholder="~/code/my-app" value={values.repo} readOnly={ro} onChange={(event) => set("repo", event.currentTarget.value)} style={{ flexGrow: 2 }} />
                <TextInput label="Base branch" placeholder="main" value={values.baseBranch} readOnly={ro} onChange={(event) => set("baseBranch", event.currentTarget.value)} />
              </Group>
              <div>
                <Text size="sm" fw={500} mb={4}>
                  Deliver as
                </Text>
                <SegmentedControl
                  fullWidth
                  disabled={ro}
                  value={codeDeliveryOf(values.delivery) ?? "branch"}
                  onChange={(value) => set("delivery", value)}
                  data={[...CODE_DELIVERIES]}
                />
              </div>
            </>
          ) : (
            <Text size="xs" c="dimmed">
              {values.kind === "chat" ? "Chat tasks have no repository. The answer is saved with the run." : "The file is saved with the run."}
            </Text>
          )}
          <div className="g-cap">Limits, optional</div>
          <Group gap="sm" grow>
            <TextInput
              label="Rank"
              placeholder="100"
              value={values.rank}
              readOnly={ro}
              error={error === "Give the rank as a number." ? error : undefined}
              onChange={(event) => set("rank", event.currentTarget.value)}
            />
            <NumberInput label="Cost %" placeholder={String(DEFAULT_COST)} readOnly={ro} min={0} max={100} value={values.costPercent} onChange={(value) => set("costPercent", String(value))} />
            <NumberInput label="Max minutes" placeholder="30" readOnly={ro} min={1} value={values.maxMinutes} onChange={(value) => set("maxMinutes", String(value))} />
          </Group>
          <Text size="xs" c="dimmed">
            {ro
              ? "It is running: it can be edited once the run ends."
              : editing
                ? `Saved to ${task.task.file ?? "the task's file"}. A change other than the rank rewrites the whole file, without its comments.`
                : "Leave these empty to use the learned estimate."}
          </Text>
        </Stack>
      </InspectorSection>

      <InspectorSection label="Estimate">
        <div className="b-estimate">
          <KV k="Cost" mono>
            about {formatPercent(cost)} of the window{values.tier === "evergreen" ? " each time" : ""}
          </KV>
          <KV k="Routes to">
            {target != null ? `${target.name}, ${roomy != null ? "ready now" : "waits for quota"}` : "no plan on this route"}
          </KV>
          {target != null && target.ripe > 0 && (
            <>
              <Meter width="100%" label={`would use ${formatPercent(cost)} of the ${formatPercent(target.ripe)} ripe`} parts={[{ percent: (cost / target.ripe) * 100, look: roomy != null ? "acc" : "acc-outline" }]} />
              <div className="b-small muted">
                Would use {Math.round(cost * 10) / 10} of the {Math.round(target.ripe * 10) / 10} ripe points.
              </div>
            </>
          )}
        </div>
      </InspectorSection>

      <InspectorSection>
        {error != null && error !== "Give the task a title." && error !== "Give the rank as a number." && (
          <Text size="sm" c="rust" mb={10} role="alert">
            {error}
          </Text>
        )}
        <Group gap={8}>
          <Button type="submit" loading={create.isPending || update.isPending} disabled={ro} rightSection={<Kbd onAccent>⌘↵</Kbd>}>
            {editing ? "Save changes" : "Add task"}
          </Button>
          <Button variant="default" onClick={() => onClose()} rightSection={<Kbd>Esc</Kbd>}>
            Cancel
          </Button>
        </Group>
      </InspectorSection>
    </form>
  );
}
