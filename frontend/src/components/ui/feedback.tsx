import { createContext, useCallback, useContext, useMemo, useRef, useState, type ReactNode } from 'react';
import { CircleAlert, CircleCheck, Database, FlaskConical, Info, LoaderCircle, RotateCcw, Server, TriangleAlert, X, type LucideIcon, Calculator } from 'lucide-react';
import { Button, cn, Heading, Tooltip, type Tone } from './core';

/* ---------------- Toasts ---------------- */

interface ToastItem {
  id: number;
  tone: 'success' | 'danger' | 'info' | 'warning';
  title: string;
  description?: string;
}

const ToastCtx = createContext<{ notify: (t: Omit<ToastItem, 'id'>) => void } | null>(null);

const TOAST_ICON = { success: CircleCheck, danger: CircleAlert, info: Info, warning: TriangleAlert };
const TOAST_COLOR = { success: 'text-success', danger: 'text-danger', info: 'text-info', warning: 'text-warning' };

export function ToastProvider({ children }: { children: ReactNode }) {
  const [items, setItems] = useState<ToastItem[]>([]);
  const idRef = useRef(0);
  const dismiss = useCallback((id: number) => setItems((list) => list.filter((t) => t.id !== id)), []);
  const notify = useCallback(
    (t: Omit<ToastItem, 'id'>) => {
      idRef.current += 1;
      const id = idRef.current;
      setItems((list) => [...list.slice(-3), { ...t, id }]);
      window.setTimeout(() => dismiss(id), t.tone === 'danger' ? 7000 : 4500);
    },
    [dismiss],
  );
  const value = useMemo(() => ({ notify }), [notify]);
  return (
    <ToastCtx.Provider value={value}>
      {children}
      <div aria-live="polite" aria-atomic="false" className="pointer-events-none fixed inset-x-0 bottom-20 z-[80] flex flex-col items-center gap-2 px-4 lg:bottom-6 lg:items-end lg:pr-6">
        {items.map((t) => {
          const Icon = TOAST_ICON[t.tone];
          return (
            <div key={t.id} role="status" className="pointer-events-auto flex w-full max-w-sm animate-slide-up items-start gap-3 rounded-lg border border-line bg-surface p-3.5 shadow-pop">
              <Icon className={cn('mt-0.5 size-4.5 shrink-0', TOAST_COLOR[t.tone])} aria-hidden />
              <div className="min-w-0 flex-1">
                <p className="text-sm font-medium text-ink">{t.title}</p>
                {t.description && <p className="mt-0.5 text-xs text-ink-3">{t.description}</p>}
              </div>
              <button type="button" onClick={() => dismiss(t.id)} aria-label="Dismiss notification" className="grid size-6 place-items-center rounded text-ink-3 hover:bg-hover hover:text-ink">
                <X className="size-3.5" aria-hidden />
              </button>
            </div>
          );
        })}
      </div>
    </ToastCtx.Provider>
  );
}

export function useToast() {
  const ctx = useContext(ToastCtx);
  if (!ctx) throw new Error('useToast must be used inside ToastProvider');
  return ctx.notify;
}

/* ---------------- States ---------------- */

export function EmptyState({
  icon: Icon,
  title,
  description,
  action,
  compact,
  className,
}: {
  icon: LucideIcon;
  title: string;
  description?: ReactNode;
  action?: ReactNode;
  compact?: boolean;
  className?: string;
}) {
  return (
    <div className={cn('flex flex-col items-center text-center', compact ? 'px-4 py-6' : 'px-6 py-12', className)}>
      <span className={cn('grid place-items-center rounded-xl border border-line bg-sunken text-ink-3', compact ? 'size-9' : 'size-11')}>
        <Icon className={compact ? 'size-4' : 'size-5'} aria-hidden />
      </span>
      <Heading level={3} className="mt-3">
        {title}
      </Heading>
      {description && <p className="mt-1 max-w-sm text-xs text-ink-3">{description}</p>}
      {action && <div className="mt-4 flex flex-wrap justify-center gap-2">{action}</div>}
    </div>
  );
}

