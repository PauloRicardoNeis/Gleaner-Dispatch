// A horizontal bar showing how much of a window is used, 0 to 100 percent.
interface UsageMeterProps {
  usedPercent: number;
  /** Read by screen readers, e.g. "Claude Max 5x, 5-hour window". */
  label: string;
}

export function UsageMeter({ usedPercent, label }: UsageMeterProps) {
  const width = Math.min(100, Math.max(0, usedPercent));
  return (
    <div
      className="meter"
      role="meter"
      aria-label={label}
      aria-valuemin={0}
      aria-valuemax={100}
      aria-valuenow={usedPercent}
    >
      <div className="meter-fill" style={{ width: `${width}%` }} />
    </div>
  );
}
