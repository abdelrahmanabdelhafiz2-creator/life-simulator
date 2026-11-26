import assert from 'node:assert/strict';
import fs from 'node:fs';

// Contract smoke test: every backend endpoint the app relies on is wired in api.ts and every domain rule and
// scenario field exists in the shared types. It checks wiring only. Behaviour (calculations, mapping, request
// lifecycle) is covered by the Vitest suites in this folder (`pnpm test:unit`).
const apiSrc = fs.readFileSync(new URL('../src/lib/api.ts', import.meta.url), 'utf8');
const calcSrc = fs.readFileSync(new URL('../src/lib/calc.ts', import.meta.url), 'utf8');
const typesSrc = fs.readFileSync(new URL('../src/lib/types.ts', import.meta.url), 'utf8');

let assertions = 0;
const check = (condition, message) => {
  assert.ok(condition, message);
  assertions += 1;
};

const requiredEndpoints = [
  '/auth/csrf', '/auth/register', '/auth/login', '/auth/logout', '/auth/change-password',
  '/auth/recovery/start', '/auth/recovery/verify', '/auth/recovery/reset-password',
  '/security-questions', '/users/me', '/users/me/preferences', '/users/me/delete',
  '/goals', '/milestones', '/dependencies', '/schedule-events',
  '/income', '/expenses', '/budget/summary', '/scenarios/evaluate',
  '/scenarios', '/assistant/status', '/assistant/interpret',
];
for (const ep of requiredEndpoints) {
  check(apiSrc.includes(ep), `Missing endpoint integration in api.ts: ${ep}`);
}

// Saving a scenario is ONE request that carries the name and all values (server transaction). The per-field
// endpoints still exist on the server, but the client must not use them to save: a failure between several writes
// used to leave a half-saved scenario whose name then blocked every retry.
check(!apiSrc.includes('/modifications'), 'api.ts must not save scenarios through the per-field /modifications endpoints');
check(apiSrc.includes('scenarioBody(name, values)'), 'createScenario / updateScenario must send name and values together via scenarioBody');
check(apiSrc.includes("request('POST', '/scenarios', scenarioBody"), 'createScenario must POST /scenarios once');
check(apiSrc.includes('request(\'PUT\', `/scenarios/${id}`, scenarioBody'), 'updateScenario must PUT /scenarios/{id} once');

// Personal mode must not fall back to browser-computed money totals when the server summary is missing.
const workspaceSrc = fs.readFileSync(new URL('../src/state/workspace.tsx', import.meta.url), 'utf8');
check(workspaceSrc.includes('data.serverBudget ?? UNAVAILABLE_BUDGET'), 'workspace.tsx must use the unavailable placeholder, not client totals, in personal mode');

const requiredConflictTypes = [
  'TIME_DEFICIT', 'COMPETING_PRIORITIES', 'BUDGET_CONSTRAINT',
  'GOAL_BUDGET_EXCEEDS_AVAILABLE', 'PAST_DEADLINE', 'GOAL_DEPENDENCY', 'SCHEDULE_OVERLAP',
];
for (const ct of requiredConflictTypes) {
  check(typesSrc.includes(ct) && calcSrc.includes(ct), `Missing conflict rule ${ct}`);
}

const requiredScenarioFields = [
  'AVAILABLE_WEEKLY_HOURS', 'REQUIRED_GOAL_HOURS', 'MONTHLY_INCOME', 'MONTHLY_EXPENSES', 'SAVINGS_TARGET',
];
for (const sf of requiredScenarioFields) {
  check(typesSrc.includes(sf), `Missing scenario field ${sf}`);
}

