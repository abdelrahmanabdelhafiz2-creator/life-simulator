import { useEffect, useId, useRef, useState, type ReactNode } from 'react';
import { createPortal } from 'react-dom';
import { Ellipsis, TriangleAlert, X, type LucideIcon } from 'lucide-react';
import { Button, cn, Heading, IconButton } from './core';
import { Field, FormError, Input } from './form';
import { errorMessage } from '@/lib/api';

const FOCUSABLE = 'a[href],button:not([disabled]),input:not([disabled]),select:not([disabled]),textarea:not([disabled]),[tabindex]:not([tabindex="-1"])';

let openLayers = 0;

function useLayer(open: boolean, onClose: () => void, panelRef: React.RefObject<HTMLElement | null>) {
  const onCloseRef = useRef(onClose);
  onCloseRef.current = onClose;
  useEffect(() => {
    if (!open) return;
    const previouslyFocused = document.activeElement as HTMLElement | null;
    openLayers += 1;
    const layer = openLayers;
    document.body.style.overflow = 'hidden';
    const focusTimer = window.setTimeout(() => {
      const panel = panelRef.current;
      if (!panel) return;
      const auto = panel.querySelector<HTMLElement>('[data-autofocus]');
      const first = auto ?? panel.querySelector<HTMLElement>('input:not([type=hidden]):not([disabled]),select,textarea') ?? panel.querySelector<HTMLElement>(FOCUSABLE);
      (first ?? panel).focus();
    }, 20);
    const onKey = (e: KeyboardEvent) => {
      if (layer !== openLayers) return;
      if (e.key === 'Escape') {
        e.stopPropagation();
        onCloseRef.current();
      }
      if (e.key === 'Tab' && panelRef.current) {
        const nodes = Array.from(panelRef.current.querySelectorAll<HTMLElement>(FOCUSABLE)).filter((n) => n.offsetParent !== null);
        if (!nodes.length) return;
        const first = nodes[0];
        const last = nodes[nodes.length - 1];
        if (e.shiftKey && document.activeElement === first) {
          e.preventDefault();
          last.focus();
        } else if (!e.shiftKey && document.activeElement === last) {
          e.preventDefault();
          first.focus();
        }
      }
    };
    document.addEventListener('keydown', onKey);
    return () => {
      window.clearTimeout(focusTimer);
      document.removeEventListener('keydown', onKey);
      openLayers -= 1;
      if (openLayers === 0) document.body.style.overflow = '';
      previouslyFocused?.focus?.();
    };
  }, [open, panelRef]);
}

export function Dialog({
  open,
  onClose,
  title,
  description,
  children,
  footer,
  size = 'md',
  icon: Icon,
  tone = 'neutral',
}: {
  open: boolean;
  onClose: () => void;
  title: ReactNode;
  description?: ReactNode;
  children?: ReactNode;
  footer?: ReactNode;
  size?: 'sm' | 'md' | 'lg';
  icon?: LucideIcon;
  tone?: 'neutral' | 'danger';
}) {
  const panelRef = useRef<HTMLDivElement>(null);
  const titleId = useId();
  const descId = useId();
  useLayer(open, onClose, panelRef);
  if (!open) return null;
  return createPortal(
    <div className="fixed inset-0 z-[70] flex items-end justify-center sm:items-center sm:p-6">
      <div className="absolute inset-0 animate-fade-in bg-overlay" onClick={onClose} aria-hidden />
      <div
        ref={panelRef}
        role="dialog"
        aria-modal="true"
        aria-labelledby={titleId}
        aria-describedby={description ? descId : undefined}
        tabIndex={-1}
        className={cn(
          'relative flex max-h-[92dvh] w-full animate-slide-up flex-col rounded-t-2xl border border-line bg-surface shadow-pop outline-none sm:rounded-xl',
          size === 'sm' ? 'sm:max-w-md' : size === 'lg' ? 'sm:max-w-3xl' : 'sm:max-w-xl',
        )}
      >
        <div className="flex items-start gap-3 border-b border-line px-5 py-4">
          {Icon && (
            <span className={cn('grid size-9 shrink-0 place-items-center rounded-lg', tone === 'danger' ? 'bg-danger-soft text-danger' : 'bg-primary-soft text-primary-ink')}>
              <Icon className="size-4.5" aria-hidden />
            </span>
          )}
          <div className="min-w-0 flex-1 pt-0.5">
            <Heading level={2} id={titleId}>
              {title}
            </Heading>
            {description && (
              <p id={descId} className="mt-1 text-sm text-ink-3">
                {description}
              </p>
            )}
          </div>
          <IconButton icon={X} label="Close dialog" onClick={onClose} size="sm" className="-mt-1 -mr-2" />
        </div>
        {children && <div className="min-h-0 flex-1 overflow-y-auto px-5 py-4">{children}</div>}
        {footer && <div className="flex flex-col-reverse gap-2 border-t border-line bg-sunken/60 px-5 py-3 sm:flex-row sm:justify-end">{footer}</div>}
      </div>
    </div>,
    document.body,
  );
}

