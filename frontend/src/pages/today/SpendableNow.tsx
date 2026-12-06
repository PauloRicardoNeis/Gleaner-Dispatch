// "Spendable now": one row per plan. Left, the plan's name, its big ripe number and one status
// line. Right, a three-day timeline with the open quota until the reset, the "now" line, and
// chips for the work lined up on the plan. The phone version is a stack of compact cards.
import { useNavigate } from "react-router";
import { useModel } from "../../api/useModel";
import { formatPercent } from "../../lib/labels";
import { planDot, type PlanView, type TaskView } from "../../lib/model";
import { dayMarks, spanOf } from "../../lib/timeline";
import { formatClock, formatDayClock } from "../../lib/time";
import { Notice, StatusDot } from "../../components/ui/parts";
import { useAppActions } from "../../components/frame/actions";

export function SpendableNow() {
  const model = useModel();
  const marks = dayMarks(model.nowMs);
  return (
    <section className="t-panel t-spend" aria-label="Spendable now">
      <div className="t-spend-scroll">
        <div className="t-spend-head">
          <div className="t-left g-cap t-head-label">Spendable now</div>
          <div className="t-track-head mono">
            <span className="t-now-label">now {formatClock(model.nowMs)}</span>
            {marks.map((mark) => (
              <span key={mark.atMs} style={{ left: `${mark.left}%` }}>
                {new Date(mark.atMs).toLocaleDateString(undefined, { weekday: "short" })}
              </span>
            ))}
          </div>
        </div>
        {model.loading && <Notice>Loading the plans…</Notice>}
        {!model.loading && model.plans.length === 0 && (
          <Notice>No plans yet. Add one to config/plans.yaml; the backend reads it on start.</Notice>
        )}
        {model.plans.map((plan, index) => (
          <PlanRow key={plan.id} plan={plan} index={index} tasks={model.tasks} />
        ))}
        <Legend />
      </div>
    </section>
  );
}

function PlanRow({ plan, index, tasks }: { plan: PlanView; index: number; tasks: TaskView[] }) {
  const model = useModel();
  const ripe = plan.state === "ripe";
  return (
    <div className="t-row" style={{ animationDelay: `${0.05 + index * 0.1}s` }}>
      <div className="t-left t-plan" data-ripe={ripe || undefined}>
        <div className="t-plan-name">{plan.name}</div>
        <div className="t-big mono" data-ripe={ripe || undefined}>
          {formatPercent(plan.ripe)}
        </div>
        <div className="t-line">
          <StatusDot kind={planDot(plan.state)} />
          {plan.line}
        </div>
      </div>
      <div className="t-track">
        <div className="t-nowline" aria-hidden />
        <OpenBar plan={plan} nowMs={model.nowMs} />
        <WorkChips plan={plan} tasks={tasks} />
      </div>
    </div>
  );
}

/** The plan's open quota on the timeline, with its state in words. */
function OpenBar({ plan, nowMs }: { plan: PlanView; nowMs: number }) {
  const resetsAt = plan.resetsAtMs;
  const resetText = resetsAt != null ? formatDayClock(resetsAt) : null;
  switch (plan.state) {
    case "ripe": {
      const span = resetsAt != null ? spanOf(nowMs, resetsAt, nowMs) : { left: 0, width: 100, clipped: true };
      return (
        <Bar look="ripe" span={span}>
          {resetText != null ? `open until the reset on ${resetText}` : "open now"}
          <span className="t-sweep" aria-hidden />
        </Bar>
      );
    }
    case "held": {
      const span = resetsAt != null ? spanOf(nowMs, resetsAt, nowMs) : null;
      return (
        <Bar look="growing" span={span ?? { left: 0, width: 40 }}>
          {resetText != null ? `held · the window resets on ${resetText}` : "held"}
        </Bar>
      );
    }
    case "learning":
      return (
        <Bar look="learning" span={{ left: 0.4, width: 28 }}>
          {plan.line}
        </Bar>
      );
    case "stale":
      return (
        <Bar look="stale" span={{ left: 0.4, width: 34 }}>
          {plan.line} · record one
        </Bar>
      );
    case "paused":
      return (
        <Bar look="muted" span={{ left: 0.4, width: 28 }}>
          {plan.line}
        </Bar>
      );
    case "no_data":
      return (
        <Bar look="muted" span={{ left: 0.4, width: 28 }}>
          no reading yet
        </Bar>
      );
  }
}

