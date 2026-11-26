import { useEffect, type ReactNode } from 'react';
import { LogOut } from 'lucide-react';
import { AppShell } from '@/components/shell/AppShell';
import { LogoMark } from '@/components/shell/Logo';
import { ALL_NAV } from '@/components/shell/nav';
import { Button } from '@/components/ui/core';
import { ErrorState, LoadingState, ToastProvider } from '@/components/ui/feedback';
import { RouterProvider, useRouter } from '@/router';
import { SessionProvider, useSession } from '@/state/session';
import { useWorkspace, WorkspaceProvider } from '@/state/workspace';
import { ForgotPasswordPage, ResetPasswordPage, SignInPage, SignUpPage, WelcomePage } from '@/pages/auth/AuthPages';
import { OnboardingPage } from '@/pages/auth/Onboarding';
import { OverviewPage } from '@/pages/Overview';
import { LifeMapPage } from '@/pages/LifeMap';
import { SchedulePage } from '@/pages/Schedule';
import { BudgetPage } from '@/pages/Budget';
import { ConflictsPage } from '@/pages/Conflicts';
import { WhatIfPage } from '@/pages/WhatIf';
import { AssistantPage } from '@/pages/Assistant';
import { AnalysisPage } from '@/pages/Analysis';
import { DecisionsPage } from '@/pages/Decisions';
import { EntitiesPage } from '@/pages/Entities';
import { SettingsPage } from '@/pages/Settings';
import { NotFoundPage } from '@/pages/NotFound';

const AUTH_ROUTES = ['welcome', 'signin', 'signup', 'forgot', 'reset'];
const AUTH_TITLES: Record<string, string> = {
  welcome: 'Welcome',
  signin: 'Sign in',
  signup: 'Create account',
  forgot: 'Recover account',
  reset: 'Reset password',
  onboarding: 'Set up your plan',
};

export default function App() {
  return (
    <RouterProvider>
      <ToastProvider>
        <SessionProvider>
          <Root />
        </SessionProvider>
      </ToastProvider>
    </RouterProvider>
  );
}

function FullScreen({ children }: { children: ReactNode }) {
  return <div className="grid min-h-dvh place-items-center bg-bg p-6">{children}</div>;
}

function Root() {
  const { session } = useSession();
  const { segments, navigate } = useRouter();
  const first = segments[0] ?? '';
  const inApp = session.status === 'demo' || session.status === 'personal';
  const onboarding = session.status === 'personal' && session.needsOnboarding;

  useEffect(() => {
    if (session.status === 'checking') return;
    if (session.status === 'signed-out') {
      if (!AUTH_ROUTES.includes(first)) navigate(session.notice ? '/signin' : '/welcome', { replace: true });
      return;
    }
    if (onboarding) {
      if (first !== 'onboarding') navigate('/onboarding', { replace: true });
      return;
    }
    if (!first || AUTH_ROUTES.includes(first) || first === 'onboarding') navigate('/overview', { replace: true });
  }, [session, first, onboarding, navigate]);

  useEffect(() => {
    const label = AUTH_TITLES[first] ?? ALL_NAV.find((n) => n.match === first)?.label;
    document.title = label ? `${label} · Life Simulator` : 'Life Simulator';
  }, [first]);

  if (session.status === 'checking') {
    return (
      <FullScreen>
        <div className="flex flex-col items-center gap-4">
          <LogoMark className="size-10" />
          <LoadingState label="Restoring your session" className="py-0" />
        </div>
      </FullScreen>
    );
  }

  if (session.status === 'signed-out') {
    if (first === 'signin') return <SignInPage />;
    if (first === 'signup') return <SignUpPage />;
    if (first === 'forgot') return <ForgotPasswordPage />;
    if (first === 'reset') return <ResetPasswordPage />;
    return <WelcomePage />;
  }

  if (!inApp) return null;
  const key = session.status === 'personal' ? `personal-${session.account.userId}` : 'demo';
  return (
    <WorkspaceProvider key={key} mode={session.status} account={session.status === 'personal' ? session.account : undefined}>
      {onboarding ? <OnboardingGate /> : <WorkspaceGate />}
    </WorkspaceProvider>
  );
}

function OnboardingGate() {
  const { status } = useWorkspace();
  if (status === 'loading')
    return (
      <FullScreen>
        <LoadingState label="Preparing your workspace" />
      </FullScreen>
    );
  return <OnboardingPage />;
}

function WorkspaceGate() {
  const { status, loadError, reload } = useWorkspace();
  const { signOut } = useSession();
  if (status === 'error') {
    return (
      <FullScreen>
        <div className="w-full max-w-md rounded-xl border border-line bg-surface shadow-card">
          <ErrorState title="We couldn't load your workspace" message={loadError} onRetry={() => void reload()} />
          <div className="flex justify-center border-t border-line p-3">
            <Button variant="ghost" size="sm" icon={LogOut} onClick={() => void signOut()}>
              Sign out
            </Button>
          </div>
        </div>
      </FullScreen>
    );
  }
  return (
    <AppShell>
      {status === 'loading' ? <LoadingState label="Loading your workspace" className="py-24" /> : <Page />}
    </AppShell>
  );
}

function Page() {
  const { segments } = useRouter();
  switch (segments[0]) {
    case 'overview':
      return <OverviewPage />;
    case 'life-map':
      return <LifeMapPage />;
    case 'schedule':
      return <SchedulePage />;
    case 'budget':
      return <BudgetPage />;
    case 'conflicts':
      return <ConflictsPage />;
    case 'what-if':
      return <WhatIfPage />;
    case 'assistant':
      return <AssistantPage />;
    case 'analysis':
      return <AnalysisPage />;
    case 'decisions':
      return <DecisionsPage />;
    case 'entities':
      return <EntitiesPage />;
    case 'settings':
      return <SettingsPage />;
    case undefined:
      return null;
    default:
      return <NotFoundPage />;
  }
}
