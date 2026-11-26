import { useEffect, useState } from 'react';
import { CircleCheck, Database, FlaskConical, KeyRound, LogOut, Moon, Palette, RotateCcw, ShieldCheck, ShieldQuestion, Sparkles, Sun, Trash2, TriangleAlert, User, UserPlus } from 'lucide-react';
import { Badge, Button, Card, CardBody, CardHeader, Divider, Heading, PageHeader } from '@/components/ui/core';
import { ErrorState, LoadingState, Notice, useToast } from '@/components/ui/feedback';
import { Checkbox, Field, FormError, Input, PasswordInput, Segmented, Select, Switch, Textarea } from '@/components/ui/form';
import { ConfirmDialog, Dialog } from '@/components/ui/overlay';
import { Tabs, TabPanel } from '@/components/ui/tabs';
import { api, ApiError, errorMessage } from '@/lib/api';
import { DEMO_STORAGE_KEY } from '@/lib/demo';
import { COMMON_CURRENCIES, currencyPrefix, initials, normalizeCurrency } from '@/lib/format';
import { clearDemoAssistantMemory } from '@/state/assistantMemory';
import { LANGUAGES, type Language, type Preferences, type SecurityQuestion, type Theme, SECURITY_QUESTIONS } from '@/lib/types';
import { PASSWORD_MIN, PasswordRequirements } from '@/pages/auth/AuthPages';
import { AiProvidersTab } from '@/pages/settings/AiProviders';
import { useRouter } from '@/router';
import { useSession } from '@/state/session';
import { useWorkspace } from '@/state/workspace';

type Tab = 'profile' | 'preferences' | 'ai' | 'security' | 'data';
const TABS: Tab[] = ['profile', 'preferences', 'ai', 'security', 'data'];


export function SettingsPage() {
  const { segments, navigate } = useRouter();
  const ws = useWorkspace();
  const tab: Tab = TABS.includes(segments[1] as Tab) ? (segments[1] as Tab) : 'profile';
  return (
    <div className="flex flex-col gap-6">
      <PageHeader eyebrow="Account" title="Profile & Settings" description="Manage your personal details, preferences, security and data." />
      <Tabs
        idBase="settings"
        label="Settings sections"
        value={tab}
        onChange={(v) => navigate(`/settings/${v}`, { replace: true })}
        items={[
          { value: 'profile', label: 'Profile', icon: User },
          { value: 'preferences', label: 'Preferences', icon: Palette },
          { value: 'ai', label: 'AI providers', icon: Sparkles },
          { value: 'security', label: 'Privacy & security', icon: ShieldCheck },
          { value: 'data', label: 'Data & account', icon: Database },
        ]}
      />
      <TabPanel idBase="settings" value={tab} className="max-w-3xl">
        {tab === 'profile' && <ProfileTab />}
        {tab === 'preferences' && <PreferencesTab />}
        {tab === 'ai' && (
          <div className="grid gap-6">
            {ws.mode === 'demo' && <DemoAiNotice />}
            <AiProvidersTab />
          </div>
        )}
        {tab === 'security' && <SecurityTab />}
        {tab === 'data' && <DataTab />}
      </TabPanel>
    </div>
  );
}

function DemoAiNotice() {
  return (
    <Card>
      <CardHeader icon={Sparkles} title="AI providers in the demo workspace" />
      <CardBody className="grid gap-2 text-sm text-ink-2">
        <p>
          The demo workspace never contacts System AI: without a Custom AI, a rule-based parser in this browser reads your messages and says so on every reply. You can connect My Custom AI below (Base URL, model, API key). Its requests
          go from this browser straight to that provider; the key is kept encrypted in memory for this tab only and is gone when you reload. Create an account to store a provider on the server.
        </p>
      </CardBody>
    </Card>
  );
}

/* ---------------- Profile ---------------- */

