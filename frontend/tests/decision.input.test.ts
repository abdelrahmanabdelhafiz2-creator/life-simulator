import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { API_BASE_URL, ApiError } from '../src/lib/api';
import { agentApi } from '../src/lib/agent';
import { coverageListed, coverageShortfalls, coverageSummary, hiddenCheckCount, toCoverage } from '../src/lib/coverage';
import {
  ALREADY_RESOLVED_MESSAGE,
  analyzeNote,
  buildFieldEdit,
  classifyDecisionInputError,
  conflictResolutionBody,
  describeDecisionInputError,
  extractionLine,
  fieldInputValue,
  fieldStateLabel,
  manualUpdateBody,
  objectiveForRerun,
  parseNumberInput,
  SPARSE_NOTE,
  STALE_MESSAGE,
  toExtraction,
  toSnapshot,
  turnWasKept,
  unsynchronisedCount,
} from '../src/lib/decisionInput';

const json = (body: unknown, status = 200) => new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } });
interface Call {
  url: string;
  init: RequestInit;
}
let calls: Call[];
function stubFetch(responder: (call: Call) => Response) {
  calls = [];
  vi.stubGlobal(
    'fetch',
    vi.fn(async (url: string, init: RequestInit) => {
      const call = { url, init };
      calls.push(call);
      return responder(call);
    }),
  );
}
beforeEach(() => {
  vi.stubGlobal('document', { cookie: 'XSRF-TOKEN=token-123' });
  vi.stubGlobal('window', { dispatchEvent: () => true });
});
afterEach(() => {
  vi.unstubAllGlobals();
});

const field = (over: Record<string, unknown> = {}) => ({
  key: 'MONTHLY_INFLOW',
  label: 'Monthly income',
  unit: 'MONEY_PER_MONTH',
  type: 'NUMBER',
  state: 'NOT_SUPPLIED',
  number: null,
  text: null,
  date: null,
  certainty: null,
  source: null,
  evidence: null,
  updatedAt: null,
  writtenVersion: null,
  allowed: null,
  help: 'Money coming in per month.',
  ...over,
});

const sheet = (over: Record<string, unknown> = {}) => ({
  id: 'sheet-1',
  conversationId: 'c-1',
  version: 4,
  objective: null,
  objectiveSource: null,
  decisionType: null,
  decisionTypes: ['GENERAL', 'JOB_CHANGE'],
  fields: [
    field({ key: 'WEEKLY_CAPACITY_HOURS', label: 'Weekly time available for everything', unit: 'HOURS_PER_WEEK', state: 'KNOWN', number: 0, certainty: 'CONFIRMED', source: 'CONVERSATION', writtenVersion: 3 }),
    field({ key: 'MONTHLY_INFLOW' }),
    field({ key: 'MONTHLY_OUTFLOW', state: 'UNKNOWN', source: 'MANUAL' }),
    field({ key: 'RESERVE_TARGET', state: 'NOT_APPLICABLE' }),
  ],
  items: [
    {
      id: 'item-1',
      kind: 'OBJECTIVE',
      name: 'Thesis',
      fields: [field({ key: 'PRIORITY', label: 'Priority', type: 'TEXT', unit: 'NONE', state: 'KNOWN', text: 'HIGH', allowed: ['HIGH', 'LOW', 'MEDIUM'] }), field({ key: 'COST', label: 'One-time cost', unit: 'MONEY' })],
    },
  ],
  conflicts: [{ id: 'k-1', itemId: null, itemLabel: null, fieldKey: 'MONTHLY_INFLOW', fieldLabel: 'Monthly income', currentText: '1800', proposedText: '2100', reason: 'Not a correction', createdAt: '2026-01-01T00:00:00Z' }],
  sync: { pending: 1, failed: 2, synchronised: 5, problems: [{ id: 'r-1', messageId: 'm-1', status: 'FAILED', attempts: 2, errorCode: 'X', errorMessage: 'The provider did not answer.', changesApplied: 0, conflictsOpened: 0, rejectedCount: 0 }] },
  coverage: { metrics: [], unknownInputs: [], assumptions: [], available: 1, partial: 0, unavailable: 4 },
  notes: ['One note'],
  canAnalyze: true,
  updatedAt: '2026-01-02T00:00:00Z',
  ...over,
});

