/*
 * The decision input: what the person has told Life Simulator about one decision (a persistent, structured record that
 * is separate from the chat), the status of the extraction that reads each chat message into it, and the request bodies
 * for the manual table. This file maps, labels and builds request bodies. It computes no plan figure, and it never
 * turns an empty or unknown value into 0.
 */
import { ApiError, errorMessage } from './api';
import { toCoverage, type DataCoverage } from './coverage';
import { bool, decimal, int, list, optStr, str, strings } from './readers';

/* ======================================================================= extraction of a chat message ======= */

export type ExtractionState = 'PENDING' | 'APPLIED' | 'NO_CHANGE' | 'FAILED';

export interface ExtractionView {
  runId: string | null;
  messageId: string | null;
  status: ExtractionState | string;
  attempts: number;
  changesApplied: number;
  conflictsOpened: number;
  rejectedCount: number;
  errorCode: string | null;
  errorMessage: string | null;
  summaries: string[];
  rejected: string[];
  notes: string[];
}

export const toExtraction = (r: any): ExtractionView => ({
  runId: optStr(r?.runId),
  messageId: optStr(r?.messageId),
  status: str(r?.status, 'PENDING'),
  attempts: int(r?.attempts),
  changesApplied: int(r?.changesApplied),
  conflictsOpened: int(r?.conflictsOpened),
  rejectedCount: int(r?.rejectedCount),
  errorCode: optStr(r?.errorCode),
  errorMessage: optStr(r?.errorMessage),
  summaries: strings(r?.summaries),
  rejected: strings(r?.rejected),
  notes: strings(r?.notes),
});

/** Older messages have no extraction at all: null, never an invented status. */
export const toExtractionOrNull = (r: any): ExtractionView | null => (r === null || r === undefined ? null : toExtraction(r));

export interface ExtractionLine {
  tone: 'success' | 'warning' | 'danger' | 'neutral';
  /** The main status sentence, or null when the only thing to say is that statements wait for a decision. */
  text: string | null;
  /** The message is not synchronised: nothing from it is saved yet, and it can be retried. */
  canRetry: boolean;
  /** "N statement(s) wait for your decision", or null. */
  decisionNote: string | null;
}

const plural = (n: number, one: string, many: string) => `${n} ${n === 1 ? one : many}`;

/** What to tell the person about one message. A failed extraction is never described as saved. */
export function extractionLine(e: ExtractionView | null): ExtractionLine | null {
  if (!e) return null;
  const decisionNote = e.conflictsOpened > 0 ? `${plural(e.conflictsOpened, 'statement waits', 'statements wait')} for your decision` : null;
  if (e.status === 'FAILED' || e.status === 'PENDING') {
    const why = e.errorMessage ?? (e.status === 'PENDING' ? 'this message has not been read yet.' : 'it could not be understood.');
    return { tone: e.status === 'FAILED' ? 'danger' : 'warning', text: `Not synchronised yet: ${why}`, canRetry: true, decisionNote };
  }
  if (e.status === 'APPLIED') {
    if (e.changesApplied > 0) return { tone: 'success', text: `Understood: ${plural(e.changesApplied, 'change', 'changes')} recorded`, canRetry: false, decisionNote };
    if (e.conflictsOpened > 0) return { tone: 'warning', text: null, canRetry: false, decisionNote };
    return { tone: 'neutral', text: 'Nothing to record', canRetry: false, decisionNote };
  }
  if (e.status === 'NO_CHANGE') return { tone: 'neutral', text: 'Nothing to record', canRetry: false, decisionNote };
  return { tone: 'neutral', text: `Status: ${e.status}`, canRetry: false, decisionNote };
}

/** True when a send failed after the server had already stored the message (it then shows up in the reloaded chat). */
export function turnWasKept(before: { id: string }[], after: { id: string; role: string; content: string }[], text: string): boolean {
  const known = new Set(before.map((m) => m.id));
  return after.some((m) => !known.has(m.id) && m.role === 'USER' && m.content.trim() === text.trim());
}

