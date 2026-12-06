// Backlog: the task tool (the "hybrid" design). It answers "what is queued, in what order, and
// where will it run?". Left, filters; middle, the table grouped by plan (with each plan's ripe
// quota and how much of it is lined up) or by status, "Needs you" pinned on top; right, the
// selected task or the new/edit task form. On a phone: chips, a list, details under the row.
//
// Keys: J/K move, A approve, E edit, N new task, G group by plan or status, / filter, Esc close.
import { Button, SegmentedControl, TextInput } from "@mantine/core";
import { useHotkeys } from "@mantine/hooks";
import { Fragment, useEffect, useMemo, useRef, useState } from "react";
import { useSearchParams } from "react-router";
import { useTaskAction } from "../api/queries";
import { useModel } from "../api/useModel";
import { G_ALONE_EVENT } from "../components/frame/actions";
import { Kbd, Meter, Notice, StatusDot } from "../components/ui/parts";
import { FilterChips, FilterGroup, PageBar, Panes, StatusBar, type FilterOption } from "../components/ui/panes";
import { backlogGroups, FILTER_LANES, matches, type BacklogFilters, type BacklogGroup, type GroupBy, type LaneFilter } from "../lib/backlog";
import { formatPercent } from "../lib/labels";
import { LANE_LABELS, laneDot, linedUp, type TaskView } from "../lib/model";
import { formatDayClock } from "../lib/time";
import { TaskForm } from "./backlog/TaskForm";
import { TaskInspector } from "./backlog/TaskInspector";
import { useIsPhone } from "../components/ui/useIsPhone";
import "./backlog/backlog.css";

const GROUP_KEY = "gleaner.backlog.groupBy";