describe('reading the decision input', () => {
  it('keeps "nothing recorded" apart from "known to be 0", "unknown" and "not applicable"', () => {
    const s = toSnapshot(sheet());
    const byKey = Object.fromEntries(s.fields.map((f) => [f.key, f]));
    expect(byKey.WEEKLY_CAPACITY_HOURS).toMatchObject({ state: 'KNOWN', number: 0 });
    expect(byKey.MONTHLY_INFLOW).toMatchObject({ state: 'NOT_SUPPLIED', number: null });
    expect(byKey.MONTHLY_OUTFLOW).toMatchObject({ state: 'UNKNOWN', number: null });
    expect(byKey.RESERVE_TARGET).toMatchObject({ state: 'NOT_APPLICABLE', number: null });
    // What the table shows in the input: an explicit zero is "0", everything else is empty (never 0).
    expect(fieldInputValue(byKey.WEEKLY_CAPACITY_HOURS)).toBe('0');
    expect(fieldInputValue(byKey.MONTHLY_INFLOW)).toBe('');
    expect(fieldInputValue(byKey.MONTHLY_OUTFLOW)).toBe('');
    expect(fieldInputValue(byKey.RESERVE_TARGET)).toBe('');
    expect(fieldStateLabel('NOT_SUPPLIED')).toBe('Not recorded');
    expect(fieldStateLabel('KNOWN')).toBe('Known');
  });

  it('even a stray number on a field that is not KNOWN is not shown as a value', () => {
    expect(fieldInputValue({ state: 'UNKNOWN', type: 'NUMBER', number: 0, text: null, date: null })).toBe('');
    expect(fieldInputValue({ state: 'NOT_SUPPLIED', type: 'NUMBER', number: 5, text: null, date: null })).toBe('');
  });

  it('reads items, allowed values, conflicts, synchronisation, notes and the version', () => {
    const s = toSnapshot(sheet());
    expect(s.version).toBe(4);
    expect(s.items[0]).toMatchObject({ id: 'item-1', kind: 'OBJECTIVE', name: 'Thesis' });
    expect(s.items[0].fields[0].allowed).toEqual(['HIGH', 'LOW', 'MEDIUM']);
    expect(s.fields[0].allowed).toEqual([]);
    expect(s.fields[0].writtenVersion).toBe(3);
    expect(s.conflicts[0]).toMatchObject({ currentText: '1800', proposedText: '2100' });
    expect(s.sync).toMatchObject({ pending: 1, failed: 2, synchronised: 5 });
    expect(unsynchronisedCount(s.sync)).toBe(3);
    expect(s.sync.problems[0].errorMessage).toBe('The provider did not answer.');
    expect(s.notes).toEqual(['One note']);
    expect(s.canAnalyze).toBe(true);
  });

  it('a malformed response becomes an empty sheet, not a crash, and an absent state is "not recorded"', () => {
    const s = toSnapshot({});
    expect(s.fields).toEqual([]);
    expect(s.items).toEqual([]);
    expect(s.coverage).toBeNull();
    expect(s.canAnalyze).toBe(false);
    expect(toSnapshot({ fields: [{ key: 'X' }] }).fields[0]).toMatchObject({ state: 'NOT_SUPPLIED', number: null });
  });

  it('GET decision-input maps the sheet of that conversation', async () => {
    stubFetch(() => json(sheet()));
    const s = await agentApi.decisionInput('c-1');
    expect(calls[0].url).toBe(`${API_BASE_URL}/agent/conversations/c-1/decision-input`);
    expect(s.fields[0].number).toBe(0);
  });
});

