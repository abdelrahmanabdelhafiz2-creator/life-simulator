import { useState } from 'react';
import { ArrowLeft, ArrowRight, CircleCheck, Circle, FlaskConical, KeyRound, LogIn, MailCheck, ShieldQuestion, UserPlus } from 'lucide-react';
import { Button, Divider, Eyebrow, Heading, TextLink, cn } from '@/components/ui/core';
import { Checkbox, Field, FormError, Input, PasswordInput, Select } from '@/components/ui/form';
import { Notice } from '@/components/ui/feedback';
import { Dialog } from '@/components/ui/overlay';
import { api, ApiError, errorMessage } from '@/lib/api';
import type { SecurityQuestion } from '@/lib/types';
import { SECURITY_QUESTIONS } from '@/lib/types';
import { hrefFor, useRouter } from '@/router';
import { useSession } from '@/state/session';
import { AuthLayout } from './AuthLayout';

const EMAIL_RE = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;
export const PASSWORD_MIN = 12;

export function passwordChecks(pw: string) {
  return [
    { label: `At least ${PASSWORD_MIN} characters (required)`, ok: pw.length >= PASSWORD_MIN, required: true },
    { label: 'Contains a letter and a number (recommended)', ok: /[a-z]/i.test(pw) && /\d/.test(pw), required: false },
    { label: 'Contains a symbol or mixed case (recommended)', ok: /[^a-z0-9]/i.test(pw) || (/[a-z]/.test(pw) && /[A-Z]/.test(pw)), required: false },
  ];
}

export function PasswordRequirements({ password }: { password: string }) {
  return (
    <ul className="grid gap-1" aria-label="Password requirements">
      {passwordChecks(password).map((c) => (
        <li key={c.label} className={cn('flex items-center gap-1.5 text-xs', c.ok ? 'text-success' : 'text-ink-3')}>
          {c.ok ? <CircleCheck className="size-3.5" aria-hidden /> : <Circle className="size-3.5" aria-hidden />}
          {c.label}
          <span className="sr-only">{c.ok ? '(met)' : '(not met)'}</span>
        </li>
      ))}
    </ul>
  );
}

function AuthHeader({ eyebrow, title, description }: { eyebrow: string; title: string; description?: string }) {
  return (
    <div className="mb-7">
      <Eyebrow className="mb-2">{eyebrow}</Eyebrow>
      <Heading level={1} className="text-2xl!">
        {title}
      </Heading>
      {description && <p className="mt-2 text-sm text-ink-3">{description}</p>}
    </div>
  );
}

function SessionNotice() {
  const { session } = useSession();
  if (session.status !== 'signed-out' || !session.notice) return null;
  return (
    <Notice tone={session.notice.tone} className="mb-6">
      {session.notice.text}
    </Notice>
  );
}

function ServerHint() {
  return null;
}

/* ---------------- Welcome ---------------- */

export function WelcomePage() {
  const { enterDemo } = useSession();
  const { navigate } = useRouter();
  return (
    <AuthLayout>
      <SessionNotice />
      <AuthHeader eyebrow="Life Simulator" title="Welcome to your possibilities." description="Connect your goals, time and money in one plan. Spot conflicts early and compare decisions before you make them." />
      <div className="grid gap-2.5">
        <Button variant="primary" size="lg" icon={LogIn} onClick={() => navigate('/signin')}>
          Sign in
        </Button>
        <Button size="lg" icon={UserPlus} onClick={() => navigate('/signup')}>
          Create account
        </Button>
      </div>
      <div className="my-6 flex items-center gap-3 text-2xs text-ink-3">
        <Divider className="flex-1" />
        or explore first
        <Divider className="flex-1" />
      </div>
      <Button
        size="lg"
        variant="ghost"
        block
        icon={FlaskConical}
        className="border border-dashed border-line-strong"
        onClick={() => {
          enterDemo();
          navigate('/overview', { replace: true });
        }}
      >
        Enter Demo Workspace
      </Button>
      <p className="mt-2.5 text-center text-xs text-ink-3">No registration. Sample data stays in this browser and is never linked to an account.</p>
      <ServerHint />
    </AuthLayout>
  );
}

