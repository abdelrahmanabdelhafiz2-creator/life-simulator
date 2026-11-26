import { forwardRef, type ButtonHTMLAttributes, type ElementType, type HTMLAttributes, type ReactNode } from 'react';
import { LoaderCircle, type LucideIcon } from 'lucide-react';

export function cn(...parts: (string | false | null | undefined)[]) {
  return parts.filter(Boolean).join(' ');
}

/* ---------------- Button ---------------- */

export type ButtonVariant = 'primary' | 'secondary' | 'ghost' | 'danger' | 'danger-ghost' | 'link';
export type ButtonSize = 'sm' | 'md' | 'lg';

const VARIANTS: Record<ButtonVariant, string> = {
  primary: 'bg-primary text-on-primary hover:bg-primary-hover shadow-card',
  secondary: 'bg-surface text-ink border border-line hover:bg-hover hover:border-line-strong shadow-card',
  ghost: 'text-ink-2 hover:bg-hover hover:text-ink',
  danger: 'bg-danger text-on-primary hover:opacity-90 shadow-card',
  'danger-ghost': 'text-danger hover:bg-danger-soft',
  link: 'text-primary-ink hover:underline underline-offset-4 px-0! h-auto!',
};
const SIZES: Record<ButtonSize, string> = {
  sm: 'h-8 px-3 text-xs gap-1.5 rounded-md',
  md: 'h-9 px-3.5 text-sm gap-2 rounded-md',
  lg: 'h-11 px-5 text-sm gap-2 rounded-lg',
};

export interface ButtonProps extends ButtonHTMLAttributes<HTMLButtonElement> {
  variant?: ButtonVariant;
  size?: ButtonSize;
  loading?: boolean;
  icon?: LucideIcon;
  iconRight?: LucideIcon;
  block?: boolean;
}

export const Button = forwardRef<HTMLButtonElement, ButtonProps>(function Button(
  { variant = 'secondary', size = 'md', loading, icon: Icon, iconRight: IconRight, block, className, children, disabled, type = 'button', ...rest },
  ref,
) {
  const iconSize = size === 'sm' ? 'size-3.5' : 'size-4';
  return (
    <button
      ref={ref}
      type={type}
      disabled={disabled || loading}
      aria-busy={loading || undefined}
      className={cn(
        'inline-flex shrink-0 items-center justify-center font-medium whitespace-nowrap transition-colors select-none',
        'disabled:cursor-not-allowed disabled:opacity-55',
        VARIANTS[variant],
        SIZES[size],
        block && 'w-full',
        className,
      )}
      {...rest}
    >
      {loading ? <LoaderCircle className={cn(iconSize, 'animate-spin')} aria-hidden /> : Icon ? <Icon className={iconSize} aria-hidden /> : null}
      {children}
      {IconRight && !loading ? <IconRight className={iconSize} aria-hidden /> : null}
    </button>
  );
});

export interface IconButtonProps extends ButtonHTMLAttributes<HTMLButtonElement> {
  icon: LucideIcon;
  label: string;
  variant?: 'ghost' | 'secondary' | 'danger-ghost';
  size?: 'sm' | 'md';
}

export const IconButton = forwardRef<HTMLButtonElement, IconButtonProps>(function IconButton(
  { icon: Icon, label, variant = 'ghost', size = 'md', className, type = 'button', ...rest },
  ref,
) {
  return (
    <button
      ref={ref}
      type={type}
      aria-label={label}
      title={label}
      className={cn(
        'inline-flex shrink-0 items-center justify-center rounded-md transition-colors disabled:opacity-50 disabled:cursor-not-allowed',
        size === 'sm' ? 'size-8' : 'size-9',
        VARIANTS[variant],
        className,
      )}
      {...rest}
    >
      <Icon className="size-4" aria-hidden />
    </button>
  );
});

/** Anchor styled as a link — for in-app hash navigation. */
export function TextLink({ href, children, className, ...rest }: HTMLAttributes<HTMLAnchorElement> & { href: string }) {
  return (
    <a href={href} className={cn('font-medium text-primary-ink underline-offset-4 hover:underline', className)} {...rest}>
      {children}
    </a>
  );
}

/* ---------------- Typography ---------------- */

