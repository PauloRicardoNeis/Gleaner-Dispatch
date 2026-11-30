// The 24 h / 7 d / 30 d buttons that set the time range of every chart on the usage page.
import { CHART_RANGES } from "../lib/ranges";
import type { ChartRange } from "../lib/ranges";

interface RangePickerProps {
  value: ChartRange;
  onChange: (range: ChartRange) => void;
}

export function RangePicker({ value, onChange }: RangePickerProps) {
  return (
    <div className="range-picker" role="group" aria-label="Chart time range">
      {CHART_RANGES.map((range) => (
        <button
          key={range.label}
          type="button"
          className="range-button"
          aria-pressed={range === value}
          onClick={() => onChange(range)}
        >
          {range.label}
        </button>
      ))}
    </div>
  );
}