/* ---------------- Sign in ---------------- */

export function SignInPage() {
  const { signIn, setNotice } = useSession();
  const { navigate } = useRouter();
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [errors, setErrors] = useState<{ email?: string; password?: string }>({});
  const [formError, setFormError] = useState<string>();
  const [busy, setBusy] = useState(false);

  const submit = async (e: React.FormEvent) => {
    e.preventDefault();
    const errs: typeof errors = {};
    if (!EMAIL_RE.test(email.trim())) errs.email = 'Enter a valid email address.';
    if (!password) errs.password = 'Enter your password.';
    setErrors(errs);
    if (Object.keys(errs).length) return;
    setBusy(true);
    setFormError(undefined);
    try {
      await signIn(email, password);
      navigate('/overview', { replace: true });
    } catch (err) {
      setNotice(undefined);
      setFormError(err instanceof ApiError && err.status === 401 ? 'That email and password combination is not correct.' : errorMessage(err, 'Unable to sign in.'));
    } finally {
      setBusy(false);
    }
  };

  return (
    <AuthLayout>
      <SessionNotice />
      <AuthHeader eyebrow="Personal account" title="Sign in to Life Simulator" />
      <form onSubmit={submit} noValidate className="grid gap-4">
        <FormError message={formError} />
        <Field label="Email address" required error={errors.email}>
          <Input type="email" autoComplete="email" value={email} onChange={(e) => setEmail(e.target.value)} className="h-10" />
        </Field>
        <Field label="Password" required error={errors.password} labelAction={<TextLink href={hrefFor('/forgot')} className="text-xs">Forgot password?</TextLink>}>
          <PasswordInput autoComplete="current-password" value={password} onChange={(e) => setPassword(e.target.value)} />
        </Field>
        <p className="text-2xs text-ink-3">For your security, sessions end after 30 minutes of inactivity.</p>
        <Button type="submit" variant="primary" size="lg" loading={busy} block>
          Sign in
        </Button>
      </form>
      <p className="mt-6 text-center text-sm text-ink-3">
        New to Life Simulator? <TextLink href={hrefFor('/signup')}>Create an account</TextLink>
      </p>
      <div className="mt-3 text-center">
        <Button variant="link" icon={ArrowLeft} onClick={() => navigate('/welcome')}>
          Back to welcome
        </Button>
      </div>
      <ServerHint />
    </AuthLayout>
  );
}

/* ---------------- Create account ---------------- */

export function PrivacyDialog({ open, onClose }: { open: boolean; onClose: () => void }) {
  return (
    <Dialog open={open} onClose={onClose} title="Terms & privacy summary" footer={<Button variant="primary" onClick={onClose}>Close</Button>}>
      <div className="grid gap-3 text-sm text-ink-2">
        <p>Life Simulator is a personal planning tool. By creating an account you agree that:</p>
        <ul className="ml-4 list-disc space-y-1.5">
          <li>Your goals, schedule, budget entries and scenarios are stored on the Life Simulator server so you can access them after signing in.</li>
          <li>Passwords are hashed with BCrypt and never stored in plain text. Security-question answers are hashed too.</li>
          <li>Sessions use an HttpOnly cookie and expire after 30 minutes of inactivity. State-changing requests are CSRF-protected.</li>
          <li>Security events (registration, sign-in, sign-out, password changes) are recorded in an audit log.</li>
          <li>Life Simulator offers planning insights, not financial, legal or medical advice.</li>
          <li>You can permanently delete your account and everything stored for it at any time in Settings &gt; Data &amp; account.</li>
        </ul>
      </div>
    </Dialog>
  );
}