function ProfileTab() {
  const ws = useWorkspace();
  const toast = useToast();
  const [fullName, setFullName] = useState(ws.profile.fullName);
  const [focus, setFocus] = useState(ws.profile.planningFocus);
  const [error, setError] = useState<string>();
  const [formError, setFormError] = useState<string>();
  const [busy, setBusy] = useState(false);
  const dirty = fullName !== ws.profile.fullName || focus !== ws.profile.planningFocus;

  const save = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!fullName.trim()) return setError('Enter your name.');
    if (fullName.trim().length > 200) return setError('Use 200 characters or fewer.');
    setError(undefined);
    setBusy(true);
    setFormError(undefined);
    try {
      await ws.saveProfile({ fullName, planningFocus: focus });
      toast({ tone: 'success', title: 'Profile saved' });
    } catch (err) {
      setFormError(errorMessage(err));
    } finally {
      setBusy(false);
    }
  };

  return (
    <div className="grid gap-6">
      {ws.sectionErrors.profile && <ErrorState compact title="Your profile couldn't be loaded" message={ws.sectionErrors.profile} onRetry={() => void ws.reload()} />}
      <Card>
        <div className="flex flex-col gap-4 p-5 sm:flex-row sm:items-center">
          <span className="grid size-14 shrink-0 place-items-center rounded-full bg-primary-soft text-lg font-semibold text-primary-ink">{initials(ws.profile.fullName || ws.profile.email)}</span>
          <div className="min-w-0 flex-1">
            <Heading level={2} className="truncate">
              {ws.profile.fullName || 'Unnamed'}
            </Heading>
            <p className="truncate text-sm text-ink-3">{ws.profile.email}</p>
          </div>
          <div className="flex flex-wrap gap-2">
            {ws.mode === 'demo' ? (
              <Badge tone="warning" icon={FlaskConical}>
                Demo Workspace
              </Badge>
            ) : (
              <Badge tone="success" icon={ShieldCheck}>
                Personal account
              </Badge>
            )}
            {ws.profile.createdAt && <Badge>Member since {new Date(ws.profile.createdAt).toLocaleDateString('en-US', { month: 'short', year: 'numeric' })}</Badge>}
          </div>
        </div>
      </Card>
      <Card>
        <CardHeader title="Personal information" description={ws.mode === 'demo' ? 'Saved to the demo workspace in this browser.' : 'Saved to your account.'} />
        <CardBody>
          <form onSubmit={save} noValidate className="grid gap-4">
            <FormError message={formError} />
            <Field label="Full name" required error={error}>
              <Input value={fullName} onChange={(e) => setFullName(e.target.value)} maxLength={200} autoComplete="name" />
            </Field>
            <Field label="Email" hint={ws.mode === 'demo' ? 'Demo address. Not a real account.' : "Your sign-in email. Changing it isn't supported yet."}>
              <Input value={ws.profile.email} readOnly disabled />
            </Field>
            <Field label="Planning focus" optional hint="Shown on your profile to remind you what you're balancing.">
              <Textarea value={focus} onChange={(e) => setFocus(e.target.value)} rows={2} maxLength={200} />
            </Field>
            <div className="flex justify-end gap-2">
              <Button
                disabled={!dirty || busy}
                onClick={() => {
                  setFullName(ws.profile.fullName);
                  setFocus(ws.profile.planningFocus);
                  setError(undefined);
                }}
              >
                Discard
              </Button>
              <Button type="submit" variant="primary" loading={busy} disabled={!dirty}>
                Save profile
              </Button>
            </div>
          </form>
        </CardBody>
      </Card>
    </div>
  );
}

/* ---------------- Preferences ---------------- */

