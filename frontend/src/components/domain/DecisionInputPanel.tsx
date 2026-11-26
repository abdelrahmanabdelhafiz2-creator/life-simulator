import { createContext, useCallback, useContext, useEffect, useId, useRef, useState } from 'react';
import { ChevronDown, ChevronRight, CircleAlert, CircleCheck, CircleDashed, CircleX, ClipboardList, Plus, RotateCcw, Trash2 } from 'lucide-react';
import { Badge, Button, cn, Heading, IconButton, type Tone } from '@/components/ui/core';
import { LoadingState, Notice } from '@/components/ui/feedback';
import { Input, Select } from '@/components/ui/form';
import { ConfirmDialog } from '@/components/ui/overlay';
import { errorMessage } from '@/lib/api';
import { agentApi } from '@/lib/agent';
import { demoAgentApi } from '@/lib/demoAgent';
import { useWorkspace } from '@/state/workspace';
import { coverageListed, coverageSummary, metricStateLabel, type DataCoverage } from '@/lib/coverage';
import { COMMON_CURRENCIES, currencyPrefix, getDisplayCurrency } from '@/lib/format';
import {
  analyzeNote,
  buildFieldEdit,
  certaintyLabel,
  decisionTypeLabel,
  describeDecisionInputError,
  fieldInputValue,
  fieldStateLabel,
  isMoneyUnit,
  ITEM_SECTIONS,
  manualUpdateBody,
  sourceLabel,
  unitSuffix,
  unsynchronisedCount,
  type ConflictResolutionChoice,
  type DecisionConflict,
  type DecisionEvent,
  type DecisionField,
  type DecisionInputSnapshot,
  type DecisionItem,
  type EditAction,
  type FieldEditBody,
  type ManualCertainty,
  type ManualUpdateBody,
} from '@/lib/decisionInput';

/** The currency the person named for this decision's amounts (null: not named, the account currency is shown). */
const SheetCurrency = createContext<string | null>(null);

const STATE_TONE: Record<string, Tone> = { KNOWN: 'success', UNKNOWN: 'warning', NOT_APPLICABLE: 'neutral', NOT_SUPPLIED: 'neutral' };

const pretty = (v: string) => v.replace(/_/g, ' ').toLowerCase().replace(/^./, (c) => c.toUpperCase());

type Mutation = Omit<ManualUpdateBody, 'expectedVersion'>;

/**
 * The decision input as an editable table. The chat fills it in; the person can correct or complete it by hand. Nothing
 * is required: an empty field stays "not recorded" and is never turned into 0, and Analyze now uses whatever is recorded.
 * Every edit carries the version the person was looking at, so a newer value written by the chat is never overwritten.
 */