const EMPTY_SQ = { questionId: '', answer: '' };

export function SignUpPage() {
  const { register } = useSession();
  const { navigate } = useRouter();
  const [v, setV] = useState({ name: '', email: '', password: '', confirm: '' });
  const [sq, setSq] = useState([{ ...EMPTY_SQ }, { ...EMPTY_SQ }, { ...EMPTY_SQ }]);
  const [terms, setTerms] = useState(false);
  const [errors, setErrors] = useState<Record<string, string | undefined>>({});
  const [formError, setFormError] = useState<string>();
  const [busy, setBusy] = useState(false);
  const [showTerms, setShowTerms] = useState(false);
  const set = (k: keyof typeof v) => (e: React.ChangeEvent<HTMLInputElement>) => setV({ ...v, [k]: e.target.value });

  const setSqField = (i: number, field: 'questionId' | 'answer', value: string) =>
    setSq((prev) => prev.map((row, j) => (j === i ? { ...row, [field]: value } : row)));

  const usedIds = sq.map((r) => r.questionId).filter(Boolean);

  const submit = async (e: React.FormEvent) => {
    e.preventDefault();
    const errs: Record<string, string> = {};
    if (!v.name.trim()) errs.name = 'Enter your name.';
    else if (v.name.trim().length > 200) errs.name = 'Use 200 characters or fewer.';
    if (!EMAIL_RE.test(v.email.trim())) errs.email = 'Enter a valid email address.';
    if (v.password.length < PASSWORD_MIN) errs.password = `Use at least ${PASSWORD_MIN} characters.`;
    else if (v.password.length > 200) errs.password = 'Use 200 characters or fewer.';
    if (!v.confirm) errs.confirm = 'Confirm your password.';
    else if (v.confirm !== v.password) errs.confirm = 'Passwords do not match.';
    if (!terms) errs.terms = 'Please accept the terms and privacy summary to continue.';

    // Security question validation
    const selectedIds = sq.map((r) => r.questionId);
    const uniqueIds = new Set(selectedIds.filter(Boolean));
    sq.forEach((row, i) => {
      if (!row.questionId) errs[`sq${i}q`] = 'Select a security question.';
      if (!row.answer.trim()) errs[`sq${i}a`] = 'Enter an answer.';
      else if (row.answer.trim().length < 3) errs[`sq${i}a`] = 'Answer must be at least 3 characters.';
      else if (row.answer.length > 200) errs[`sq${i}a`] = 'Use 200 characters or fewer.';
    });
    // The server compares answers trimmed and lower-cased and refuses two equal ones; say so before submitting.
    const normalizedAnswers = sq.map((r) => r.answer.trim().toLowerCase());
    sq.forEach((row, i) => {
      const norm = normalizedAnswers[i];
      if (!errs[`sq${i}a`] && norm.length >= 3 && normalizedAnswers.indexOf(norm) !== i) errs[`sq${i}a`] = 'All three answers must be different.';
    });
    if (uniqueIds.size < sq.filter((r) => r.questionId).length) {
      sq.forEach((row, i) => {
        if (row.questionId && selectedIds.indexOf(row.questionId) !== i) errs[`sq${i}q`] = 'Choose a different question (no duplicates).';
      });
    }

    setErrors(errs);
    if (Object.keys(errs).length) return;
    setBusy(true);
    setFormError(undefined);
    try {
      const securityQuestions = sq.map((r) => ({ questionId: r.questionId, answer: r.answer.trim() }));
      await register(v.name, v.email, v.password, securityQuestions);
      navigate('/onboarding', { replace: true });
    } catch (err) {
      if (err instanceof ApiError && err.code === 'EMAIL_ALREADY_REGISTERED') setFormError('We could not create an account with this email. If you already have one, sign in instead.');
      else if (err instanceof ApiError && Object.keys(err.fieldErrors).length) {
        setErrors({ name: err.fieldErrors.fullName, email: err.fieldErrors.email, password: err.fieldErrors.password });
        setFormError(err.message);
      } else setFormError(errorMessage(err, 'Unable to create the account.'));
    } finally {
      setBusy(false);
    }
  };

  return (
    <AuthLayout>
      <AuthHeader eyebrow="Create your account" title="Start your Life Simulator plan" description="Your data is saved to your account so it's there every time you sign in." />
      <form onSubmit={submit} noValidate className="grid gap-4">
        <FormError message={formError} />
        <Field label="Full name" required error={errors.name}>
          <Input autoComplete="name" value={v.name} onChange={set('name')} className="h-10" />
        </Field>
        <Field label="Email address" required error={errors.email}>
          <Input type="email" autoComplete="email" value={v.email} onChange={set('email')} className="h-10" />
        </Field>
        <Field label="Password" required error={errors.password}>
          <PasswordInput autoComplete="new-password" value={v.password} onChange={set('password')} />
        </Field>
        <PasswordRequirements password={v.password} />
        <Field label="Confirm password" required error={errors.confirm}>
          <PasswordInput autoComplete="new-password" value={v.confirm} onChange={set('confirm')} />
        </Field>

        <div className="grid gap-1">
          <p className="text-xs font-medium text-ink-2">
            Security questions <span className="ml-0.5 text-danger" aria-hidden>*</span>
          </p>
          <p className="text-xs text-ink-3">Choose three unique questions and answers. Used to recover your account if you forget your password.</p>
        </div>
        {sq.map((row, i) => (
          <div key={i} className="grid gap-3 rounded-lg border border-line p-3">
            <Field label={`Question ${i + 1}`} required error={errors[`sq${i}q`]}>
              <Select
                value={row.questionId}
                onChange={(e) => setSqField(i, 'questionId', e.target.value)}
                placeholder="Select a question…"
                options={SECURITY_QUESTIONS.filter((q) => q.id === row.questionId || !usedIds.includes(q.id)).map((q) => ({ value: q.id, label: q.text }))}
              />
            </Field>
            <Field label="Your answer" required error={errors[`sq${i}a`]}>
              <Input
                type="text"
                autoComplete="off"
                value={row.answer}
                onChange={(e) => setSqField(i, 'answer', e.target.value)}
                className="h-10"
                maxLength={200}
                placeholder="Answer (not case-sensitive)"
              />
            </Field>
          </div>
        ))}

        <div>
          <Checkbox
            checked={terms}
            onChange={setTerms}
            invalid={Boolean(errors.terms)}
            label={
              <>
                I agree to the{' '}
                <button type="button" className="font-medium text-primary-ink underline-offset-4 hover:underline" onClick={(e) => { e.preventDefault(); setShowTerms(true); }}>
                  terms and privacy summary
                </button>
              </>
            }
          />
          {errors.terms && <p className="mt-1.5 text-xs text-danger" role="alert">{errors.terms}</p>}
        </div>
        <Button type="submit" variant="primary" size="lg" loading={busy} block>
          Create account
        </Button>
      </form>
      <p className="mt-6 text-center text-sm text-ink-3">
        Already have an account? <TextLink href={hrefFor('/signin')}>Sign in</TextLink>
      </p>
      <div className="mt-3 text-center">
        <Button variant="link" icon={ArrowLeft} onClick={() => navigate('/welcome')}>
          Back to welcome
        </Button>
      </div>
      <PrivacyDialog open={showTerms} onClose={() => setShowTerms(false)} />
    </AuthLayout>
  );
}

