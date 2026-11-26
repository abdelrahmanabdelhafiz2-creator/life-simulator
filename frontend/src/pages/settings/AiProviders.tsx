import { useCallback, useEffect, useState } from 'react';
import { CircleCheck, CircleX, KeyRound, ListChecks, PlugZap, RotateCcw, Save, ServerCog, Trash2, UserRound } from 'lucide-react';
import { Badge, Button, Card, CardBody, CardHeader } from '@/components/ui/core';
import { ErrorState, LoadingState, Notice, useToast } from '@/components/ui/feedback';
import { Field, FormError, Input, PasswordInput, Segmented, Select } from '@/components/ui/form';
import { ConfirmDialog } from '@/components/ui/overlay';
import { ApiError, errorMessage } from '@/lib/api';
import { demoAgentApi, DEMO_SYSTEM_DEFAULT_URL } from '@/lib/demoAgent';
import { useWorkspace } from '@/state/workspace';
import {
  agentApi,
  describeProvider,
  isModelRouterId,
  needsKeyForThisAddress,
  PROVIDER_TYPES,
  personalProviderBody,
  providerBanner,
  providerLabel,
  providerSpec,
  sourceName,
  systemProviderBody,
  type AiStatus,
  type PersonalProvider,
  type ProviderDraft,
  type ProviderTest,
  type SystemProvider,
} from '@/lib/agent';

const STATE_TONE: Record<string, 'success' | 'danger' | 'warning' | 'neutral'> = { READY: 'success', UNAVAILABLE: 'danger', UNKNOWN: 'neutral', NOT_CONFIGURED: 'warning' };
const STATE_LABEL: Record<string, string> = { READY: 'Working', UNAVAILABLE: 'Not answering', UNKNOWN: 'Not tried yet', NOT_CONFIGURED: 'Not configured' };

/**
 * The AI provider settings. A switch at the top chooses who answers: System AI (the platform provider, edited only by
 * the platform administrator) or My Custom AI (a provider that belongs to this account). The switch takes effect at once
 * and changes nothing else. API keys are write-only: they are sent once and never shown again.
 */
export function AiProvidersTab() {
  const ws = useWorkspace();
  const client = ws.mode === 'demo' ? demoAgentApi : agentApi;
  const [state, setState] = useState<{ status: 'loading' | 'ready' | 'error'; error?: string; ai?: AiStatus; system?: SystemProvider; personal?: PersonalProvider }>({ status: 'loading' });

  const load = useCallback(async () => {
    try {
      const [ai, system, personal] = await Promise.all([client.aiStatus(), client.systemProvider(), client.personalProvider()]);
      setState({ status: 'ready', ai, system, personal });
    } catch (e) {
      setState({ status: 'error', error: errorMessage(e) });
    }
  }, [client]);

  useEffect(() => {
    void load();
  }, [load]);

  if (state.status === 'loading') return <LoadingState label="Loading AI provider settings" />;
  if (state.status === 'error' || !state.ai || !state.system || !state.personal) return <ErrorState message={state.error} onRetry={() => void load()} />;

  const banner = providerBanner(state.ai);
  return (
    <div className="grid gap-6">
      <Notice tone={banner.tone === 'neutral' ? 'neutral' : banner.tone} icon={PlugZap} title={banner.title}>
        {banner.detail}
      </Notice>
      {!state.ai.secretStorageAvailable && (
        <Notice tone="warning" title="API keys cannot be stored on this server" icon={KeyRound}>
          The server has no encryption key (LIFESIMULATOR_SECRET_KEY), so it refuses to save API keys instead of keeping them in clear text. Providers that need no key, such as LM Studio, still work.
        </Notice>
      )}
      <ProviderSwitchCard ai={state.ai} system={state.system} personal={state.personal} onChanged={load} />
      <PersonalCard personal={state.personal} onChanged={load} />
      <SystemCard system={state.system} onChanged={load} />
    </div>
  );
}

/* ---------------- shared editor ---------------- */

interface EditorInitial {
  providerType: string | null;
  baseUrl: string | null;
  model: string | null;
  timeoutSeconds: number | null;
  apiKeySet: boolean;
}

function StateBadge({ state }: { state: string }) {
  return (
    <Badge tone={STATE_TONE[state] ?? 'neutral'} dot>
      {STATE_LABEL[state] ?? state}
    </Badge>
  );
}