/* ======================================================================= the decision input sheet =========== */

export type FieldState = 'KNOWN' | 'UNKNOWN' | 'NOT_APPLICABLE' | 'NOT_SUPPLIED';
export type FieldType = 'NUMBER' | 'TEXT' | 'DATE';

export interface DecisionField {
  key: string;
  label: string;
  unit: string;
  type: FieldType | string;
  /** NOT_SUPPLIED means nothing was recorded yet. An explicit zero is KNOWN with number 0. */
  state: FieldState | string;
  number: number | null;
  text: string | null;
  date: string | null;
  certainty: 'CONFIRMED' | 'ESTIMATE' | 'ASSUMPTION' | string | null;
  source: 'CONVERSATION' | 'MANUAL' | 'IMPORTED' | string | null;
  evidence: string | null;
  updatedAt: string | null;
  writtenVersion: number | null;
  allowed: string[];
  help: string;
}

export interface DecisionItem {
  id: string;
  kind: string;
  name: string;
  fields: DecisionField[];
}

export interface DecisionConflict {
  id: string;
  itemId: string | null;
  itemLabel: string | null;
  fieldKey: string;
  fieldLabel: string;
  currentText: string;
  proposedText: string;
  reason: string;
  createdAt: string;
}

export interface SyncRun {
  id: string;
  messageId: string | null;
  status: string;
  attempts: number;
  errorCode: string | null;
  errorMessage: string | null;
  changesApplied: number;
  conflictsOpened: number;
  rejectedCount: number;
  updatedAt: string | null;
}

export interface SyncStatus {
  pending: number;
  failed: number;
  synchronised: number;
  problems: SyncRun[];
}

export interface DecisionInputSnapshot {
  id: string;
  conversationId: string;
  version: number;
  objective: string | null;
  objectiveSource: string | null;
  decisionType: string | null;
  /** ISO 4217 code of the amounts of this decision, as the person named it; null when never named. */
  currencyCode: string | null;
  decisionTypes: string[];
  fields: DecisionField[];
  items: DecisionItem[];
  conflicts: DecisionConflict[];
  sync: SyncStatus;
  coverage: DataCoverage | null;
  notes: string[];
  canAnalyze: boolean;
  updatedAt: string | null;
  /** The engine input contract of this decision, checked by the server (null from an older server). */
  readiness?: AnalysisReadiness | null;
}

export interface RequiredInput {
  key: string;
  label: string;
  state: string;
  satisfied: boolean;
  why: string;
}

/**
 * Whether Analyze now can run. `contract` SAVINGS_GOAL needs five inputs; GENERAL_PARTIAL calculates whatever is
 * recorded. `status`: NOTHING_RECORDED, NEEDS_INFORMATION or READY. Computed by the server, never here.
 */
export interface AnalysisReadiness {
  contract: string;
  status: string;
  ready: boolean;
  required: RequiredInput[];
  missing: RequiredInput[];
  message: string;
}

const toRequired = (r: any): RequiredInput => ({ key: str(r?.key), label: str(r?.label, str(r?.key)), state: str(r?.state, 'NOT_SUPPLIED'), satisfied: bool(r?.satisfied), why: str(r?.why) });

export const toReadiness = (r: any): AnalysisReadiness | null =>
  r
    ? { contract: str(r?.contract), status: str(r?.status), ready: bool(r?.ready), required: list(r?.required, toRequired), missing: list(r?.missing, toRequired), message: str(r?.message) }
    : null;

export interface DecisionEvent {
  id: string;
  itemLabel: string | null;
  fieldKey: string | null;
  action: string;
  oldText: string | null;
  newText: string | null;
  source: string | null;
  sheetVersion: number;
  createdAt: string;
}