export function DecisionInputPanel({
  conversationId,
  snapshot,
  loading,
  loadError,
  onSnapshot,
  onReload,
  onRetryAll,
  retryingAll,
}: {
  conversationId: string | null;
  snapshot: DecisionInputSnapshot | null;
  loading: boolean;
  loadError?: string;
  /** A newer snapshot returned by an edit, a resolved conflict or a retry. */
  onSnapshot: (s: DecisionInputSnapshot) => void;
  /** Loads the decision input again (after the server said the view was out of date). */
  onReload: () => Promise<void>;
  onRetryAll: () => void;
  retryingAll: boolean;
}) {
  const ws = useWorkspace();
  const client = ws.mode === 'demo' ? demoAgentApi : agentApi;
  const [open, setOpen] = useState(true);
  const [busy, setBusy] = useState(false);
  const [notice, setNotice] = useState<{ tone: 'warning' | 'danger' | 'success'; text: string } | null>(null);
  const [removing, setRemoving] = useState<DecisionItem | null>(null);
  const lastError = useRef('');
  const bodyId = useId();

  /** Runs one change against the version the person was looking at. On 409 the sheet is reloaded and nothing is overwritten. */
  const mutate = useCallback(
    async (fn: (conversation: string, version: number) => Promise<DecisionInputSnapshot>, success?: string): Promise<boolean> => {
      if (!conversationId || !snapshot) return false;
      setBusy(true);
      setNotice(null);
      try {
        onSnapshot(await fn(conversationId, snapshot.version));
        if (success) setNotice({ tone: 'success', text: success });
        return true;
      } catch (e) {
        const d = describeDecisionInputError(e);
        lastError.current = d.message;
        setNotice({ tone: d.problem === 'STALE' || d.problem === 'ALREADY_RESOLVED' ? 'warning' : 'danger', text: d.message });
        if (d.reload) await onReload().catch(() => undefined);
        return false;
      } finally {
        setBusy(false);
      }
    },
    [conversationId, snapshot, onSnapshot, onReload],
  );

  const apply = useCallback((m: Mutation, success?: string) => mutate((id, version) => client.updateDecisionInput(id, manualUpdateBody(version, m)), success), [client, mutate]);
  const editField = useCallback((edit: FieldEditBody) => apply({ edits: [edit] }), [apply]);
  const resolve = useCallback(
    (c: DecisionConflict, choice: ConflictResolutionChoice) =>
      mutate((id, version) => client.resolveConflict(id, c.id, choice, version), choice === 'KEEP' ? 'Kept the recorded value.' : 'Used your new statement.'),
    [client, mutate],
  );

  return (
    <section aria-label="Decision inputs" className="border-t border-line">
      <div className="flex flex-wrap items-center gap-2 px-4 py-3 sm:px-5">
        <Heading level={2} className="min-w-0 flex-1">
          <button type="button" onClick={() => setOpen((o) => !o)} aria-expanded={open} aria-controls={bodyId} className="flex items-center gap-2 rounded text-left">
            {open ? <ChevronDown className="size-4 shrink-0 text-ink-3" aria-hidden /> : <ChevronRight className="size-4 shrink-0 text-ink-3" aria-hidden />}
            <ClipboardList className="size-4 shrink-0 text-primary-ink" aria-hidden />
            Decision inputs
          </button>
        </Heading>
        {snapshot && (
          <span className="flex flex-wrap items-center gap-1.5">
            {snapshot.conflicts.length > 0 && <Badge tone="warning">{snapshot.conflicts.length} to decide</Badge>}
            {unsynchronisedCount(snapshot.sync) > 0 && <Badge tone="danger">{unsynchronisedCount(snapshot.sync)} not synchronised</Badge>}
            <Badge tone="neutral">version {snapshot.version}</Badge>
          </span>
        )}
      </div>
      <div id={bodyId} hidden={!open} className="grid gap-5 px-4 pb-5 sm:px-5">
        <p className="text-xs text-ink-3">
          This is what Life Simulator knows about your decision. The chat fills it in, and you can correct or complete it here. You can fill in as little or as much as you like; Analyze now uses whatever is recorded. A figure that is not recorded is
          shown as unknown, never as 0. Money amounts are per month, hours are per week.
        </p>

        {!conversationId ? (
          <p className="text-xs text-ink-3">The decision inputs start empty and appear here after your first message to the Agent.</p>
        ) : loading && !snapshot ? (
          <LoadingState label="Loading the decision inputs" className="py-4" />
        ) : !snapshot ? (
          <Notice
            tone="danger"
            title="The decision inputs could not be loaded"
            action={
              <Button size="sm" icon={RotateCcw} onClick={() => void onReload()}>
                Try again
              </Button>
            }
          >
            {loadError ?? 'Something went wrong.'}
          </Notice>
        ) : (
          <SheetCurrency.Provider value={snapshot.currencyCode}>
            <div aria-live="polite">
              {notice && (
                <Notice tone={notice.tone} title={notice.tone === 'success' ? undefined : notice.tone === 'warning' ? 'Reloaded' : 'That did not work'}>
                  {notice.text}
                </Notice>
              )}
            </div>
            <SyncStatus snapshot={snapshot} onRetryAll={onRetryAll} retrying={retryingAll} />
            <Conflicts conflicts={snapshot.conflicts} busy={busy} onResolve={(c, choice) => void resolve(c, choice)} />
            <Coverage coverage={snapshot.coverage} notes={snapshot.notes} canAnalyze={snapshot.canAnalyze} />
            <TheDecision snapshot={snapshot} busy={busy} onApply={(m) => apply(m)} />
            <Section title="Figures" hint="The figures for the decision as a whole.">
              <FieldList fields={snapshot.fields} itemId={null} busy={busy} onEdit={editField} />
            </Section>
            {ITEM_SECTIONS.map((s) => (
              <ItemSection
                key={s.kind}
                title={s.title}
                singular={s.singular}
                hint={s.hint}
                placeholder={s.placeholder}
                kind={s.kind}
                items={snapshot.items.filter((i) => i.kind === s.kind)}
                busy={busy}
                onEdit={editField}
                onAdd={(name) => apply({ addItems: [{ kind: s.kind, name }] })}
                onRemove={setRemoving}
              />
            ))}
            {snapshot.items.some((i) => !ITEM_SECTIONS.some((s) => s.kind === i.kind)) && (
              <ItemSection
                title="Other items"
                singular="item"
                hint=""
                placeholder=""
                kind=""
                items={snapshot.items.filter((i) => !ITEM_SECTIONS.some((s) => s.kind === i.kind))}
                busy={busy}
                onEdit={editField}
                onAdd={async () => false}
                onRemove={setRemoving}
                canAdd={false}
              />
            )}
            {conversationId && <History conversationId={conversationId} snapshot={snapshot} />}
          </SheetCurrency.Provider>
        )}
      </div>

      <ConfirmDialog
        open={Boolean(removing)}
        onClose={() => setRemoving(null)}
        title={removing ? `Remove “${removing.name}”?` : 'Remove?'}
        description="Its figures leave the decision inputs and are no longer used by Analyze now. The history keeps a record of what was removed."
        confirmLabel="Remove"
        onConfirm={async () => {
          if (!removing) return;
          lastError.current = '';
          const ok = await apply({ removeItems: [removing.id] });
          if (!ok) throw new Error(lastError.current || 'It could not be removed.');
        }}
      />
    </section>
  );
}

