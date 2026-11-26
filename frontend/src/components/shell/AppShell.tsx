import { createContext, useContext, useState, type ReactNode } from 'react';
import {
  CalendarDays,
  ChevronDown,
  FlaskConical,
  GitCompareArrows,
  LogOut,
  Menu as MenuIcon,
  Moon,
  Plus,
  RotateCcw,
  ShieldCheck,
  Sparkles,
  Sun,
  Target,
  TrendingDown,
  TrendingUp,
  User,
  UserPlus,
} from 'lucide-react';
import { Badge, Button, cn, IconButton, Tooltip } from '@/components/ui/core';
import { useToast } from '@/components/ui/feedback';
import { ConfirmDialog, Drawer, Menu } from '@/components/ui/overlay';
import { EntryFormDialog, EventFormDialog, GoalFormDialog } from '@/components/domain/forms';
import { errorMessage } from '@/lib/api';
import { initials } from '@/lib/format';
import { hrefFor, useRouter } from '@/router';
import { useSession } from '@/state/session';
import { useWorkspace } from '@/state/workspace';
import { Logo } from './Logo';
import { ALL_NAV, NAV, SETTINGS_NAV, type NavItem } from './nav';

type QuickKind = 'goal' | 'event' | 'income' | 'expense';
const QuickCtx = createContext<(k: QuickKind) => void>(() => undefined);
/** Opens the global create dialogs from anywhere inside the shell. */
export const useQuickAdd = () => useContext(QuickCtx);

function NavLink({ item, active, count, onNavigate }: { item: NavItem; active: boolean; count?: number; onNavigate?: () => void }) {
  return (
    <a
      href={hrefFor(item.to)}
      onClick={onNavigate}
      aria-current={active ? 'page' : undefined}
      className={cn(
        'group flex h-9 items-center gap-3 rounded-md px-2.5 text-sm font-medium transition-colors',
        active ? 'bg-primary-soft text-primary-ink' : 'text-ink-2 hover:bg-hover hover:text-ink',
      )}
    >
      <item.icon className={cn('size-4.5 shrink-0', active ? 'text-primary-ink' : 'text-ink-3 group-hover:text-ink-2')} aria-hidden />
      <span className="flex-1 truncate">{item.label}</span>
      {count !== undefined && count > 0 && (
        <span className="grid h-5 min-w-5 place-items-center rounded-full bg-danger px-1.5 text-2xs font-semibold text-on-primary tabular-nums" aria-label={`${count} active conflicts`}>
          {count}
        </span>
      )}
    </a>
  );
}

function NavList({ current, onNavigate }: { current: string; onNavigate?: () => void }) {
  const { conflicts } = useWorkspace();
  return (
    <nav aria-label="Main" className="flex flex-1 flex-col gap-0.5">
      <p className="mb-1.5 px-2.5 text-2xs font-semibold tracking-[0.12em] text-ink-3 uppercase">Workspace</p>
      {NAV.map((item) => (
        <NavLink key={item.to} item={item} active={current === item.match} count={item.match === 'conflicts' && conflicts.status === 'ready' ? conflicts.items.length : undefined} onNavigate={onNavigate} />
      ))}
      <div className="mt-auto pt-4">
        <NavLink item={SETTINGS_NAV} active={current === 'settings'} onNavigate={onNavigate} />
      </div>
    </nav>
  );
}

function WorkspaceCard() {
  const { mode, profile } = useWorkspace();
  const name = profile.fullName || profile.email || 'Your account';
  return (
    <a href={hrefFor('/settings/profile')} className="flex items-center gap-3 rounded-lg border border-line bg-sunken/60 p-2.5 transition-colors hover:bg-hover">
      <span className="grid size-8 shrink-0 place-items-center rounded-full bg-primary-soft text-xs font-semibold text-primary-ink">{initials(name)}</span>
      <span className="min-w-0 flex-1">
        <span className="block truncate text-sm font-medium text-ink">{name}</span>
        <span className="block truncate text-2xs text-ink-3">{mode === 'demo' ? 'Demo Workspace' : 'Personal account'}</span>
      </span>
    </a>
  );
}

