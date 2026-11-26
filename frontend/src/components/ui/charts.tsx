import type { ReactNode } from 'react';
import { cn } from './core';

/* Static class lists so Tailwind can see them. Order = chart palette order. */
export const CHART = [
  { bg: 'bg-chart-1', stroke: 'stroke-chart-1' },
  { bg: 'bg-chart-2', stroke: 'stroke-chart-2' },
  { bg: 'bg-chart-3', stroke: 'stroke-chart-3' },
  { bg: 'bg-chart-4', stroke: 'stroke-chart-4' },
  { bg: 'bg-chart-5', stroke: 'stroke-chart-5' },
  { bg: 'bg-chart-6', stroke: 'stroke-chart-6' },
];

export const SEMANTIC = {
  primary: { bg: 'bg-primary', stroke: 'stroke-primary' },
  success: { bg: 'bg-success', stroke: 'stroke-success' },
  danger: { bg: 'bg-danger', stroke: 'stroke-danger' },
  warning: { bg: 'bg-warning', stroke: 'stroke-warning' },
  info: { bg: 'bg-info', stroke: 'stroke-info' },
  muted: { bg: 'bg-line-strong', stroke: 'stroke-line-strong' },
};

export interface Segment {
  label: string;
  value: number;
  color: { bg: string; stroke: string };
  display?: string;
}

/** Donut chart. Renders an accessible list alongside the SVG. */
export function Donut({
  segments,
  center,
  label,
  size = 148,
  layout = 'col',
}: {
  segments: Segment[];
  center?: ReactNode;
  label: string;
  size?: number;
  layout?: 'col' | 'row';
}) {
  const total = segments.reduce((s, x) => s + Math.max(0, x.value), 0);
  const r = 42;
  const c = 2 * Math.PI * r;
  let offset = 0;
  return (
    <div
      className={cn(
        layout === 'col'
          ? 'flex flex-col items-center gap-4 w-full min-w-0'
          : 'flex flex-col items-center gap-5 sm:flex-row sm:items-center w-full min-w-0'
      )}
    >
      <div className="relative shrink-0" style={{ width: size, height: size }}>
        <svg viewBox="0 0 100 100" className="size-full -rotate-90" role="img" aria-label={label}>
          <circle cx="50" cy="50" r={r} fill="none" strokeWidth="12" className="stroke-sunken" />
          {total > 0 &&
            segments.map((s) => {
              const len = (Math.max(0, s.value) / total) * c;
              const el = (
                <circle
                  key={s.label}
                  cx="50"
                  cy="50"
                  r={r}
                  fill="none"
                  strokeWidth="12"
                  strokeDasharray={`${Math.max(0, len - 0.8)} ${c}`}
                  strokeDashoffset={-offset}
                  className={s.color.stroke}
                />
              );
              offset += len;
              return el;
            })}
        </svg>
        {center && <div className="absolute inset-0 flex flex-col items-center justify-center text-center">{center}</div>}
      </div>
      <ul className="grid w-full min-w-0 gap-2 border-t border-line/50 pt-3">
        {segments.map((s) => (
          <li key={s.label} className="flex items-center gap-2 text-xs min-w-0">
            <span className={cn('size-2.5 shrink-0 rounded-sm', s.color.bg)} aria-hidden />
            <span className="min-w-0 flex-1 truncate text-ink-2">{s.label}</span>
            <span className="shrink-0 font-medium text-ink tabular-nums">{s.display ?? s.value}</span>
            <span className="w-9 shrink-0 text-right text-ink-3 tabular-nums">{total ? Math.round((s.value / total) * 100) : 0}%</span>
          </li>
        ))}
      </ul>
    </div>
  );
}

/** Horizontal comparison bars. */
export function BarList({ items, max, label }: { items: Segment[]; max?: number; label: string }) {
  const top = max ?? Math.max(1, ...items.map((i) => i.value));
  return (
    <ul className="grid gap-3" aria-label={label}>
      {items.map((i) => (
        <li key={i.label}>
          <div className="mb-1.5 flex items-baseline justify-between gap-2 text-xs">
            <span className="text-ink-2">{i.label}</span>
            <span className="font-medium text-ink tabular-nums">{i.display ?? i.value}</span>
          </div>
          <div className="h-2.5 overflow-hidden rounded-full bg-sunken">
            <div className={cn('h-full rounded-full transition-[width] duration-500', i.color.bg)} style={{ width: `${Math.min(100, (Math.max(0, i.value) / top) * 100)}%` }} />
          </div>
        </li>
      ))}
    </ul>
  );
}