describe('what a manual edit sends', () => {
  const inflow = { key: 'MONTHLY_INFLOW', label: 'Monthly income', type: 'NUMBER', allowed: [] as string[] };

  it('an empty input is refused and never sent as 0', () => {
    for (const raw of ['', '   ']) {
      const r = buildFieldEdit({ itemId: null, field: inflow, action: 'SET', raw });
      expect(r.ok).toBe(false);
      expect(r.ok ? '' : r.message).toContain('Enter a number');
    }
    expect(buildFieldEdit({ itemId: null, field: inflow, action: 'SET' }).ok).toBe(false);
  });

  it('a typed 0 is a real, explicit zero', () => {
    const r = buildFieldEdit({ itemId: null, field: inflow, action: 'SET', raw: '0' });
    expect(r).toEqual({ ok: true, edit: { itemId: null, field: 'MONTHLY_INFLOW', action: 'SET', number: 0, certainty: 'CONFIRMED' } });
    expect(JSON.stringify(r.ok ? r.edit : null)).toContain('"number":0');
  });

  it('accepts plain numbers only: a comma is refused instead of guessed', () => {
    expect(parseNumberInput('1800')).toBe(1800);
    expect(parseNumberInput(' 12.5 ')).toBe(12.5);
    expect(parseNumberInput('-3')).toBe(-3);
    expect(parseNumberInput('.5')).toBe(0.5);
    for (const bad of ['', ' ', '1,800', '1e3', 'abc', '12 000', '--1', '1.2.3', 'Infinity']) expect(parseNumberInput(bad), bad).toBeNull();
    const r = buildFieldEdit({ itemId: null, field: inflow, action: 'SET', raw: '1,800' });
    expect(r.ok).toBe(false);
  });

  it('marking unknown, not applicable or clearing sends no value at all, whatever is typed', () => {
    for (const action of ['MARK_UNKNOWN', 'MARK_NOT_APPLICABLE', 'CLEAR'] as const) {
      const r = buildFieldEdit({ itemId: 'item-1', field: inflow, action, raw: '123' });
      expect(r).toEqual({ ok: true, edit: { itemId: 'item-1', field: 'MONTHLY_INFLOW', action } });
      const body = JSON.stringify(r.ok ? r.edit : null);
      expect(body).not.toContain('number');
      expect(body).not.toContain('"text"');
      expect(body).not.toContain('"date"');
    }
  });

  it('text fields need text and respect their allowed values; dates must look like dates', () => {
    const priority = { key: 'PRIORITY', label: 'Priority', type: 'TEXT', allowed: ['HIGH', 'LOW', 'MEDIUM'] };
    expect(buildFieldEdit({ itemId: 'i', field: priority, action: 'SET', raw: '' }).ok).toBe(false);
    expect(buildFieldEdit({ itemId: 'i', field: priority, action: 'SET', raw: 'URGENT' }).ok).toBe(false);
    expect(buildFieldEdit({ itemId: 'i', field: priority, action: 'SET', raw: 'HIGH', certainty: 'ESTIMATE' })).toEqual({
      ok: true,
      edit: { itemId: 'i', field: 'PRIORITY', action: 'SET', text: 'HIGH', certainty: 'ESTIMATE' },
    });
    const due = { key: 'TARGET_DATE', label: 'Target date', type: 'DATE', allowed: [] as string[] };
    expect(buildFieldEdit({ itemId: 'i', field: due, action: 'SET', raw: '' }).ok).toBe(false);
    expect(buildFieldEdit({ itemId: 'i', field: due, action: 'SET', raw: '30/06/2027' }).ok).toBe(false);
    const ok = buildFieldEdit({ itemId: 'i', field: due, action: 'SET', raw: '2027-06-30' });
    expect(ok.ok && ok.edit.date).toBe('2027-06-30');
  });

  it('every update carries the version the person was looking at, and leaves out what is empty', () => {
    expect(manualUpdateBody(9, {})).toEqual({ expectedVersion: 9 });
    const edit = { itemId: null, field: 'MONTHLY_INFLOW', action: 'MARK_UNKNOWN' as const };
    const body = manualUpdateBody(9, { objective: '   ', decisionType: '', edits: [edit], addItems: [{ kind: 'RISK', name: '  Rent rise  ' }, { kind: 'RISK', name: '   ' }], removeItems: [] });
    expect(body).toEqual({ expectedVersion: 9, edits: [edit], addItems: [{ kind: 'RISK', name: 'Rent rise' }] });
    expect(manualUpdateBody(0, { clearObjective: true })).toEqual({ expectedVersion: 0, clearObjective: true });
    expect(manualUpdateBody(2, { objective: '  Take the job?  ' }).objective).toBe('Take the job?');
    expect(() => manualUpdateBody(Number.NaN, {})).toThrow();
  });

  it('the currency of the amounts is sent as an ISO code, or cleared explicitly, and read back from the sheet', () => {
    expect(manualUpdateBody(3, { currencyCode: ' egp ' })).toEqual({ expectedVersion: 3, currencyCode: 'EGP' });
    expect(manualUpdateBody(3, { clearCurrency: true, currencyCode: 'EGP' })).toEqual({ expectedVersion: 3, clearCurrency: true });
    expect(manualUpdateBody(3, { currencyCode: '' })).toEqual({ expectedVersion: 3 });
    expect(toSnapshot(sheet({ currencyCode: 'EGP' })).currencyCode).toBe('EGP');
    expect(toSnapshot(sheet()).currencyCode).toBeNull();
  });

  it('PUT sends expectedVersion and the edits, and returns the new sheet', async () => {
    stubFetch(() => json(sheet({ version: 5 })));
    const edit = buildFieldEdit({ itemId: null, field: inflow, action: 'SET', raw: '2000' });
    if (!edit.ok) throw new Error('expected a valid edit');
    const next = await agentApi.updateDecisionInput('c-1', manualUpdateBody(4, { edits: [edit.edit] }));
    expect(calls[0].url).toBe(`${API_BASE_URL}/agent/conversations/c-1/decision-input`);
    expect(calls[0].init.method).toBe('PUT');
    expect(JSON.parse(calls[0].init.body as string)).toEqual({ expectedVersion: 4, edits: [{ itemId: null, field: 'MONTHLY_INFLOW', action: 'SET', number: 2000, certainty: 'CONFIRMED' }] });
    expect(next.version).toBe(5);
  });

  it('resolving a conflict sends the choice and the version; only KEEP and ACCEPT exist', async () => {
    expect(conflictResolutionBody('KEEP', 4)).toEqual({ resolution: 'KEEP', expectedVersion: 4 });
    stubFetch(() => json(sheet({ conflicts: [] })));
    const next = await agentApi.resolveConflict('c-1', 'k-1', 'ACCEPT', 4);
    expect(calls[0].url).toBe(`${API_BASE_URL}/agent/conversations/c-1/decision-input/conflicts/k-1/resolve`);
    expect(calls[0].init.method).toBe('POST');
    expect(JSON.parse(calls[0].init.body as string)).toEqual({ resolution: 'ACCEPT', expectedVersion: 4 });
    expect(next.conflicts).toEqual([]);
  });
});