export const toField = (r: any): DecisionField => ({
  key: str(r?.key),
  label: str(r?.label, str(r?.key)),
  unit: str(r?.unit, 'NONE'),
  type: str(r?.type, 'TEXT'),
  state: str(r?.state, 'NOT_SUPPLIED'),
  number: decimal(r?.number),
  text: optStr(r?.text),
  date: optStr(r?.date),
  certainty: optStr(r?.certainty),
  source: optStr(r?.source),
  evidence: optStr(r?.evidence),
  updatedAt: optStr(r?.updatedAt),
  writtenVersion: r?.writtenVersion === null || r?.writtenVersion === undefined ? null : int(r.writtenVersion),
  allowed: strings(r?.allowed),
  help: str(r?.help),
});

const toItem = (r: any): DecisionItem => ({ id: str(r?.id), kind: str(r?.kind), name: str(r?.name), fields: list(r?.fields, toField) });

const toConflict = (r: any): DecisionConflict => ({
  id: str(r?.id),
  itemId: optStr(r?.itemId),
  itemLabel: optStr(r?.itemLabel),
  fieldKey: str(r?.fieldKey),
  fieldLabel: str(r?.fieldLabel, str(r?.fieldKey)),
  currentText: str(r?.currentText),
  proposedText: str(r?.proposedText),
  reason: str(r?.reason),
  createdAt: str(r?.createdAt),
});

const toRun = (r: any): SyncRun => ({
  id: str(r?.id),
  messageId: optStr(r?.messageId),
  status: str(r?.status),
  attempts: int(r?.attempts),
  errorCode: optStr(r?.errorCode),
  errorMessage: optStr(r?.errorMessage),
  changesApplied: int(r?.changesApplied),
  conflictsOpened: int(r?.conflictsOpened),
  rejectedCount: int(r?.rejectedCount),
  updatedAt: optStr(r?.updatedAt),
});

export function toSnapshot(r: any): DecisionInputSnapshot {
  return {
    id: str(r?.id),
    conversationId: str(r?.conversationId),
    version: int(r?.version),
    objective: optStr(r?.objective),
    objectiveSource: optStr(r?.objectiveSource),
    decisionType: optStr(r?.decisionType),
    currencyCode: optStr(r?.currencyCode),
    decisionTypes: strings(r?.decisionTypes),
    fields: list(r?.fields, toField),
    items: list(r?.items, toItem),
    conflicts: list(r?.conflicts, toConflict),
    sync: { pending: int(r?.sync?.pending), failed: int(r?.sync?.failed), synchronised: int(r?.sync?.synchronised), problems: list(r?.sync?.problems, toRun) },
    coverage: toCoverage(r?.coverage),
    notes: strings(r?.notes),
    canAnalyze: bool(r?.canAnalyze),
    updatedAt: optStr(r?.updatedAt),
    readiness: toReadiness(r?.readiness),
  };
}

export const toEvent = (r: any): DecisionEvent => ({
  id: str(r?.id),
  itemLabel: optStr(r?.itemLabel),
  fieldKey: optStr(r?.fieldKey),
  action: str(r?.action),
  oldText: optStr(r?.oldText),
  newText: optStr(r?.newText),
  source: optStr(r?.source),
  sheetVersion: int(r?.sheetVersion),
  createdAt: str(r?.createdAt),
});

/** The reply of the two retry endpoints: what each retried extraction did, and the sheet as it is afterwards. */
export interface RetryResult {
  extractions: ExtractionView[];
  decisionInput: DecisionInputSnapshot;
}
export const toRetryResult = (r: any): RetryResult => ({ extractions: list(r?.extractions, toExtraction), decisionInput: toSnapshot(r?.decisionInput) });

/* ======================================================================= wording ============================ */

export const FIELD_STATE_LABEL: Record<string, string> = { KNOWN: 'Known', UNKNOWN: 'Unknown', NOT_APPLICABLE: 'Not applicable', NOT_SUPPLIED: 'Not recorded' };
export const fieldStateLabel = (state: string) => FIELD_STATE_LABEL[state] ?? state;