// ---- LifeSimulatorAgent client (agent.ts): every call maps onto a real controller mapping ----------------------------
const read = (rel) => fs.readFileSync(new URL(rel, import.meta.url), 'utf8');
const agentSrc = read('../src/lib/agent.ts');
const controllers = {
  agent: read('../../backend/src/main/java/com/novaris/lifesimulator/controller/AgentController.java'),
  ai: read('../../backend/src/main/java/com/novaris/lifesimulator/controller/AiProviderController.java'),
  entities: read('../../backend/src/main/java/com/novaris/lifesimulator/controller/PlanningEntityController.java'),
  decisions: read('../../backend/src/main/java/com/novaris/lifesimulator/controller/DecisionController.java'),
};
// [controller, HTTP method, path as written in agent.ts after the base, mapping the controller must declare]
const agentCalls = [
  ['ai', 'GET', "'/ai/status'", '@GetMapping("/status")'],
  ['ai', 'POST', "'/ai/test'", '@PostMapping("/test")'],
  ['ai', 'GET', "'/ai/system'", '@GetMapping("/system")'],
  ['ai', 'PUT', "'/ai/system'", '@PutMapping("/system")'],
  ['ai', 'DELETE', "'/ai/system'", '@DeleteMapping("/system")'],
  ['ai', 'POST', "'/ai/system/test'", '@PostMapping("/system/test")'],
  ['ai', 'POST', "'/ai/system/models'", '@PostMapping("/system/models")'],
  ['ai', 'GET', "'/ai/personal'", '@GetMapping("/personal")'],
  ['ai', 'PUT', "'/ai/personal'", '@PutMapping("/personal")'],
  ['ai', 'DELETE', "'/ai/personal'", '@DeleteMapping("/personal")'],
  ['ai', 'POST', "'/ai/personal/test'", '@PostMapping("/personal/test")'],
  ['ai', 'POST', "'/ai/personal/models'", '@PostMapping("/personal/models")'],
  ['agent', 'GET', "'/agent/capabilities'", '@GetMapping("/capabilities")'],
  ['agent', 'GET', "'/agent/conversations'", '@GetMapping("/conversations")'],
  ['agent', 'POST', "'/agent/conversations'", '@PostMapping("/conversations")'],
  ['agent', 'GET', '`/agent/conversations/${id}`', '@GetMapping("/conversations/{id}")'],
  ['agent', 'DELETE', '`/agent/conversations/${id}`', '@DeleteMapping("/conversations/{id}")'],
  ['agent', 'POST', '`/agent/conversations/${conversationId}/messages`', '@PostMapping("/conversations/{id}/messages")'],
  ['agent', 'POST', '`/agent/conversations/${conversationId}/messages?wait=${waitSeconds}`', '@PostMapping("/conversations/{id}/messages")'],
  // The durable task that answers a message: polled until it finishes, retried when it failed.
  ['agent', 'GET', '`/agent/tasks/${taskId}`', '@GetMapping("/tasks/{taskId}")'],
  ['agent', 'POST', '`/agent/tasks/${taskId}/retry`', '@PostMapping("/tasks/{taskId}/retry")'],
  // The decision input (what the person has told the Agent, kept apart from the chat) and the retry of unread messages.
  ['agent', 'GET', '`/agent/conversations/${id}/decision-input`', '@GetMapping("/conversations/{id}/decision-input")'],
  ['agent', 'PUT', '`/agent/conversations/${id}/decision-input`', '@PutMapping("/conversations/{id}/decision-input")'],
  ['agent', 'POST', '`/agent/conversations/${id}/decision-input/conflicts/${conflictId}/resolve`', '@PostMapping("/conversations/{id}/decision-input/conflicts/{conflictId}/resolve")'],
  ['agent', 'GET', '`/agent/conversations/${id}/decision-input/history`', '@GetMapping("/conversations/{id}/decision-input/history")'],
  ['agent', 'POST', '`/agent/conversations/${id}/extractions/retry`', '@PostMapping("/conversations/{id}/extractions/retry")'],
  ['agent', 'POST', '`/agent/conversations/${id}/messages/${messageId}/extraction/retry`', '@PostMapping("/conversations/{id}/messages/{messageId}/extraction/retry")'],
  ['agent', 'POST', '`/agent/operations/${id}/confirm`', '@PostMapping("/operations/{id}/confirm")'],
  ['agent', 'POST', '`/agent/operations/${id}/reject`', '@PostMapping("/operations/{id}/reject")'],
  ['agent', 'POST', "'/agent/analyze'", '@PostMapping("/analyze")'],
  ['agent', 'GET', '`/agent/analyses?limit=${limit}`', '@GetMapping("/analyses")'],
  ['agent', 'GET', '`/agent/analyses/${id}`', '@GetMapping("/analyses/{id}")'],
  ['agent', 'GET', '`/agent/analyses/${analysisId}/report`', '@GetMapping("/analyses/{id}/report")'],
  ['entities', 'GET', "'/entities'", '@GetMapping'],
  ['entities', 'POST', "'/entities'", '@PostMapping'],
  ['entities', 'PUT', '`/entities/${id}`', '@PutMapping("/{id}")'],
  ['entities', 'DELETE', '`/entities/${id}`', '@DeleteMapping("/{id}")'],
  ['entities', 'GET', '`/entities/${entityId}/items`', '@GetMapping("/{id}/items")'],
  ['entities', 'POST', '`/entities/${entityId}/items`', '@PostMapping("/{id}/items")'],
  ['entities', 'PUT', '`/entities/${entityId}/items/${itemId}`', '@PutMapping("/{id}/items/{itemId}")'],
  ['entities', 'DELETE', '`/entities/${entityId}/items/${itemId}`', '@DeleteMapping("/{id}/items/{itemId}")'],
  ['decisions', 'GET', "'/decisions'", '@GetMapping'],
  ['decisions', 'POST', "'/decisions'", '@PostMapping'],
  ['decisions', 'GET', "'/decisions/accuracy'", '@GetMapping("/accuracy")'],
  ['decisions', 'GET', '`/decisions/${id}`', '@GetMapping("/{id}")'],
  ['decisions', 'POST', '`/decisions/${id}/decide`', '@PostMapping("/{id}/decide")'],
  ['decisions', 'POST', '`/decisions/${id}/review`', '@PostMapping("/{id}/review")'],
  ['decisions', 'POST', '`/decisions/${id}/archive`', '@PostMapping("/{id}/archive")'],
  ['decisions', 'POST', '`/decisions/${id}/outcomes`', '@PostMapping("/{id}/outcomes")'],
  ['decisions', 'DELETE', '`/decisions/${id}`', '@DeleteMapping("/{id}")'],
];
for (const [controller, method, path, mapping] of agentCalls) {
  check(agentSrc.includes(`request('${method}', ${path}`) || agentSrc.includes(`request<any[]>('${method}', ${path}`) || agentSrc.includes(`request<void>('${method}', ${path}`),
    `agent.ts must call ${method} ${path}`);
  check(controllers[controller].includes(mapping), `${controller} controller must declare ${mapping}`);
}