function PreferencesTab() {
  const ws = useWorkspace();
  const toast = useToast();
  const toForm = (v: Preferences) => ({ ...v, weeklyCapacityHours: String(v.weeklyCapacityHours), savingsTarget: String(v.savingsTarget), currencyCode: v.currencyCode ?? '' });
  const [p, setP] = useState(() => toForm(ws.preferences));
  const [errors, setErrors] = useState<Record<string, string | undefined>>({});
  const [formError, setFormError] = useState<string>();
  const [busy, setBusy] = useState(false);
  const original = ws.preferences;
  const dirty =
    p.theme !== original.theme ||
    p.language !== original.language ||
    p.notificationsEnabled !== original.notificationsEnabled ||
    Number(p.weeklyCapacityHours) !== original.weeklyCapacityHours ||
    Number(p.savingsTarget) !== original.savingsTarget ||
    (p.currencyCode || null) !== (original.currencyCode ?? null);
  const currencyOptions = [
    { value: '', label: 'Not set (amounts without a currency)' },
    ...[...new Set([...(original.currencyCode ? [original.currencyCode] : []), ...COMMON_CURRENCIES])].map((c) => ({ value: c, label: c })),
  ];

  const save = async (e: React.FormEvent) => {
    e.preventDefault();
    const errs: Record<string, string> = {};
    if (p.weeklyCapacityHours.trim() === '' || !(Number(p.weeklyCapacityHours) >= 0) || Number(p.weeklyCapacityHours) > 168) errs.capacity = 'Enter between 0 and 168 hours.';
    if (p.savingsTarget.trim() === '' || !(Number(p.savingsTarget) >= 0)) errs.savings = 'Enter 0 or a positive amount.';
    setErrors(errs);
    if (Object.keys(errs).length) return;
    setBusy(true);
    setFormError(undefined);
    try {
      const next: Preferences = {
        theme: p.theme,
        language: p.language,
        notificationsEnabled: p.notificationsEnabled,
        weeklyCapacityHours: Number(p.weeklyCapacityHours),
        savingsTarget: Number(p.savingsTarget),
        currencyCode: normalizeCurrency(p.currencyCode),
      };
      await ws.savePreferences(next);
      toast({ tone: 'success', title: 'Preferences saved', description: 'Capacity and savings target changes update your conflicts automatically.' });
    } catch (err) {
      setFormError(errorMessage(err));
    } finally {
      setBusy(false);
    }
  };

  return (
    <form onSubmit={save} noValidate className="grid gap-6">
      {ws.sectionErrors.preferences && <ErrorState compact title="Your preferences couldn't be loaded" message={ws.sectionErrors.preferences} onRetry={() => void ws.reload()} />}
      <FormError message={formError} />
      <Card>
        <CardHeader title="Planning" description="These numbers drive your time balance, savings checks and conflicts." />
        <CardBody className="grid gap-4 sm:grid-cols-2">
          <Field label="Weekly capacity" required error={errors.capacity} hint="Hours per week you can plan for commitments and goals.">
            <Input type="number" min={0} max={168} step={0.5} value={p.weeklyCapacityHours} onChange={(e) => setP({ ...p, weeklyCapacityHours: e.target.value })} suffix="h / week" />
          </Field>
          <Field label="Monthly savings target" required error={errors.savings} hint="Your balance is checked against this every month.">
            <Input type="number" min={0} step={0.01} value={p.savingsTarget} onChange={(e) => setP({ ...p, savingsTarget: e.target.value })} prefix={currencyPrefix(p.currencyCode)} />
          </Field>
          <Field label="Currency" optional hint="The currency your amounts are written in. It only changes how amounts are labelled; nothing is converted.">
            <Select aria-label="Currency" value={p.currencyCode} onChange={(e) => setP({ ...p, currencyCode: e.target.value })} options={currencyOptions} />
          </Field>
        </CardBody>
      </Card>
      <Card>
        <CardHeader title="Display" />
        <CardBody className="grid gap-5">
          <Row title="Appearance" description="Light or dark interface. Applied when you save.">
            <Segmented<Theme>
              label="Theme"
              value={p.theme}
              onChange={(v) => setP({ ...p, theme: v })}
              options={[
                { value: 'light', label: <><Sun className="size-4" aria-hidden />Light</> },
                { value: 'dark', label: <><Moon className="size-4" aria-hidden />Dark</> },
              ]}
            />
          </Row>
          <Divider />
          <Row title="Language" description="Saved as a preference. The interface is currently available in English only.">
            <div className="w-40">
              <Select aria-label="Language" value={p.language} onChange={(e) => setP({ ...p, language: e.target.value as Language })} options={LANGUAGES.map((l) => ({ value: l, label: l }))} />
            </div>
          </Row>
          <Divider />
          <Row title="Planning reminders" description="Saved as a preference. Life Simulator doesn't send notifications or emails yet.">
            <Switch checked={p.notificationsEnabled} onChange={(v) => setP({ ...p, notificationsEnabled: v })} label="Planning reminders" />
          </Row>
        </CardBody>
      </Card>
      <div className="flex justify-end gap-2">
        <Button disabled={!dirty || busy} onClick={() => setP(toForm(original))}>
          Discard
        </Button>
        <Button type="submit" variant="primary" loading={busy} disabled={!dirty}>
          Save preferences
        </Button>
      </div>
    </form>
  );
}