function DemoBanner() {
  const { resetDemo } = useWorkspace();
  const { signOut } = useSession();
  const toast = useToast();
  const [confirmReset, setConfirmReset] = useState(false);
  return (
    <div className="flex flex-wrap items-center gap-x-4 gap-y-2 border-b border-warning/25 bg-warning-soft px-4 py-2 text-xs sm:px-6">
      <span className="flex min-w-0 flex-1 items-center gap-2 text-warning">
        <FlaskConical className="size-3.5 shrink-0" aria-hidden />
        <span className="text-ink-2">
          <strong className="font-semibold text-warning">Demo Workspace.</strong> Sample data stored only in this browser. It is never sent to a server or linked to a real account.
        </span>
      </span>
      <span className="flex items-center gap-1">
        <Button size="sm" variant="ghost" icon={RotateCcw} onClick={() => setConfirmReset(true)}>
          Reset demo
        </Button>
        <Button size="sm" variant="ghost" icon={UserPlus} onClick={() => void signOut().then(() => (window.location.hash = '/signup'))}>
          Create account
        </Button>
      </span>
      <ConfirmDialog
        open={confirmReset}
        onClose={() => setConfirmReset(false)}
        title="Reset demo data?"
        description="All demo goals, commitments, budget entries and scenarios return to the original sample plan. This cannot be undone."
        confirmLabel="Reset demo data"
        onConfirm={() => {
          resetDemo();
          toast({ tone: 'success', title: 'Demo data reset', description: 'The original sample plan was restored.' });
        }}
      />
    </div>
  );
}

function ThemeToggle() {
  const { preferences, savePreferences } = useWorkspace();
  const toast = useToast();
  const [busy, setBusy] = useState(false);
  const dark = preferences.theme === 'dark';
  return (
    <IconButton
      icon={dark ? Sun : Moon}
      label={dark ? 'Switch to light theme' : 'Switch to dark theme'}
      disabled={busy}
      onClick={async () => {
        setBusy(true);
        try {
          await savePreferences({ ...preferences, theme: dark ? 'light' : 'dark' });
        } catch (e) {
          toast({ tone: 'danger', title: 'Theme not saved', description: errorMessage(e) });
        } finally {
          setBusy(false);
        }
      }}
    />
  );
}