// ---- trust boundaries of the Agent screens -------------------------------------------------------------------------
// ---- The builder offers exactly what the engine accepts: no change type or criterion drifts out of step -----------------
const builderSrc = read('../src/lib/builder.ts');
const changeJava = read('../../backend/src/main/java/com/novaris/lifesimulator/service/simulation/Change.java');
const enumBody = /public enum ChangeType \{([\s\S]*?)\n\t\}/.exec(changeJava)?.[1] ?? '';
const javaChangeTypes = [...enumBody.matchAll(/^\s*([A-Z][A-Z_]+),?\s*$/gm)].map((m) => m[1]);
check(javaChangeTypes.length >= 19, `expected the backend change types to be found, got ${javaChangeTypes.length}`);
for (const type of javaChangeTypes) check(builderSrc.includes(`type: '${type}'`), `builder.ts must offer the change type ${type}`);
const scorerJava = read('../../backend/src/main/java/com/novaris/lifesimulator/service/simulation/DecisionScorer.java');
const javaCriteria = [...scorerJava.matchAll(/public static final String [A-Z_]+ = "([A-Z_]+)";/g)].map((m) => m[1]);
check(javaCriteria.length === 8, `expected eight comparison criteria in DecisionScorer, got ${javaCriteria.length}`);
for (const key of javaCriteria) check(builderSrc.includes(`key: '${key}'`), `builder.ts must offer the criterion ${key}`);

const screens = ['../src/lib/builder.ts', '../src/components/domain/AnalysisBuilder.tsx', '../src/pages/Analysis.tsx', '../src/pages/Decisions.tsx', '../src/pages/Entities.tsx', '../src/pages/assistant/AgentPanel.tsx',
  '../src/pages/settings/AiProviders.tsx', '../src/components/domain/AnalysisResult.tsx', '../src/lib/analysisView.ts', '../src/lib/agent.ts',
  '../src/lib/decisionInput.ts', '../src/lib/coverage.ts', '../src/lib/readers.ts', '../src/components/domain/DecisionInputPanel.tsx', '../src/components/domain/ExtractionStatus.tsx'];
for (const file of screens) {
  const src = read(file);
  check(!src.includes('dangerouslySetInnerHTML'), `${file} must not inject HTML: model and user text is shown as text only`);
  check(!/localStorage|sessionStorage/.test(src), `${file} must not store anything in the browser: Agent data lives on the server`);
  check(!/from '@\/lib\/calc'|from '\.\/calc'|from '\.\.\/lib\/calc'/.test(src), `${file} must not use the browser demo engine: every figure comes from the server`);
}
check(!/apiKey\s*:\s*r\??\.apiKey/.test(agentSrc), 'agent.ts must never copy an API key out of a response');
check(agentSrc.includes('Keys are write-only'), 'agent.ts must document that API keys are write-only');

