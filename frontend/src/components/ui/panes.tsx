// The frame of a working page (Plans, Backlog, Runs, Settings): page bar on top, three panes
// (filters or a list, the main table or chart, the inspector), status bar at the bottom.
// On a phone the panes stack: filters become a row of chips, the inspector opens under the
// selected row (the pages decide that part, with useIsPhone).
import type { ReactNode } from "react";
import { useModel } from "../../api/useModel";
import { modeLabel } from "../../lib/dispatch";
import { formatClock, MINUTE_MS } from "../../lib/time";
import { StatusDot } from "./parts";

export function PageBar({ title, summary, children }: { title: string; summary?: ReactNode; children?: ReactNode }) {
  return (
    <div className="g-pagebar">
      <h1 className="g-pagebar-title">{title}</h1>
      {summary != null && <span className="g-pagebar-summary mono">{summary}</span>}
      <span className="g-spacer" />
      {children}
    </div>
  );
}

export function Panes({ side, main, inspector }: { side?: ReactNode; main: ReactNode; inspector?: ReactNode }) {
  return (
    <div className="g-panes">
      {side != null && (
        <aside className="g-side" aria-label="Filters">
          {side}
        </aside>
      )}
      {/* Focusable, so the keyboard can scroll it even when it holds no button or link. */}
      <div className="g-main" tabIndex={0}>
        {main}
      </div>
      {inspector != null && (
        <aside className="g-insp" aria-label="Details">
          {inspector}
        </aside>
      )}
    </div>
  );
}

/** The scheduler ticks every 15 minutes; the next tick is 15 minutes after the last one. */
const TICK_MS = 15 * MINUTE_MS;

/** Dry run or live, the next scheduler tick, the page's own counts, and its keyboard hints. */
export function StatusBar({ items, keys }: { items: ReactNode[]; keys?: string }) {
  const model = useModel();
  const mode = model.dispatch?.mode;
  const paused = model.dispatch?.paused === true;
  const nextTick = model.lastTickAt != null ? Date.parse(model.lastTickAt) + TICK_MS : null;
  return (
    <footer className="g-statusbar mono">
      <span>
        <StatusDot kind={mode === "LIVE" ? "ripe" : "idle"} />
        {modeLabel(mode).toUpperCase()}
      </span>
      {paused && <span className="acc">PAUSED</span>}
      {nextTick != null && <span>NEXT TICK {formatClock(Math.max(nextTick, model.nowMs))}</span>}
      {items.map((item, index) => (
        <span key={index}>{item}</span>
      ))}
      <span className="g-spacer" />
      {keys != null && <span className="g-keys">{keys}</span>}
    </footer>
  );
}

/** A section of the inspector, with an optional label. */
export function InspectorSection({ label, children, grow }: { label?: string; children: ReactNode; grow?: boolean }) {
  return (
    <section className="g-sec" data-grow={grow || undefined}>
      {label != null && <div className="g-cap g-sec-cap">{label}</div>}
      {children}
    </section>
  );
}

/** One "key: value" line of the inspector. */
export function KV({ k, children, mono }: { k: string; children: ReactNode; mono?: boolean }) {
  return (
    <div className="g-kv">
      <span>{k}</span>
      <span className={mono ? "mono" : undefined}>{children}</span>
    </div>
  );
}

export interface FilterOption<T extends string> {
  value: T;
  label: string;
  count: number;
  dot?: Parameters<typeof StatusDot>[0]["kind"];
}

/** A group of filters in the left pane: one selected at a time. */
export function FilterGroup<T extends string>({
  label,
  options,
  value,
  onChange,
}: {
  label: string;
  options: FilterOption<T>[];
  value: T;
  onChange: (value: T) => void;
}) {
  return (
    <div role="group" aria-label={label}>
      <div className="g-cap g-side-cap">{label}</div>
      {options.map((option) => (
        <button
          key={option.value}
          type="button"
          className="g-filter"
          aria-pressed={option.value === value}
          onClick={() => onChange(option.value)}
        >
          {option.dot != null && <StatusDot kind={option.dot} />}
          <b>{option.label}</b>
          <i className="mono">{option.count}</i>
        </button>
      ))}
    </div>
  );
}

/** The phone version of a filter group: one swipeable row of chips. */
export function FilterChips<T extends string>({
  label,
  options,
  value,
  onChange,
}: {
  label: string;
  options: FilterOption<T>[];
  value: T;
  onChange: (value: T) => void;
}) {
  return (
    <div className="g-chips" role="group" aria-label={label}>
      {options.map((option) => (
        <button
          key={option.value}
          type="button"
          className="g-chip"
          aria-pressed={option.value === value}
          onClick={() => onChange(option.value)}
        >
          {option.dot != null && <StatusDot kind={option.dot} />}
          {option.label}
          <i className="mono">{option.count}</i>
        </button>
      ))}
    </div>
  );
}