function ProviderEditor({
  kind,
  initial,
  secretStorage,
  disabled,
  saveLabel,
  onSave,
  onTest,
  onModels,
  extra,
  footer,
}: {
  kind: 'system' | 'personal';
  initial: EditorInitial;
  secretStorage: boolean;
  disabled?: boolean;
  saveLabel: string;
  onSave: (v: { providerType: string; baseUrl: string; model: string; apiKey: string; clearApiKey: boolean; timeoutSeconds: number }) => Promise<void>;
  onTest: (d: ProviderDraft) => Promise<ProviderTest>;
  onModels: (d: ProviderDraft) => Promise<ProviderTest>;
  extra?: React.ReactNode;
  footer?: React.ReactNode;
}) {
  // A personal provider that was never saved starts as an OpenRouter-style endpoint, so the person only fills in the
  // model and the key. Every field stays editable; nothing is saved until "Save".
  const [providerType, setProviderType] = useState(initial.providerType ?? (kind === 'personal' ? 'OPENROUTER' : ''));
  const [baseUrl, setBaseUrl] = useState(initial.baseUrl ?? (kind === 'personal' && !initial.providerType ? DEMO_SYSTEM_DEFAULT_URL : ''));
  const [model, setModel] = useState(initial.model ?? '');
  const [apiKey, setApiKey] = useState('');
  const [clearApiKey, setClearApiKey] = useState(false);
  const [timeout, setTimeoutSeconds] = useState(String(initial.timeoutSeconds ?? 60));
  const [busy, setBusy] = useState<'save' | 'test' | 'models' | null>(null);
  const [error, setError] = useState<string>();
  const [result, setResult] = useState<ProviderTest | null>(null);
  const [models, setModels] = useState<ProviderTest['models']>([]);
  const toast = useToast();

  const spec = providerSpec(providerType);
  const timeoutNumber = Number(timeout);
  const timeoutOk = Number.isInteger(timeoutNumber) && timeoutNumber >= 1 && timeoutNumber <= 300;
  const draft = (): ProviderDraft => ({ providerType: providerType || undefined, baseUrl, model, apiKey, timeoutSeconds: timeoutOk ? timeoutNumber : undefined });
  // The server reuses a saved key only for the type and address it was saved for. A changed address needs its own key.
  const keyNeeded = needsKeyForThisAddress({ type: providerType, baseUrl, apiKey, savedType: initial.providerType, savedBaseUrl: initial.baseUrl, savedKeySet: Boolean(initial.apiKeySet) && !clearApiKey });
  // The platform provider must use one fixed model; an OpenRouter router id picks models on its own.
  const routerBlocked = kind === 'system' && providerType === 'OPENROUTER' && isModelRouterId(model);

  const run = async (what: 'save' | 'test' | 'models', action: () => Promise<void>) => {
    setBusy(what);
    setError(undefined);
    try {
      await action();
    } catch (e) {
      setError(errorMessage(e));
    } finally {
      setBusy(null);
    }
  };

  return (
    <div className="grid gap-4">
      {extra}
      <FormError message={error} />
      <div className="grid gap-4 sm:grid-cols-2">
        <Field label="Provider type" required hint={spec?.hint}>
          <Select
            value={providerType}
            onChange={(e) => setProviderType(e.target.value)}
            disabled={disabled}
            placeholder="Choose a provider"
            options={PROVIDER_TYPES.map((p) => ({ value: p.value, label: p.label }))}
          />
        </Field>
        <Field label="Base URL" optional={!spec?.needsUrl} hint={spec?.urlHint ?? 'Local servers may use http. External hosts must use https. Private network addresses are refused.'}>
          <Input value={baseUrl} onChange={(e) => setBaseUrl(e.target.value)} disabled={disabled} placeholder={spec?.defaultUrl ?? 'https://…'} inputMode="url" autoComplete="off" />
        </Field>
        <Field
          label="Model"
          required={Boolean(spec?.needsModel)}
          optional={!spec?.needsModel}
          hint={spec?.modelHint ?? 'Choose a provider type first. Then pick a model with “List models”, or type its name.'}
          error={routerBlocked ? `“${model.trim()}” chooses between models, so the platform provider does not accept it. Enter one fixed model id.` : undefined}
        >
          <Input value={model} onChange={(e) => setModel(e.target.value)} disabled={disabled} list="ai-model-options" autoComplete="off" placeholder="Model id, for example from List models" />
        </Field>
        <Field label="Timeout (seconds)" error={timeoutOk ? undefined : 'Enter a whole number from 1 to 300.'}>
          <Input type="number" min={1} max={300} step={1} value={timeout} onChange={(e) => setTimeoutSeconds(e.target.value)} disabled={disabled} />
        </Field>
        <Field
          label="API key"
          optional={!spec?.needsKey}
          required={Boolean(spec?.needsKey)}
          className="sm:col-span-2"
          hint={
            !secretStorage
              ? 'This server cannot store keys safely, so a key cannot be saved here.'
              : keyNeeded
                ? 'Enter the key for this address. A saved key is only used with the address it was saved for, so a new address needs its own key.'
                : initial.apiKeySet && !clearApiKey
                  ? 'A key is saved. It is never shown again. Leave this empty to keep it, or type a new one to replace it.'
                  : 'Sent to the server once and stored encrypted. It is never shown again.'
          }
        >
          <PasswordInput value={apiKey} onChange={(e) => setApiKey(e.target.value)} disabled={disabled || !secretStorage} autoComplete="new-password" placeholder={initial.apiKeySet && !clearApiKey ? '•••••••• (saved)' : ''} />
        </Field>
      </div>
      {keyNeeded && secretStorage && (
        <p className="text-xs text-warning" role="status">
          Enter the key for this address before you test the connection or list models. A saved key is never sent to a different address: saving a new type or address without a key removes the old key.
        </p>
      )}
      {initial.apiKeySet && (
        <label className="flex items-center gap-2 text-xs text-ink-2">
          <input type="checkbox" checked={clearApiKey} onChange={(e) => setClearApiKey(e.target.checked)} disabled={disabled} />
          Remove the saved key when I save
        </label>
      )}
      <datalist id="ai-model-options">
        {models.filter((m) => m.supportsGeneration).map((m) => (
          <option key={m.id} value={m.id}>
            {m.displayName}
          </option>
        ))}
      </datalist>

      {result && (
        <Notice tone={result.ok ? 'success' : 'danger'} icon={result.ok ? CircleCheck : CircleX} title={result.ok ? 'Connection works' : `Connection failed${result.providerType ? ` (${providerLabel(result.providerType)}${result.model ? ` · ${result.model}` : ''})` : ''}`}>
          {result.message}
          {result.ok && result.latencyMillis !== null ? ` (${result.latencyMillis} ms)` : ''}
          <span className="mt-1 block text-ink-3">This checks only this provider with the values above. Nothing is saved.</span>
        </Notice>
      )}
      {models.length > 0 && (
        <p className="text-xs text-ink-3">
          {models.filter((m) => m.supportsGeneration).length} model(s) can answer chats. Start typing in the model field to choose one.
          {models.some((m) => !m.supportsGeneration) ? ' Models that cannot generate text (such as embedding models) are left out.' : ''}
        </p>
      )}

      <div className="flex flex-wrap items-center justify-end gap-2 border-t border-line pt-4">
        {footer}
        <Button
          icon={ListChecks}
          loading={busy === 'models'}
          disabled={disabled || !providerType || busy !== null}
          onClick={() =>
            run('models', async () => {
              const r = await onModels(draft());
              setModels(r.models);
              setResult(r.ok ? null : { ...r, ok: false });
              if (r.ok && r.models.length === 0) setError('The provider answered but listed no models.');
            })
          }
        >
          List models
        </Button>
        <Button
          icon={PlugZap}
          loading={busy === 'test'}
          disabled={disabled || !providerType || busy !== null}
          onClick={() =>
            run('test', async () => {
              setResult(await onTest(draft()));
            })
          }
        >
          Test connection
        </Button>
        <Button
          variant="primary"
          icon={Save}
          loading={busy === 'save'}
          disabled={disabled || !providerType || !timeoutOk || routerBlocked || busy !== null}
          onClick={() =>
            run('save', async () => {
              await onSave({ providerType, baseUrl, model, apiKey, clearApiKey, timeoutSeconds: timeoutNumber });
              setApiKey('');
              setClearApiKey(false);
              toast({ tone: 'success', title: 'AI provider saved' });
            })
          }
        >
          {saveLabel}
        </Button>
      </div>
    </div>
  );
}