export const CERTAINTY_LABEL: Record<string, string> = { CONFIRMED: 'Confirmed', ESTIMATE: 'Estimate', ASSUMPTION: 'Assumption' };
export const certaintyLabel = (c: string) => CERTAINTY_LABEL[c] ?? c;

export const SOURCE_LABEL: Record<string, string> = { CONVERSATION: 'From conversation', MANUAL: 'Entered by you', IMPORTED: 'Imported' };
export const sourceLabel = (s: string) => SOURCE_LABEL[s] ?? s;

/** Money fields are monthly amounts unless the unit says otherwise; hours are per week. */
export const UNIT_SUFFIX: Record<string, string> = { HOURS_PER_WEEK: 'h/wk', MONEY_PER_MONTH: '/mo', MONEY: '', PERCENT: '%', PROBABILITY: '0 to 1', MONTHS: 'months', NONE: '' };
export const unitSuffix = (unit: string) => UNIT_SUFFIX[unit] ?? '';
export const isMoneyUnit = (unit: string) => unit === 'MONEY' || unit === 'MONEY_PER_MONTH';

export const DECISION_TYPE_LABEL: Record<string, string> = {
  JOB_CHANGE: 'Job change',
  MAJOR_PURCHASE: 'Major purchase',
  EDUCATION: 'Education',
  RELOCATION: 'Relocation',
  BUSINESS: 'Business',
  FINANCIAL_PLAN: 'Financial plan',
  TIME_MANAGEMENT: 'Time management',
  GENERAL: 'General',
  SAVINGS_GOAL: 'Savings goal',
};
export const decisionTypeLabel = (t: string) => DECISION_TYPE_LABEL[t] ?? t.replace(/_/g, ' ').toLowerCase();

export interface ItemSection {
  kind: string;
  title: string;
  singular: string;
  hint: string;
  placeholder: string;
}

/** The kinds of item a decision can hold (DecisionFields.ITEM_KINDS), in the order they are shown. */
export const ITEM_SECTIONS: ItemSection[] = [
  { kind: 'ALTERNATIVE', title: 'Alternatives', singular: 'alternative', hint: 'The options you are choosing between, each with the income, expenses and hours it would give you.', placeholder: 'e.g. Take the new job' },
  { kind: 'OBJECTIVE', title: 'Goals', singular: 'goal', hint: 'Things you want to achieve, with the time and money each needs.', placeholder: 'e.g. Finish my thesis' },
  { kind: 'COMMITMENT', title: 'Commitments', singular: 'commitment', hint: 'Time that is already spoken for every week.', placeholder: 'e.g. Part-time job' },
  { kind: 'RISK', title: 'Risks', singular: 'risk', hint: 'Things that may happen. Add a probability only if you know one.', placeholder: 'e.g. Rent increase' },
  { kind: 'CONSTRAINT', title: 'Constraints', singular: 'constraint', hint: 'Anything that limits the decision.', placeholder: 'e.g. Must stay in this city' },
  { kind: 'CIRCUMSTANCE', title: 'Circumstances', singular: 'circumstance', hint: 'Relevant facts about your situation.', placeholder: 'e.g. Lease ends in June' },
];

/** What the table shows in the input of a field: only a KNOWN value, otherwise empty. An unknown value is never shown as 0. */
export function fieldInputValue(f: Pick<DecisionField, 'state' | 'type' | 'number' | 'text' | 'date'>): string {
  if (f.state !== 'KNOWN') return '';
  if (f.type === 'NUMBER') return f.number === null ? '' : String(f.number);
  if (f.type === 'DATE') return f.date ?? '';
  return f.text ?? '';
}

/** The sentence a person reads for a field that holds a value (used in lists and history), or null when it holds none. */
export function fieldValueText(f: Pick<DecisionField, 'state' | 'type' | 'number' | 'text' | 'date'>): string | null {
  const v = fieldInputValue(f);
  return v === '' ? null : v;
}