describe('a sheet that changed under the person (409)', () => {
  const stale = () => new ApiError(409, 'DECISION_INPUT_STALE', 'The decision inputs changed after you opened them (now version 6).');

  it('is recognised, asks for a reload and promises that nothing was overwritten', () => {
    expect(classifyDecisionInputError(stale())).toBe('STALE');
    const d = describeDecisionInputError(stale());
    expect(d.reload).toBe(true);
    expect(d.message).toBe(STALE_MESSAGE);
    expect(d.message).toContain('Nothing was overwritten');
  });

  it('an already resolved statement also asks for a reload', () => {
    const d = describeDecisionInputError(new ApiError(409, 'CONFLICT_RESOLVED', 'That conflict was already resolved.'));
    expect(d).toMatchObject({ problem: 'ALREADY_RESOLVED', reload: true, message: ALREADY_RESOLVED_MESSAGE });
  });

  it('an invalid value shows the readable message from the server and does not reload', () => {
    const d = describeDecisionInputError(new ApiError(400, 'INVALID_DECISION_INPUT', 'Monthly income must be between 0 and 999999999999.99.'));
    expect(d).toEqual({ problem: 'INVALID', reload: false, message: 'Monthly income must be between 0 and 999999999999.99.' });
  });

  it('other 409s, network errors and plain errors are not mistaken for it', () => {
    expect(classifyDecisionInputError(new ApiError(409, 'SCENARIO_NAME_TAKEN', 'x'))).toBe('OTHER');
    expect(classifyDecisionInputError(new ApiError(0, 'NETWORK', 'x'))).toBe('OTHER');
    expect(classifyDecisionInputError(new Error('boom'))).toBe('OTHER');
    expect(describeDecisionInputError(new Error('boom'))).toEqual({ problem: 'OTHER', reload: false, message: 'boom' });
  });

  it('the real request path ends in the stale error: nothing is retried and the code arrives intact', async () => {
    stubFetch(() => json({ status: 409, code: 'DECISION_INPUT_STALE', detail: 'The decision inputs changed after you opened them (now version 6).' }, 409));
    const failure = await agentApi.updateDecisionInput('c-1', manualUpdateBody(4, { clearObjective: true })).catch((e: unknown) => e);
    expect(classifyDecisionInputError(failure)).toBe('STALE');
    expect(calls).toHaveLength(1);
  });
});

