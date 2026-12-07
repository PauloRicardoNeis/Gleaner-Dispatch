// The command search (⌘K): what needs you first, then actions, then pages. Typing searches the
// tasks, the runs and the actions; with no match it offers to make a task with that title.
// Arrow keys move, Enter opens, ⌘Enter runs the selected task now, Esc closes.
import { Modal } from "@mantine/core";
import { useEffect, useMemo, useState, type ReactNode } from "react";
import { useNavigate } from "react-router";
import { usePauseChange, useRunNow } from "../../api/dispatchQueries";
import { useModel } from "../../api/useModel";
import { formatPercent } from "../../lib/labels";
import { laneDot, runDot, runResult, runResultText, type DotKind, type TaskView } from "../../lib/model";
import { Kbd, StatusDot } from "../ui/parts";
import { useAppActions } from "./actions";
import { NAV } from "./nav";

interface Item {
  id: string;
  group: string;
  kind: "TASK" | "RUN" | "DO" | "PAGE";
  dot?: DotKind;
  label: string;
  meta?: ReactNode;
  run: () => void;
  taskId?: string;
}

const PAGE_LETTER: Record<string, string> = { "/": "T", "/plans": "P", "/backlog": "B", "/runs": "R", "/settings": "S" };

export function CommandSearch({ opened, onClose }: { opened: boolean; onClose: () => void }) {
  return (
    // The parts of Modal one by one, so the dialog itself gets the name (a plain Modal puts an
    // aria-label on its outer wrapper, which has no role, and leaves the dialog unnamed).
    <Modal.Root
      opened={opened}
      onClose={onClose}
      size={580}
      yOffset="12vh"
      radius="md"
      padding={0}
      // The class goes to the dialog box through the root: a className on Modal.Content lands on
      // the full-screen wrapper around it, and the box's background then covers the whole page.
      classNames={{ content: "cs-modal" }}
    >
      <Modal.Overlay backgroundOpacity={0.6} blur={2} />
      <Modal.Content aria-label="Command search" aria-labelledby={undefined}>
        <Modal.Body p={0}>{opened && <Palette onClose={onClose} />}</Modal.Body>
      </Modal.Content>
    </Modal.Root>
  );
}