export function BacklogPage() {
  const model = useModel();
  const isPhone = useIsPhone();
  const [params, setParams] = useSearchParams();
  const [groupBy, setGroupBy] = useState<GroupBy>(() => (window.localStorage.getItem(GROUP_KEY) === "status" ? "status" : "plan"));
  const [lane, setLane] = useState<LaneFilter>("all");
  const [kind, setKind] = useState("all");
  const [planFilter, setPlanFilter] = useState("all");
  const [text, setText] = useState("");
  const filterRef = useRef<HTMLInputElement>(null);

  const selectedId = params.get("task");
  const formMode: "new" | "edit" | null = params.get("new") === "1" ? "new" : params.get("edit") === "1" ? "edit" : null;
  const filters: BacklogFilters = { lane, kind, plan: planFilter, text };

  const visible = useMemo(() => model.tasks.filter((view) => matches(view, filters)), [model.tasks, lane, kind, planFilter, text]); // eslint-disable-line react-hooks/exhaustive-deps
  const groups = useMemo(() => backlogGroups(visible, model.plans, groupBy), [visible, model.plans, groupBy]);
  const order = groups.flatMap((group) => group.rows);
  const selected = model.tasks.find((view) => view.id === selectedId) ?? (isPhone ? null : (order[0] ?? null));

  const setQuery = (changes: Record<string, string | null>) => {
    const next = new URLSearchParams(params);
    for (const [key, value] of Object.entries(changes)) {
      if (value == null) {
        next.delete(key);
      } else {
        next.set(key, value);
      }
    }
    setParams(next, { replace: true });
  };
  const select = (id: string | null) => setQuery({ task: id, new: null, edit: null, title: null });
  const toggleGroup = () =>
    setGroupBy((current) => {
      const next = current === "plan" ? "status" : "plan";
      window.localStorage.setItem(GROUP_KEY, next);
      return next;
    });

  useEffect(() => {
    window.addEventListener(G_ALONE_EVENT, toggleGroup);
    return () => window.removeEventListener(G_ALONE_EVENT, toggleGroup);
  });

  const approve = useTaskAction(selected?.id ?? "");
  const move = (step: number) => {
    if (order.length === 0) {
      return;
    }
    const index = selected != null ? order.findIndex((view) => view.id === selected.id) : -1;
    const next = order[Math.min(order.length - 1, Math.max(0, index + step))]!;
    select(next.id);
    document.getElementById(`task-row-${next.id}`)?.scrollIntoView({ block: "nearest" });
  };
  useHotkeys([
    ["j", () => move(1)],
    ["k", () => move(-1)],
    ["ArrowDown", () => move(1)],
    ["ArrowUp", () => move(-1)],
    ["n", () => setQuery({ new: "1", edit: null })],
    ["e", () => selected != null && setQuery({ task: selected.id, edit: "1", new: null })],
    ["a", () => selected?.task.status === "NEEDS_REVIEW" && approve.mutate("approve")],
    ["/", () => filterRef.current?.focus()],
    ["Escape", () => formMode != null && setQuery({ new: null, edit: null, title: null })],
  ]);

  // Counts for the filters, over all open tasks.
  const open = model.tasks.filter((view) => view.lane !== "done");
  const laneOptions: FilterOption<LaneFilter>[] = [
    { value: "all", label: "All", count: open.length },
    ...FILTER_LANES.map((candidate) => ({
      value: candidate,
      label: candidate === "needs" ? "Needs you" : LANE_LABELS[candidate],
      count: model.tasks.filter((view) => view.lane === candidate).length,
      dot: laneDot(candidate),
    })).filter((option) => option.count > 0 || option.value === "ready" || option.value === "needs"),
  ];
  const kinds = ["code", "chat", "asset"]
    .map((candidate) => ({ value: candidate, label: candidate[0]!.toUpperCase() + candidate.slice(1), count: open.filter((view) => (view.task.kind ?? "").toLowerCase() === candidate).length }))
    .filter((option) => option.count > 0);
  const planOptions = model.plans.map((plan) => ({
    value: plan.id,
    label: plan.name,
    count: open.filter((view) => view.plan?.id === plan.id).length,
  }));

  const ready = model.tasks.filter((view) => view.lane === "ready").length;
  const needs = model.tasks.filter((view) => view.lane === "needs").length;
  const running = model.tasks.filter((view) => view.lane === "running").length;
  const ripePlans = model.plans.filter((plan) => plan.state === "ripe");
  const ripeTotal = ripePlans.reduce((sum, plan) => sum + plan.ripe, 0);
  const linedTotal = ripePlans.reduce((sum, plan) => sum + linedUp(model.tasks, plan.id), 0);

  const groupPicker = (
    <span className="b-group">
      {!isPhone && <span className="muted">Group by</span>}
      <SegmentedControl
        size="xs"
        value={groupBy}
        onChange={(value) => {
          setGroupBy(value as GroupBy);
          window.localStorage.setItem(GROUP_KEY, value);
        }}
        data={[
          { value: "plan", label: "Plan" },
          { value: "status", label: "Status" },
        ]}
        aria-label="Group by"
      />
      <Kbd>G</Kbd>
    </span>
  );

  const bar = (
    <PageBar title="Backlog" summary={`${open.length} tasks · ${ready} ready${needs > 0 ? ` · ${needs} needs you` : ""}`}>
      {!isPhone && groupPicker}
      {!isPhone && (
        <TextInput
          ref={filterRef}
          size="xs"
          w={180}
          placeholder="Filter tasks"
          value={text}
          onChange={(event) => setText(event.currentTarget.value)}
          onKeyDown={(event) => event.key === "Escape" && event.currentTarget.blur()}
          rightSection={<Kbd>/</Kbd>}
          aria-label="Filter tasks"
        />
      )}
      <Button onClick={() => setQuery({ new: "1", edit: null })} rightSection={<Kbd onAccent>N</Kbd>}>
        New task
      </Button>
    </PageBar>
  );

  const form =
    formMode != null ? (
      <TaskForm
        key={`${formMode}-${selected?.id ?? ""}`}
        mode={formMode}
        task={formMode === "edit" ? selected : null}
        initialTitle={params.get("title") ?? ""}
        onClose={(createdId) => setQuery({ new: null, edit: null, title: null, task: createdId ?? selected?.id ?? null })}
      />
    ) : null;

  if (isPhone) {
    return (
      <>
        {bar}
        <div className="b-phone-tools">
          {groupPicker}
          {ripeTotal > 0 && (
            <span className="mono muted b-small">
              {formatPercent(linedTotal)} of {formatPercent(ripeTotal)} lined up
            </span>
          )}
        </div>
        <FilterChips label="Status" options={laneOptions} value={lane} onChange={setLane} />
        {form != null && <div className="b-phone-form">{form}</div>}
        <TaskTable groups={groups} selectedId={selected?.id ?? null} onSelect={(id) => select(id === selected?.id ? null : id)} phone />
        {model.loading && <Notice>Loading the tasks…</Notice>}
      </>
    );
  }

  const side = (
    <>
      <FilterGroup label="Status" options={laneOptions} value={lane} onChange={setLane} />
      {kinds.length > 1 && (
        <FilterGroup label="Kind" options={kinds} value={kind} onChange={(value) => setKind(value === kind ? "all" : value)} />
      )}
      <FilterGroup label="Routes to" options={planOptions} value={planFilter} onChange={(value) => setPlanFilter(value === planFilter ? "all" : value)} />
    </>
  );

  const main = (
    <>
      {model.error != null && model.tasks.length === 0 && <Notice tone="rust">Could not load the tasks: {model.error.message}</Notice>}
      {model.loading && <Notice>Loading the tasks…</Notice>}
      {!model.loading && model.tasks.length === 0 && (
        <Notice action={<Button size="xs" onClick={() => setQuery({ new: "1" })}>New task</Button>}>
          No tasks yet. Add one here, or put a YAML file in config/tasks.
        </Notice>
      )}
      {!model.loading && model.tasks.length > 0 && (
        <TaskTable groups={groups} selectedId={selected?.id ?? null} onSelect={select} />
      )}
    </>
  );

  const inspector = form ?? (selected != null ? <TaskInspector view={selected} /> : <div className="g-empty-insp">Select a task to see its details.</div>);

  return (
    <>
      {bar}
      <Panes side={side} main={main} inspector={inspector} />
      <StatusBar
        items={[
          ...(ripeTotal > 0 ? [`LINED UP ${formatPercent(linedTotal)} OF ${formatPercent(ripeTotal)} RIPE`] : []),
          [needs > 0 ? `${needs} NEEDS YOU` : null, running > 0 ? `${running} RUNNING` : null].filter(Boolean).join(" · "),
        ]}
        keys="J/K MOVE · A APPROVE · E EDIT · G GROUP · N NEW · / FILTER"
      />
    </>
  );
}