/* ---------------- Password recovery (security questions) ---------------- */

// The backend issues the reset token only after the security answers are verified;
// it is kept in memory and never persisted.
let recoveryToken: string | null = null;

export function ForgotPasswordPage() {
  const { navigate } = useRouter();
  const [step, setStep] = useState<'email' | 'questions' | 'unavailable'>('email');
  const [email, setEmail] = useState('');
  const [emailError, setEmailError] = useState<string>();
  const [session, setSession] = useState<string>('');
  const [questions, setQuestions] = useState<SecurityQuestion[]>([]);
  const [answers, setAnswers] = useState<string[]>(['', '', '']);
  const [answerErrors, setAnswerErrors] = useState<(string | undefined)[]>([]);
  const [formError, setFormError] = useState<string>();
  const [busy, setBusy] = useState(false);

  const start = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!EMAIL_RE.test(email.trim())) return setEmailError('Enter a valid email address.');
    setEmailError(undefined);
    setBusy(true);
    setFormError(undefined);
    try {
      const res = await api.recoveryStart(email.trim());
      if (res.recoverySession && res.questions?.length === 3) {
        setSession(res.recoverySession);
        setQuestions(res.questions);
        setAnswers(['', '', '']);
        setStep('questions');
      } else setStep('unavailable');
    } catch (err) {
      setFormError(errorMessage(err, 'Unable to start recovery.'));
    } finally {
      setBusy(false);
    }
  };

  const verify = async (e: React.FormEvent) => {
    e.preventDefault();
    const errs = answers.map((a) => (a.trim() ? undefined : 'Enter an answer.'));
    setAnswerErrors(errs);
    if (errs.some(Boolean)) return;
    setBusy(true);
    setFormError(undefined);
    try {
      const res = await api.recoveryVerify(session, questions.map((q, i) => ({ questionId: q.id, answer: answers[i] })));
      recoveryToken = res.resetToken;
      navigate('/reset');
    } catch (err) {
      if (err instanceof ApiError && err.code === 'INVALID_RECOVERY_SESSION') {
        setStep('email');
        setFormError('Your recovery session expired. Please start again.');
      } else if (err instanceof ApiError && (err.code === 'RECOVERY_LOCKED' || err.code === 'RATE_LIMITED')) {
        setStep('email');
        setFormError(err.message);
      } else if (err instanceof ApiError && err.code === 'INVALID_ANSWER') {
        setStep('email');
        setFormError('One or more answers did not match. Please try again.');
      } else {
        setFormError(errorMessage(err, 'Unable to verify your answers.'));
      }
    } finally {
      setBusy(false);
    }
  };

  return (
    <AuthLayout>
      <AuthHeader
        eyebrow="Account recovery"
        title={step === 'questions' ? 'Answer your security questions' : 'Forgot your password?'}
        description={
          step === 'questions'
            ? 'Answer all three questions you set up in Settings. Answers are checked by the server and never stored in this browser.'
            : 'Recovery uses the three security questions configured on your account.'
        }
      />
      {step === 'email' && (
        <form onSubmit={start} noValidate className="grid gap-4">
          <FormError message={formError} />
          <Field label="Account email" required error={emailError}>
            <Input type="email" autoComplete="email" value={email} onChange={(e) => setEmail(e.target.value)} className="h-10" />
          </Field>
          <Button type="submit" variant="primary" size="lg" loading={busy} block icon={ShieldQuestion}>
            Continue
          </Button>
        </form>
      )}
      {step === 'unavailable' && (
        <div className="grid gap-4">
          <Notice tone="info" icon={MailCheck} title="Request received">
            If an account with security questions exists for this email, its questions are shown here. Otherwise this request can't continue. Recovery by email link is not offered.
          </Notice>
          <Button onClick={() => setStep('email')} icon={ArrowLeft}>
            Try a different email
          </Button>
        </div>
      )}
      {step === 'questions' && (
        <form onSubmit={verify} noValidate className="grid gap-4">
          <FormError message={formError} />
          {questions.map((q, i) => (
            <Field key={q.id} label={q.text} required error={answerErrors[i]}>
              <Input
                type="password"
                autoComplete="off"
                value={answers[i]}
                onChange={(e) => setAnswers(answers.map((a, j) => (j === i ? e.target.value : a)))}
                className="h-10"
              />
            </Field>
          ))}
          <Button type="submit" variant="primary" size="lg" loading={busy} block iconRight={ArrowRight}>
            Verify answers
          </Button>
          <Button variant="ghost" onClick={() => setStep('email')}>
            Start over
          </Button>
        </form>
      )}
      <div className="mt-6 text-center">
        <Button variant="link" icon={ArrowLeft} onClick={() => navigate('/signin')}>
          Back to sign in
        </Button>
      </div>
    </AuthLayout>
  );
}