/**
 * Confirmation for consequential or destructive actions. When `confirmText` is set the user
 * must type it before confirming. Errors from `onConfirm` are shown inline; the dialog only
 * closes after the action resolves.
 */
export function ConfirmDialog({
  open,
  onClose,
  onConfirm,
  title,
  description,
  confirmLabel = 'Confirm',
  tone = 'danger',
  confirmText,
  children,
}: {
  open: boolean;
  onClose: () => void;
  onConfirm: () => Promise<unknown> | unknown;
  title: ReactNode;
  description?: ReactNode;
  confirmLabel?: string;
  tone?: 'danger' | 'neutral';
  confirmText?: string;
  children?: ReactNode;
}) {
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string>();
  const [typed, setTyped] = useState('');
  useEffect(() => {
    if (open) {
      setBusy(false);
      setError(undefined);
      setTyped('');
    }
  }, [open]);
  const blocked = confirmText !== undefined && typed.trim() !== confirmText;
  const run = async () => {
    if (blocked) return;
    setBusy(true);
    setError(undefined);
    try {
      await onConfirm();
      onClose();
    } catch (e) {
      setError(errorMessage(e));
    } finally {
      setBusy(false);
    }
  };
  return (
    <Dialog
      open={open}
      onClose={busy ? () => undefined : onClose}
      title={title}
      description={description}
      size="sm"
      icon={tone === 'danger' ? TriangleAlert : undefined}
      tone={tone}
      footer={
        <>
          <Button onClick={onClose} disabled={busy}>
            Cancel
          </Button>
          <Button variant={tone === 'danger' ? 'danger' : 'primary'} onClick={run} loading={busy} disabled={blocked}>
            {confirmLabel}
          </Button>
        </>
      }
    >
      {(children || confirmText || error) && (
        <div className="flex flex-col gap-4">
          {children}
          {confirmText !== undefined && (
            <Field label={`Type ${confirmText} to confirm`}>
              <Input value={typed} onChange={(e) => setTyped(e.target.value)} autoComplete="off" spellCheck={false} />
            </Field>
          )}
          <FormError message={error} />
        </div>
      )}
    </Dialog>
  );
}

export function Drawer({
  open,
  onClose,
  title,
  side = 'right',
  children,
  footer,
  width = 'md',
  headerExtra,
}: {
  open: boolean;
  onClose: () => void;
  title: ReactNode;
  side?: 'left' | 'right';
  children: ReactNode;
  footer?: ReactNode;
  width?: 'sm' | 'md' | 'lg';
  headerExtra?: ReactNode;
}) {
  const panelRef = useRef<HTMLDivElement>(null);
  const titleId = useId();
  useLayer(open, onClose, panelRef);
  if (!open) return null;
  return createPortal(
    <div className="fixed inset-0 z-[60]">
      <div className="absolute inset-0 animate-fade-in bg-overlay" onClick={onClose} aria-hidden />
      <div
        ref={panelRef}
        role="dialog"
        aria-modal="true"
        aria-labelledby={titleId}
        tabIndex={-1}
        className={cn(
          'absolute inset-y-0 flex w-full flex-col bg-surface shadow-pop outline-none',
          side === 'right' ? 'right-0 animate-slide-left border-l border-line' : 'left-0 animate-slide-right border-r border-line',
          width === 'sm' ? 'max-w-xs' : width === 'lg' ? 'max-w-2xl' : 'max-w-lg',
        )}
      >
        <div className="flex items-center justify-between gap-3 border-b border-line px-5 py-3.5">
          <div className="min-w-0 flex-1">
            <Heading level={2} id={titleId} className="truncate">
              {title}
            </Heading>
            {headerExtra}
          </div>
          <IconButton icon={X} label="Close panel" onClick={onClose} size="sm" />
        </div>
        <div className="min-h-0 flex-1 overflow-y-auto">{children}</div>
        {footer && <div className="flex flex-wrap justify-end gap-2 border-t border-line bg-sunken/60 px-5 py-3">{footer}</div>}
      </div>
    </div>,
    document.body,
  );
}