/* ======================================================================= manual edits ======================= */

export type EditAction = 'SET' | 'MARK_UNKNOWN' | 'MARK_NOT_APPLICABLE' | 'CLEAR';
export type ManualCertainty = 'CONFIRMED' | 'ESTIMATE';

export interface FieldEditBody {
  itemId: string | null;
  field: string;
  action: EditAction;
  number?: number;
  text?: string;
  date?: string;
  certainty?: ManualCertainty;
}

export type EditResult = { ok: true; edit: FieldEditBody } | { ok: false; message: string };

const NUMBER_PATTERN = /^[+-]?(\d+(\.\d+)?|\.\d+)$/;
const DATE_PATTERN = /^\d{4}-\d{2}-\d{2}$/;

/**
 * A number typed by the person. Only a plain number is accepted: an empty box, spaces, a comma or text give null.
 * (A comma is refused rather than guessed: "1,800" could mean 1.8 or 1800.)
 */
export function parseNumberInput(raw: string): number | null {
  const t = raw.trim();
  if (!NUMBER_PATTERN.test(t)) return null;
  const n = Number(t);
  return Number.isFinite(n) ? n : null;
}

/**
 * The body of one edit. Setting a value needs an actual value: an empty input is refused here and is never sent as 0.
 * A typed "0" is a valid explicit zero. Marking unknown, not applicable or clearing sends no value at all.
 */
export function buildFieldEdit(args: {
  itemId: string | null;
  field: Pick<DecisionField, 'key' | 'label' | 'type' | 'allowed'>;
  action: EditAction;
  raw?: string;
  certainty?: ManualCertainty;
}): EditResult {
  const { itemId, field, action } = args;
  const base: FieldEditBody = { itemId, field: field.key, action };
  if (action !== 'SET') return { ok: true, edit: base };
  const raw = args.raw ?? '';
  const certainty: ManualCertainty = args.certainty ?? 'CONFIRMED';
  if (field.type === 'NUMBER') {
    if (raw.trim() === '') return { ok: false, message: `Enter a number for “${field.label}” first, or choose Mark unknown.` };
    const n = parseNumberInput(raw);
    if (n === null) return { ok: false, message: `“${field.label}” must be a plain number such as 1800 or 12.5 (use a dot for decimals, no thousands separators).` };
    return { ok: true, edit: { ...base, number: n, certainty } };
  }
  if (field.type === 'DATE') {
    const d = raw.trim();
    if (d === '') return { ok: false, message: `Choose a date for “${field.label}” first, or choose Mark unknown.` };
    if (!DATE_PATTERN.test(d)) return { ok: false, message: `“${field.label}” must be a date (YYYY-MM-DD).` };
    return { ok: true, edit: { ...base, date: d, certainty } };
  }
  const t = raw.trim();
  if (t === '') return { ok: false, message: `Enter a value for “${field.label}” first, or choose Mark unknown.` };
  if (field.allowed.length > 0 && !field.allowed.includes(t)) return { ok: false, message: `“${field.label}” must be one of: ${field.allowed.join(', ')}.` };
  return { ok: true, edit: { ...base, text: t, certainty } };
}

export interface ManualUpdateBody {
  expectedVersion: number;
  objective?: string;
  clearObjective?: boolean;
  decisionType?: string;
  currencyCode?: string;
  clearCurrency?: boolean;
  edits?: FieldEditBody[];
  addItems?: { kind: string; name: string }[];
  removeItems?: string[];
}

/**
 * The PUT body. {@code expectedVersion} is the sheet version the person was looking at and is always sent, so the server
 * can refuse (409) instead of overwriting something newer. Empty parts are left out.
 */