function Row({ title, description, children }: { title: string; description: string; children: React.ReactNode }) {
  return (
    <div className="flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between">
      <div className="min-w-0">
        <p className="text-sm font-medium text-ink">{title}</p>
        <p className="text-xs text-ink-3">{description}</p>
      </div>
      <div className="shrink-0">{children}</div>
    </div>
  );
}

/* ---------------- Security ---------------- */

function SecurityTab() {
  const ws = useWorkspace();
  const { signOut } = useSession();
  const [confirmOut, setConfirmOut] = useState(false);
  if (ws.mode === 'demo') {
    return (
      <div className="grid gap-6">
        <Card>
          <CardHeader icon={ShieldCheck} title="Security is for personal accounts" />
          <CardBody className="grid gap-4">
            <p className="text-sm text-ink-2">
              The Demo Workspace has no password, security questions or server session. Its data is stored only in this browser under the <span className="font-mono text-xs">{DEMO_STORAGE_KEY}</span> key.
            </p>
            <div>
              <Button variant="primary" icon={UserPlus} onClick={() => void signOut().then(() => (window.location.hash = '/signup'))}>
                Create a personal account
              </Button>
            </div>
          </CardBody>
        </Card>
        <PrivacyCard />
      </div>
    );
  }
  return (
    <div className="grid gap-6">
      <ChangePasswordCard />
      <SecurityQuestionsCard />
      <Card>
        <CardHeader icon={KeyRound} title="Session" />
        <CardBody className="grid gap-4">
          <ul className="grid gap-2 text-sm text-ink-2">
            <li>Signed in as <span className="font-medium text-ink">{ws.profile.email}</span>.</li>
            <li>Session cookie is HttpOnly and expires after 30 minutes of inactivity.</li>
            <li>Every change you make is protected against cross-site request forgery (CSRF).</li>
          </ul>
          <div>
            <Button icon={LogOut} onClick={() => setConfirmOut(true)}>
              Sign out of this browser
            </Button>
          </div>
          <p className="text-2xs text-ink-3">Viewing or ending sessions on other devices isn't available yet.</p>
        </CardBody>
      </Card>
      <PrivacyCard />
      <ConfirmDialog open={confirmOut} onClose={() => setConfirmOut(false)} tone="neutral" title="Sign out?" confirmLabel="Sign out" onConfirm={() => signOut({ tone: 'success', text: 'You have been signed out.' })} />
    </div>
  );
}