function TaskTable({
  groups,
  selectedId,
  onSelect,
  phone = false,
}: {
  groups: BacklogGroup[];
  selectedId: string | null;
  onSelect: (id: string) => void;
  phone?: boolean;
}) {
  if (groups.length === 0) {
    return <Notice>No tasks match the filters.</Notice>;
  }
  return (
    <div className={phone ? "b-list" : "g-table b-table"} role="listbox" aria-label="Tasks">
      {!phone && (
        <div className="g-tr g-th" aria-hidden>
          <span className="b-c-n">#</span>
          <span className="b-c-t">Task</span>
          <span className="b-c-r">Repeats</span>
          <span className="b-c-c">Cost</span>
          <span className="b-c-p">Routes to</span>
          <span className="b-c-s">Status</span>
        </div>
      )}
      {groups.map((group) => (
        <Fragment key={group.key}>
          <GroupHeader group={group} />
          {group.rows.map((view) =>
            phone ? (
              <PhoneRow key={view.id} view={view} selected={view.id === selectedId} onSelect={onSelect} />
            ) : (
              <button
                key={view.id}
                id={`task-row-${view.id}`}
                type="button"
                role="option"
                aria-selected={view.id === selectedId}
                className="g-tr"
                onClick={() => onSelect(view.id)}
              >
                <span className="b-c-n mono">{view.order != null ? String(view.order).padStart(2, "0") : ""}</span>
                <span className="b-c-t">{view.title}</span>
                <span className="b-c-r">{view.repeats}</span>
                <span className="b-c-c mono">{view.cost != null ? formatPercent(view.cost) : "—"}</span>
                <span className="b-c-p">{view.plan?.name ?? view.routeName}</span>
                <span className="b-c-s">
                  <StatusDot kind={laneDot(view.lane)} />
                  {view.rowStatus}
                </span>
              </button>
            ),
          )}
        </Fragment>
      ))}
    </div>
  );
}

/** A plan group shows its ripe quota, a meter of how much is lined up, and its reset. */
function GroupHeader({ group }: { group: BacklogGroup }) {
  const model = useModel();
  const plan = group.plan;
  if (plan == null) {
    return (
      <div className="g-grp">
        <span className="g-grp-label" style={{ color: group.rust ? "var(--g-rust)" : "var(--g-muted)" }}>
          {group.label}
        </span>
      </div>
    );
  }
  const ripe = plan.state === "ripe";
  const lined = linedUp(model.tasks, plan.id);
  const reset = plan.resetsAtMs != null ? `resets ${formatDayClock(plan.resetsAtMs)}` : null;
  return (
    <div className="g-grp">
      <span className="g-grp-label">{plan.name}</span>
      <span className="b-cap">
        <span className="mono b-fig" data-ripe={ripe || undefined}>
          {ripe ? `${formatPercent(plan.ripe)} ripe` : "—"}
        </span>
        {ripe && (
          <Meter
            label={`${formatPercent(lined)} lined up of ${formatPercent(plan.ripe)} ripe`}
            parts={[
              { percent: 100, look: "acc" },
              { percent: (lined / plan.ripe) * 100, look: "text" },
            ]}
          />
        )}
        <span className="b-note">
          {ripe ? [`${formatPercent(lined)} lined up`, reset].filter(Boolean).join(" · ") : `${plan.line}${group.rows.length === 0 ? " · nothing routed here" : ""}`}
        </span>
      </span>
    </div>
  );
}

function PhoneRow({ view, selected, onSelect }: { view: TaskView; selected: boolean; onSelect: (id: string) => void }) {
  return (
    <>
      <button type="button" role="option" aria-selected={selected} className="b-prow" onClick={() => onSelect(view.id)}>
        <StatusDot kind={laneDot(view.lane)} />
        <span className="b-prow-text">
          <b>{view.title}</b>
          <span>
            {view.lane === "needs" && view.plan != null ? `${view.plan.name} · ` : ""}
            {view.rowStatus}
          </span>
        </span>
        <span className="mono">{view.cost != null ? formatPercent(view.cost) : ""}</span>
      </button>
      {selected && (
        <div className="b-pdetail">
          <TaskInspector view={view} compact />
        </div>
      )}
    </>
  );
}