/* ---------------- which provider answers me ---------------- */

/**
 * The always-visible choice between System AI and My Custom AI. Choosing takes effect immediately and sends only the
 * choice, so the saved custom provider (its address, model and key) is neither re-checked nor changed.
 */
function ProviderSwitchCard({ ai, system, personal, onChanged }: { ai: AiStatus; system: SystemProvider; personal: PersonalProvider; onChanged: () => Promise<void> }) {
  const ws = useWorkspace();
  const client = ws.mode === 'demo' ? demoAgentApi : agentApi;
  const toast = useToast();
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string>();
  const mode: 'SYSTEM' | 'PERSONAL' = personal.providerMode === 'PERSONAL' ? 'PERSONAL' : 'SYSTEM';
  const fallback: 'NONE' | 'SYSTEM' = personal.fallbackPolicy === 'SYSTEM' ? 'SYSTEM' : 'NONE';
  const selected = ai.selected;

  const change = async (next: 'SYSTEM' | 'PERSONAL', fallbackPolicy?: 'NONE' | 'SYSTEM') => {
    if (busy) return;
    setBusy(true);
    setError(undefined);
    try {
      await client.switchProviderMode(next, fallbackPolicy);
      await onChanged();
      toast({ tone: 'success', title: fallbackPolicy ? 'Fallback choice saved' : next === 'PERSONAL' ? 'Now using My Custom AI' : 'Now using System AI' });
    } catch (e) {
      setError(
        e instanceof ApiError && e.code === 'PROVIDER_TYPE_REQUIRED'
          ? `${errorMessage(e)} Save your custom provider in “My AI provider” below first, then switch.`
          : errorMessage(e),
      );
    } finally {
      setBusy(false);
    }
  };

  return (
    <Card>
      <CardHeader icon={PlugZap} title="Which AI answers me?" description="Takes effect immediately. It changes only the choice: your saved custom provider stays as it is." actions={<StateBadge state={selected.state} />} />
      <CardBody className="grid gap-4">
        <FormError message={error} />
        <Segmented
          label="Which AI answers me"
          value={mode}
          onChange={(v) => v !== mode && void change(v)}
          options={[
            {
              value: 'SYSTEM',
              label: (
                <>
                  <ServerCog className="size-3.5" aria-hidden />
                  Use System AI
                </>
              ),
            },
            {
              value: 'PERSONAL',
              label: (
                <>
                  <UserRound className="size-3.5" aria-hidden />
                  Use My Custom AI
                </>
              ),
            },
          ]}
        />
        <p className="text-sm text-ink-2" role="status">
          {busy ? 'Switching…' : selected.providerType ? `Answering you now: ${describeProvider(selected)}.` : `${sourceName(selected.source)} is selected, but it is not set up.`}
          {!busy && selected.message ? <span className="block text-xs text-ink-3">{selected.message}</span> : null}
        </p>
        <dl className="grid gap-1.5 text-xs text-ink-2 sm:grid-cols-[9rem_minmax(0,1fr)]">
          <dt className="text-ink-3">System AI</dt>
          <dd>{system.configured ? `${providerLabel(system.providerType)}${system.model ? ` · ${system.model}` : ''}` : 'Not configured'}</dd>
          <dt className="text-ink-3">My Custom AI</dt>
          <dd>{personal.providerType ? `${providerLabel(personal.providerType)}${personal.model ? ` · ${personal.model}` : ''}${personal.configured ? '' : ' (not complete: see below)'}` : 'Nothing saved yet. Save one below to use it.'}</dd>
        </dl>
        <Field label="If My Custom AI fails" hint="Falling back is never silent: every answer says which provider produced it. “Stop and tell me” never sends your question anywhere else. Takes effect immediately.">
          <Segmented
            label="If My Custom AI fails"
            value={fallback}
            onChange={(v) => v !== fallback && void change(mode, v)}
            options={[
              { value: 'NONE', label: 'Stop and tell me' },
              { value: 'SYSTEM', label: 'Use the platform provider' },
            ]}
          />
        </Field>
      </CardBody>
    </Card>
  );
}