function ChangePasswordCard() {
  const toast = useToast();
  const [v, setV] = useState({ current: '', next: '', confirm: '' });
  const [errors, setErrors] = useState<Record<string, string | undefined>>({});
  const [formError, setFormError] = useState<string>();
  const [done, setDone] = useState(false);
  const [busy, setBusy] = useState(false);
  const submit = async (e: React.FormEvent) => {
    e.preventDefault();
    const errs: Record<string, string> = {};
    if (!v.current) errs.current = 'Enter your current password.';
    if (v.next.length < PASSWORD_MIN) errs.next = `Use at least ${PASSWORD_MIN} characters.`;
    else if (v.next.length > 200) errs.next = 'Use 200 characters or fewer.';
    else if (v.next === v.current) errs.next = 'Choose a password different from the current one.';
    if (v.confirm !== v.next) errs.confirm = 'Passwords do not match.';
    setErrors(errs);
    if (Object.keys(errs).length) return;
    setBusy(true);
    setFormError(undefined);
    setDone(false);
    try {
      await api.changePassword({ currentPassword: v.current, newPassword: v.next });
      setV({ current: '', next: '', confirm: '' });
      setDone(true);
      toast({ tone: 'success', title: 'Password changed', description: 'The server confirmed your new password.' });
    } catch (err) {
      if (err instanceof ApiError && err.code === 'INVALID_PASSWORD') setErrors({ current: 'Your current password is incorrect.' });
      else setFormError(errorMessage(err));
    } finally {
      setBusy(false);
    }
  };
  return (
    <Card>
      <CardHeader icon={KeyRound} title="Change password" />
      <CardBody>
        <form onSubmit={submit} noValidate className="grid gap-4">
          <FormError message={formError} />
          {done && <Notice tone="success">Your password was changed.</Notice>}
          <Field label="Current password" required error={errors.current}>
            <PasswordInput autoComplete="current-password" value={v.current} onChange={(e) => setV({ ...v, current: e.target.value })} />
          </Field>
          <div className="grid gap-4 sm:grid-cols-2">
            <Field label="New password" required error={errors.next}>
              <PasswordInput autoComplete="new-password" value={v.next} onChange={(e) => setV({ ...v, next: e.target.value })} />
            </Field>
            <Field label="Confirm new password" required error={errors.confirm}>
              <PasswordInput autoComplete="new-password" value={v.confirm} onChange={(e) => setV({ ...v, confirm: e.target.value })} />
            </Field>
          </div>
          <PasswordRequirements password={v.next} />
          <div className="flex justify-end">
            <Button type="submit" variant="primary" loading={busy}>
              Change password
            </Button>
          </div>
        </form>
      </CardBody>
    </Card>
  );
}

