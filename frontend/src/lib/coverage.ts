/*
 * What the engine could and could not calculate from what was supplied (DataCoverage on a decision input and on a
 * stored analysis). The counts are plain counts of figures: there is no percentage and no confidence score here, and
 * nothing in this file calculates a plan figure.
 */
import { int, list, str, strings } from './readers';

export type MetricState = 'AVAILABLE' | 'PARTIAL' | 'UNAVAILABLE';

export interface MetricStatus {
  key: string;
  label: string;
  status: MetricState | string;
  reason: string;
  needs: string[];
}

export interface DataCoverage {
  metrics: MetricStatus[];
  unknownInputs: string[];
  assumptions: string[];
  available: number;
  partial: number;
  unavailable: number;
}

/** Checks that only say "this kind of finding does not apply to what you recorded". They are not missing figures. */
export const INFORMATIONAL_CHECKS: ReadonlySet<string> = new Set(['FINDING_DEADLINES', 'FINDING_DEPENDENCIES', 'FINDING_SCHEDULE_OVERLAP']);

export const toMetricStatus = (r: any): MetricStatus => ({
  key: str(r?.key),
  label: str(r?.label, str(r?.key)),
  status: str(r?.status, 'UNAVAILABLE'),
  reason: str(r?.reason),
  needs: strings(r?.needs),
});

/** Null when the server sent no coverage (analyses stored before it existed). */
export function toCoverage(r: any): DataCoverage | null {
  if (r === null || r === undefined || typeof r !== 'object') return null;
  return {
    metrics: list(r.metrics, toMetricStatus),
    unknownInputs: strings(r.unknownInputs),
    assumptions: strings(r.assumptions),
    available: int(r.available),
    partial: int(r.partial),
    unavailable: int(r.unavailable),
  };
}

/** Not shown at all when the check simply does not apply (UNAVAILABLE informational check). */
export const isHiddenCheck = (m: Pick<MetricStatus, 'key' | 'status'>): boolean => m.status === 'UNAVAILABLE' && INFORMATIONAL_CHECKS.has(m.key);

/** The figures the person can still improve: partly calculated or not calculated, without the checks that do not apply. */
export function coverageShortfalls(c: DataCoverage | null): MetricStatus[] {
  if (!c) return [];
  return c.metrics.filter((m) => (m.status === 'UNAVAILABLE' || m.status === 'PARTIAL') && !isHiddenCheck(m));
}

/** How many entries are left out of the lists because the check does not apply to what was recorded. */
export function hiddenCheckCount(c: DataCoverage | null): number {
  return c ? c.metrics.filter(isHiddenCheck).length : 0;
}

/** Every entry that is listed in the compact "what can be calculated now" view. */
export function coverageListed(c: DataCoverage | null): MetricStatus[] {
  return c ? c.metrics.filter((m) => !isHiddenCheck(m)) : [];
}

/** "X figures calculated, Y partly, Z not calculated": the server's own counts, with no percentage. */
export function coverageSummary(c: DataCoverage | null): string {
  if (!c) return '';
  return `${c.available} ${c.available === 1 ? 'figure' : 'figures'} calculated, ${c.partial} partly, ${c.unavailable} not calculated`;
}

export const METRIC_STATE_LABEL: Record<string, string> = { AVAILABLE: 'Calculated', PARTIAL: 'Partly calculated', UNAVAILABLE: 'Not calculated' };
export const metricStateLabel = (status: string): string => METRIC_STATE_LABEL[status] ?? status;
