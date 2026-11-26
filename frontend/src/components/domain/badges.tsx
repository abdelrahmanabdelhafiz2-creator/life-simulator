import { Badge, type Tone } from '@/components/ui/core';
import { goalHealth, HEALTH_META } from '@/lib/calc';
import { LABELS } from '@/lib/format';
import type { Goal } from '@/lib/types';

const STATUS_TONE: Record<string, Tone> = { PLANNING: 'neutral', IN_PROGRESS: 'info', ON_HOLD: 'warning', COMPLETED: 'success' };
const PRIORITY_TONE: Record<string, Tone> = { HIGH: 'danger', MEDIUM: 'warning', LOW: 'neutral' };
export const SEVERITY_TONE: Record<string, Tone> = { HIGH: 'danger', MEDIUM: 'warning', LOW: 'info' };

export function GoalStatusBadge({ status }: { status: string }) {
  return (
    <Badge tone={STATUS_TONE[status] ?? 'neutral'} dot>
      {LABELS.status[status] ?? status}
    </Badge>
  );
}

export function PriorityBadge({ priority }: { priority: string }) {
  return <Badge tone={PRIORITY_TONE[priority] ?? 'neutral'}>{LABELS.priority[priority] ?? priority} priority</Badge>;
}

export function HealthBadge({ goal }: { goal: Goal }) {
  const h = HEALTH_META[goalHealth(goal)];
  return (
    <Badge tone={h.tone} title={h.rule}>
      {h.label}
    </Badge>
  );
}

export function SeverityBadge({ severity }: { severity: string }) {
  return (
    <Badge tone={SEVERITY_TONE[severity] ?? 'neutral'} dot>
      {LABELS.severity[severity] ?? severity} severity
    </Badge>
  );
}