/** Single stacked bar with legend — e.g. weekly hours split. */
export function StackedBar({ segments, total, label, overflowLabel }: { segments: Segment[]; total: number; label: string; overflowLabel?: string }) {
  const sum = segments.reduce((s, x) => s + Math.max(0, x.value), 0);
  const base = Math.max(total, sum, 1);
  return (
    <div>
      <div className="flex h-3 w-full overflow-hidden rounded-full bg-sunken" role="img" aria-label={label}>
        {segments.map((s) => (
          <div key={s.label} className={cn('h-full first:rounded-l-full last:rounded-r-full', s.color.bg)} style={{ width: `${(Math.max(0, s.value) / base) * 100}%` }} />
        ))}
      </div>
      {sum > total && overflowLabel && <p className="mt-1.5 text-2xs font-medium text-danger">{overflowLabel}</p>}
      <ul className="mt-3 flex flex-wrap gap-x-4 gap-y-1.5">
        {segments.map((s) => (
          <li key={s.label} className="flex items-center gap-1.5 text-xs text-ink-2">
            <span className={cn('size-2 rounded-sm', s.color.bg)} aria-hidden />
            {s.label}
            <span className="font-medium text-ink tabular-nums">{s.display ?? s.value}</span>
          </li>
        ))}
      </ul>
    </div>
  );
}

/** Vertical columns with an optional threshold line — e.g. hours scheduled per weekday. */
export function ColumnChart({
  columns,
  threshold,
  thresholdLabel,
  label,
  max,
  onSelect,
  selected,
}: {
  columns: { key: string; label: string; value: number; display: string; flagged?: boolean; highlight?: boolean }[];
  threshold?: number;
  thresholdLabel?: string;
  label: string;
  max?: number;
  onSelect?: (key: string) => void;
  selected?: string;
}) {
  const top = Math.max(max ?? 0, threshold ? threshold * 1.15 : 0, ...columns.map((c) => c.value), 1);
  return (
    <div role="group" aria-label={label}>
      <div className="relative flex h-36 items-end gap-1.5 sm:gap-2.5">
        {threshold !== undefined && (
          <div className="pointer-events-none absolute inset-x-0 border-t border-dashed border-danger/50" style={{ bottom: `${(threshold / top) * 100}%` }}>
            {thresholdLabel && <span className="absolute -top-4.5 right-0 bg-surface px-1 text-2xs text-danger">{thresholdLabel}</span>}
          </div>
        )}
        {columns.map((c) => {
          const inner = (
            <>
              <span className="mb-1 text-2xs font-medium text-ink-2 tabular-nums">{c.value ? c.display : ''}</span>
              <span
                className={cn(
                  'w-full rounded-t-md transition-[height] duration-500',
                  c.flagged ? 'bg-danger' : c.highlight ? 'bg-primary' : 'bg-primary/35',
                  selected === c.key && 'ring-2 ring-primary ring-offset-2 ring-offset-surface',
                )}
                style={{ height: `${Math.max(c.value ? 3 : 0, (c.value / top) * 100)}%` }}
              />
            </>
          );
          return onSelect ? (
            <button
              key={c.key}
              type="button"
              onClick={() => onSelect(c.key)}
              aria-label={`${c.label}: ${c.display}${c.flagged ? ', overloaded' : ''}`}
              aria-pressed={selected === c.key}
              className="flex h-full flex-1 flex-col items-center justify-end rounded-t-md hover:bg-sunken/70"
            >
              {inner}
            </button>
          ) : (
            <div key={c.key} className="flex h-full flex-1 flex-col items-center justify-end" aria-label={`${c.label}: ${c.display}`}>
              {inner}
            </div>
          );
        })}
      </div>
      <div className="mt-2 flex gap-1.5 border-t border-line pt-2 sm:gap-2.5">
        {columns.map((c) => (
          <span key={c.key} className={cn('flex-1 text-center text-2xs', c.highlight ? 'font-semibold text-primary-ink' : 'text-ink-3', c.flagged && 'text-danger')}>
            {c.label}
          </span>
        ))}
      </div>
    </div>
  );
}

/** Value vs. target meter with a target marker. */
export function Meter({
  value,
  target,
  label,
  valueLabel,
  targetLabel,
}: {
  value: number;
  target: number;
  label: string;
  valueLabel: string;
  targetLabel: string;
}) {
  const max = Math.max(value, target, 1) * 1.1;
  const reached = value >= target;
  return (
    <div>
      <div className="relative h-3 rounded-full bg-sunken" role="meter" aria-label={label} aria-valuemin={0} aria-valuemax={Math.round(max)} aria-valuenow={Math.round(Math.max(0, value))}>
        <div className={cn('h-full rounded-full transition-[width] duration-500', reached ? 'bg-success' : 'bg-warning')} style={{ width: `${(Math.max(0, value) / max) * 100}%` }} />
        {target > 0 && <div className="absolute -top-1 -bottom-1 w-0.5 rounded bg-ink" style={{ left: `${(target / max) * 100}%` }} aria-hidden />}
      </div>
      <div className="mt-2 flex justify-between text-xs">
        <span className={cn('font-medium', reached ? 'text-success' : 'text-warning')}>{valueLabel}</span>
        <span className="text-ink-3">{targetLabel}</span>
      </div>
    </div>
  );
}
