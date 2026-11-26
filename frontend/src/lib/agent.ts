/*
 * Client for the LifeSimulatorAgent, the AI provider settings, planning entities, decisions and reports
 * (/agent, /ai, /entities, /decisions). Personal accounts only: the demo workspace never calls any of these.
 * Every figure shown comes from the server; this file only maps and labels. It computes nothing.
 */
import { ApiError, apiRequest as request } from './api';
import { newClientRequestId, waitForTask } from './agentTask';
import { toCoverage, type DataCoverage } from './coverage';
import {
  toExtraction,
  toExtractionOrNull,
  toRetryResult,
  toSnapshot,
  toEvent,
  type ConflictResolutionChoice,
  type DecisionEvent,
  type DecisionInputSnapshot,
  type ExtractionView,
  type ManualUpdateBody,
  type RetryResult,
} from './decisionInput';
import { bool, decimal, int, list, optStr, str, strings } from './readers';

// Kept as an export of this module: other files import it from here.
export { decimal };

/* ======================================================================= AI providers ======================= */

export type ProviderType = 'GEMINI' | 'LM_STUDIO' | 'OPENAI_COMPATIBLE' | 'OPENROUTER';

export interface ProviderTypeSpec {
  value: ProviderType;
  label: string;
  hint: string;
  needsKey: boolean;
  needsUrl: boolean;
  /** A model id must be entered: the server has no default for this type. */
  needsModel: boolean;
  /** The address the server uses when the field is left empty. */
  defaultUrl: string;
  urlHint: string;
  modelHint: string;
}

/** Mirrors backend ProviderType and AiSettingsService.defaultModel: only Gemini has a default model. */
export const PROVIDER_TYPES: ProviderTypeSpec[] = [
  {
    value: 'GEMINI',
    label: 'Google Gemini',
    hint: 'Uses the Gemini API. A key is required. The base URL can stay empty.',
    needsKey: true,
    needsUrl: false,
    needsModel: false,
    defaultUrl: 'https://generativelanguage.googleapis.com/v1beta',
    urlHint: 'Leave empty for the official Gemini address.',
    modelHint: 'Pick one with “List models”, or type its name. Empty uses the default Gemini model.',
  },
  {
    value: 'LM_STUDIO',
    label: 'LM Studio (local)',
    hint: 'A local server, usually http://localhost:1234/v1. No key needed.',
    needsKey: false,
    needsUrl: true,
    needsModel: false,
    defaultUrl: 'http://localhost:1234/v1',
    urlHint: 'Local servers may use http. External hosts must use https. Private network addresses are refused.',
    modelHint: 'Pick one with “List models”, or type its name. Empty lets the server use the model it has loaded.',
  },
  {
    value: 'OPENAI_COMPATIBLE',
    label: 'OpenAI-compatible API',
    hint: 'Any server that speaks the chat-completions format. A key is required. External hosts must use https.',
    needsKey: true,
    needsUrl: true,
    needsModel: true,
    defaultUrl: 'https://api.openai.com/v1',
    urlHint: 'External hosts must use https. Private network addresses are refused.',
    modelHint: 'Required. There is no default model: pick one with “List models”, or type the model id your provider gives you.',
  },
  {
    value: 'OPENROUTER',
    label: 'OpenRouter',
    hint: 'OpenRouter speaks the chat-completions format. A key and one fixed model id are required.',
    needsKey: true,
    needsUrl: false,
    needsModel: true,
    defaultUrl: 'https://openrouter.ai/api/v1',
    urlHint: 'Leave empty for https://openrouter.ai/api/v1.',
    modelHint: 'Required: one fixed model id. Router ids that start with “openrouter/” choose between models, so the platform provider does not accept them.',
  },
];
export const providerLabel = (type: string | null | undefined) => PROVIDER_TYPES.find((p) => p.value === type)?.label ?? (type ? type : 'None');
export const providerSpec = (type: string | null | undefined): ProviderTypeSpec | undefined => PROVIDER_TYPES.find((p) => p.value === type);

/** "openrouter/free", "openrouter/auto" and the like pick a model on their own. The platform provider needs one fixed model. */
export const isModelRouterId = (model: string | null | undefined): boolean => (model ?? '').trim().toLowerCase().startsWith('openrouter/');

/** The two places an answer can come from. */
export const sourceName = (source: string | null | undefined): string => (source === 'PERSONAL' ? 'My Custom AI' : 'System AI');

/**
 * Whether a connection test needs the key typed again. The server reuses the saved key only for the type and address it was
 * saved for, so a changed type or address (or no saved key) needs a key for this address.
 */
export function needsKeyForThisAddress(a: {
  type: string;
  baseUrl: string;
  apiKey: string;
  savedType: string | null;
  savedBaseUrl: string | null;
  savedKeySet: boolean;
}): boolean {
  const spec = providerSpec(a.type);
  if (!spec || !spec.needsKey || a.apiKey.trim() !== '') return false;
  if (!a.savedKeySet) return true;
  const typedUrl = a.baseUrl.trim();
  const effectiveSaved = a.savedBaseUrl?.trim() || providerSpec(a.savedType)?.defaultUrl || '';
  const sameType = a.savedType === a.type;
  const sameAddress = sameType && (typedUrl === '' || typedUrl === effectiveSaved);
  return !sameAddress;
}

export type ProviderState = 'READY' | 'UNAVAILABLE' | 'UNKNOWN' | 'NOT_CONFIGURED';

export interface SelectedProvider {
  source: 'SYSTEM' | 'PERSONAL' | string;
  providerType: string | null;
  protocol: string | null;
  model: string | null;
  state: ProviderState | string;
  message: string;
}

export interface AiStatus {
  selected: SelectedProvider;
  fallbackPolicy: 'NONE' | 'SYSTEM' | string;
  systemAvailable: boolean;
  personalConfigured: boolean;
  secretStorageAvailable: boolean;
  canEditSystem: boolean;
  message: string;
}

export interface SystemProvider {
  canEdit: boolean;
  managedBy: string;
  configured: boolean;
  providerType: string | null;
  protocol: string | null;
  model: string | null;
  state: string;
  message: string;
  baseUrl: string | null;
  timeoutSeconds: number | null;
  apiKeySet: boolean | null;
  secretStorageAvailable: boolean;
}