function Bar({
  look,
  span,
  children,
}: {
  look: "ripe" | "growing" | "learning" | "stale" | "muted";
  span: { left: number; width: number } | null;
  children: React.ReactNode;
}) {
  if (span == null) {
    return null;
  }
  return (
    <div className="t-bar" data-look={look} style={{ left: `calc(${span.left}% + 6px)`, width: `calc(${span.width}% - 6px)` }}>
      <span className="t-bar-text">{children}</span>
    </div>
  );
}

/** Running work first, then what is lined up on the plan, at most four chips. */
function WorkChips({ plan, tasks }: { plan: PlanView; tasks: TaskView[] }) {
  const navigate = useNavigate();
  const onPlan = tasks.filter(
    (task) => task.plan?.id === plan.id && (task.lane === "running" || task.lane === "ready" || task.lane === "recurring"),
  );
  if (onPlan.length === 0) {
    return null;
  }
  const shown = onPlan.slice(0, 4);
  return (
    <div className="t-chips">
      {shown.map((task) => (
        <button
          key={task.id}
          type="button"
          className="t-chip"
          data-lane={task.lane}
          onClick={() => navigate(task.runId != null ? `/runs?run=${task.runId}` : `/backlog?task=${encodeURIComponent(task.id)}`)}
        >
          {task.lane === "running" ? "Running · " : ""}
          {shortTitle(task.title)}
          {task.lane === "running" && task.runId != null ? ` · #${task.runId}` : ""}
          {task.lane === "ready" && task.cost != null ? ` · ${formatPercent(task.cost)}` : ""}
          {task.lane === "recurring" ? ` · ${task.repeats}` : ""}
        </button>
      ))}
      {onPlan.length > shown.length && <span className="t-more mono">+{onPlan.length - shown.length}</span>}
    </div>
  );
}

function shortTitle(title: string): string {
  return title.length > 28 ? `${title.slice(0, 27)}…` : title;
}

function Legend() {
  return (
    <div className="t-legend">
      <span>
        <StatusDot kind="ripe" />
        Ripe: leftover that is lost at the reset
      </span>
      <span>
        <StatusDot kind="growing" />
        Held: nothing spare yet
      </span>
      <span>
        <StatusDot kind="needs" />
        Needs you
      </span>
    </div>
  );
}

/** Phone: each plan as a compact card with its big number, status line and one bar to the reset. */
export function PlanCards() {
  const model = useModel();
  const actions = useAppActions();
  return (
    <section aria-label="Spendable now">
      <div className="g-cap t-sec-label">Spendable now</div>
      <div className="t-panel">
        {model.plans.map((plan) => {
          const ripe = plan.state === "ripe";
          const span =
            plan.resetsAtMs != null && (ripe || plan.state === "held") ? spanOf(model.nowMs, plan.resetsAtMs, model.nowMs) : null;
          return (
            <div key={plan.id} className="t-card">
              <div className="t-card-top">
                <div>
                  <div className="t-plan-name">{plan.name}</div>
                  <div className="t-line">
                    <StatusDot kind={planDot(plan.state)} />
                    {plan.line}
                  </div>
                </div>
                <div className="t-big t-big-phone mono" data-ripe={ripe || undefined}>
                  {formatPercent(plan.ripe)}
                </div>
              </div>
              {span != null && (
                <>
                  <div className="t-card-bar" data-look={ripe ? "ripe" : "growing"}>
                    <span style={{ width: `${Math.max(span.width, 4)}%` }} />
                  </div>
                  <div className="t-card-note">
                    {ripe ? "open until the reset on " : "held until the reset on "}
                    {plan.resetsAtMs != null ? formatDayClock(plan.resetsAtMs) : ""}
                  </div>
                </>
              )}
              {plan.state === "stale" && (
                <button type="button" className="t-link" onClick={() => actions.recordReading(plan.id)}>
                  Record a reading
                </button>
              )}
            </div>
          );
        })}
      </div>
    </section>
  );
}
