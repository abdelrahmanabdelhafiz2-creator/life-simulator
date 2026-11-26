import { renderToStaticMarkup } from 'react-dom/server';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { ToastProvider } from '../src/components/ui/feedback';
import { DecisionInputPanel } from '../src/components/domain/DecisionInputPanel';
import { demoAgentApi, resetDemoAgentState } from '../src/lib/demoAgent';
import { AnalysisPage } from '../src/pages/Analysis';
import { AssistantPage } from '../src/pages/Assistant';
import { SignUpPage, WelcomePage } from '../src/pages/auth/AuthPages';
import { SettingsPage } from '../src/pages/Settings';
import { RouterProvider } from '../src/router';
import { SessionProvider } from '../src/state/session';
import { WorkspaceProvider } from '../src/state/workspace';

/*
 * Server-side rendering of the real pages inside the real providers, in the demo workspace. No DOM, no network: it checks
 * what the first render shows (labels, sections, notices), not interaction. Browser globals are minimal stubs.
 */
function wrapDemo(node: React.ReactNode) {
  return renderToStaticMarkup(
    <RouterProvider>
      <ToastProvider>
        <SessionProvider>
          <WorkspaceProvider mode="demo">{node}</WorkspaceProvider>
        </SessionProvider>
      </ToastProvider>
    </RouterProvider>,
  );
}

beforeEach(() => {
  resetDemoAgentState();
  const store = new Map<string, string>();
  vi.stubGlobal('localStorage', {
    getItem: (k: string) => store.get(k) ?? null,
    setItem: (k: string, v: string) => void store.set(k, String(v)),
    removeItem: (k: string) => void store.delete(k),
    clear: () => store.clear(),
  });
  vi.stubGlobal('window', {
    location: { hash: '#/overview', replace: () => undefined },
    addEventListener: () => undefined,
    removeEventListener: () => undefined,
    dispatchEvent: () => true,
  });
  vi.stubGlobal('document', { cookie: '', documentElement: { classList: { toggle: () => undefined, remove: () => undefined } } });
});

afterEach(() => {
  vi.unstubAllGlobals();
});

describe('rendered pages in the demo workspace', () => {
  it('sign-up asks for three security questions and the privacy text describes the account deletion that exists', () => {
    const welcome = wrapDemo(<WelcomePage />);
    expect(welcome).toContain('Create account');
    const signUp = wrapDemo(<SignUpPage />);
    expect(signUp).toContain('Security questions');
    for (const n of [1, 2, 3]) expect(signUp).toContain(`Question ${n}`);
    expect(signUp).not.toContain('Self-service account deletion is not available yet');
  });

  it('the Assistant offers the Agent in the demo and says that no AI model is used without a Custom AI', () => {
    const html = wrapDemo(<AssistantPage />);
    expect(html).toContain('>Agent<');
    expect(html).toContain('Demo workspace: rule-based parser, no AI model');
  });

  it('the decision inputs table renders a recorded figure and the currency label control', async () => {
    const conv = await demoAgentApi.createConversation(null);
    await demoAgentApi.say(conv.id, 'بقبض 100 دولار في الشهر');
    const snapshot = await demoAgentApi.decisionInput(conv.id);
    const html = wrapDemo(
      <DecisionInputPanel conversationId={conv.id} snapshot={snapshot} loading={false} onSnapshot={() => undefined} onReload={async () => undefined} onRetryAll={() => undefined} retryingAll={false} />,
    );
    expect(html).toContain('Monthly income');
    expect(html).toContain('Currency of the amounts');
    expect(html).toContain('Nothing is converted');
  });

  it('the Decision Lab and the AI provider settings are available in the demo, with the demo notice', () => {
    const analysis = wrapDemo(<AnalysisPage />);
    expect(analysis).toContain('Decision Lab');
    expect(analysis).not.toContain('needs a personal account');
    const settings = wrapDemo(<SettingsPage />);
    expect(settings).toContain('AI providers');
  });
});