export interface PersonalProvider {
  providerMode: 'SYSTEM' | 'PERSONAL' | string;
  fallbackPolicy: 'NONE' | 'SYSTEM' | string;
  configured: boolean;
  providerType: string | null;
  protocol: string | null;
  baseUrl: string | null;
  model: string | null;
  apiKeySet: boolean;
  timeoutSeconds: number;
  state: string;
  message: string;
  secretStorageAvailable: boolean;
}

export interface ModelOption {
  id: string;
  displayName: string;
  supportsGeneration: boolean;
}

export interface ProviderTest {
  ok: boolean;
  state: string;
  message: string;
  providerType: string | null;
  model: string | null;
  latencyMillis: number | null;
  models: ModelOption[];
}

export interface ProviderDraft {
  providerType?: string;
  baseUrl?: string;
  model?: string;
  apiKey?: string;
  timeoutSeconds?: number;
}

const toModel = (r: any): ModelOption => ({ id: str(r?.id), displayName: str(r?.displayName, str(r?.id)), supportsGeneration: r?.supportsGeneration !== false });

export function toAiStatus(r: any): AiStatus {
  const s = r?.selected ?? {};
  return {
    selected: {
      source: str(s.source, 'SYSTEM'),
      providerType: optStr(s.providerType),
      protocol: optStr(s.protocol),
      model: optStr(s.model),
      state: str(s.state, 'NOT_CONFIGURED'),
      message: str(s.message),
    },
    fallbackPolicy: str(r?.fallbackPolicy, 'NONE'),
    systemAvailable: bool(r?.systemAvailable),
    personalConfigured: bool(r?.personalConfigured),
    secretStorageAvailable: bool(r?.secretStorageAvailable),
    canEditSystem: bool(r?.canEditSystem),
    message: str(r?.message),
  };
}

export function toSystemProvider(r: any): SystemProvider {
  return {
    canEdit: bool(r?.canEdit),
    managedBy: str(r?.managedBy),
    configured: bool(r?.configured),
    providerType: optStr(r?.providerType),
    protocol: optStr(r?.protocol),
    model: optStr(r?.model),
    state: str(r?.state, 'NOT_CONFIGURED'),
    message: str(r?.message),
    baseUrl: optStr(r?.baseUrl),
    timeoutSeconds: r?.timeoutSeconds === null || r?.timeoutSeconds === undefined ? null : int(r.timeoutSeconds),
    apiKeySet: r?.apiKeySet === null || r?.apiKeySet === undefined ? null : bool(r.apiKeySet),
    secretStorageAvailable: bool(r?.secretStorageAvailable),
  };
}

export function toPersonalProvider(r: any): PersonalProvider {
  return {
    providerMode: str(r?.providerMode, 'SYSTEM'),
    fallbackPolicy: str(r?.fallbackPolicy, 'NONE'),
    configured: bool(r?.configured),
    providerType: optStr(r?.providerType),
    protocol: optStr(r?.protocol),
    baseUrl: optStr(r?.baseUrl),
    model: optStr(r?.model),
    apiKeySet: bool(r?.apiKeySet),
    timeoutSeconds: int(r?.timeoutSeconds, 60),
    state: str(r?.state, 'NOT_CONFIGURED'),
    message: str(r?.message),
    secretStorageAvailable: bool(r?.secretStorageAvailable),
  };
}

export function toProviderTest(r: any): ProviderTest {
  return {
    ok: bool(r?.ok),
    state: str(r?.state),
    message: str(r?.message),
    providerType: optStr(r?.providerType),
    model: optStr(r?.model),
    latencyMillis: decimal(r?.latencyMillis),
    models: list(r?.models, toModel),
  };
}

/** Which provider (System AI or My Custom AI), which type and which model, as one phrase. */
export function describeProvider(p: { source: string | null | undefined; providerType: string | null | undefined; model: string | null | undefined }): string {
  // When the server did not say which side answered, no side is claimed.
  const side = p.source ? `${sourceName(p.source)}: ` : '';
  return `${side}${providerLabel(p.providerType)}${p.model ? ` · ${p.model}` : ''}`;
}

/** What the signed-in user should be told about the AI that will answer, in plain words. Never claims more than the server said. */
export function providerBanner(status: AiStatus | null): { tone: 'success' | 'warning' | 'danger' | 'neutral'; title: string; detail: string } {
  if (!status) return { tone: 'neutral', title: 'Checking the AI provider', detail: '' };
  const s = status.selected;
  if (s.state === 'NOT_CONFIGURED') {
    return {
      tone: 'warning',
      title: `${sourceName(s.source)} is not set up`,
      detail: `${s.message || 'Nothing is configured.'} Life Simulator still works: the deterministic engine answers every calculation.`,
    };
  }
  const who = describeProvider(s);
  if (s.state === 'UNAVAILABLE') {
    return {
      tone: 'danger',
      title: `${providerLabel(s.providerType)} (${sourceName(s.source)}) is not answering`,
      detail: `${who}. ${s.message}${status.fallbackPolicy === 'SYSTEM' ? ' If it fails, System AI is used instead and you are told so.' : ''}`,
    };
  }
  if (s.state === 'READY') return { tone: 'success', title: `${sourceName(s.source)} answered the last request`, detail: who };
  return { tone: 'neutral', title: `${sourceName(s.source)} is set up, not tried yet`, detail: `${who}. Use "Test connection" in Settings to check it.` };
}

/* ======================================================================= Agent chat ========================= */

export interface MissingInfo {
  field: string;
  severity: 'REQUIRED' | 'OPTIONAL' | 'QUALITY' | string;
  question: string;
}

export interface OperationView {
  id: string;
  opType: string;
  status: string;
  certainty: string;
  summary: string;
  resultRef: string | null;
  message: string | null;
  createdAt: string;
  resolvedAt: string | null;
}

export interface MessageView {
  id: string;
  role: 'USER' | 'ASSISTANT' | string;
  content: string;
  createdAt: string;
  /** Only older conversations carry operations and questions; new messages never do. */
  operations: OperationView[];
  questions: MissingInfo[];
  /** What reading this user message into the decision input did. Null for assistant messages and for older messages. */
  extraction: ExtractionView | null;
}

export interface Conversation {
  id: string;
  entityId: string | null;
  title: string;
  createdAt: string;
  updatedAt: string;
  messageCount: number;
}