// ---- the dual-prompt chat and the decision input: the client reads exactly what the backend sends -----------------------
const dtos = {
  agent: read('../../backend/src/main/java/com/novaris/lifesimulator/dto/agent/AgentDtos.java'),
  input: read('../../backend/src/main/java/com/novaris/lifesimulator/dto/decision/DecisionInputDtos.java'),
  simulation: read('../../backend/src/main/java/com/novaris/lifesimulator/dto/simulation/SimulationDtos.java'),
  ai: read('../../backend/src/main/java/com/novaris/lifesimulator/dto/ai/AiProviderDtos.java'),
};
const decisionSrc = read('../src/lib/decisionInput.ts');
const coverageSrc = read('../src/lib/coverage.ts');

/** The component names of a Java record (comments and annotations ignored). */
function recordComponents(javaSrc, name) {
  const clean = javaSrc.replace(/\/\*[\s\S]*?\*\//g, '').replace(/\/\/.*$/gm, '');
  const start = clean.indexOf(`record ${name}(`);
  if (start < 0) return [];
  let depth = 0;
  let end = -1;
  for (let i = clean.indexOf('(', start); i < clean.length; i++) {
    if (clean[i] === '(') depth++;
    if (clean[i] === ')' && --depth === 0) { end = i; break; }
  }
  const body = clean.slice(clean.indexOf('(', start) + 1, end);
  const parts = [];
  let current = '';
  let nesting = 0;
  for (const ch of body) {
    if (ch === '(' || ch === '<') nesting++;
    if (ch === ')' || ch === '>') nesting--;
    if (ch === ',' && nesting === 0) { parts.push(current); current = ''; } else current += ch;
  }
  parts.push(current);
  return parts.map((p) => p.trim().split(/\s+/).pop()).filter(Boolean);
}
const reads = (tsSrc, field) => new RegExp(`\\?\\.${field}\\b|\\br\\.${field}\\b`).test(tsSrc);

// [Java file, record, source that maps it, fields the client deliberately does not keep]
const responseRecords = [
  ['agent', 'TurnResponse', agentSrc, []],
  ['agent', 'MessageView', agentSrc, []],
  ['agent', 'AnalysisResponse', agentSrc, ['plan']],
  ['agent', 'ExtractionView', decisionSrc, []],
  ['input', 'SnapshotView', decisionSrc, []],
  ['input', 'FieldView', decisionSrc, []],
  ['input', 'ItemView', decisionSrc, []],
  ['input', 'ConflictView', decisionSrc, []],
  ['input', 'SyncView', decisionSrc, []],
  ['input', 'RunView', decisionSrc, []],
  ['input', 'EventView', decisionSrc, []],
  ['simulation', 'DataCoverage', coverageSrc, []],
  ['simulation', 'MetricStatus', coverageSrc, []],
];
for (const [file, record, tsSrc, ignored] of responseRecords) {
  const fields = recordComponents(dtos[file], record);
  check(fields.length > 0, `could not read the Java record ${record}`);
  for (const f of fields.filter((x) => !ignored.includes(x))) check(reads(tsSrc, f), `the client must read ${record}.${f}`);
}
// Request bodies: every field the backend accepts is one the client can send, and nothing else is invented.
const requestRecords = [
  ['input', 'ManualUpdate', decisionSrc], ['input', 'FieldEdit', decisionSrc], ['input', 'ItemAdd', decisionSrc], ['input', 'ConflictResolution', decisionSrc],
];
for (const [file, record, tsSrc] of requestRecords) {
  for (const f of recordComponents(dtos[file], record)) check(new RegExp(`\\b${f}\\??:`).test(tsSrc) || new RegExp(`\\b${f}\\b`).test(tsSrc), `the client must be able to send ${record}.${f}`);
}
for (const f of recordComponents(dtos.agent, 'AnalyzeRequest')) check(new RegExp(`\\b${f}:`).test(agentSrc), `analyze must send ${f}`);
check(recordComponents(dtos.agent, 'MessageRequest').join() === 'message,clientRequestId' && agentSrc.includes('{ message, clientRequestId }'),
  'a chat message is posted as { message, clientRequestId } only (the id makes a repeated send return the same task)');
// The durable task that answers a message: TaskView is read field by field, and the turn carries its task id and status.
for (const f of recordComponents(dtos.agent, 'TaskView')) check(new RegExp(`\\b${f}:`).test(agentSrc), `the client must read TaskView.${f}`);
for (const f of ['taskId', 'taskStatus', 'understanding']) check(new RegExp(`\\b${f}:`).test(agentSrc), `the client must read TurnResponse.${f}`);
// The provider switch sends only keys that PersonalProviderRequest has, and nothing but the mode and the fallback.
const personalKeys = recordComponents(dtos.ai, 'PersonalProviderRequest');
const modeBody = /export function providerModeBody[\s\S]*?\n\}/.exec(agentSrc)?.[0] ?? '';
check(modeBody.includes('providerMode') && modeBody.includes('fallbackPolicy'), 'providerModeBody must send the mode and the optional fallback');
for (const key of personalKeys.filter((k) => k !== 'providerMode' && k !== 'fallbackPolicy')) check(!modeBody.includes(key), `providerModeBody must not send ${key}`);
check(agentSrc.includes("switchProviderMode: async") && agentSrc.includes('providerModeBody(mode, fallbackPolicy)'), 'switchProviderMode must send providerModeBody only');