function SecurityQuestionsCard() {
  const toast = useToast();
  const [state, setState] = useState<{ status: 'loading' | 'ready' | 'error'; configured: SecurityQuestion[]; error?: string }>({ status: 'loading', configured: [] });
  const [editing, setEditing] = useState(false);
  const [picks, setPicks] = useState(['', '', '']);
  const [answers, setAnswers] = useState(['', '', '']);
  const [currentPassword, setCurrentPassword] = useState('');
  const [passwordError, setPasswordError] = useState<string>();
  const [errors, setErrors] = useState<(string | undefined)[]>([]);
  const [formError, setFormError] = useState<string>();
  const [busy, setBusy] = useState(false);

  const load = () => {
    setState((s) => ({ ...s, status: 'loading' }));
    api
      .securityQuestions()
      .then((q) => setState({ status: 'ready', configured: q ?? [] }))
      .catch((e) => setState({ status: 'error', configured: [], error: errorMessage(e) }));
  };
  useEffect(load, []);

  const save = async (e: React.FormEvent) => {
    e.preventDefault();
    // The same rules the server applies: three different questions, answers of at least 3 characters, compared trimmed and
    // lower-cased, all different.
    const normAnswers = answers.map((a) => a.trim().toLowerCase());
    const errs = [0, 1, 2].map((i) =>
      !picks[i]
        ? 'Choose a question.'
        : picks.indexOf(picks[i]) !== i
          ? 'Choose a different question.'
          : !answers[i].trim()
            ? 'Enter an answer.'
            : answers[i].trim().length < 3
              ? 'Enter at least 3 characters.'
              : answers[i].length > 200
                ? 'Use 200 characters or fewer.'
                : normAnswers.indexOf(normAnswers[i]) !== i
                  ? 'All three answers must be different.'
                  : undefined,
    );
    setErrors(errs);
    const pwError = currentPassword ? undefined : 'Enter your current password.';
    setPasswordError(pwError);
    if (errs.some(Boolean) || pwError) return;
    setBusy(true);
    setFormError(undefined);
    try {
      await api.saveSecurityQuestions({ currentPassword, questions: picks.map((id, i) => ({ questionId: id, answer: answers[i] })) });
      toast({ tone: 'success', title: 'Security questions saved', description: 'You can now recover your account with these answers.' });
      setEditing(false);
      setAnswers(['', '', '']);
      setCurrentPassword('');
      load();
    } catch (err) {
      if (err instanceof ApiError && err.code === 'INVALID_PASSWORD') setPasswordError('Your current password is incorrect.');
      else setFormError(errorMessage(err));
    } finally {
      setBusy(false);
    }
  };

  return (
    <Card>
      <CardHeader
        icon={ShieldQuestion}
        title="Security questions"
        description="Used to recover your account if you forget your password. Answers are hashed on the server and are not case-sensitive."
        actions={state.status === 'ready' && state.configured.length === 3 ? <Badge tone="success" icon={CircleCheck}>Configured</Badge> : state.status === 'ready' ? <Badge tone="warning">Not set up</Badge> : undefined}
      />
      <CardBody>
        {state.status === 'loading' ? (
          <LoadingState label="Loading security questions" className="py-4" />
        ) : state.status === 'error' ? (
          <ErrorState compact message={state.error} onRetry={load} />
        ) : editing ? (
          <form onSubmit={save} noValidate className="grid gap-4">
            <FormError message={formError} />
            <Field label="Current password" required error={passwordError} hint="Required to replace your security questions.">
              <PasswordInput autoComplete="current-password" value={currentPassword} onChange={(e) => setCurrentPassword(e.target.value)} />
            </Field>
            {[0, 1, 2].map((i) => (
              <div key={i} className="grid gap-3 rounded-lg border border-line p-3.5 sm:grid-cols-2">
                <Field label={`Question ${i + 1}`} required error={errors[i] && !errors[i]!.startsWith('Enter') ? errors[i] : undefined}>
                  <Select
                    value={picks[i]}
                    placeholder="Choose a question"
                    onChange={(e) => setPicks(picks.map((p, j) => (j === i ? e.target.value : p)))}
                    options={SECURITY_QUESTIONS.map((q) => ({ value: q.id, label: q.text }))}
                  />
                </Field>
                <Field label={`Answer ${i + 1}`} required error={errors[i]?.startsWith('Enter') ? errors[i] : undefined}>
                  <Input type="password" autoComplete="off" value={answers[i]} onChange={(e) => setAnswers(answers.map((a, j) => (j === i ? e.target.value : a)))} />
                </Field>
              </div>
            ))}
            <div className="flex justify-end gap-2">
              <Button
                onClick={() => {
                  setEditing(false);
                  setCurrentPassword('');
                  setPasswordError(undefined);
                }}
                disabled={busy}
              >
                Cancel
              </Button>
              <Button type="submit" variant="primary" loading={busy}>
                Save questions
              </Button>
            </div>
          </form>
        ) : (
          <div className="grid gap-4">
            {state.configured.length ? (
              <ol className="ml-4 list-decimal space-y-1 text-sm text-ink-2">
                {state.configured.map((q) => (
                  <li key={q.id}>{q.text}</li>
                ))}
              </ol>
            ) : (
              <Notice tone="warning">Without security questions you can't recover your account if you forget your password.</Notice>
            )}
            <div>
              <Button
                icon={ShieldQuestion}
                onClick={() => {
                  setPicks(state.configured.length === 3 ? state.configured.map((q) => q.id) : ['', '', '']);
                  setAnswers(['', '', '']);
                  setErrors([]);
                  setCurrentPassword('');
                  setPasswordError(undefined);
                  setEditing(true);
                }}
              >
                {state.configured.length ? 'Replace questions' : 'Set up questions'}
              </Button>
            </div>
          </div>
        )}
      </CardBody>
    </Card>
  );
}