/* ---------------------------------------------------------------- pieces */

function Section({ title, hint, children, action }: { title: string; hint?: string; children: React.ReactNode; action?: React.ReactNode }) {
  const id = useId();
  return (
    <section aria-labelledby={id} className="grid gap-2.5">
      <div className="flex flex-wrap items-baseline justify-between gap-2">
        <div>
          <Heading level={3} id={id}>
            {title}
          </Heading>
          {hint && <p className="text-xs text-ink-3">{hint}</p>}
        </div>
        {action}
      </div>
      {children}
    </section>
  );
}

function SyncStatus({ snapshot, onRetryAll, retrying }: { snapshot: DecisionInputSnapshot; onRetryAll: () => void; retrying: boolean }) {
  const s = snapshot.sync;
  const unsync = unsynchronisedCount(s);
  const lastProblem = [...s.problems].reverse().find((p) => p.errorMessage)?.errorMessage ?? null;
  if (unsync === 0) {
    return s.synchronised > 0 ? (
      <p className="text-xs text-ink-3" role="status">
        All {s.synchronised} message{s.synchronised === 1 ? '' : 's'} so far {s.synchronised === 1 ? 'is' : 'are'} read into the decision inputs.
      </p>
    ) : null;
  }
  return (
    <Notice
      tone="warning"
      title="Not synchronised yet"
      action={
        <Button size="sm" icon={RotateCcw} loading={retrying} onClick={onRetryAll}>
          Retry all
        </Button>
      }
    >
      <span role="status">
        {s.pending > 0 && `${s.pending} message${s.pending === 1 ? ' is' : 's are'} waiting to be read. `}
        {s.failed > 0 && `${s.failed} could not be understood. `}
        What {unsync === 1 ? 'it' : 'they'} said is not in the decision inputs yet, so Analyze now does not use it.
      </span>
      {lastProblem && <span className="mt-1 block text-ink-3">Last problem: {lastProblem}</span>}
    </Notice>
  );
}

function Conflicts({ conflicts, busy, onResolve }: { conflicts: DecisionConflict[]; busy: boolean; onResolve: (c: DecisionConflict, choice: ConflictResolutionChoice) => void }) {
  if (conflicts.length === 0) return null;
  return (
    <Section title={`Statements that disagree with what is recorded (${conflicts.length})`} hint="These statements from the chat were not applied. Choose which one stays.">
      <ul className="grid gap-2">
        {conflicts.map((c) => (
          <li key={c.id} className="grid gap-2 rounded-lg border border-warning/40 bg-warning-soft/40 p-3 text-sm">
            <p className="font-medium text-ink">
              {c.itemLabel ? `${c.itemLabel} · ` : ''}
              {c.fieldLabel}
            </p>
            <dl className="grid gap-1 text-xs sm:grid-cols-[8rem_minmax(0,1fr)]">
              <dt className="text-ink-3">Recorded</dt>
              <dd className="text-ink">{c.currentText || '—'}</dd>
              <dt className="text-ink-3">Your new statement</dt>
              <dd className="text-ink">{c.proposedText || '—'}</dd>
            </dl>
            {c.reason && <p className="text-xs text-ink-3">{c.reason}</p>}
            <div className="flex flex-wrap gap-2">
              <Button size="sm" disabled={busy} onClick={() => onResolve(c, 'KEEP')}>
                Keep recorded
              </Button>
              <Button size="sm" variant="primary" disabled={busy} onClick={() => onResolve(c, 'ACCEPT')}>
                Use the new one
              </Button>
            </div>
          </li>
        ))}
      </ul>
    </Section>
  );
}