export function AppShell({ children }: { children: ReactNode }) {
  const { segments, navigate } = useRouter();
  const { mode, profile, conflicts } = useWorkspace();
  const { signOut } = useSession();
  const [mobileNav, setMobileNav] = useState(false);
  const [quick, setQuick] = useState<QuickKind | null>(null);
  const [confirmSignOut, setConfirmSignOut] = useState(false);
  const current = segments[0] ?? 'overview';
  const currentItem = ALL_NAV.find((n) => n.match === current) ?? NAV[0];
  const name = profile.fullName || profile.email || 'Account';
  const conflictCount = conflicts.status === 'ready' ? conflicts.items.length : 0;

  const quickItems = [
    { label: 'New goal', icon: Target, onSelect: () => setQuick('goal') },
    { label: 'New commitment', icon: CalendarDays, onSelect: () => setQuick('event') },
    { label: 'Add income', icon: TrendingUp, onSelect: () => setQuick('income') },
    { label: 'Add expense', icon: TrendingDown, onSelect: () => setQuick('expense') },
    'separator' as const,
    { label: 'New scenario', icon: GitCompareArrows, onSelect: () => navigate('/what-if/new') },
  ];

  const bottom: NavItem[] = [NAV[0], NAV[1], NAV[2], NAV[3]];

  return (
    <QuickCtx.Provider value={setQuick}>
      <a href="#main" onClick={(e) => { e.preventDefault(); document.getElementById('main')?.focus(); }} className="sr-only z-[90] rounded-md bg-primary px-3 py-2 text-on-primary focus:not-sr-only focus:fixed focus:top-3 focus:left-3">
        Skip to content
      </a>
      <div className="min-h-dvh bg-bg">
        {/* Desktop sidebar */}
        <aside className="fixed inset-y-0 left-0 z-30 hidden w-sidebar flex-col border-r border-line bg-surface px-3 pt-4 pb-3 lg:flex">
          <a href={hrefFor('/overview')} className="mb-6 rounded-md px-2 py-1" aria-label="Life Simulator overview">
            <Logo />
          </a>
          <NavList current={current} />
          <div className="mt-3">
            <WorkspaceCard />
          </div>
        </aside>

        <div className="lg:pl-sidebar">
          {mode === 'demo' && <DemoBanner />}
          {/* Top bar */}
          <header className="sticky top-0 z-20 flex h-topbar items-center gap-2 border-b border-line bg-surface/90 px-3 backdrop-blur sm:px-6">
            <IconButton icon={MenuIcon} label="Open navigation" className="lg:hidden" onClick={() => setMobileNav(true)} />
            <a href={hrefFor('/overview')} className="lg:hidden" aria-label="Life Simulator overview">
              <Logo compact />
            </a>
            <div className="hidden min-w-0 items-center gap-2 text-sm lg:flex">
              <span className="text-ink-3">{mode === 'demo' ? 'Demo Workspace' : 'My workspace'}</span>
              <span className="text-line-strong" aria-hidden>
                /
              </span>
              <span className="truncate font-medium text-ink">{currentItem.label}</span>
            </div>
            <div className="ml-auto flex items-center gap-1 sm:gap-1.5">
              {mode === 'demo' && (
                <Badge tone="warning" icon={FlaskConical} className="hidden sm:inline-flex">
                  Demo
                </Badge>
              )}
              <Menu
                label="Create new"
                items={quickItems}
                trigger={(p) => (
                  <Button variant="primary" size="sm" icon={Plus} {...p}>
                    <span className="hidden sm:inline">New</span>
                  </Button>
                )}
              />
              <Tooltip content="Ask the assistant" side="bottom">
                <IconButton icon={Sparkles} label="Open AI Assistant" onClick={() => navigate('/assistant')} />
              </Tooltip>
              <ThemeToggle />
              <Menu
                label="Account menu"
                items={[
                  { label: 'Profile', icon: User, onSelect: () => navigate('/settings/profile') },
                  { label: 'Preferences', icon: Sun, onSelect: () => navigate('/settings/preferences') },
                  { label: 'Privacy & security', icon: ShieldCheck, onSelect: () => navigate('/settings/security') },
                  'separator',
                  { label: mode === 'demo' ? 'Leave demo' : 'Sign out', icon: LogOut, onSelect: () => setConfirmSignOut(true) },
                ]}
                trigger={(p) => (
                  <button {...p} type="button" aria-label="Account menu" className="flex items-center gap-1.5 rounded-full p-0.5 pr-1.5 transition-colors hover:bg-hover">
                    <span className="grid size-8 place-items-center rounded-full bg-primary-soft text-xs font-semibold text-primary-ink">{initials(name)}</span>
                    <ChevronDown className="hidden size-3.5 text-ink-3 sm:block" aria-hidden />
                  </button>
                )}
              />
            </div>
          </header>

          <main id="main" tabIndex={-1} className="mx-auto w-full max-w-[90rem] px-4 pt-6 pb-28 outline-none sm:px-6 lg:px-8 lg:pb-12">
            {children}
          </main>
        </div>

        {/* Mobile bottom navigation */}
        <nav aria-label="Primary" className="fixed inset-x-0 bottom-0 z-30 grid grid-cols-5 border-t border-line bg-surface/95 pb-[env(safe-area-inset-bottom)] backdrop-blur lg:hidden">
          {bottom.map((item) => {
            const active = current === item.match;
            return (
              <a key={item.to} href={hrefFor(item.to)} aria-current={active ? 'page' : undefined} className={cn('flex h-15 flex-col items-center justify-center gap-1 text-2xs font-medium', active ? 'text-primary-ink' : 'text-ink-3')}>
                <item.icon className="size-5" aria-hidden />
                {item.label}
              </a>
            );
          })}
          <button type="button" onClick={() => setMobileNav(true)} className={cn('relative flex h-15 flex-col items-center justify-center gap-1 text-2xs font-medium', ['conflicts', 'what-if', 'assistant', 'settings'].includes(current) ? 'text-primary-ink' : 'text-ink-3')}>
            <MenuIcon className="size-5" aria-hidden />
            More
            {conflictCount > 0 && <span className="absolute top-2 right-[calc(50%-1.25rem)] size-2 rounded-full bg-danger" aria-label={`${conflictCount} conflicts`} />}
          </button>
        </nav>

        <Drawer open={mobileNav} onClose={() => setMobileNav(false)} title="Life Simulator" side="left" width="sm">
          <div className="flex h-full flex-col gap-4 p-3">
            <NavList current={current} onNavigate={() => setMobileNav(false)} />
            <WorkspaceCard />
          </div>
        </Drawer>

        <GoalFormDialog open={quick === 'goal'} onClose={() => setQuick(null)} />
        <EventFormDialog open={quick === 'event'} onClose={() => setQuick(null)} />
        <EntryFormDialog open={quick === 'income'} kind="income" onClose={() => setQuick(null)} />
        <EntryFormDialog open={quick === 'expense'} kind="expense" onClose={() => setQuick(null)} />
        <ConfirmDialog
          open={confirmSignOut}
          onClose={() => setConfirmSignOut(false)}
          tone="neutral"
          title={mode === 'demo' ? 'Leave the Demo Workspace?' : 'Sign out of Life Simulator?'}
          description={mode === 'demo' ? 'Your demo data stays in this browser so you can return to it later.' : 'Your server session will end. Your data stays safely in your account.'}
          confirmLabel={mode === 'demo' ? 'Leave demo' : 'Sign out'}
          onConfirm={() => signOut({ tone: 'success', text: mode === 'demo' ? 'You left the Demo Workspace. Your demo data is kept in this browser.' : 'You have been signed out.' })}
        />
      </div>
    </QuickCtx.Provider>
  );
}
