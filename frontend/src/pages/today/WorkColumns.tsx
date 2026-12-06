// The three work columns of Today: Needs you (approvals, failed tasks, old readings), Running and
// Done today, and Up next (the next three tasks in dispatch order).
import { Button } from "@mantine/core";
import { Link, useNavigate } from "react-router";
import { useTaskAction } from "../../api/queries";
import { useModel } from "../../api/useModel";
import { useAppActions } from "../../components/frame/actions";
import { SectionLabel, StatusDot } from "../../components/ui/parts";
import { codeLabel } from "../../lib/tasks";
import { formatPercent } from "../../lib/labels";
import { isActiveRun } from "../../lib/runs";
import { formatDay, formatHoursMinutes, sameDay } from "../../lib/time";
import type { TaskView } from "../../lib/model";
import { useIsPhone } from "../../components/ui/useIsPhone";

export function NeedsYou() {
  const model = useModel();
  const actions = useAppActions();
  const isPhone = useIsPhone();
  const tasks = model.tasks.filter((task) => task.lane === "needs");
  const readings = model.plans.filter((plan) => plan.state === "stale" || plan.state === "no_data");
  const count = tasks.length + readings.length;

  return (
    <section className="t-col" aria-label="Needs you">
      <SectionLabel count={count} rust>
        Needs you
      </SectionLabel>
      <div className="t-list" data-boxed={isPhone || undefined}>
        {count === 0 && <div className="t-empty">Nothing needs you.</div>}
        {tasks.map((task) => (
          <NeedsTask key={task.id} task={task} />
        ))}
        {readings.map((plan) => (
          <div key={plan.id} className="t-item" data-stack={isPhone || undefined}>
            <div className="t-item-text">
              <div className="t-item-title">
                {plan.state === "no_data" ? `${plan.name} has no reading yet` : `${plan.name} ${plan.line}`}
              </div>
              <div className="t-item-sub">the forecast needs a fresh one</div>
            </div>
            <Button variant="default" fullWidth={isPhone} size={isPhone ? "md" : "sm"} onClick={() => actions.recordReading(plan.id)}>
              {isPhone ? "Record a reading" : "Record"}
            </Button>
          </div>
        ))}
      </div>
    </section>
  );
}

function NeedsTask({ task }: { task: TaskView }) {
  const action = useTaskAction(task.id);
  const isPhone = useIsPhone();
  const failed = task.task.status === "FAILED";
  return (
    <div className="t-item" data-stack={isPhone || undefined}>
      <div className="t-item-text">
        <Link to={`/backlog?task=${encodeURIComponent(task.id)}`} className="t-item-title t-plain">
          {task.title}
        </Link>
        <div className="t-item-sub">
          {failed ? "the last run failed" : "waiting for approval"}
          {task.cost != null ? ` · ${formatPercent(task.cost)}` : ""}
        </div>
      </div>
      <Button
        variant={failed ? "default" : "filled"}
        fullWidth={isPhone}
        size={isPhone ? "md" : "sm"}
        loading={action.isPending}
        onClick={() => action.mutate(failed ? "resume" : "approve")}
      >
        {failed ? "Retry" : "Approve"}
      </Button>
    </div>
  );
}

export function RunningAndDone() {
  const model = useModel();
  const isPhone = useIsPhone();
  const navigate = useNavigate();
  const titles = new Map(model.tasks.map((task) => [task.id, task.title]));
  const planNames = new Map(model.plans.map((plan) => [plan.id, plan.name]));
  const running = model.runs.filter(isActiveRun);
  const done = model.runs.filter(
    (run) => run.status === "SUCCEEDED" && run.endedAt != null && sameDay(Date.parse(run.endedAt), model.nowMs),
  );

  return (
    <section className="t-col" aria-label="Running and done today">
      <SectionLabel count={running.length}>Running</SectionLabel>
      <div className="t-list" data-boxed={isPhone || undefined}>
        {running.length === 0 && <div className="t-empty">Nothing is running.</div>}
        {running.map((run) => (
          <button key={run.id} type="button" className="t-item t-run" onClick={() => navigate(`/runs?run=${run.id}`)}>
            <StatusDot kind="ripe" />
            <div className="t-item-text">
              <div className="t-item-title">{titles.get(run.taskId ?? "") ?? run.taskId}</div>
              <div className="t-item-sub">
                #{run.id} · {planNames.get(run.planId ?? "") ?? run.planId}
              </div>
            </div>
            <span className="mono t-elapsed">
              {run.startedAt != null ? formatHoursMinutes(model.nowMs - Date.parse(run.startedAt)) : "queued"}
            </span>
            <span className="t-progress" aria-hidden />
          </button>
        ))}
      </div>
      {!isPhone && (
        <>
          <SectionLabel count={done.length}>Done today</SectionLabel>
          <div className="t-list">
            {done.length === 0 && <div className="t-empty">Nothing finished yet today.</div>}
            {done.map((run) => (
              <div key={run.id} className="t-item">
                <div className="t-item-text">
                  <Link to={`/runs?run=${run.id}`} className="t-item-title t-plain">
                    {titles.get(run.taskId ?? "") ?? run.taskId}
                  </Link>
                  <div className="t-item-sub">
                    #{run.id}
                    {run.resultLink != null || run.branch != null ? " · " : ""}
                    {run.resultLink != null && /^https?:/.test(run.resultLink) ? (
                      <a href={run.resultLink} target="_blank" rel="noreferrer">
                        {run.branch ?? "result"}
                      </a>
                    ) : (
                      (run.branch ?? run.resultLink)
                    )}
                  </div>
                </div>
              </div>
            ))}
          </div>
        </>
      )}
    </section>
  );
}

export function UpNext() {
  const model = useModel();
  const isPhone = useIsPhone();
  const queued = model.tasks.filter((task) => task.lane === "ready" || task.lane === "waiting" || task.lane === "recurring");
  const next = queued.slice(0, 3);
  return (
    <section className="t-col" aria-label="Up next">
      <SectionLabel count={queued.length}>Up next</SectionLabel>
      <div className="t-list" data-boxed={isPhone || undefined}>
        {next.length === 0 && <div className="t-empty">The backlog is empty.</div>}
        {next.map((task) => (
          <Link key={task.id} to={`/backlog?task=${encodeURIComponent(task.id)}`} className="t-item t-plain">
            <div className="t-item-text">
              <div className="t-item-title">{task.title}</div>
              <div className="t-item-sub">
                {codeLabel(task.task.kind)}
                {task.task.deadline != null ? ` · due ${formatDay(task.task.deadline)}` : ""}
                {task.lane === "waiting" ? " · waits for quota" : ""}
              </div>
            </div>
            <span className="mono muted">{task.cost != null ? formatPercent(task.cost) : "—"}</span>
          </Link>
        ))}
        {queued.length > next.length && (
          <div className="t-more-link">
            <Link to="/backlog">{queued.length - next.length} more in Backlog</Link>
          </div>
        )}
      </div>
    </section>
  );
}
