// Small shared parts of every page: the status dot, the key hint, the meter, the stat tile and
// the section label. One look per meaning, everywhere (see "Status dot" in the design spec).
import type { CSSProperties, ReactNode } from "react";
import type { DotKind } from "../../lib/model";

/**
 * Solid accent = ripe or ready, accent outline = growing or waiting, rust = needs you,
 * white pulsing = running, grey outline = idle, dim outline = learning, paused or done.
 */
export function StatusDot({ kind, label }: { kind: DotKind; label?: string }) {
  return <span className="g-dot" data-kind={kind} role={label != null ? "img" : undefined} aria-label={label} />;
}

/** A small keycap: <Kbd>N</Kbd>. Hidden on phones, which have no keyboard hints. */
export function Kbd({ children, onAccent = false }: { children: ReactNode; onAccent?: boolean }) {
  return (
    <kbd className="g-kbd" data-on-acc={onAccent || undefined}>
      {children}
    </kbd>
  );
}

export interface MeterPart {
  /** 0 to 100, in percent of the meter's width. */
  percent: number;
  look: "acc" | "acc-outline" | "text" | "rust";
}

/** A thin bar: parts are drawn from the left, each on top of the one before. */
export function Meter({ parts, label, width }: { parts: MeterPart[]; label: string; width?: CSSProperties["width"] }) {
  return (
    <span className="g-meter" role="img" aria-label={label} style={{ width }}>
      {parts.map((part, index) => (
        <span key={index} data-look={part.look} style={{ width: `${clamp(part.percent)}%` }} />
      ))}
    </span>
  );
}

function clamp(value: number): number {
  return Math.min(100, Math.max(0, value));
}

/** A label, a big monospace number and one line of context. */
export function StatTile({
  label,
  value,
  note,
  tone,
}: {
  label: string;
  value: ReactNode;
  note?: ReactNode;
  tone?: "acc" | "dim";
}) {
  return (
    <div className="g-stat">
      <div className="g-cap">{label}</div>
      <div className="g-stat-value" data-tone={tone}>
        {value}
      </div>
      {note != null && <div className="g-stat-note">{note}</div>}
    </div>
  );
}

/** Small, uppercase, letter-spaced section label, with an optional count after it. */
export function SectionLabel({ children, count, rust = false }: { children: ReactNode; count?: number; rust?: boolean }) {
  return (
    <div className="g-cap">
      {children}
      {count != null && count > 0 && <span className={rust ? "g-cap-count rust" : "g-cap-count"}>{count}</span>}
    </div>
  );
}

/** "Loading…", an error, or an empty state: one line, and the one action that fixes it. */
export function Notice({ children, action, tone }: { children: ReactNode; action?: ReactNode; tone?: "rust" }) {
  return (
    <div className="g-notice" data-tone={tone}>
      <span>{children}</span>
      {action}
    </div>
  );
}