export interface ConversationDetail {
  conversation: Conversation;
  messages: MessageView[];
  pendingOperations: OperationView[];
  /** The task still answering a message (PENDING or PROCESSING), or the latest one if it FAILED; null otherwise. */
  activeTask?: TaskView | null;
}

/** What the model understood in its coordinated answer, after validation. `readiness` is the server's own verdict. */
export interface TurnUnderstanding {
  objective: string | null;
  decisionType: string | null;
  missingInformation: MissingInfo[];
  ambiguities: string[];
  clarificationQuestions: string[];
  modelReadiness: string | null;
  readiness: string | null;
  promptLayer: string | null;
}

/** The durable task that answers one message. `turn` is the answer once COMPLETED; a FAILED task applied nothing. */
export interface TaskView {
  taskId: string;
  conversationId: string;
  userMessageId: string;
  status: string;
  attempts: number;
  errorCode: string | null;
  errorMessage: string | null;
  retryable: boolean;
  createdAt: string | null;
  startedAt: string | null;
  completedAt: string | null;
  turn: TurnResponse | null;
}

export interface ProviderUsage {
  providerUsed: boolean;
  source: string | null;
  providerType: string | null;
  model: string | null;
  fallbackUsed: boolean;
  fallbackReason: string | null;
  statusMessage: string | null;
}

/**
 * One message and its answer. ONE coordinated AI request produced both the visible reply (`reply`, written by
 * `provider`) and the update of the decision input (`extraction`). While the answer is still being prepared the server
 * returns `taskStatus` PENDING or PROCESSING with a `taskId` and no reply: poll the task (see agentTask.ts).
 */
export interface TurnResponse {
  conversationId: string;
  userMessageId: string;
  assistantMessageId: string;
  reply: string;
  provider: ProviderUsage;
  extraction: ExtractionView;
  extractionProvider: ProviderUsage;
  decisionInputVersion: number;
  canAnalyze: boolean;
  warnings: string[];
  taskId: string | null;
  taskStatus: string;
  understanding: TurnUnderstanding | null;
}

const toMissing = (r: any): MissingInfo => ({ field: str(r?.field), severity: str(r?.severity, 'OPTIONAL'), question: str(r?.question) });

export const toOperation = (r: any): OperationView => ({
  id: str(r?.id),
  opType: str(r?.opType),
  status: str(r?.status),
  certainty: str(r?.certainty),
  summary: str(r?.summary),
  resultRef: optStr(r?.resultRef),
  message: optStr(r?.message),
  createdAt: str(r?.createdAt),
  resolvedAt: optStr(r?.resolvedAt),
});

const toMessage = (r: any): MessageView => ({
  id: str(r?.id),
  role: str(r?.role),
  content: str(r?.content),
  createdAt: str(r?.createdAt),
  operations: list(r?.operations, toOperation),
  questions: list(r?.questions, toMissing),
  extraction: toExtractionOrNull(r?.extraction),
});

const toConversation = (r: any): Conversation => ({
  id: str(r?.id),
  entityId: optStr(r?.entityId),
  title: str(r?.title, 'Conversation'),
  createdAt: str(r?.createdAt),
  updatedAt: str(r?.updatedAt),
  messageCount: int(r?.messageCount),
});

export const toProviderUsage = (r: any): ProviderUsage => ({
  providerUsed: bool(r?.providerUsed),
  source: optStr(r?.source),
  providerType: optStr(r?.providerType),
  model: optStr(r?.model),
  fallbackUsed: bool(r?.fallbackUsed),
  fallbackReason: optStr(r?.fallbackReason),
  statusMessage: optStr(r?.statusMessage),
});

export const toTurn = (r: any): TurnResponse => ({
  conversationId: str(r?.conversationId),
  userMessageId: str(r?.userMessageId),
  assistantMessageId: str(r?.assistantMessageId),
  reply: str(r?.reply),
  provider: toProviderUsage(r?.provider),
  // An answer without an extraction is treated as "not synchronised", never as "understood".
  extraction: toExtraction(r?.extraction ?? { status: 'PENDING', messageId: r?.userMessageId }),
  extractionProvider: toProviderUsage(r?.extractionProvider),
  decisionInputVersion: int(r?.decisionInputVersion),
  canAnalyze: bool(r?.canAnalyze),
  warnings: strings(r?.warnings),
  taskId: optStr(r?.taskId),
  // An older server answered synchronously: a turn with a reply is complete.
  taskStatus: str(r?.taskStatus, r?.reply ? 'COMPLETED' : 'PENDING'),
  understanding: r?.understanding
    ? {
        objective: optStr(r.understanding.objective),
        decisionType: optStr(r.understanding.decisionType),
        missingInformation: list(r.understanding.missingInformation, toMissing),
        ambiguities: strings(r.understanding.ambiguities),
        clarificationQuestions: strings(r.understanding.clarificationQuestions),
        modelReadiness: optStr(r.understanding.modelReadiness),
        readiness: optStr(r.understanding.readiness),
        promptLayer: optStr(r.understanding.promptLayer),
      }
    : null,
});

export const toTask = (r: any): TaskView => ({
  taskId: str(r?.taskId),
  conversationId: str(r?.conversationId),
  userMessageId: str(r?.userMessageId),
  status: str(r?.status, 'PENDING'),
  attempts: int(r?.attempts),
  errorCode: optStr(r?.errorCode),
  errorMessage: optStr(r?.errorMessage),
  retryable: bool(r?.retryable),
  createdAt: optStr(r?.createdAt),
  startedAt: optStr(r?.startedAt),
  completedAt: optStr(r?.completedAt),
  turn: r?.turn ? toTurn(r.turn) : null,
});

/** A pending operation waits for the user. Everything else is already decided. */
export const isPending = (o: OperationView) => o.status === 'PENDING_CONFIRMATION';

export const OPERATION_STATUS_LABEL: Record<string, string> = {
  APPLIED: 'Saved',
  PENDING_CONFIRMATION: 'Waiting for your confirmation',
  REJECTED: 'Rejected',
  SKIPPED_DUPLICATE: 'Already saved, skipped',
  FAILED: 'Not saved',
  EXPIRED: 'Expired',
};
export const operationStatusLabel = (status: string) => OPERATION_STATUS_LABEL[status] ?? status;