function PrivacyCard() {
  const ws = useWorkspace();
  return (
    <Card>
      <CardHeader icon={Database} title="Where your data lives" />
      <CardBody className="grid gap-2 text-sm text-ink-2">
        {ws.mode === 'demo' ? (
          <>
            <p>Demo goals, commitments, budget entries, scenarios and preferences are stored in this browser's local storage only.</p>
            <p>Nothing from the Demo Workspace is sent to the Life Simulator server.</p>
          </>
        ) : (
          <>
            <p>
              Your goals, commitments, budget entries, scenarios, profile and preferences are stored by the Life Simulator server.
            </p>
            <p>This browser only remembers that you chose a personal session. It never stores copies of your account data.</p>
            <p>Agent conversations and their decision inputs are stored on your account (you can delete them in the Agent). The quick parser history is kept in memory only and disappears when you close the tab.</p>
          </>
        )}
      </CardBody>
    </Card>
  );
}

/* ---------------- Data & account ---------------- */

function DataTab() {
  const ws = useWorkspace();
  const { signOut } = useSession();
  const toast = useToast();
  const [confirmReset, setConfirmReset] = useState(false);
  const [confirmDeleteDemo, setConfirmDeleteDemo] = useState(false);
  const [deleteOpen, setDeleteOpen] = useState(false);
  const [legacy, setLegacy] = useState(() => {
    try {
      return localStorage.getItem('life-simulator-personal-data') !== null || localStorage.getItem('life-simulator-personal-account') !== null;
    } catch {
      return false;
    }
  });
  const [confirmLegacy, setConfirmLegacy] = useState(false);

  return (
    <div className="grid gap-6">
      <PrivacyCard />
      {legacy && (
        <Card>
          <CardHeader icon={Database} title="Older data in this browser" description="An earlier version of Life Simulator kept a copy of personal-account data in this browser." />
          <CardBody className="grid gap-3">
            <p className="text-sm text-ink-2">This version no longer reads or uses it. Removing it doesn't affect your account on the server.</p>
            <div>
              <Button icon={Trash2} onClick={() => setConfirmLegacy(true)}>
                Remove old local copy
              </Button>
            </div>
          </CardBody>
        </Card>
      )}
      {ws.mode === 'demo' ? (
        <Card>
          <CardHeader icon={FlaskConical} title="Demo Workspace data" />
          <CardBody className="grid gap-5">
            <Row title="Reset demo data" description="Restore the original sample goals, commitments, budget and scenarios.">
              <Button icon={RotateCcw} onClick={() => setConfirmReset(true)}>
                Reset demo
              </Button>
            </Row>
            <Divider />
            <Row title="Delete demo workspace" description="Remove all demo data from this browser and leave the demo.">
              <Button variant="danger-ghost" icon={Trash2} onClick={() => setConfirmDeleteDemo(true)}>
                Delete demo data
              </Button>
            </Row>
          </CardBody>
        </Card>
      ) : (
        <Card className="border-danger/30">
          <CardHeader icon={TriangleAlert} title="Delete account" description="Permanently remove your account and all of its data." />
          <CardBody className="grid gap-4">
            <p className="text-sm text-ink-2">Deleting your account would remove your profile, goals, commitments, budget entries, scenarios and security questions. It can't be undone.</p>
            <div>
              <Button variant="danger-ghost" icon={Trash2} onClick={() => setDeleteOpen(true)}>
                Delete account…
              </Button>
            </div>
          </CardBody>
        </Card>
      )}

      <ConfirmDialog
        open={confirmReset}
        onClose={() => setConfirmReset(false)}
        title="Reset demo data?"
        description="All demo goals, commitments, budget entries and scenarios return to the original sample plan."
        confirmLabel="Reset demo data"
        onConfirm={() => {
          ws.resetDemo();
          toast({ tone: 'success', title: 'Demo data reset' });
        }}
      />
      <ConfirmDialog
        open={confirmDeleteDemo}
        onClose={() => setConfirmDeleteDemo(false)}
        title="Delete all demo data?"
        description="Everything in the Demo Workspace is removed from this browser and you leave the demo. No real account is affected."
        confirmLabel="Delete demo data"
        confirmText="DELETE"
        onConfirm={async () => {
          localStorage.removeItem(DEMO_STORAGE_KEY);
          clearDemoAssistantMemory();
          await signOut({ tone: 'success', text: 'Demo data deleted from this browser.' });
        }}
      />
      <ConfirmDialog
        open={confirmLegacy}
        onClose={() => setConfirmLegacy(false)}
        title="Remove the old local copy?"
        description="Only the outdated browser copy is removed. Your account data on the server stays as it is."
        confirmLabel="Remove"
        onConfirm={() => {
          localStorage.removeItem('life-simulator-personal-data');
          localStorage.removeItem('life-simulator-personal-account');
          setLegacy(false);
          toast({ tone: 'success', title: 'Old local copy removed' });
        }}
      />
      <DeleteAccountDialog open={deleteOpen} onClose={() => setDeleteOpen(false)} email={ws.profile.email} />
    </div>
  );
}