const METRIC_ICON = { AVAILABLE: { icon: CircleCheck, cls: 'text-success' }, PARTIAL: { icon: CircleDashed, cls: 'text-warning' }, UNAVAILABLE: { icon: CircleX, cls: 'text-ink-3' } } as const;

function Coverage({ coverage, notes, canAnalyze }: { coverage: DataCoverage | null; notes: string[]; canAnalyze: boolean }) {
  const listed = coverageListed(coverage);
  const note = analyzeNote({ canAnalyze });
  if (!coverage && notes.length === 0 && !note) return null;
  return (
    <Section title="What can be calculated now" hint={coverage ? `${coverageSummary(coverage)}. Counts only, not a score.` : undefined}>
      {note && (
        <p className="flex items-start gap-1.5 text-xs text-warning">
          <CircleAlert className="mt-0.5 size-3.5 shrink-0" aria-hidden />
          {note}
        </p>
      )}
      {listed.length > 0 && (
        <ul className="grid gap-x-4 gap-y-1 sm:grid-cols-2">
          {listed.map((m) => {
            const mark = METRIC_ICON[m.status as keyof typeof METRIC_ICON] ?? METRIC_ICON.UNAVAILABLE;
            return (
              <li key={m.key} className="flex items-start gap-1.5 text-xs text-ink-2" title={m.reason || undefined}>
                <mark.icon className={cn('mt-0.5 size-3.5 shrink-0', mark.cls)} aria-hidden />
                <span>
                  {m.label}
                  <span className="sr-only">
                    : {metricStateLabel(m.status)}.{m.status !== 'AVAILABLE' && m.reason ? ` ${m.reason}` : ''}
                  </span>
                  {m.status !== 'AVAILABLE' && <span className="text-ink-3"> ({metricStateLabel(m.status).toLowerCase()})</span>}
                </span>
              </li>
            );
          })}
        </ul>
      )}
      {notes.length > 0 && (
        <ul className="ml-4 grid list-disc gap-0.5 text-xs text-ink-3">
          {notes.map((n) => (
            <li key={n}>{n}</li>
          ))}
        </ul>
      )}
    </Section>
  );
}

function TheDecision({ snapshot, busy, onApply }: { snapshot: DecisionInputSnapshot; busy: boolean; onApply: (m: Mutation) => Promise<boolean> }) {
  const objectiveId = useId();
  const typeId = useId();
  const currencyId = useId();
  // The draft starts again only when the recorded objective itself changes, so typing is never overwritten by an unrelated update.
  return (
    <Section title="The decision" hint="What you are deciding, and what kind of decision it is. Both are optional.">
      <ObjectiveEditor key={`${snapshot.objective ?? ''}|${snapshot.objectiveSource ?? ''}`} snapshot={snapshot} busy={busy} onApply={onApply} id={objectiveId} />
      <div className="grid gap-1 sm:max-w-xs">
        <label htmlFor={typeId} className="text-xs font-medium text-ink-2">
          Kind of decision
        </label>
        <Select
          id={typeId}
          value={snapshot.decisionType ?? ''}
          disabled={busy}
          placeholder="Not set"
          options={snapshot.decisionTypes.map((t) => ({ value: t, label: decisionTypeLabel(t).replace(/^./, (c) => c.toUpperCase()) }))}
          onChange={(e) => void onApply({ decisionType: e.target.value })}
        />
      </div>
      <div className="grid gap-1 sm:max-w-xs">
        <label htmlFor={currencyId} className="text-xs font-medium text-ink-2">
          Currency of the amounts
        </label>
        <Select
          id={currencyId}
          value={snapshot.currencyCode ?? ''}
          disabled={busy}
          options={[
            { value: '', label: getDisplayCurrency() ? `Not named (shown in ${getDisplayCurrency()})` : 'Not named' },
            ...[...new Set([...(snapshot.currencyCode ? [snapshot.currencyCode] : []), ...COMMON_CURRENCIES])].map((c) => ({ value: c, label: c })),
          ]}
          onChange={(e) => void onApply(e.target.value ? { currencyCode: e.target.value } : { clearCurrency: true })}
        />
        <p className="text-2xs text-ink-3">A label for the amounts below. Nothing is converted.</p>
      </div>
    </Section>
  );
}