export function Heading({
  level = 2,
  className,
  children,
  ...rest
}: HTMLAttributes<HTMLHeadingElement> & { level?: 1 | 2 | 3 | 4 }) {
  const Tag = `h${level}` as ElementType;
  const styles = {
    1: 'text-2xl sm:text-[1.75rem] font-semibold tracking-tight text-ink leading-tight',
    2: 'text-base font-semibold text-ink tracking-tight',
    3: 'text-sm font-semibold text-ink',
    4: 'text-xs font-semibold text-ink-2 uppercase tracking-wider',
  }[level];
  return (
    <Tag className={cn(styles, className)} {...rest}>
      {children}
    </Tag>
  );
}

export function Eyebrow({ children, className }: { children: ReactNode; className?: string }) {
  return <p className={cn('text-2xs font-semibold tracking-[0.12em] text-primary-ink uppercase', className)}>{children}</p>;
}

/* ---------------- Badge ---------------- */

export type Tone = 'neutral' | 'primary' | 'success' | 'warning' | 'danger' | 'info';

const TONES: Record<Tone, string> = {
  neutral: 'bg-sunken text-ink-2 border-line',
  primary: 'bg-primary-soft text-primary-ink border-transparent',
  success: 'bg-success-soft text-success border-transparent',
  warning: 'bg-warning-soft text-warning border-transparent',
  danger: 'bg-danger-soft text-danger border-transparent',
  info: 'bg-info-soft text-info border-transparent',
};
export const TONE_TEXT: Record<Tone, string> = {
  neutral: 'text-ink-2',
  primary: 'text-primary-ink',
  success: 'text-success',
  warning: 'text-warning',
  danger: 'text-danger',
  info: 'text-info',
};
export const TONE_DOT: Record<Tone, string> = {
  neutral: 'bg-ink-3',
  primary: 'bg-primary',
  success: 'bg-success',
  warning: 'bg-warning',
  danger: 'bg-danger',
  info: 'bg-info',
};

export function Badge({
  tone = 'neutral',
  icon: Icon,
  dot,
  children,
  className,
  title,
}: {
  tone?: Tone;
  icon?: LucideIcon;
  dot?: boolean;
  children: ReactNode;
  className?: string;
  title?: string;
}) {
  return (
    <span
      title={title}
      className={cn('inline-flex h-5.5 items-center gap-1 rounded-full border px-2 text-2xs font-medium whitespace-nowrap', TONES[tone], className)}
    >
      {dot && <span className={cn('size-1.5 rounded-full', TONE_DOT[tone])} aria-hidden />}
      {Icon && <Icon className="size-3" aria-hidden />}
      {children}
    </span>
  );
}

/* ---------------- Card ---------------- */

export function Card({ className, children, as: Tag = 'section', ...rest }: HTMLAttributes<HTMLElement> & { as?: ElementType }) {
  return (
    <Tag className={cn('rounded-xl border border-line bg-surface shadow-card', className)} {...rest}>
      {children}
    </Tag>
  );
}

export function CardHeader({
  title,
  description,
  actions,
  icon: Icon,
  className,
  id,
}: {
  title: ReactNode;
  description?: ReactNode;
  actions?: ReactNode;
  icon?: LucideIcon;
  className?: string;
  id?: string;
}) {
  return (
    <div className={cn('flex items-start justify-between gap-3 px-5 pt-4.5 pb-3', className)}>
      <div className="flex min-w-0 items-start gap-2.5">
        {Icon && (
          <span className="mt-0.5 grid size-7 shrink-0 place-items-center rounded-md bg-sunken text-ink-2">
            <Icon className="size-4" aria-hidden />
          </span>
        )}
        <div className="min-w-0">
          <Heading level={2} id={id}>
            {title}
          </Heading>
          {description && <p className="mt-0.5 text-xs text-ink-3">{description}</p>}
        </div>
      </div>
      {actions && <div className="flex shrink-0 items-center gap-1.5">{actions}</div>}
    </div>
  );
}

export function CardBody({ className, children }: { className?: string; children: ReactNode }) {
  return <div className={cn('px-5 pb-5', className)}>{children}</div>;
}

export function Divider({ className }: { className?: string }) {
  return <hr className={cn('border-0 border-t border-line', className)} />;
}

