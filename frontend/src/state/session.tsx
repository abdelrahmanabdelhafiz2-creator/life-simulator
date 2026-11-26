import { createContext, useCallback, useContext, useEffect, useState, type ReactNode } from 'react';
import { api, ApiError, UNAUTHORIZED_EVENT } from '@/lib/api';
import { DEMO_SESSION_KEY, runLegacyMigrations, SESSION_MODE_KEY } from '@/lib/demo';
import type { AccountSummary, SecurityQuestionInput } from '@/lib/types';

export type Session =
  | { status: 'checking' }
  | { status: 'signed-out'; notice?: { tone: 'info' | 'warning' | 'danger' | 'success'; text: string } }
  | { status: 'demo' }
  | { status: 'personal'; account: AccountSummary; needsOnboarding?: boolean };

interface SessionCtx {
  session: Session;
  enterDemo: () => void;
  signIn: (email: string, password: string) => Promise<void>;
  register: (fullName: string, email: string, password: string, securityQuestions: SecurityQuestionInput[]) => Promise<void>;
  signOut: (notice?: Extract<Session, { status: 'signed-out' }>['notice']) => Promise<void>;
  finishOnboarding: () => void;
  setNotice: (notice?: Extract<Session, { status: 'signed-out' }>['notice']) => void;
}

const Ctx = createContext<SessionCtx | null>(null);

function setStored(key: string, value: string | null) {
  try {
    if (value === null) localStorage.removeItem(key);
    else localStorage.setItem(key, value);
  } catch {
    /* ignore */
  }
}

export function SessionProvider({ children }: { children: ReactNode }) {
  const [session, setSession] = useState<Session>({ status: 'checking' });

  // Restore the previous session. Only the mode flag is stored locally; personal data is
  // always fetched from the backend, and the HttpOnly JSESSIONID cookie proves the session.
  useEffect(() => {
    runLegacyMigrations();
    const mode = localStorage.getItem(SESSION_MODE_KEY);
    if (mode === 'demo' && localStorage.getItem(DEMO_SESSION_KEY) === 'active') {
      setSession({ status: 'demo' });
      return;
    }
    if (mode === 'personal') {
      api
        .profile()
        .then((p) => setSession({ status: 'personal', account: { userId: p.userId ?? '', email: p.email, fullName: p.fullName } }))
        .catch((error) => {
          setStored(SESSION_MODE_KEY, null);
          const network = error instanceof ApiError && error.code === 'NETWORK';
          setSession({
            status: 'signed-out',
            notice: network
              ? { tone: 'warning', text: "We couldn't reach the Life Simulator server to restore your session. Sign in again once it's available." }
              : { tone: 'info', text: 'Your session has ended. Please sign in again.' },
          });
        });
      return;
    }
    setSession({ status: 'signed-out' });
  }, []);

  // Any 401 from an authenticated call means the server session expired.
  useEffect(() => {
    const onUnauthorized = () =>
      setSession((current) => {
        if (current.status !== 'personal') return current;
        setStored(SESSION_MODE_KEY, null);
        return { status: 'signed-out', notice: { tone: 'warning', text: 'Your session expired after inactivity. Sign in again to continue. Unsaved changes were not stored.' } };
      });
    window.addEventListener(UNAUTHORIZED_EVENT, onUnauthorized);
    return () => window.removeEventListener(UNAUTHORIZED_EVENT, onUnauthorized);
  }, []);

  const enterDemo = useCallback(() => {
    setStored(SESSION_MODE_KEY, 'demo');
    setStored(DEMO_SESSION_KEY, 'active');
    setSession({ status: 'demo' });
  }, []);

  const signIn = useCallback(async (email: string, password: string) => {
    const account = await api.login({ email: email.trim(), password });
    setStored(SESSION_MODE_KEY, 'personal');
    setStored(DEMO_SESSION_KEY, null);
    setSession({ status: 'personal', account });
  }, []);

  const register = useCallback(async (fullName: string, email: string, password: string, securityQuestions: SecurityQuestionInput[]) => {
    await api.register({ fullName: fullName.trim(), email: email.trim(), password, securityQuestions });
    const account = await api.login({ email: email.trim(), password });
    setStored(SESSION_MODE_KEY, 'personal');
    setStored(DEMO_SESSION_KEY, null);
    setSession({ status: 'personal', account, needsOnboarding: true });
  }, []);

  const signOut = useCallback(async (notice?: Extract<Session, { status: 'signed-out' }>['notice']) => {
    const wasPersonal = session.status === 'personal';
    // The server session is ended first. If the server cannot be reached, this browser is still signed out, and the
    // person is told that the server session stays valid until it expires instead of being told nothing.
    let logoutFailed = false;
    if (wasPersonal) {
      await api.logout().catch((e) => {
        // 401: the server session had already ended, which is the goal of signing out.
        logoutFailed = !(e instanceof ApiError && e.status === 401);
      });
    }
    setStored(SESSION_MODE_KEY, null);
    setStored(DEMO_SESSION_KEY, null);
    setSession({
      status: 'signed-out',
      notice: logoutFailed
        ? { tone: 'warning', text: "You are signed out in this browser, but the server could not be reached to end the session. It ends on its own after 30 minutes of inactivity." }
        : notice,
    });
  }, [session.status]);

  const finishOnboarding = useCallback(() => {
    setSession((s) => (s.status === 'personal' ? { ...s, needsOnboarding: false } : s));
  }, []);

  const setNotice = useCallback((notice?: Extract<Session, { status: 'signed-out' }>['notice']) => {
    setSession((s) => (s.status === 'signed-out' ? { ...s, notice } : s));
  }, []);

  return (
    <Ctx.Provider value={{ session, enterDemo, signIn, register, signOut, finishOnboarding, setNotice }}>{children}</Ctx.Provider>
  );
}

export function useSession() {
  const ctx = useContext(Ctx);
  if (!ctx) throw new Error('useSession must be used inside SessionProvider');
  return ctx;
}