export interface MenuItem {
  label: string;
  icon?: LucideIcon;
  onSelect: () => void;
  tone?: 'danger';
  disabled?: boolean;
  hint?: string;
}

/** Dropdown menu with roving keyboard focus (Arrow keys, Home/End, Esc). */
export function Menu({
  items,
  label,
  trigger,
  align = 'end',
  icon = Ellipsis,
}: {
  items: (MenuItem | 'separator')[];
  label: string;
  trigger?: (props: { onClick: () => void; 'aria-expanded': boolean; 'aria-haspopup': 'menu'; 'aria-controls': string; ref: React.Ref<HTMLButtonElement> }) => ReactNode;
  align?: 'start' | 'end';
  icon?: LucideIcon;
}) {
  const [open, setOpen] = useState(false);
  const menuId = useId();
  const rootRef = useRef<HTMLDivElement>(null);
  const btnRef = useRef<HTMLButtonElement>(null);
  const listRef = useRef<HTMLDivElement>(null);

  useEffect(() => {
    if (!open) return;
    const onDown = (e: MouseEvent) => !rootRef.current?.contains(e.target as Node) && setOpen(false);
    document.addEventListener('mousedown', onDown);
    const t = setTimeout(() => listRef.current?.querySelector<HTMLElement>('[role=menuitem]:not([disabled])')?.focus(), 10);
    return () => {
      document.removeEventListener('mousedown', onDown);
      clearTimeout(t);
    };
  }, [open]);

  const close = (refocus = true) => {
    setOpen(false);
    if (refocus) btnRef.current?.focus();
  };

  const onKey = (e: React.KeyboardEvent) => {
    const nodes = Array.from(listRef.current?.querySelectorAll<HTMLElement>('[role=menuitem]:not([disabled])') ?? []);
    const i = nodes.indexOf(document.activeElement as HTMLElement);
    if (e.key === 'ArrowDown') nodes[(i + 1) % nodes.length]?.focus();
    else if (e.key === 'ArrowUp') nodes[(i - 1 + nodes.length) % nodes.length]?.focus();
    else if (e.key === 'Home') nodes[0]?.focus();
    else if (e.key === 'End') nodes[nodes.length - 1]?.focus();
    else if (e.key === 'Escape') close();
    else if (e.key === 'Tab') close(false);
    else return;
    e.preventDefault();
  };

  const triggerProps = { onClick: () => setOpen((o) => !o), 'aria-expanded': open, 'aria-haspopup': 'menu' as const, 'aria-controls': menuId, ref: btnRef };

  return (
    <div ref={rootRef} className="relative inline-flex">
      {trigger ? trigger(triggerProps) : <IconButton icon={icon} label={label} size="sm" {...triggerProps} />}
      {open && (
        <div
          ref={listRef}
          id={menuId}
          role="menu"
          aria-label={label}
          onKeyDown={onKey}
          className={cn(
            'absolute top-full z-50 mt-1 min-w-48 animate-fade-in rounded-lg border border-line bg-surface p-1 shadow-pop',
            align === 'end' ? 'right-0' : 'left-0',
          )}
        >
          {items.map((item, i) =>
            item === 'separator' ? (
              <div key={`sep-${i}`} role="separator" className="my-1 h-px bg-line" />
            ) : (
              <button
                key={item.label}
                type="button"
                role="menuitem"
                disabled={item.disabled}
                onClick={() => {
                  close();
                  item.onSelect();
                }}
                className={cn(
                  'flex w-full items-center gap-2.5 rounded-md px-2.5 py-2 text-left text-sm outline-none',
                  'focus:bg-hover disabled:cursor-not-allowed disabled:opacity-50',
                  item.tone === 'danger' ? 'text-danger hover:bg-danger-soft focus:bg-danger-soft' : 'text-ink hover:bg-hover',
                )}
              >
                {item.icon && <item.icon className="size-4 shrink-0 opacity-80" aria-hidden />}
                <span className="flex-1">{item.label}</span>
                {item.hint && <span className="text-2xs text-ink-3">{item.hint}</span>}
              </button>
            ),
          )}
        </div>
      )}
    </div>
  );
}