describe('what each chat message did', () => {
  const ex = (over: Record<string, unknown>) => toExtraction({ status: 'APPLIED', ...over });

  it('says how many changes were recorded, in plain words', () => {
    expect(extractionLine(ex({ changesApplied: 1 }))).toMatchObject({ tone: 'success', text: 'Understood: 1 change recorded', canRetry: false, decisionNote: null });
    expect(extractionLine(ex({ changesApplied: 3 }))?.text).toBe('Understood: 3 changes recorded');
  });

  it('says there was nothing to record', () => {
    expect(extractionLine(ex({ status: 'NO_CHANGE' }))).toMatchObject({ tone: 'neutral', text: 'Nothing to record', canRetry: false });
  });

  it('a failed message is "not synchronised yet", shows the reason and offers a retry; it is never described as saved', () => {
    const line = extractionLine(ex({ status: 'FAILED', errorMessage: 'The AI provider timed out.' }))!;
    expect(line.text).toBe('Not synchronised yet: The AI provider timed out.');
    expect(line.canRetry).toBe(true);
    expect(line.tone).toBe('danger');
    expect(line.text).not.toMatch(/understood|recorded|saved/i);
    const pending = extractionLine(ex({ status: 'PENDING' }))!;
    expect(pending.canRetry).toBe(true);
    expect(pending.text).toContain('Not synchronised yet');
  });

  it('statements waiting for a decision are counted; a message with only those has no "understood" line', () => {
    expect(extractionLine(ex({ changesApplied: 2, conflictsOpened: 1 }))?.decisionNote).toBe('1 statement waits for your decision');
    const only = extractionLine(ex({ changesApplied: 0, conflictsOpened: 3 }))!;
    expect(only.text).toBeNull();
    expect(only.decisionNote).toBe('3 statements wait for your decision');
  });

  it('an older message has no extraction and no status line', () => {
    expect(extractionLine(null)).toBeNull();
  });

  it('knows a message was kept when a send failed after the server stored it', () => {
    const before = [{ id: 'a' }];
    expect(turnWasKept(before, [{ id: 'a', role: 'USER', content: 'x' }, { id: 'b', role: 'USER', content: ' I earn 1800 ' }], 'I earn 1800')).toBe(true);
    expect(turnWasKept(before, [{ id: 'a', role: 'USER', content: 'x' }], 'I earn 1800')).toBe(false);
    expect(turnWasKept(before, [{ id: 'a', role: 'USER', content: 'I earn 1800' }], 'I earn 1800')).toBe(false); // an old identical message does not count
  });

  it('the retry calls post to the right endpoints and map the sheet that comes back', async () => {
    stubFetch(() => json({ extractions: [{ status: 'APPLIED', changesApplied: 1 }], decisionInput: sheet({ version: 8 }) }));
    const one = await agentApi.retryExtraction('c-1', 'm-1');
    expect(calls[0].url).toBe(`${API_BASE_URL}/agent/conversations/c-1/messages/m-1/extraction/retry`);
    expect(calls[0].init.method).toBe('POST');
    expect(one.extractions[0].status).toBe('APPLIED');
    expect(one.decisionInput.version).toBe(8);
    await agentApi.retryExtractions('c-1');
    expect(calls[1].url).toBe(`${API_BASE_URL}/agent/conversations/c-1/extractions/retry`);
    expect(calls[1].init.method).toBe('POST');
  });

  it('the history is a list of events', async () => {
    stubFetch(() => json([{ id: 'e-1', itemLabel: null, fieldKey: 'MONTHLY_INFLOW', action: 'SET', oldText: null, newText: '1800', source: 'CONVERSATION', sheetVersion: 2, createdAt: '2026-01-01T00:00:00Z' }]));
    const events = await agentApi.decisionInputHistory('c-1');
    expect(calls[0].url).toBe(`${API_BASE_URL}/agent/conversations/c-1/decision-input/history`);
    expect(events[0]).toMatchObject({ fieldKey: 'MONTHLY_INFLOW', newText: '1800', sheetVersion: 2 });
  });
});

