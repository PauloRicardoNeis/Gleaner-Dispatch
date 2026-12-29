// Routes and executors: which executors each route tries, in order, and what each executor is.
// Both are edited here; saving writes the change into config/routes.yaml (in place: comments
// stay), and the dispatcher uses it from its next pass on.
import { ActionIcon, Button, Checkbox, Group, Modal, NativeSelect, Stack, Text, TextInput } from "@mantine/core";
import { useState } from "react";
import type { Executor, Route } from "../../api/client";
import { useExecutors, useRoutes, useStatus, useUpdateExecutor, useUpdateRoute } from "../../api/queries";
import { Notice } from "../../components/ui/parts";
import { shortPlanName } from "../../lib/model";
import {
  executorFormValues,
  isEmptyEdit,
  moved,
  routeFormValues,
  SKILLS,
  skillsText,
  toExecutorChanges,
  toRouteChanges,
  type ExecutorFormValues,
  type RouteFormValues,
} from "../../lib/settings";

const TYPE_LABEL: Record<NonNullable<Executor["type"]>, string> = {
  CLAUDE_CODE: "Claude Code",
  CODEX: "Codex",
  CODEX_CLOUD: "Codex cloud",
  API: "API",
};

export function RoutesSection() {
  const routes = useRoutes();
  const executors = useExecutors();
  const status = useStatus();
  const [routeId, setRouteId] = useState<string | null>(null);
  const [executorId, setExecutorId] = useState<string | null>(null);
  const editedRoute = (routes.data ?? []).find((route) => route.id === routeId) ?? null;
  const editedExecutor = (executors.data ?? []).find((executor) => executor.id === executorId) ?? null;
  const planOptions = (status.data?.plans ?? []).map((plan) => ({
    value: plan.plan?.id ?? "",
    label: shortPlanName(plan.plan?.name, plan.plan?.id ?? ""),
  }));
  const planName = (id: string | undefined) => planOptions.find((plan) => plan.value === id)?.label ?? id ?? "";

  return (
    <section id="routes">
      <div className="s-head">
        <h2>Routes and executors</h2>
        <span className="muted">A task names a route. The first executor in it whose plan has room gets the task.</span>
        <code className="s-file mono s-head-right">config/routes.yaml</code>
      </div>
      {(routes.isPending || executors.isPending) && <Notice>Loading the routes…</Notice>}
      {routes.isError && <Notice tone="rust">Could not load the routes: {routes.error.message}</Notice>}
      {executors.isError && <Notice tone="rust">Could not load the executors: {executors.error.message}</Notice>}
      {routes.isSuccess && executors.isSuccess && (
        <div className="s-scroll" tabIndex={0}>
          <div className="g-table s-routes">
            <div className="g-tr g-th">
              <span className="s-c-route">Route</span>
              <span className="s-c-order">Tries, in order</span>
              <span className="s-c-edit" />
            </div>
            {routes.data.map((route) => (
              <div key={route.id} className="g-tr">
                <span className="s-c-route" title={route.id}>
                  <b>{route.name}</b> <span className="mono muted">{route.id}</span>
                </span>
                <span className="s-c-order mono">{(route.executors ?? []).map((executor) => executor.id).join(" → ")}</span>
                <span className="s-c-edit">
                  <Button size="compact-xs" variant="default" onClick={() => setRouteId(route.id ?? null)} aria-label={`Edit route ${route.name}`}>
                    Edit
                  </Button>
                </span>
              </div>
            ))}
            <div className="g-tr g-th">
              <span className="s-c-route">Executor</span>
              <span className="s-c-type">Tool</span>
              <span className="s-c-pays">Paid by</span>
              <span className="s-c-skills">Can do</span>
              <span className="s-c-model">Model</span>
              <span className="s-c-edit" />
            </div>
            {executors.data.map((executor) => (
              <div key={executor.id} className="g-tr">
                <span className="s-c-route mono">
                  <b>{executor.id}</b>
                </span>
                <span className="s-c-type muted">{executor.type != null ? TYPE_LABEL[executor.type] : ""}</span>
                <span className="s-c-pays">{planName(executor.planId)}</span>
                <span className="s-c-skills muted">{skillsText(executor.skills)}</span>
                <span className="s-c-model mono">{executor.model ?? <span className="muted">default</span>}</span>
                <span className="s-c-edit">
                  <Button size="compact-xs" variant="default" onClick={() => setExecutorId(executor.id ?? null)} aria-label={`Edit executor ${executor.id}`}>
                    Edit
                  </Button>
                </span>
              </div>
            ))}
          </div>
        </div>
      )}

      <Modal opened={editedRoute != null} onClose={() => setRouteId(null)} title={`Edit route ${editedRoute?.name ?? ""}`} centered size="md">
        {editedRoute != null && (
          <RouteForm route={editedRoute} executors={executors.data ?? []} planName={planName} onClose={() => setRouteId(null)} />
        )}
      </Modal>
      <Modal opened={editedExecutor != null} onClose={() => setExecutorId(null)} title={`Edit executor ${editedExecutor?.id ?? ""}`} centered size="sm">
        {editedExecutor != null && <ExecutorForm executor={editedExecutor} plans={planOptions} onClose={() => setExecutorId(null)} />}
      </Modal>
    </section>
  );
}