export const operationTone = (status: string): 'success' | 'warning' | 'danger' | 'neutral' =>
  status === 'APPLIED' ? 'success' : status === 'PENDING_CONFIRMATION' ? 'warning' : status === 'FAILED' ? 'danger' : 'neutral';

/* ======================================================================= Analysis =========================== */

export interface StepView {
  tool: string;
  capability: string;
  status: string;
  message: string | null;
  data: any;
}

export interface Narrative {
  summary: string;
  keyFindings: string[];
  recommendations: string[];
  assumptions: string[];
  limitations: string[];
  followUpQuestions: string[];
}

export interface Analysis {
  analysisId: string;
  decisionId: string | null;
  version: number | null;
  entityId: string | null;
  entityKind: string;
  entityName: string;
  objective: string;
  status: 'COMPLETED' | 'PARTIAL' | 'NEEDS_CLARIFICATION' | string;
  capability: string;
  planSource: string;
  provider: ProviderUsage;
  steps: StepView[];
  narrativeSource: 'AI' | 'DETERMINISTIC' | string;
  narrative: Narrative;
  narrativeNote: string | null;
  assumptions: string[];
  missingInformation: MissingInfo[];
  clarification: string | null;
  warnings: string[];
  engineVersion: string;
  promptVersion: string;
  contractVersion: string;
  createdAt: string;
  /** What could and could not be calculated from what was supplied. Null for analyses stored before this existed. */
  coverage: DataCoverage | null;
  /** The decision input sheet this analysis read, and the version of it; null when it used the saved plan. */
  decisionInputId: string | null;
  decisionInputVersion: number | null;
  /** True when the inputs changed since; null when that cannot be told (never read as "not outdated"). */
  stale: boolean | null;
  staleReason: string | null;
}

export interface AnalysisSummary {
  id: string;
  decisionId: string | null;
  version: number | null;
  entityId: string | null;
  objective: string;
  capability: string;
  planSource: string;
  providerLabel: string;
  engineVersion: string;
  createdAt: string;
}

/** The longest chat message and the longest analysis objective the server accepts: one limit for both (AgentDtos.MAX_TEXT_LENGTH). */
export const AGENT_TEXT_LIMIT = 4000;

export interface AnalyzeInput {
  /** Optional: with a conversation the server uses the decision objective of the decision input when this is blank. At most AGENT_TEXT_LIMIT characters. */
  objective?: string;
  entityId?: string | null;
  conversationId?: string | null;
  decisionId?: string | null;
  decisionTitle?: string;
  useAi?: boolean;
  /** An analysis the person built themselves (see builder.ts). The server validates it exactly like an AI plan. */
  steps?: { tool: string; args: Record<string, unknown> }[];
  /** One id per Analyze now click: a repeated request returns the analysis already made instead of a second one. */
  clientRequestId?: string;
}

const toStep = (r: any): StepView => ({ tool: str(r?.tool), capability: str(r?.capability), status: str(r?.status), message: optStr(r?.message), data: r?.data ?? null });

export function toAnalysis(r: any): Analysis {
  const n = r?.narrative?.content ?? {};
  return {
    analysisId: str(r?.analysisId),
    decisionId: optStr(r?.decisionId),
    version: r?.version === null || r?.version === undefined ? null : int(r.version),
    entityId: optStr(r?.entityId),
    entityKind: str(r?.entityKind, 'INDIVIDUAL'),
    entityName: str(r?.entityName),
    objective: str(r?.objective),
    status: str(r?.status, 'COMPLETED'),
    capability: str(r?.capability),
    planSource: str(r?.planSource),
    provider: toProviderUsage(r?.provider),
    steps: list(r?.steps, toStep),
    narrativeSource: str(r?.narrative?.source, 'DETERMINISTIC'),
    narrative: {
      summary: str(n.summary),
      keyFindings: strings(n.keyFindings),
      recommendations: strings(n.recommendations),
      assumptions: strings(n.assumptions),
      limitations: strings(n.limitations),
      followUpQuestions: strings(n.followUpQuestions),
    },
    narrativeNote: optStr(r?.narrative?.note),
    assumptions: strings(r?.assumptions),
    missingInformation: list(r?.missingInformation, toMissing),
    clarification: optStr(r?.clarification),
    warnings: strings(r?.warnings),
    engineVersion: str(r?.engineVersion),
    promptVersion: str(r?.promptVersion),
    contractVersion: str(r?.contractVersion),
    createdAt: str(r?.createdAt),
    coverage: toCoverage(r?.coverage),
    decisionInputId: optStr(r?.decisionInputId),
    decisionInputVersion: r?.decisionInputVersion === null || r?.decisionInputVersion === undefined ? null : int(r.decisionInputVersion),
    stale: typeof r?.stale === 'boolean' ? r.stale : null,
    staleReason: optStr(r?.staleReason),
  };
}

export const toAnalysisSummary = (r: any): AnalysisSummary => ({
  id: str(r?.id),
  decisionId: optStr(r?.decisionId),
  version: r?.version === null || r?.version === undefined ? null : int(r.version),
  entityId: optStr(r?.entityId),
  objective: str(r?.objective),
  capability: str(r?.capability),
  planSource: str(r?.planSource),
  providerLabel: str(r?.providerLabel),
  engineVersion: str(r?.engineVersion),
  createdAt: str(r?.createdAt),
});

/** Where the plan and the explanation came from, so the page never implies AI was involved when it was not. */
export function sourceSummary(a: Pick<Analysis, 'planSource' | 'narrativeSource' | 'provider'>): string {
  const plan =
    a.planSource === 'AI'
      ? 'AI-proposed plan, checked by the backend'
      : a.planSource === 'DIRECT'
        ? 'analysis you built yourself (no AI planned it)'
        : a.planSource === 'DECISION_INPUT'
          ? 'Built from your decision inputs (no AI planned it)'
          : 'built-in plan (no AI)';
  const text = a.narrativeSource === 'AI' ? 'AI explanation, every number verified' : 'deterministic explanation';
  const prov = a.provider.providerUsed ? `${describeProvider(a.provider)}${a.provider.fallbackUsed ? ' (fallback to System AI)' : ''}` : 'no AI provider answered';
  return `${plan}; ${text}; ${prov}.`;
}