// Provider types, item kinds and decision types the client offers are exactly the ones the backend knows.
const providerTypeJava = read('../../backend/src/main/java/com/novaris/lifesimulator/service/ai/ProviderType.java');
const javaProviderTypes = [...providerTypeJava.matchAll(/^\t([A-Z][A-Z_]+)\(Protocol\./gm)].map((m) => m[1]);
check(javaProviderTypes.includes('OPENROUTER') && javaProviderTypes.length >= 4, `expected the backend provider types, got ${javaProviderTypes}`);
for (const t of javaProviderTypes) {
  check(agentSrc.includes(`value: '${t}'`), `agent.ts must offer the provider type ${t}`);
  check(agentSrc.includes(`'${t}'`) && /export type ProviderType = [^;]*;/.exec(agentSrc)?.[0].includes(`'${t}'`), `the ProviderType union must list ${t}`);
}
const fieldsJava = read('../../backend/src/main/java/com/novaris/lifesimulator/service/decision/DecisionFields.java');
const javaKinds = [...(/ITEM_KINDS = Set\.of\(([^)]*)\)/.exec(fieldsJava)?.[1] ?? '').matchAll(/"([A-Z_]+)"/g)].map((m) => m[1]);
check(javaKinds.length === 6, `expected six item kinds in DecisionFields, got ${javaKinds.length}`);
for (const kind of javaKinds) check(decisionSrc.includes(`kind: '${kind}'`), `decisionInput.ts must offer the item kind ${kind}`);
const javaTypes = [...(/DECISION_TYPES = Set\.of\(([^)]*)\)/.exec(fieldsJava)?.[1] ?? '').matchAll(/"([A-Z_]+)"/g)].map((m) => m[1]);
check(javaTypes.length === 9, `expected nine decision types in DecisionFields (eight general ones and SAVINGS_GOAL), got ${javaTypes.length}`);
for (const type of javaTypes) check(new RegExp(`\\b${type}:`).test(decisionSrc), `decisionInput.ts must label the decision type ${type}`);

// The Agent screen no longer depends on the removed per-turn flags and does not analyse "the last message".
const agentPanelSrc = read('../src/pages/assistant/AgentPanel.tsx');
check(!agentPanelSrc.includes('readyToAnalyze'), 'AgentPanel must not use the removed readyToAnalyze flag');
check(!agentPanelSrc.includes('lastUserText'), 'Analyze now must not use the last chat message as the objective');
check(agentPanelSrc.includes('conversationId: detail.conversation.id'), 'Analyze now must analyse the conversation (its latest decision input)');
check(!/readyToAnalyze|\.operations\b[^\n]*turn|turn\.operations/.test(agentSrc), 'a turn has no operations or readiness flag any more');
// The conversation stays in the address of a stored analysis, so "Analyze again" still knows it.
const analysisPageSrc = read('../src/pages/Analysis.tsx');
check(/navigate\(`\/analysis\/\$\{analysis\.analysisId\}\$\{query\}`/.test(analysisPageSrc), 'Analysis.tsx must keep the conversation in the address after a run');
// The decision input table: every edit sends the version the person was looking at.
const panelSrc = read('../src/components/domain/DecisionInputPanel.tsx');
check(panelSrc.includes('manualUpdateBody(version, m)'), 'DecisionInputPanel must build every update with manualUpdateBody(version, ...)');
check(!/updateDecisionInput\([^)]*\{\s*expectedVersion/.test(panelSrc), 'DecisionInputPanel must not build update bodies by hand');

console.log(`PASS: ${assertions}/${assertions} frontend contract assertions succeeded.`);