export function ResetPasswordPage() {
  const { navigate } = useRouter();
  const { setNotice } = useSession();
  const [token] = useState(() => recoveryToken);
  const [state, setState] = useState<'form' | 'invalid' | 'done'>(token ? 'form' : 'invalid');
  const [pw, setPw] = useState('');
  const [confirm, setConfirm] = useState('');
  const [errors, setErrors] = useState<{ pw?: string; confirm?: string }>({});
  const [formError, setFormError] = useState<string>();
  const [busy, setBusy] = useState(false);

  const submit = async (e: React.FormEvent) => {
    e.preventDefault();
    const errs: typeof errors = {};
    if (pw.length < PASSWORD_MIN) errs.pw = `Use at least ${PASSWORD_MIN} characters.`;
    else if (pw.length > 200) errs.pw = 'Use 200 characters or fewer.';
    if (confirm !== pw) errs.confirm = 'Passwords do not match.';
    setErrors(errs);
    if (Object.keys(errs).length || !token) return;
    setBusy(true);
    setFormError(undefined);
    try {
      await api.recoveryReset(token, pw);
      recoveryToken = null;
      setState('done');
    } catch (err) {
      if (err instanceof ApiError && (err.code === 'INVALID_TOKEN' || err.code === 'EXPIRED_TOKEN')) {
        recoveryToken = null;
        setState('invalid');
      } else setFormError(errorMessage(err, 'Unable to reset the password.'));
    } finally {
      setBusy(false);
    }
  };

  return (
    <AuthLayout>
      {state === 'invalid' && (
        <>
          <AuthHeader eyebrow="Reset password" title="This reset link is invalid or expired" description="Reset tokens are single-use and expire 30 minutes after your answers are verified." />
          <Button variant="primary" size="lg" block icon={KeyRound} onClick={() => navigate('/forgot')}>
            Start recovery again
          </Button>
        </>
      )}
      {state === 'done' && (
        <>
          <AuthHeader eyebrow="Reset password" title="Your password was reset" description="The server confirmed the change. Sign in with your new password." />
          <Button
            variant="primary"
            size="lg"
            block
            icon={LogIn}
            onClick={() => {
              setNotice({ tone: 'success', text: 'Password reset. Sign in with your new password.' });
              navigate('/signin');
            }}
          >
            Go to sign in
          </Button>
        </>
      )}
      {state === 'form' && (
        <>
          <AuthHeader eyebrow="Reset password" title="Choose a new password" description="Use at least 12 characters." />
          <form onSubmit={submit} noValidate className="grid gap-4">
            <FormError message={formError} />
            <Field label="New password" required error={errors.pw}>
              <PasswordInput autoComplete="new-password" value={pw} onChange={(e) => setPw(e.target.value)} />
            </Field>
            <PasswordRequirements password={pw} />
            <Field label="Confirm new password" required error={errors.confirm}>
              <PasswordInput autoComplete="new-password" value={confirm} onChange={(e) => setConfirm(e.target.value)} />
            </Field>
            <Button type="submit" variant="primary" size="lg" loading={busy} block>
              Reset password
            </Button>
          </form>
        </>
      )}
      <div className="mt-6 text-center">
        <Button variant="link" icon={ArrowLeft} onClick={() => navigate('/signin')}>
          Back to sign in
        </Button>
      </div>
    </AuthLayout>
  );
}