/* ---------------- my provider ---------------- */

function PersonalCard({ personal, onChanged }: { personal: PersonalProvider; onChanged: () => Promise<void> }) {
  const ws = useWorkspace();
  const client = ws.mode === 'demo' ? demoAgentApi : agentApi;
  const [removing, setRemoving] = useState(false);
  const toast = useToast();
  const mode: 'SYSTEM' | 'PERSONAL' = personal.providerMode === 'PERSONAL' ? 'PERSONAL' : 'SYSTEM';

  return (
    <Card>
      <CardHeader
        icon={UserRound}
        title="My AI provider"
        description="Your own provider, used only for your account when My Custom AI is chosen above. Your key and address are visible to you alone."
        actions={<StateBadge state={personal.state} />}
      />
      <CardBody>
        <ProviderEditor
          kind="personal"
          initial={{ providerType: personal.providerType, baseUrl: personal.baseUrl, model: personal.model, timeoutSeconds: personal.timeoutSeconds, apiKeySet: personal.apiKeySet }}
          secretStorage={personal.secretStorageAvailable}
          saveLabel="Save my provider"
          onTest={(d) => client.testPersonalProvider(d)}
          onModels={(d) => client.personalModels(d)}
          onSave={async (v) => {
            // Saving the form keeps whichever provider is chosen above: the current choice is sent back unchanged.
            await client.savePersonalProvider(personalProviderBody({ providerMode: mode, fallbackPolicy: personal.fallbackPolicy === 'SYSTEM' ? 'SYSTEM' : 'NONE', ...v }));
            await onChanged();
          }}
          extra={
            <div className="grid gap-1">
              <p className="text-xs text-ink-3">
                {mode === 'PERSONAL'
                  ? 'My Custom AI is chosen: saving here changes the provider that answers you.'
                  : 'System AI is chosen: what you save here is kept but not used until you choose “Use My Custom AI” above.'}
              </p>
              {personal.message && personal.configured && <p className="text-xs text-ink-3">{personal.message}</p>}
            </div>
          }
          footer={
            personal.providerType ? (
              <Button variant="danger-ghost" icon={Trash2} onClick={() => setRemoving(true)}>
                Remove my provider
              </Button>
            ) : null
          }
        />
      </CardBody>
      <ConfirmDialog
        open={removing}
        onClose={() => setRemoving(false)}
        tone="danger"
        title="Remove your AI provider?"
        description="The saved address and key are deleted. You will use System AI again."
        confirmLabel="Remove"
        onConfirm={async () => {
          await client.deletePersonalProvider();
          toast({ tone: 'success', title: 'Your AI provider was removed' });
          await onChanged();
        }}
      />
    </Card>
  );
}