/** Mounted fresh each time the form opens, so it starts from the route as it is now. */
function RouteForm({
  route,
  executors,
  planName,
  onClose,
}: {
  route: Route;
  executors: Executor[];
  planName: (id: string | undefined) => string;
  onClose: () => void;
}) {
  const update = useUpdateRoute(route.id ?? "");
  const [values, setValues] = useState<RouteFormValues>(() => routeFormValues(route));
  const [error, setError] = useState<string | null>(null);
  // The new value is read before the update is queued: the event is gone by the time React runs it.
  const set = <K extends keyof RouteFormValues>(key: K, value: RouteFormValues[K]) => setValues((current) => ({ ...current, [key]: value }));
  const setOrder = (executorIds: string[]) => set("executorIds", executorIds);
  const unused = executors.filter((executor) => !values.executorIds.includes(executor.id ?? ""));

  function save() {
    setError(null);
    const edit = toRouteChanges(values, route);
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
        <div>
          <Text size="sm" fw={500} id="route-order">
            Executors, best first
          </Text>
          <ol className="s-order" aria-labelledby="route-order">
            {values.executorIds.map((id, index) => (
              <li key={id}>
                <span className="mono">{id}</span>
                <span className="muted">{planName(executors.find((executor) => executor.id === id)?.planId)}</span>
                <span className="s-order-keys">
                  <ActionIcon
                    variant="default"
                    size="md"
                    disabled={index === 0}
                    onClick={() => setOrder(moved(values.executorIds, index, -1))}
                    aria-label={`Move ${id} up`}
                  >
                    ↑
                  </ActionIcon>
                  <ActionIcon
                    variant="default"
                    size="md"
                    disabled={index === values.executorIds.length - 1}
                    onClick={() => setOrder(moved(values.executorIds, index, 1))}
                    aria-label={`Move ${id} down`}
                  >
                    ↓
                  </ActionIcon>
                  <ActionIcon
                    variant="default"
                    size="md"
                    disabled={values.executorIds.length === 1}
                    onClick={() => setOrder(values.executorIds.filter((other) => other !== id))}
                    aria-label={`Take ${id} out of the route`}
                  >
                    ×
                  </ActionIcon>
                </span>
              </li>
            ))}
          </ol>
        </div>
        {unused.length > 0 && (
          <NativeSelect
            label="Add an executor"
            value=""
            onChange={(event) => {
              if (event.currentTarget.value !== "") {
                setOrder([...values.executorIds, event.currentTarget.value]);
              }
            }}
            data={[{ value: "", label: "Choose one to add it last" }, ...unused.map((executor) => ({ value: executor.id ?? "", label: executor.id ?? "" }))]}
          />
        )}
        <Text size="xs" c="dimmed">
          Saved into config/routes.yaml, where the comments stay as they are. Used from the next dispatcher pass on.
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
            Save route
          </Button>
        </Group>
      </Stack>
    </form>
  );
}

/** Mounted fresh each time the form opens, so it starts from the executor as it is now. */
function ExecutorForm({ executor, plans, onClose }: { executor: Executor; plans: { value: string; label: string }[]; onClose: () => void }) {
  const update = useUpdateExecutor(executor.id ?? "");
  const [values, setValues] = useState<ExecutorFormValues>(() => executorFormValues(executor));
  const [error, setError] = useState<string | null>(null);
  // The new value is read before the update is queued: the event is gone by the time React runs it.
  const set = <K extends keyof ExecutorFormValues>(key: K, value: ExecutorFormValues[K]) => setValues((current) => ({ ...current, [key]: value }));

  function save() {
    setError(null);
    const edit = toExecutorChanges(values, executor);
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
        <NativeSelect
          label="Paid by"
          description="Runs on this executor spend this plan's quota."
          value={values.planId}
          onChange={(event) => set("planId", event.currentTarget.value)}
          data={plans}
          data-autofocus
        />
        <Checkbox.Group
          label="Can do"
          description="The kinds of task it may take. None ticked means any kind."
          value={values.skills}
          onChange={(skills) => set("skills", skills)}
        >
          <Group gap="md" mt={6}>
            {SKILLS.map((skill) => (
              <Checkbox key={skill.value} value={skill.value} label={skill.label} />
            ))}
          </Group>
        </Checkbox.Group>
        <TextInput
          label="Model"
          description="Leave empty for the tool's own default."
          placeholder="the tool's default"
          value={values.model}
          onChange={(event) => set("model", event.currentTarget.value)}
        />
        <Text size="xs" c="dimmed">
          Saved into config/routes.yaml, where the comments stay as they are.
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
            Save executor
          </Button>
        </Group>
      </Stack>
    </form>
  );
}
