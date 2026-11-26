import { cn } from '@/components/ui/core';

/** Life Simulator mark: one path that forks into two possible futures. */
export function LogoMark({ className }: { className?: string }) {
  return (
    <span className={cn('grid size-8 place-items-center rounded-lg bg-primary text-on-primary shadow-card', className)} aria-hidden>
      <svg viewBox="0 0 24 24" className="size-[60%]" fill="none" stroke="currentColor" strokeWidth="2.2" strokeLinecap="round" strokeLinejoin="round">
        <path d="M5 19V13a4 4 0 0 1 4-4h0" />
        <path d="M9 9l10-4" />
        <path d="M9 9l10 6" />
        <circle cx="19" cy="5" r="1.4" fill="currentColor" stroke="none" />
        <circle cx="19" cy="15" r="1.4" fill="currentColor" stroke="none" />
      </svg>
    </span>
  );
}

export function Logo({ className, compact }: { className?: string; compact?: boolean }) {
  return (
    <span className={cn('inline-flex items-center gap-2.5', className)}>
      <LogoMark />
      {!compact && <span className="text-[0.9375rem] font-semibold tracking-tight text-ink">Life Simulator</span>}
    </span>
  );
}