function ObjectiveEditor({ snapshot, busy, onApply, id }: { snapshot: DecisionInputSnapshot; busy: boolean; onApply: (m: Mutation) => Promise<boolean>; id: string }) {
  const [draft, setDraft] = useState(snapshot.objective ?? '');
  const changed = draft.trim() !== (snapshot.objective ?? '');
  return (
    <form
      className="grid gap-1.5"
      onSubmit={(e) => {
        e.preventDefault();
        if (changed && draft.trim()) void onApply({ objective: draft });
      }}
    >
      <div className="flex flex-wrap items-center justify-between gap-2">
        <label htmlFor={id} className="text-xs font-medium text-ink-2">
          What do you want to decide?
        </label>
        {snapshot.objective && snapshot.objectiveSource && <Badge tone="neutral">{sourceLabel(snapshot.objectiveSource)}</Badge>}
      </div>
      <textarea
        id={id}
        rows={2}
        maxLength={2000}
        value={draft}
        disabled={busy}
        onChange={(e) => setDraft(e.target.value)}
        placeholder="Not recorded yet. For example: Should I take the weekend job?"
        className="min-h-12 w-full resize-y rounded-md border border-line-strong bg-surface px-3 py-2 text-sm text-ink outline-none placeholder:text-ink-3 hover:border-ink-3 focus:border-primary focus:ring-3 focus:ring-primary-soft disabled:bg-sunken"
      />
      <div className="flex flex-wrap gap-2">
        <Button type="submit" size="sm" variant="primary" disabled={busy || !changed || !draft.trim()}>
          Save objective
        </Button>
        {snapshot.objective && (
          <Button size="sm" variant="ghost" disabled={busy} onClick={() => void onApply({ clearObjective: true })}>
            Clear objective
          </Button>
        )}
      </div>
    </form>
  );
}

function FieldList({ fields, itemId, busy, onEdit }: { fields: DecisionField[]; itemId: string | null; busy: boolean; onEdit: (e: FieldEditBody) => Promise<boolean> }) {
  return (
    <ul className="grid gap-2">
      {fields.map((f) => (
        <FieldRow key={`${itemId ?? 'sheet'}:${f.key}:${f.state}:${f.writtenVersion ?? 0}:${f.updatedAt ?? ''}`} field={f} itemId={itemId} busy={busy} onEdit={onEdit} />
      ))}
    </ul>
  );
}