export function ErrorState({ title = "Couldn't load this section", message, onRetry, compact }: { title?: string; message?: string; onRetry?: () => void; compact?: boolean }) {
  return (
    <div role="alert" className={cn('flex flex-col items-center text-center', compact ? 'px-4 py-6' : 'px-6 py-12')}>
      <span className="grid size-10 place-items-center rounded-xl bg-danger-soft text-danger">
        <CircleAlert className="size-5" aria-hidden />
      </span>
      <Heading level={3} className="mt-3">
        {title}
      </Heading>
      {message && <p className="mt-1 max-w-md text-xs text-ink-3">{message}</p>}
      {onRetry && (
        <Button size="sm" className="mt-4" icon={RotateCcw} onClick={onRetry}>
          Try again
        </Button>
      )}
    </div>
  );
}

export function Skeleton({ className }: { className?: string }) {
  return <div className={cn('animate-pulse rounded-md bg-sunken', className)} aria-hidden />;
}

export function LoadingState({ label = 'Loading', className }: { label?: string; className?: string }) {
  return (
    <div role="status" className={cn('flex items-center justify-center gap-2 py-10 text-sm text-ink-3', className)}>
      <LoaderCircle className="size-4 animate-spin" aria-hidden />
      {label}
    </div>
  );
}

const NOTICE: Record<Exclude<Tone, 'neutral' | 'primary'> | 'neutral', { cls: string; icon: LucideIcon }> = {
  info: { cls: 'border-info/25 bg-info-soft text-info', icon: Info },
  success: { cls: 'border-success/25 bg-success-soft text-success', icon: CircleCheck },
  warning: { cls: 'border-warning/25 bg-warning-soft text-warning', icon: TriangleAlert },
  danger: { cls: 'border-danger/25 bg-danger-soft text-danger', icon: CircleAlert },
  neutral: { cls: 'border-line bg-sunken text-ink-2', icon: Info },
};

export function Notice({
  tone = 'info',
  title,
  children,
  action,
  icon,
  className,
}: {
  tone?: keyof typeof NOTICE;
  title?: ReactNode;
  children?: ReactNode;
  action?: ReactNode;
  icon?: LucideIcon;
  className?: string;
}) {
  const Icon = icon ?? NOTICE[tone].icon;
  return (
    <div className={cn('flex items-start gap-3 rounded-lg border px-3.5 py-3 text-sm', NOTICE[tone].cls, className)}>
      <Icon className="mt-0.5 size-4 shrink-0" aria-hidden />
      <div className="min-w-0 flex-1">
        {title && <p className="font-medium">{title}</p>}
        {children && <div className={cn('text-ink-2', Boolean(title) && 'mt-0.5', 'text-xs leading-relaxed')}>{children}</div>}
      </div>
      {action && <div className="shrink-0">{action}</div>}
    </div>
  );
}

/* ---------------- Data provenance ---------------- */

export type Source = 'demo' | 'server' | 'calculated' | 'server-calculated';

const SOURCE_META: Record<Source, { label: string; icon: LucideIcon; tip: string; cls: string }> = {
  demo: { label: 'Demo data', icon: FlaskConical, tip: 'Sample data stored only in this browser. It never touches a real account.', cls: 'bg-warning-soft text-warning' },
  server: { label: 'Saved records', icon: Database, tip: 'Records stored in your Life Simulator account on the server.', cls: 'bg-success-soft text-success' },
  calculated: { label: 'Calculated', icon: Calculator, tip: 'Derived in the app from your records using deterministic rules. Not stored.', cls: 'bg-sunken text-ink-2' },
  'server-calculated': { label: 'Server-calculated', icon: Server, tip: 'Calculated by the Life Simulator backend from your saved records.', cls: 'bg-info-soft text-info' },
};

export function SourceTag({ source, tip }: { source: Source; tip?: string }) {
  const m = SOURCE_META[source];
  return (
    <Tooltip content={tip ?? m.tip}>
      <span tabIndex={0} className={cn('inline-flex h-5.5 cursor-help items-center gap-1 rounded-full px-2 text-2xs font-medium', m.cls)}>
        <m.icon className="size-3" aria-hidden />
        {m.label}
      </span>
    </Tooltip>
  );
}