function Palette({ onClose }: { onClose: () => void }) {
  const model = useModel();
  const navigate = useNavigate();
  const actions = useAppActions();
  const pause = usePauseChange();
  const [query, setQuery] = useState("");
  const [active, setActive] = useState(0);
  const paused = model.dispatch?.paused === true;
  const nextReady = model.tasks.find((task) => task.lane === "ready");

  const go = (path: string) => () => {
    onClose();
    navigate(path);
  };
  const openTask = (task: TaskView) => go(`/backlog?task=${encodeURIComponent(task.id)}`);

  const actionItems: Item[] = [
    { id: "new", group: "Actions", kind: "DO", label: "New task", meta: <Kbd>N</Kbd>, run: go("/backlog?new=1") },
    {
      id: "reading",
      group: "Actions",
      kind: "DO",
      label: "Record a reading",
      meta: <Kbd>R</Kbd>,
      run: () => {
        onClose();
        actions.recordReading();
      },
    },
    {
      id: "pause",
      group: "Actions",
      kind: "DO",
      label: paused ? "Resume dispatching" : "Pause all",
      meta: <Kbd>P</Kbd>,
      run: () => {
        onClose();
        pause.mutate({ action: paused ? "resume" : "pause" });
      },
    },
    ...(nextReady != null
      ? [
          {
            id: "next",
            group: "Actions",
            kind: "DO" as const,
            label: "Run the next ready task",
            meta: <span className="muted">{nextReady.title}</span>,
            run: openTask(nextReady),
            taskId: nextReady.id,
          },
        ]
      : []),
  ];

  const items: Item[] = useMemo(() => {
    const q = query.trim().toLowerCase();
    if (q === "") {
      const needs = model.tasks
        .filter((task) => task.lane === "needs")
        .map<Item>((task) => ({
          id: `t-${task.id}`,
          group: "Needs you",
          kind: "TASK",
          dot: "needs",
          label: task.task.status === "FAILED" ? `Retry: ${task.title}` : `Approve: ${task.title}`,
          meta: [task.plan?.name, task.cost != null ? formatPercent(task.cost) : null].filter(Boolean).join(" · "),
          run: openTask(task),
        }));
      const pages = NAV.map<Item>((page) => ({
        id: `p-${page.to}`,
        group: "Go to",
        kind: "PAGE",
        label: page.label,
        meta: (
          <span className="cs-keys">
            <Kbd>G</Kbd>
            <Kbd>{PAGE_LETTER[page.to]}</Kbd>
          </span>
        ),
        run: go(page.to),
      }));
      return [...needs, ...actionItems, ...pages];
    }
    const tasks = model.tasks
      .filter((task) => task.title.toLowerCase().includes(q) || task.id.toLowerCase().includes(q))
      .slice(0, 6)
      .map<Item>((task) => ({
        id: `t-${task.id}`,
        group: "Tasks",
        kind: "TASK",
        dot: laneDot(task.lane),
        label: task.title,
        meta: [task.rowStatus, task.cost != null ? formatPercent(task.cost) : null].filter(Boolean).join(" · "),
        run: openTask(task),
        taskId: task.id,
      }));
    const titles = new Map(model.tasks.map((task) => [task.id, task.title]));
    const runs = model.runs
      .filter((run) => `#${run.id} ${titles.get(run.taskId ?? "") ?? run.taskId ?? ""}`.toLowerCase().includes(q))
      .slice(0, 4)
      .map<Item>((run) => ({
        id: `r-${run.id}`,
        group: "Runs",
        kind: "RUN",
        dot: runDot(runResult(run)),
        label: `#${run.id} ${titles.get(run.taskId ?? "") ?? run.taskId ?? ""}`,
        meta: runResultText(run),
        run: go(`/runs?run=${run.id}`),
      }));
    const matchingActions = actionItems.filter((item) => item.label.toLowerCase().includes(q));
    const create: Item = {
      id: "create",
      group: "Actions",
      kind: "DO",
      label: `New task called "${query.trim()}"`,
      meta: <Kbd>Enter</Kbd>,
      run: go(`/backlog?new=1&title=${encodeURIComponent(query.trim())}`),
    };
    return [...tasks, ...runs, ...matchingActions, create];
    // actionItems and the helpers are rebuilt each render from the same inputs.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [query, model.tasks, model.runs, paused, nextReady?.id]);

  const selected = items[Math.min(active, items.length - 1)];
  const runNow = useRunNow(selected?.taskId ?? "");
  const noMatches = query.trim() !== "" && items.length === 1;
  const selectedOptionId = selected != null ? `cs-${selected.id}` : undefined;

  // The focus never leaves the input, so the browser does not scroll the list for us.
  useEffect(() => {
    if (selectedOptionId != null) {
      document.getElementById(selectedOptionId)?.scrollIntoView({ block: "nearest" });
    }
  }, [selectedOptionId]);

  function onKeyDown(event: React.KeyboardEvent) {
    if (event.key === "ArrowDown") {
      event.preventDefault();
      setActive((index) => Math.min(items.length - 1, index + 1));
    } else if (event.key === "ArrowUp") {
      event.preventDefault();
      setActive((index) => Math.max(0, index - 1));
    } else if (event.key === "Enter" && selected != null) {
      event.preventDefault();
      if ((event.metaKey || event.ctrlKey) && selected.taskId != null) {
        runNow.mutate(undefined, { onSuccess: onClose });
      } else {
        selected.run();
      }
    }
  }

  let lastGroup = "";
  return (
    <div className="cs" onKeyDown={onKeyDown}>
      <div className="cs-input">
        <span className="muted mono">›</span>
        <input
          autoFocus
          value={query}
          onChange={(event) => {
            setQuery(event.target.value);
            setActive(0);
          }}
          placeholder="Search tasks, plans and runs, or type a command"
          role="combobox"
          aria-label="Search or run a command"
          aria-expanded
          aria-autocomplete="list"
          aria-controls="cs-list"
          aria-activedescendant={selectedOptionId}
        />
        {query.trim() !== "" && !noMatches && <span className="mono muted cs-count">{items.length - 1} results</span>}
      </div>
      {/* No tab stop: the input owns the focus and points at the selected option. A click on an
          option must not take the focus away from the input either. */}
      <div className="cs-list" id="cs-list" role="listbox" aria-label="Results" onMouseDown={(event) => event.preventDefault()}>
        {noMatches && <div className="cs-empty">Nothing matches "{query.trim()}".</div>}
        {items.map((item, index) => {
          const header = !noMatches && item.group !== lastGroup ? item.group : null;
          lastGroup = item.group;
          return (
            <div key={item.id}>
              {header != null && <div className="g-cap cs-group">{header}</div>}
              <div
                id={`cs-${item.id}`}
                role="option"
                aria-selected={index === active}
                className="cs-item"
                onMouseMove={() => setActive(index)}
                onClick={item.run}
              >
                <span className="cs-kind mono">{item.kind}</span>
                {item.dot != null && <StatusDot kind={item.dot} />}
                <span className="cs-label">{highlight(item.label, query)}</span>
                <span className="cs-meta">{item.meta}</span>
              </div>
            </div>
          );
        })}
      </div>
      <div className="cs-foot mono">
        <span>↑↓ MOVE</span>
        <span>ENTER OPEN</span>
        <span>⌘ENTER RUN NOW</span>
        <span className="g-spacer" />
        <span>ESC CLOSE</span>
      </div>
    </div>
  );
}

function highlight(text: string, query: string): ReactNode {
  const q = query.trim();
  if (q === "") {
    return text;
  }
  const at = text.toLowerCase().indexOf(q.toLowerCase());
  if (at === -1) {
    return text;
  }
  return (
    <>
      {text.slice(0, at)}
      <mark>{text.slice(at, at + q.length)}</mark>
      {text.slice(at + q.length)}
    </>
  );
}