/** One field: its value, how sure it is, where it came from, and what the person can do with it. */
function FieldRow({ field, itemId, busy, onEdit }: { field: DecisionField; itemId: string | null; busy: boolean; onEdit: (e: FieldEditBody) => Promise<boolean> }) {
  const inputId = useId();
  const [draft, setDraft] = useState(fieldInputValue(field));
  const [certainty, setCertainty] = useState<ManualCertainty>(field.certainty === 'ESTIMATE' ? 'ESTIMATE' : 'CONFIRMED');
  const [problem, setProblem] = useState<string>();
  const sheetCurrency = useContext(SheetCurrency);
  const suffix = unitSuffix(field.unit);

  const send = (action: EditAction) => {
    const result = buildFieldEdit({ itemId, field, action, raw: draft, certainty });
    if (!result.ok) {
      setProblem(result.message);
      return;
    }
    setProblem(undefined);
    void onEdit(result.edit);
  };

  const control =
    field.allowed.length > 0 ? (
      <div className="w-44">
        <Select
          id={inputId}
          value={draft}
          disabled={busy}
          placeholder="Choose"
          options={field.allowed.map((a) => ({ value: a, label: pretty(a) }))}
          onChange={(e) => setDraft(e.target.value)}
        />
      </div>
    ) : field.type === 'NUMBER' ? (
      <div className="w-48">
        <Input
          id={inputId}
          type="number"
          inputMode="decimal"
          step="any"
          value={draft}
          disabled={busy}
          onChange={(e) => setDraft(e.target.value)}
          placeholder="Not recorded"
          prefix={isMoneyUnit(field.unit) ? currencyPrefix(sheetCurrency ?? getDisplayCurrency()) : undefined}
          suffix={suffix || undefined}
        />
      </div>
    ) : field.type === 'DATE' ? (
      <div className="w-44">
        <Input id={inputId} type="date" value={draft} disabled={busy} onChange={(e) => setDraft(e.target.value)} />
      </div>
    ) : (
      <div className="min-w-56 flex-1">
        <Input id={inputId} type="text" value={draft} disabled={busy} maxLength={field.key === 'NOTE' ? 500 : 200} onChange={(e) => setDraft(e.target.value)} placeholder="Not recorded" />
      </div>
    );

  return (
    <li className="grid gap-2 rounded-lg border border-line bg-surface p-3">
      <div className="flex flex-wrap items-start justify-between gap-2">
        <label htmlFor={inputId} className="text-xs font-medium text-ink">
          {field.label}
        </label>
        <span className="flex flex-wrap items-center gap-1">
          <Badge tone={STATE_TONE[field.state] ?? 'neutral'} dot>
            {fieldStateLabel(field.state)}
          </Badge>
          {field.state === 'KNOWN' && field.certainty && <Badge tone={field.certainty === 'CONFIRMED' ? 'primary' : 'warning'}>{certaintyLabel(field.certainty)}</Badge>}
          {field.source && <Badge tone="neutral">{sourceLabel(field.source)}</Badge>}
        </span>
      </div>
      <form
        className="flex flex-wrap items-center gap-2"
        onSubmit={(e) => {
          e.preventDefault();
          send('SET');
        }}
      >
        {control}
        <label className="sr-only" htmlFor={`${inputId}-certainty`}>
          How sure are you about {field.label}
        </label>
        <div className="w-36">
          <Select
            id={`${inputId}-certainty`}
            value={certainty}
            disabled={busy}
            onChange={(e) => setCertainty(e.target.value as ManualCertainty)}
            options={[
              { value: 'CONFIRMED', label: 'Confirmed' },
              { value: 'ESTIMATE', label: 'Estimate' },
            ]}
          />
        </div>
        <Button type="submit" size="sm" variant="primary" disabled={busy}>
          Set
        </Button>
        <Button size="sm" variant="ghost" disabled={busy || field.state === 'UNKNOWN'} onClick={() => send('MARK_UNKNOWN')}>
          Mark unknown
        </Button>
        <Button size="sm" variant="ghost" disabled={busy || field.state === 'NOT_APPLICABLE'} onClick={() => send('MARK_NOT_APPLICABLE')}>
          Not applicable
        </Button>
        <Button size="sm" variant="ghost" disabled={busy || field.state === 'NOT_SUPPLIED'} onClick={() => send('CLEAR')}>
          Clear
        </Button>
      </form>
      {problem && (
        <p role="alert" className="text-xs text-danger">
          {problem}
        </p>
      )}
      {field.help && <p className="text-2xs text-ink-3">{field.help}</p>}
      {field.evidence && field.source === 'CONVERSATION' && <p className="text-2xs text-ink-3">From your words: “{field.evidence}”</p>}
    </li>
  );
}

function ItemSection({
  title,
  singular,
  hint,
  placeholder,
  kind,
  items,
  busy,
  onEdit,
  onAdd,
  onRemove,
  canAdd = true,
}: {
  title: string;
  singular: string;
  hint: string;
  placeholder: string;
  kind: string;
  items: DecisionItem[];
  busy: boolean;
  onEdit: (e: FieldEditBody) => Promise<boolean>;
  onAdd: (name: string) => Promise<boolean>;
  onRemove: (item: DecisionItem) => void;
  canAdd?: boolean;
}) {
  const [name, setName] = useState('');
  const nameId = useId();
  if (!canAdd && items.length === 0) return null;
  return (
    <Section title={title} hint={hint || undefined}>
      {items.length === 0 && <p className="text-xs text-ink-3">None recorded yet.</p>}
      {items.map((item) => (
        <div key={item.id} className="grid gap-2 rounded-xl border border-line bg-sunken/30 p-3">
          <div className="flex items-center justify-between gap-2">
            <p className="min-w-0 truncate text-sm font-medium text-ink" title={item.name}>
              {item.name}
            </p>
            <IconButton icon={Trash2} label={`Remove ${item.name}`} variant="danger-ghost" size="sm" disabled={busy} onClick={() => onRemove(item)} />
          </div>
          <FieldList fields={item.fields} itemId={item.id} busy={busy} onEdit={onEdit} />
        </div>
      ))}
      {canAdd && (
        <form
          className="flex flex-wrap items-end gap-2"
          onSubmit={(e) => {
            e.preventDefault();
            const n = name.trim();
            if (!n) return;
            void onAdd(n).then((ok) => ok && setName(''));
          }}
        >
          <div className="grid min-w-52 flex-1 gap-1">
            <label htmlFor={nameId} className="text-xs font-medium text-ink-2">
              Add {singular}
            </label>
            <Input id={nameId} value={name} maxLength={200} disabled={busy} onChange={(e) => setName(e.target.value)} placeholder={placeholder} autoComplete="off" data-kind={kind} />
          </div>
          <Button type="submit" size="md" icon={Plus} disabled={busy || !name.trim()} aria-label={`Add ${singular}`}>
            Add
          </Button>
        </form>
      )}
    </Section>
  );
}