export const STEP_LABEL: Record<string, string> = {
  get_entity_summary: 'Current plan',
  run_simulation: 'What-if simulation',
  compare_alternatives: 'Compare alternatives',
  project_trajectory: 'Long-term trajectory',
  analyze_risk: 'Risk and uncertainty',
  prioritize_goals: 'Goal prioritisation',
  get_decision_history: 'Decision history',
  build_report: 'Report',
};
export const stepLabel = (tool: string) => STEP_LABEL[tool] ?? tool;

export const CAPABILITY_LABEL: Record<string, string> = {
  AI_REASONING_COPILOT: 'AI Reasoning Copilot',
  ADVANCED_DECISION_INTELLIGENCE: 'Advanced Decision Intelligence',
  PERSONAL_DECISION_SIMULATION: 'Personal Decision Simulation',
  INDEPENDENT_PRODUCT_ARCHITECTURE: 'Independent Product Architecture',
  LONG_TERM_TRAJECTORY_SIMULATION: 'Long-Term Trajectory Simulation',
  RISK_UNCERTAINTY_ANALYSIS: 'Risk & Uncertainty Analysis',
  GOAL_OPTIMIZATION_PRIORITIZATION: 'Goal Optimization & Prioritization',
  DECISION_HISTORY_LEARNING: 'Decision History & Learning',
  DECISION_REPORTS_INSIGHTS: 'Decision Reports & Insights',
};
export const capabilityLabel = (id: string) => CAPABILITY_LABEL[id] ?? id;

/* ---------- capability contract ---------- */

export interface CapabilityInfo {
  id: string;
  name: string;
  description: string;
  status: 'IMPLEMENTED' | 'PARTIALLY_IMPLEMENTED' | 'PLANNED' | 'UNAVAILABLE' | string;
  tools: string[];
  limitations: string[];
}

export interface CapabilityContractView {
  contractVersion: string;
  capabilities: CapabilityInfo[];
  entityTypes: string[];
}

export function toContract(r: any): CapabilityContractView {
  return {
    contractVersion: str(r?.contractVersion),
    capabilities: list(r?.capabilities, (c) => ({
      id: str(c?.id),
      name: str(c?.name),
      description: str(c?.description),
      status: str(c?.status),
      tools: strings(c?.tools),
      limitations: strings(c?.limitations),
    })),
    entityTypes: strings(r?.entityTypes),
  };
}

/* ======================================================================= Entities =========================== */

export type EntityType = 'COMPANY' | 'PLATFORM';
export const ENTITY_TYPES: { value: EntityType; label: string; hint: string }[] = [
  { value: 'COMPANY', label: 'Company', hint: 'A business: staff hours, revenue and costs, projects.' },
  { value: 'PLATFORM', label: 'Digital platform', hint: 'A product or service: capacity, subscription income, hosting costs, roadmap items.' },
];

export interface PlanEntity {
  id: string;
  entityType: EntityType | string;
  name: string;
  description: string;
  itemCount: number;
  createdAt: string;
  updatedAt: string;
}

export type ItemKind = 'OBJECTIVE' | 'COMMITMENT' | 'CAPACITY' | 'INFLOW' | 'OUTFLOW' | 'RESERVE' | 'RISK';
export const ITEM_KINDS: { value: ItemKind; label: string; hint: string; fields: ('amount' | 'hours' | 'priority' | 'status' | 'targetDate' | 'progressPercent' | 'probability')[] }[] = [
  { value: 'OBJECTIVE', label: 'Objective', hint: 'A goal, project or roadmap item.', fields: ['hours', 'amount', 'priority', 'status', 'targetDate', 'progressPercent'] },
  { value: 'COMMITMENT', label: 'Commitment', hint: 'Effort already spoken for, in hours per week.', fields: ['hours'] },
  { value: 'CAPACITY', label: 'Capacity', hint: 'Effort available, in hours per week.', fields: ['hours'] },
  { value: 'INFLOW', label: 'Money in', hint: 'Revenue or income, per month.', fields: ['amount'] },
  { value: 'OUTFLOW', label: 'Money out', hint: 'A cost, per month.', fields: ['amount'] },
  { value: 'RESERVE', label: 'Reserve target', hint: 'The cash buffer you want to hold.', fields: ['amount'] },
  { value: 'RISK', label: 'Risk', hint: 'Something that may happen. Add a probability only if you know one.', fields: ['probability', 'amount', 'hours'] },
];

export interface EntityItem {
  id: string;
  entityId: string;
  kind: ItemKind | string;
  name: string;
  amount: number | null;
  hours: number | null;
  priority: string | null;
  status: string | null;
  targetDate: string | null;
  progressPercent: number | null;
  probability: number | null;
  dependsOnItemId: string | null;
  certainty: string | null;
  notes: string | null;
}

export interface EntityItemInput {
  kind: string;
  name: string;
  amount?: number | null;
  hours?: number | null;
  priority?: string | null;
  status?: string | null;
  targetDate?: string | null;
  progressPercent?: number | null;
  probability?: number | null;
  dependsOnItemId?: string | null;
  certainty?: string | null;
  notes?: string | null;
}

export const ITEM_CERTAINTIES: { value: string; label: string }[] = [
  { value: 'CONFIRMED', label: 'Confirmed' },
  { value: 'ESTIMATE', label: 'Estimate' },
  { value: 'PREFERENCE', label: 'Preference' },
  { value: 'ASSUMPTION', label: 'Assumption' },
];

export const toEntity = (r: any): PlanEntity => ({
  id: str(r?.id),
  entityType: str(r?.entityType),
  name: str(r?.name),
  description: str(r?.description),
  itemCount: int(r?.itemCount),
  createdAt: str(r?.createdAt),
  updatedAt: str(r?.updatedAt),
});

export const toItem = (r: any): EntityItem => ({
  id: str(r?.id),
  entityId: str(r?.entityId),
  kind: str(r?.kind),
  name: str(r?.name),
  amount: decimal(r?.amount),
  hours: decimal(r?.hours),
  priority: optStr(r?.priority),
  status: optStr(r?.status),
  targetDate: optStr(r?.targetDate),
  progressPercent: decimal(r?.progressPercent),
  probability: decimal(r?.probability),
  dependsOnItemId: optStr(r?.dependsOnItemId),
  certainty: optStr(r?.certainty),
  notes: optStr(r?.notes),
});