describe('what can be calculated', () => {
  const metric = (key: string, status: string, over: Record<string, unknown> = {}) => ({ key, label: `Label ${key}`, status, reason: `reason ${key}`, needs: [`needs ${key}`], ...over });
  const coverage = toCoverage({
    metrics: [
      metric('WEEKLY_TIME_AVAILABLE', 'AVAILABLE'),
      metric('WEEKLY_TIME_REQUIRED', 'PARTIAL'),
      metric('MONTHLY_BALANCE', 'UNAVAILABLE'),
      metric('FINDING_DEADLINES', 'UNAVAILABLE'),
      metric('FINDING_DEPENDENCIES', 'UNAVAILABLE'),
      metric('FINDING_SCHEDULE_OVERLAP', 'UNAVAILABLE'),
      metric('FINDING_SCHEDULE_OVERLAP_PARTIAL', 'PARTIAL'),
    ],
    unknownInputs: [],
    assumptions: ['An assumption'],
    available: 1,
    partial: 2,
    unavailable: 4,
  });

  it('summarises the plain counts without a percentage or score', () => {
    expect(coverageSummary(coverage)).toBe('1 figure calculated, 2 partly, 4 not calculated');
    expect(coverageSummary(toCoverage({ available: 6, partial: 0, unavailable: 3 }))).toBe('6 figures calculated, 0 partly, 3 not calculated');
    expect(coverageSummary(coverage)).not.toMatch(/%|percent|confidence|score/i);
    expect(coverageSummary(null)).toBe('');
  });

  it('lists what is partly or not calculated, and hides the checks that merely do not apply', () => {
    expect(coverageShortfalls(coverage).map((m) => m.key)).toEqual(['WEEKLY_TIME_REQUIRED', 'MONTHLY_BALANCE', 'FINDING_SCHEDULE_OVERLAP_PARTIAL']);
    expect(hiddenCheckCount(coverage)).toBe(3);
    expect(coverageListed(coverage).map((m) => m.key)).toEqual(['WEEKLY_TIME_AVAILABLE', 'WEEKLY_TIME_REQUIRED', 'MONTHLY_BALANCE', 'FINDING_SCHEDULE_OVERLAP_PARTIAL']);
    expect(coverageShortfalls(coverage)[1]).toMatchObject({ label: 'Label MONTHLY_BALANCE', reason: 'reason MONTHLY_BALANCE', needs: ['needs MONTHLY_BALANCE'] });
    expect(coverageShortfalls(null)).toEqual([]);
  });

  it('a note appears when so little is recorded that analysis is thin, and the button stays allowed', () => {
    expect(analyzeNote({ canAnalyze: false })).toBe(SPARSE_NOTE);
    expect(analyzeNote({ canAnalyze: true })).toBeNull();
    expect(analyzeNote(null)).toBeNull();
  });
});

describe('running an analysis again', () => {
  it('repeats only a question the person typed; the decision objective is read again', () => {
    expect(objectiveForRerun('Should I take the job?', 'Should I take the job?')).toBeUndefined();
    expect(objectiveForRerun('Analysis of what is recorded', null)).toBeUndefined();
    expect(objectiveForRerun('  ', 'x')).toBeUndefined();
    expect(objectiveForRerun('Is the weekend job worth it?', 'Should I take the job?')).toBe('Is the weekend job worth it?');
    expect(objectiveForRerun('Is the weekend job worth it?', null)).toBe('Is the weekend job worth it?');
  });
});