/* ---------------- platform provider ---------------- */

function SystemCard({ system, onChanged }: { system: SystemProvider; onChanged: () => Promise<void> }) {
  const ws = useWorkspace();
  const client = ws.mode === 'demo' ? demoAgentApi : agentApi;
  const toast = useToast();
  const [resetting, setResetting] = useState(false);

  if (!system.canEdit) {
    return (
      <Card>
        <CardHeader icon={ServerCog} title="System AI (platform provider)" description="Set by the platform administrator. You can see which model answers, not how it is connected." actions={<StateBadge state={system.state} />} />
        <CardBody className="grid gap-2 text-sm text-ink-2">
          {system.configured ? (
            <p>
              {providerLabel(system.providerType)}
              {system.model ? ` · ${system.model}` : ''}
            </p>
          ) : (
            <p>No platform provider is configured. The deterministic engine still answers every calculation.</p>
          )}
          {system.message && <p className="text-xs text-ink-3">{system.message}</p>}
        </CardBody>
      </Card>
    );
  }

  return (
    <Card>
      <CardHeader
        icon={ServerCog}
        title="Platform AI provider (administrator)"
        description={`Used by every account that has not chosen its own. Currently set from: ${system.managedBy === 'ADMINISTRATOR' ? 'the administrator override' : 'the server environment'}.`}
        actions={<StateBadge state={system.state} />}
      />
      <CardBody>
        <ProviderEditor
          kind="system"
          initial={{ providerType: system.providerType, baseUrl: system.baseUrl, model: system.model, timeoutSeconds: system.timeoutSeconds, apiKeySet: Boolean(system.apiKeySet) }}
          secretStorage={system.secretStorageAvailable}
          saveLabel="Save platform provider"
          onTest={(d) => client.testSystemProvider(d)}
          onModels={(d) => client.systemModels(d)}
          onSave={async (v) => {
            await client.saveSystemProvider(systemProviderBody(v));
            await onChanged();
          }}
          footer={
            system.managedBy === 'ADMINISTRATOR' ? (
              <Button icon={RotateCcw} onClick={() => setResetting(true)}>
                Back to the environment default
              </Button>
            ) : null
          }
        />
      </CardBody>
      <ConfirmDialog
        open={resetting}
        onClose={() => setResetting(false)}
        tone="neutral"
        title="Use the environment default again?"
        description="The administrator override, including its saved key, is deleted. Accounts without their own provider then use the server's configured provider."
        confirmLabel="Reset"
        onConfirm={async () => {
          await client.resetSystemProvider();
          toast({ tone: 'success', title: 'Platform provider reset' });
          await onChanged();
        }}
      />
    </Card>
  );
}