/** Request body for an item: only the fields that apply to its kind are sent; blank means "not given", never 0. */
export function itemBody(i: EntityItemInput) {
  const spec = ITEM_KINDS.find((k) => k.value === i.kind);
  const allowed = new Set<string>(spec?.fields ?? []);
  const pick = <T,>(key: string, value: T | null | undefined) => (allowed.has(key) && value !== undefined && value !== null && (value as unknown) !== '' ? value : null);
  return {
    kind: i.kind,
    name: i.name.trim(),
    amount: pick('amount', i.amount),
    hours: pick('hours', i.hours),
    priority: pick('priority', i.priority),
    status: pick('status', i.status),
    targetDate: pick('targetDate', i.targetDate),
    progressPercent: pick('progressPercent', i.progressPercent),
    probability: pick('probability', i.probability),
    dependsOnItemId: i.kind === 'OBJECTIVE' && i.dependsOnItemId ? i.dependsOnItemId : null,
    certainty: i.certainty || null,
    notes: i.notes?.trim() ? i.notes.trim() : null,
  };
}

/* ======================================================================= Decisions & reports ================ */

export interface Decision {
  id: string;
  entityId: string | null;
  title: string;
  question: string;
  status: 'OPEN' | 'DECIDED' | 'REVIEWED' | 'ARCHIVED' | string;
  chosenAlternative: string | null;
  rationale: string | null;
  decidedAt: string | null;
  createdAt: string;
  updatedAt: string;
  analysisCount: number;
  outcomeCount: number;
}

export interface Outcome {
  id: string;
  metric: string;
  planned: number | null;
  actual: number | null;
  error: number | null;
  note: string | null;
  recordedAt: string;
  plannedSource: string | null;
}

export interface AccuracyRow {
  metric: string;
  samples: number;
  meanAbsoluteError: number | null;
  bias: number | null;
}

export interface Accuracy {
  decisionsWithOutcomes: number;
  comparableOutcomes: number;
  rows: AccuracyRow[];
  notes: string[];
}

export interface DecisionDetail {
  decision: Decision;
  analyses: AnalysisSummary[];
  outcomes: Outcome[];
  accuracy: Accuracy;
}

export const OUTCOME_METRICS: { value: string; label: string; unit: 'money' | 'hours' | 'count' }[] = [
  { value: 'MONTHLY_INFLOW', label: 'Monthly money in', unit: 'money' },
  { value: 'MONTHLY_OUTFLOW', label: 'Monthly money out', unit: 'money' },
  { value: 'MONTHLY_BALANCE', label: 'Monthly balance', unit: 'money' },
  { value: 'WEEKLY_TIME_BALANCE', label: 'Weekly time balance', unit: 'hours' },
  { value: 'CONFLICT_COUNT', label: 'Number of conflicts', unit: 'count' },
  { value: 'OBJECTIVE_COST', label: 'Cost of the objectives', unit: 'money' },
];
export const metricLabel = (m: string) => OUTCOME_METRICS.find((x) => x.value === m)?.label ?? m;

export const toDecision = (r: any): Decision => ({
  id: str(r?.id),
  entityId: optStr(r?.entityId),
  title: str(r?.title),
  question: str(r?.question),
  status: str(r?.status, 'OPEN'),
  chosenAlternative: optStr(r?.chosenAlternative),
  rationale: optStr(r?.rationale),
  decidedAt: optStr(r?.decidedAt),
  createdAt: str(r?.createdAt),
  updatedAt: str(r?.updatedAt),
  analysisCount: int(r?.analysisCount),
  outcomeCount: int(r?.outcomeCount),
});

export const toOutcome = (r: any): Outcome => ({
  id: str(r?.id),
  metric: str(r?.metric),
  planned: decimal(r?.planned),
  actual: decimal(r?.actual),
  error: decimal(r?.error),
  note: optStr(r?.note),
  recordedAt: str(r?.recordedAt),
  plannedSource: optStr(r?.plannedSource),
});

export const toAccuracy = (r: any): Accuracy => ({
  decisionsWithOutcomes: int(r?.decisionsWithOutcomes),
  comparableOutcomes: int(r?.comparableOutcomes),
  rows: list(r?.rows, (x) => ({ metric: str(x?.metric), samples: int(x?.samples), meanAbsoluteError: decimal(x?.meanAbsoluteError), bias: decimal(x?.bias) })),
  notes: strings(r?.notes),
});

export const toDecisionDetail = (r: any): DecisionDetail => ({
  decision: toDecision(r?.decision),
  analyses: list(r?.analyses, toAnalysisSummary),
  outcomes: list(r?.outcomes, toOutcome),
  accuracy: toAccuracy(r?.accuracy),
});

export interface ReportSection {
  id: string;
  title: string;
  rows: { label: string; value: string }[];
  notes: string[];
}

export interface Report {
  title: string;
  subject: string;
  objective: string;
  engineVersion: string;
  promptVersion: string | null;
  createdAt: string;
  sections: ReportSection[];
  insights: string[];
  assumptions: string[];
  limitations: string[];
}

export const toReport = (r: any): Report => ({
  title: str(r?.title, 'Report'),
  subject: str(r?.subject),
  objective: str(r?.objective),
  engineVersion: str(r?.engineVersion),
  promptVersion: optStr(r?.promptVersion),
  createdAt: str(r?.createdAt),
  sections: list(r?.sections, (s) => ({
    id: str(s?.id),
    title: str(s?.title),
    rows: list(s?.rows, (x) => ({ label: str(x?.label), value: str(x?.value) })),
    notes: strings(s?.notes),
  })),
  insights: strings(r?.insights),
  assumptions: strings(r?.assumptions),
  limitations: strings(r?.limitations),
});

/* ======================================================================= Endpoints ========================== */

/** A body with a `null` apiKey keeps the stored key; `clearApiKey` removes it. Keys are write-only: no response ever contains one. */
export function systemProviderBody(d: { providerType: string; baseUrl: string; model: string; apiKey: string; clearApiKey: boolean; timeoutSeconds: number }) {
  return {
    providerType: d.providerType,
    baseUrl: d.baseUrl.trim() || null,
    model: d.model.trim() || null,
    apiKey: d.apiKey.trim() ? d.apiKey.trim() : null,
    clearApiKey: d.clearApiKey,
    timeoutSeconds: d.timeoutSeconds,
  };
}