/* ---------------------------------------------------------------- history */

const ACTION_LABEL: Record<string, string> = {
  SET: 'Set',
  CLEAR: 'Cleared',
  MARK_UNKNOWN: 'Marked unknown',
  MARK_NOT_APPLICABLE: 'Marked not applicable',
  ADD_ITEM: 'Added',
  REMOVE_ITEM: 'Removed',
  OBJECTIVE_SET: 'Objective set',
  TYPE_SET: 'Kind of decision set',
  CONFLICT_KEPT: 'Kept the recorded value',
  CONFLICT_ACCEPTED: 'Used the new statement',
};

function History({ conversationId, snapshot }: { conversationId: string; snapshot: DecisionInputSnapshot }) {
  const ws = useWorkspace();
  const client = ws.mode === 'demo' ? demoAgentApi : agentApi;
  const [open, setOpen] = useState(false);
  const [events, setEvents] = useState<DecisionEvent[] | null>(null);
  const [error, setError] = useState<string>();
  const version = snapshot.version;

  useEffect(() => {
    if (!open) return;
    let alive = true;
    client
      .decisionInputHistory(conversationId)
      .then((e) => {
        if (!alive) return;
        setEvents(e);
        setError(undefined);
      })
      .catch((e) => alive && setError(errorMessage(e)));
    return () => {
      alive = false;
    };
  }, [client, open, conversationId, version]);

  const labels = new Map<string, string>();
  for (const f of [...snapshot.fields, ...snapshot.items.flatMap((i) => i.fields)]) if (!labels.has(f.key)) labels.set(f.key, f.label);
  const labelFor = (key: string | null) => (key ? (labels.get(key) ?? pretty(key)) : null);

  return (
    <details
      className="rounded-lg border border-line px-3 py-2 text-xs text-ink-2"
      onToggle={(e) => setOpen((e.currentTarget as HTMLDetailsElement).open)}
    >
      <summary className="cursor-pointer font-medium text-ink">History</summary>
      <div className="mt-2" aria-live="polite">
        {error ? (
          <p className="text-danger">{error}</p>
        ) : events === null ? (
          <p className="text-ink-3">Loading…</p>
        ) : events.length === 0 ? (
          <p className="text-ink-3">Nothing has been recorded yet.</p>
        ) : (
          <ol className="grid gap-1.5">
            {events.map((ev) => (
              <li key={ev.id} className="grid gap-0.5 border-b border-line pb-1.5 last:border-b-0">
                <p>
                  <span className="font-medium text-ink">{ACTION_LABEL[ev.action] ?? pretty(ev.action)}</span>
                  {ev.itemLabel ? ` · ${ev.itemLabel}` : ''}
                  {ev.fieldKey ? ` · ${labelFor(ev.fieldKey)}` : ''}
                </p>
                {(ev.oldText !== null || ev.newText !== null) && (
                  <p className="text-ink-3">
                    {ev.oldText ?? '—'} → {ev.newText ?? '—'}
                  </p>
                )}
                <p className="text-2xs text-ink-3">
                  {ev.source ? sourceLabel(ev.source) : ''} · version {ev.sheetVersion} · {ev.createdAt ? new Date(ev.createdAt).toLocaleString() : ''}
                </p>
              </li>
            ))}
          </ol>
        )}
      </div>
    </details>
  );
}