function DeleteAccountDialog({ open, onClose, email }: { open: boolean; onClose: () => void; email: string }) {
  const { signOut } = useSession();
  const [step, setStep] = useState(1);
  const [understood, setUnderstood] = useState(false);
  const [typedEmail, setTypedEmail] = useState('');
  const [typed, setTyped] = useState('');
  const [password, setPassword] = useState('');
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string>();
  useEffect(() => {
    if (open) {
      setStep(1);
      setUnderstood(false);
      setTypedEmail('');
      setTyped('');
      setPassword('');
      setError(undefined);
    }
  }, [open]);
  const canStep2 = typedEmail.trim().toLowerCase() === email.toLowerCase() && typed === 'DELETE';
  const finalize = async () => {
    if (!password) {
      setError('Enter your current password to authorize deletion.');
      return;
    }
    setBusy(true);
    setError(undefined);
    try {
      const res = await api.deleteAccount({ currentPassword: password, confirmation: typed });
      onClose();
      await signOut({ tone: 'success', text: res.message || 'Your account has been permanently deleted.' });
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
      title={`Delete account · step ${step} of 3`}
      icon={TriangleAlert}
      tone="danger"
      size="sm"
      footer={
        <>
          <Button onClick={step === 1 ? onClose : () => setStep(step - 1)} disabled={busy}>
            {step === 1 ? 'Cancel' : 'Back'}
          </Button>
          {step === 1 && (
            <Button variant="danger" disabled={!understood} onClick={() => setStep(2)}>
              Continue
            </Button>
          )}
          {step === 2 && (
            <Button variant="danger" disabled={!canStep2} onClick={() => setStep(3)}>
              Continue
            </Button>
          )}
          {step === 3 && (
            <Button variant="danger" loading={busy} disabled={!password} onClick={finalize}>
              Permanently delete my account
            </Button>
          )}
        </>
      }
    >
      <div className="grid gap-4">
        <FormError message={error} />
        {step === 1 ? (
          <div className="grid gap-4 text-sm text-ink-2">
            <p>If you delete your account:</p>
            <ul className="ml-4 list-disc space-y-1">
              <li>Your profile, preferences and security questions are permanently erased.</li>
              <li>All goals, milestones, dependencies, commitments, income, expenses and scenarios are erased.</li>
              <li>Your active session is invalidated immediately.</li>
              <li>This action cannot be undone.</li>
            </ul>
            <Checkbox checked={understood} onChange={setUnderstood} label="I understand that this permanently deletes my account and all data." />
          </div>
        ) : step === 2 ? (
          <div className="grid gap-4">
            <Field label="Type your account email">
              <Input value={typedEmail} onChange={(e) => setTypedEmail(e.target.value)} autoComplete="off" placeholder={email} />
            </Field>
            <Field label="Type DELETE to confirm">
              <Input value={typed} onChange={(e) => setTyped(e.target.value)} autoComplete="off" spellCheck={false} />
            </Field>
          </div>
        ) : (
          <div className="grid gap-4">
            <p className="text-sm text-ink-2">
              Final step: enter your current password to permanently delete <span className="font-medium text-ink">{email}</span>.
            </p>
            <Field label="Current password" required>
              <PasswordInput value={password} onChange={(e) => setPassword(e.target.value)} autoComplete="current-password" />
            </Field>
          </div>
        )}
      </div>
    </Dialog>
  );
}