export function personalProviderBody(d: {
  providerMode: string;
  fallbackPolicy: string;
  providerType: string;
  baseUrl: string;
  model: string;
  apiKey: string;
  clearApiKey: boolean;
  timeoutSeconds: number;
}) {
  return {
    providerMode: d.providerMode,
    fallbackPolicy: d.fallbackPolicy,
    providerType: d.providerType || null,
    baseUrl: d.baseUrl.trim() || null,
    model: d.model.trim() || null,
    apiKey: d.apiKey.trim() ? d.apiKey.trim() : null,
    clearApiKey: d.clearApiKey,
    timeoutSeconds: d.timeoutSeconds,
  };
}

/**
 * Chooses which provider answers (System AI or My Custom AI) and nothing else: the body carries only `providerMode` (and
 * the fallback choice when it is given), never the type, address, model or key, so the server does not re-check the saved
 * custom address and the saved provider stays exactly as it was.
 */
export function providerModeBody(mode: 'SYSTEM' | 'PERSONAL', fallbackPolicy?: 'NONE' | 'SYSTEM') {
  return fallbackPolicy ? { providerMode: mode, fallbackPolicy } : { providerMode: mode };
}

const draftBody = (d: ProviderDraft = {}) => ({
  providerType: d.providerType || null,
  baseUrl: d.baseUrl?.trim() || null,
  model: d.model?.trim() || null,
  apiKey: d.apiKey?.trim() || null,
  timeoutSeconds: d.timeoutSeconds ?? null,
});

export const agentApi = {
  // AiProviderController
  aiStatus: async () => toAiStatus(await request('GET', '/ai/status')),
  testSelected: async () => toProviderTest(await request('POST', '/ai/test')),
  systemProvider: async () => toSystemProvider(await request('GET', '/ai/system')),
  saveSystemProvider: async (b: ReturnType<typeof systemProviderBody>) => toSystemProvider(await request('PUT', '/ai/system', b)),
  resetSystemProvider: async () => toSystemProvider(await request('DELETE', '/ai/system')),
  testSystemProvider: async (d?: ProviderDraft) => toProviderTest(await request('POST', '/ai/system/test', draftBody(d))),
  systemModels: async (d?: ProviderDraft) => toProviderTest(await request('POST', '/ai/system/models', draftBody(d))),
  personalProvider: async () => toPersonalProvider(await request('GET', '/ai/personal')),
  savePersonalProvider: async (b: ReturnType<typeof personalProviderBody>) => toPersonalProvider(await request('PUT', '/ai/personal', b)),
  /** Takes effect at once. Answers 400 PROVIDER_TYPE_REQUIRED when "PERSONAL" is chosen before a custom provider was saved. */
  switchProviderMode: async (mode: 'SYSTEM' | 'PERSONAL', fallbackPolicy?: 'NONE' | 'SYSTEM') =>
    toPersonalProvider(await request('PUT', '/ai/personal', providerModeBody(mode, fallbackPolicy))),
  deletePersonalProvider: async () => toPersonalProvider(await request('DELETE', '/ai/personal')),
  testPersonalProvider: async (d?: ProviderDraft) => toProviderTest(await request('POST', '/ai/personal/test', draftBody(d))),
  personalModels: async (d?: ProviderDraft) => toProviderTest(await request('POST', '/ai/personal/models', draftBody(d))),

  // AgentController
  capabilities: async () => toContract(await request('GET', '/agent/capabilities')),
  conversations: async () => list(await request<any[]>('GET', '/agent/conversations'), toConversation),
  createConversation: async (entityId?: string | null) => toConversation(await request('POST', '/agent/conversations', entityId ? { entityId } : {})),
  conversation: async (id: string): Promise<ConversationDetail> => {
    const r: any = await request('GET', `/agent/conversations/${id}`);
    return {
      conversation: toConversation(r?.conversation),
      messages: list(r?.messages, toMessage),
      pendingOperations: list(r?.pendingOperations, toOperation),
      activeTask: r?.activeTask ? toTask(r.activeTask) : null,
    };
  },
  deleteConversation: (id: string) => request<void>('DELETE', `/agent/conversations/${id}`),
  /**
   * Stores the message and starts its answer. The server waits up to `waitSeconds` for a fast answer; otherwise the
   * result has `taskStatus` PENDING or PROCESSING and the task must be polled. `clientRequestId` makes a repeated send
   * of the same message (after a dropped connection) return the same task instead of a duplicate.
   */
  sendMessage: async (conversationId: string, message: string, clientRequestId: string, waitSeconds = 10) =>
    toTurn(await request('POST', `/agent/conversations/${conversationId}/messages?wait=${waitSeconds}`, { message, clientRequestId })),
  task: async (taskId: string) => toTask(await request('GET', `/agent/tasks/${taskId}`)),
  retryTask: async (taskId: string) => toTask(await request('POST', `/agent/tasks/${taskId}/retry`)),
  /** Sends and waits until the answer is there (no threshold message); for callers that need the finished turn. */
  say: async (conversationId: string, message: string): Promise<TurnResponse> => {
    const first = toTurn(await request('POST', `/agent/conversations/${conversationId}/messages`, { message, clientRequestId: newClientRequestId() }));
    if (first.taskStatus === 'COMPLETED' || !first.taskId) return first;
    const done = await waitForTask(first.taskId, { fetchTask: async (id) => toTask(await request('GET', `/agent/tasks/${id}`)) });
    if (done.status === 'COMPLETED' && done.turn) return done.turn;
    throw new ApiError(502, done.errorCode ?? 'AGENT_TASK_ERROR', done.errorMessage ?? 'The answer could not be completed.');
  },
  confirmOperation: async (id: string) => toOperation(await request('POST', `/agent/operations/${id}/confirm`)),
  rejectOperation: async (id: string) => toOperation(await request('POST', `/agent/operations/${id}/reject`)),
  /** The decision input of a conversation: what the person has told Life Simulator, kept apart from the chat. */
  decisionInput: async (id: string): Promise<DecisionInputSnapshot> => toSnapshot(await request('GET', `/agent/conversations/${id}/decision-input`)),
  /** Manual edits. Always built with `manualUpdateBody` so the version the person was looking at is sent. 409 DECISION_INPUT_STALE: reload. */
  updateDecisionInput: async (id: string, body: ManualUpdateBody): Promise<DecisionInputSnapshot> =>
    toSnapshot(await request('PUT', `/agent/conversations/${id}/decision-input`, body)),
  resolveConflict: async (id: string, conflictId: string, resolution: ConflictResolutionChoice, expectedVersion: number): Promise<DecisionInputSnapshot> =>
    toSnapshot(await request('POST', `/agent/conversations/${id}/decision-input/conflicts/${conflictId}/resolve`, { resolution, expectedVersion })),
  decisionInputHistory: async (id: string): Promise<DecisionEvent[]> => list(await request<any[]>('GET', `/agent/conversations/${id}/decision-input/history`), toEvent),
  retryExtractions: async (id: string): Promise<RetryResult> => toRetryResult(await request('POST', `/agent/conversations/${id}/extractions/retry`)),
  retryExtraction: async (id: string, messageId: string): Promise<RetryResult> =>
    toRetryResult(await request('POST', `/agent/conversations/${id}/messages/${messageId}/extraction/retry`)),
  analyze: async (b: AnalyzeInput) =>
    toAnalysis(
      await request('POST', '/agent/analyze', {
        objective: b.objective?.trim() ? b.objective.trim() : null,
        entityId: b.entityId || null,
        conversationId: b.conversationId || null,
        decisionId: b.decisionId || null,
        decisionTitle: b.decisionTitle?.trim() || null,
        useAi: b.useAi ?? true,
        steps: b.steps && b.steps.length ? b.steps : null,
        clientRequestId: b.clientRequestId || null,
      }),
    ),
  analyses: async (limit = 20) => list(await request<any[]>('GET', `/agent/analyses?limit=${limit}`), toAnalysisSummary),
  analysis: async (id: string) => toAnalysis(await request('GET', `/agent/analyses/${id}`)),
  report: async (analysisId: string) => toReport(await request('GET', `/agent/analyses/${analysisId}/report`)),

  // PlanningEntityController
  entities: async () => list(await request<any[]>('GET', '/entities'), toEntity),
  createEntity: async (b: { name: string; entityType: string; description: string }) => toEntity(await request('POST', '/entities', { ...b, name: b.name.trim() })),
  updateEntity: async (id: string, b: { name: string; entityType: string; description: string }) => toEntity(await request('PUT', `/entities/${id}`, { ...b, name: b.name.trim() })),
  deleteEntity: (id: string) => request<void>('DELETE', `/entities/${id}`),
  items: async (entityId: string) => list(await request<any[]>('GET', `/entities/${entityId}/items`), toItem),
  createItem: async (entityId: string, i: EntityItemInput) => toItem(await request('POST', `/entities/${entityId}/items`, itemBody(i))),
  updateItem: async (entityId: string, itemId: string, i: EntityItemInput) => toItem(await request('PUT', `/entities/${entityId}/items/${itemId}`, itemBody(i))),
  deleteItem: (entityId: string, itemId: string) => request<void>('DELETE', `/entities/${entityId}/items/${itemId}`),

  // DecisionController
  decisions: async () => list(await request<any[]>('GET', '/decisions'), toDecision),
  createDecision: async (b: { title: string; question: string; entityId?: string | null }) =>
    toDecision(await request('POST', '/decisions', { title: b.title.trim(), question: b.question.trim() || null, entityId: b.entityId || null })),
  decision: async (id: string) => toDecisionDetail(await request('GET', `/decisions/${id}`)),
  decide: async (id: string, b: { chosenAlternative: string; rationale: string }) =>
    toDecision(await request('POST', `/decisions/${id}/decide`, { chosenAlternative: b.chosenAlternative.trim(), rationale: b.rationale.trim() || null })),
  reviewDecision: async (id: string) => toDecision(await request('POST', `/decisions/${id}/review`)),
  archiveDecision: async (id: string) => toDecision(await request('POST', `/decisions/${id}/archive`)),
  recordOutcome: async (id: string, b: { metric: string; planned: number | null; actual: number; note: string }) =>
    toOutcome(await request('POST', `/decisions/${id}/outcomes`, { metric: b.metric, planned: b.planned, actual: b.actual, note: b.note.trim() || null })),
  deleteDecision: (id: string) => request<void>('DELETE', `/decisions/${id}`),
  accuracy: async () => toAccuracy(await request('GET', '/decisions/accuracy')),
};