export function manualUpdateBody(expectedVersion: number, parts: Omit<ManualUpdateBody, 'expectedVersion'>): ManualUpdateBody {
  if (!Number.isFinite(expectedVersion)) throw new Error('The version of the decision inputs is unknown. Reload them first.');
  const body: ManualUpdateBody = { expectedVersion };
  if (parts.objective !== undefined && parts.objective.trim() !== '') body.objective = parts.objective.trim();
  if (parts.clearObjective) body.clearObjective = true;
  if (parts.decisionType) body.decisionType = parts.decisionType;
  if (parts.clearCurrency) body.clearCurrency = true;
  else if (parts.currencyCode && parts.currencyCode.trim()) body.currencyCode = parts.currencyCode.trim().toUpperCase();
  if (parts.edits && parts.edits.length) body.edits = parts.edits;
  const items = (parts.addItems ?? []).map((i) => ({ kind: i.kind, name: i.name.trim() })).filter((i) => i.name !== '');
  if (items.length) body.addItems = items;
  if (parts.removeItems && parts.removeItems.length) body.removeItems = parts.removeItems;
  return body;
}

export const CONFLICT_RESOLUTIONS = ['KEEP', 'ACCEPT'] as const;
export type ConflictResolutionChoice = (typeof CONFLICT_RESOLUTIONS)[number];

export function conflictResolutionBody(resolution: ConflictResolutionChoice, expectedVersion: number) {
  return { resolution, expectedVersion };
}

/* ======================================================================= errors ============================= */

export type DecisionInputProblem = 'STALE' | 'ALREADY_RESOLVED' | 'INVALID' | 'OTHER';

export const STALE_MESSAGE =
  'The decision inputs changed while you were editing (for example, a chat message was just understood). I loaded the current values. Nothing was overwritten, so please make your change again.';
export const ALREADY_RESOLVED_MESSAGE = 'That statement was already decided. I loaded the current values.';

export function classifyDecisionInputError(e: unknown): DecisionInputProblem {
  if (!(e instanceof ApiError)) return 'OTHER';
  if (e.status === 409 && e.code === 'DECISION_INPUT_STALE') return 'STALE';
  if (e.status === 409 && e.code === 'CONFLICT_RESOLVED') return 'ALREADY_RESOLVED';
  if (e.status === 400 && e.code === 'INVALID_DECISION_INPUT') return 'INVALID';
  return 'OTHER';
}

/** What to show after a failed edit, and whether the sheet must be reloaded because the person's view was out of date. */
export function describeDecisionInputError(e: unknown): { problem: DecisionInputProblem; message: string; reload: boolean } {
  const problem = classifyDecisionInputError(e);
  if (problem === 'STALE') return { problem, message: STALE_MESSAGE, reload: true };
  if (problem === 'ALREADY_RESOLVED') return { problem, message: ALREADY_RESOLVED_MESSAGE, reload: true };
  return { problem, message: errorMessage(e), reload: false };
}

/* ======================================================================= small decisions ==================== */

export const unsynchronisedCount = (s: Pick<SyncStatus, 'pending' | 'failed'>): number => s.pending + s.failed;

export const SPARSE_NOTE = 'Very little is recorded yet, so most figures will be listed as not calculated. Analyze now still works with whatever is recorded.';
/** A note for the Analyze now button; the button itself stays enabled. */
export const analyzeNote = (s: Pick<DecisionInputSnapshot, 'canAnalyze'> | null): string | null => (s && !s.canAnalyze ? SPARSE_NOTE : null);

/** The objective Life Simulator writes when nothing was typed and the sheet has none (LifeSimulatorAgent.resolveObjective). */
export const DEFAULT_OBJECTIVE_LABEL = 'Analysis of what is recorded';

/**
 * The objective to send when an analysis is run again: only text the person typed themselves. The decision objective of
 * the sheet (and the default label) are left to the server, so a changed objective is picked up.
 */
export function objectiveForRerun(analysisObjective: string, sheetObjective: string | null): string | undefined {
  const o = analysisObjective.trim();
  if (o === '' || o === DEFAULT_OBJECTIVE_LABEL) return undefined;
  if (sheetObjective !== null && o === sheetObjective.trim()) return undefined;
  return o;
}
