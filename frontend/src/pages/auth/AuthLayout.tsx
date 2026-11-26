import type { ReactNode } from 'react';
import { CalendarDays, GitCompareArrows, Network, TriangleAlert, Wallet } from 'lucide-react';
import { Logo } from '@/components/shell/Logo';
import { Heading } from '@/components/ui/core';
import { hrefFor } from '@/router';

const POINTS = [
  { icon: Network, title: 'Goals that connect', text: 'See how each goal draws on your time and money.' },
  { icon: CalendarDays, title: 'Honest weekly time', text: 'Commitments versus the hours you actually have.' },
  { icon: Wallet, title: 'A budget you can trust', text: 'Recurring income and expenses, normalized monthly.' },
  { icon: TriangleAlert, title: 'Explainable conflicts', text: 'Every warning comes from a clear, deterministic rule.' },
  { icon: GitCompareArrows, title: 'Try decisions first', text: 'Compare what-if scenarios without touching real data.' },
];

export function AuthLayout({ children, wide }: { children: ReactNode; wide?: boolean }) {
  return (
    <div className="grid min-h-dvh bg-surface lg:grid-cols-[minmax(0,1fr)_minmax(0,1.05fr)]">
      <aside className="relative hidden flex-col justify-between overflow-hidden border-r border-line bg-sunken p-10 lg:flex xl:p-14">
        <a href={hrefFor('/welcome')} aria-label="Life Simulator home">
          <Logo />
        </a>
        <div className="max-w-md">
          <Heading level={2} className="text-2xl! leading-snug font-semibold">
            Your life, your possibilities.
            <span className="block text-ink-3">Understand them before you commit.</span>
          </Heading>
          <ul className="mt-8 grid gap-5">
            {POINTS.map((p) => (
              <li key={p.title} className="flex gap-3.5">
                <span className="grid size-9 shrink-0 place-items-center rounded-lg border border-line bg-surface text-primary-ink shadow-card">
                  <p.icon className="size-4" aria-hidden />
                </span>
                <span>
                  <span className="block text-sm font-medium text-ink">{p.title}</span>
                  <span className="block text-xs text-ink-3">{p.text}</span>
                </span>
              </li>
            ))}
          </ul>
        </div>
        <p className="text-2xs text-ink-3">© {new Date().getFullYear()} Life Simulator · Personal life planning and decision support</p>
      </aside>
      <div className="flex flex-col">
        <div className="flex h-16 items-center px-5 lg:hidden">
          <a href={hrefFor('/welcome')} aria-label="Life Simulator home">
            <Logo />
          </a>
        </div>
        <main className="flex flex-1 items-start justify-center px-5 py-8 sm:items-center sm:py-12">
          <div className={wide ? 'w-full max-w-2xl' : 'w-full max-w-sm'}>{children}</div>
        </main>
      </div>
    </div>
  );
}