/**
 * The conversation an analysis was made from. A stored analysis names the decision input it read but not the conversation,
 * so the most recent conversations of the same subject are asked for their decision input and the ids are compared.
 * Null when the analysis did not use a decision input or none of them matches.
 */
export async function findConversationOfAnalysis(a: Pick<Analysis, 'decisionInputId' | 'entityId'>, limit = 8): Promise<string | null> {
  if (!a.decisionInputId) return null;
  const all = await agentApi.conversations();
  const candidates = all
    .filter((c) => c.entityId === a.entityId)
    .sort((x, y) => y.updatedAt.localeCompare(x.updatedAt))
    .slice(0, limit);
  for (const c of candidates) {
    const sheet = await agentApi.decisionInput(c.id);
    if (sheet.id === a.decisionInputId) return c.id;
  }
  return null;
}

/** URL of a stored report in the given format. The session cookie authorises it; nothing is recalculated. */
export function reportUrl(base: string, analysisId: string, format: 'json' | 'csv' | 'html') {
  return `${base}/agent/analyses/${encodeURIComponent(analysisId)}/report?format=${format}`;
}

/** Downloads a report file with the session cookie (a plain link would not be allowed to read the response). */
export async function downloadReport(base: string, analysisId: string, format: 'csv' | 'html'): Promise<void> {
  const response = await fetch(reportUrl(base, analysisId, format), { credentials: 'include' });
  if (!response.ok) throw new Error(`The report could not be downloaded (${response.status}).`);
  const blob = await response.blob();
  const href = URL.createObjectURL(blob);
  const a = document.createElement('a');
  a.href = href;
  a.download = `life-simulator-report.${format}`;
  document.body.appendChild(a);
  a.click();
  a.remove();
  setTimeout(() => URL.revokeObjectURL(href), 1000);
}