/* ---------------- Stat ---------------- */

export function Stat({
  label,
  value,
  hint,
  icon: Icon,
  tone = 'neutral',
  footer,
  className,
  emphasis,
}: {
  label: ReactNode;
  value: ReactNode;
  hint?: ReactNode;
  icon?: LucideIcon;
  tone?: Tone;
  footer?: ReactNode;
  className?: string;
  emphasis?: boolean;
}) {
  return (
    <div className={cn('flex min-w-0 flex-col rounded-xl border border-line bg-surface p-4 shadow-card', className)}>
      <div className="flex items-center justify-between gap-2">
        <p className="truncate text-xs font-medium text-ink-3">{label}</p>
        {Icon && (
          <span className={cn('grid size-7 place-items-center rounded-md', TONES[tone])}>
            <Icon className="size-3.5" aria-hidden />
          </span>
        )}
      </div>
      <p className={cn('mt-2 truncate font-semibold tracking-tight text-ink tabular-nums', emphasis ? 'text-2xl' : 'text-xl')}>{value}</p>
      {hint && <p className="mt-0.5 truncate text-xs text-ink-3">{hint}</p>}
      {footer && <div className="mt-3">{footer}</div>}
    </div>
  );
}

/* ---------------- Page header ---------------- */

export function PageHeader({
  eyebrow,
  title,
  description,
  actions,
  meta,
}: {
  eyebrow?: string;
  title: ReactNode;
  description?: ReactNode;
  actions?: ReactNode;
  meta?: ReactNode;
}) {
  return (
    <header className="flex flex-col gap-4 sm:flex-row sm:items-end sm:justify-between">
      <div className="min-w-0">
        {eyebrow && <Eyebrow className="mb-1.5">{eyebrow}</Eyebrow>}
        <Heading level={1}>{title}</Heading>
        {description && <p className="mt-1.5 max-w-2xl text-sm text-ink-3">{description}</p>}
        {meta && <div className="mt-3 flex flex-wrap items-center gap-2">{meta}</div>}
      </div>
      {actions && <div className="flex flex-wrap items-center gap-2">{actions}</div>}
    </header>
  );
}

/* ---------------- Progress ---------------- */

export function Progress({
  value,
  max = 100,
  tone = 'primary',
  size = 'md',
  label,
  className,
}: {
  value: number;
  max?: number;
  tone?: Tone;
  size?: 'sm' | 'md';
  label: string;
  className?: string;
}) {
  const pct = max > 0 ? Math.min(100, Math.max(0, (value / max) * 100)) : 0;
  return (
    <div
      role="progressbar"
      aria-label={label}
      aria-valuemin={0}
      aria-valuemax={max}
      aria-valuenow={Math.round(value)}
      className={cn('w-full overflow-hidden rounded-full bg-sunken', size === 'sm' ? 'h-1.5' : 'h-2', className)}
    >
      <div className={cn('h-full rounded-full transition-[width] duration-500', TONE_DOT[tone])} style={{ width: `${pct}%` }} />
    </div>
  );
}

/* ---------------- Tooltip ---------------- */

export function Tooltip({ content, children, side = 'top' }: { content: ReactNode; children: ReactNode; side?: 'top' | 'bottom' }) {
  return (
    <span className="group/tt relative inline-flex">
      {children}
      <span
        role="tooltip"
        className={cn(
          'pointer-events-none invisible absolute left-1/2 z-50 w-max max-w-64 -translate-x-1/2 rounded-md bg-ink px-2.5 py-1.5 text-2xs leading-snug font-normal text-surface opacity-0 shadow-pop transition-opacity',
          'group-focus-within/tt:visible group-focus-within/tt:opacity-100 group-hover/tt:visible group-hover/tt:opacity-100',
          side === 'top' ? 'bottom-full mb-1.5' : 'top-full mt-1.5',
        )}
      >
        {content}
      </span>
    </span>
  );
}

export function Kbd({ children }: { children: ReactNode }) {
  return <kbd className="rounded border border-line bg-sunken px-1.5 font-mono text-2xs text-ink-3">{children}</kbd>;
}

export function VisuallyHidden({ children }: { children: ReactNode }) {
  return <span className="sr-only">{children}</span>;
}
