// Browser test of the PRODUCTION build in PERSONAL mode, against the real backend and a SIMULATED AI provider.
//
//   node tests/browser/personal.mjs <distDir> <browserExecutable> <backendBaseUrl> <fakeLlmPort>
//
// Started by scripts/run-browser-personal.ps1, which builds the frontend with a same-origin API base (/api/v1), starts
// the real backend jar on a *_test database with its platform AI provider pointed at the fake provider below, and sets
// BROWSER_TEST_EMAIL (also the platform administrator).
//
// What this proves: a real browser can sign in and drive the Agent chat (every message is read into the Decision inputs
// by a separate extraction task: a recorded fact, a statement that disagrees and waits for the person's decision, a
// message that could not be read and is retried), the Decision Lab (an AI-planned analysis, its report), Decisions
// (decide, record an outcome), Companies & Platforms (create, add a data point, hand over to analysis) and the AI
// provider settings (list models, test, save with a write-only key, switch between System AI and My Custom AI), with no
// uncaught exception, no console error and no request to another origin.
//
// What it does NOT prove: anything about a real AI provider. The "model" here is a scripted HTTP server in this file.
// Layout, colours and accessibility are not checked.
import http from 'node:http';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { spawn } from 'node:child_process';

const [distArg, browserExe, backendUrl, fakePortArg] = process.argv.slice(2);
const EMAIL = process.env.BROWSER_TEST_EMAIL;
if (!distArg || !browserExe || !backendUrl || !fakePortArg || !EMAIL) {
  console.error('usage: BROWSER_TEST_EMAIL=... node tests/browser/personal.mjs <distDir> <browserExecutable> <backendBaseUrl> <fakeLlmPort>');
  process.exit(2);
}
const dist = path.resolve(distArg);
const backend = new URL(backendUrl);
const fakePort = Number(fakePortArg);
const PASSWORD = 'correct-horse-battery-staple';
const KEY = 'browser-test-secret-123456';
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

/* ------------------------------------------------------------------ the simulated AI provider */
// Every chat message is two tasks: EXTRACT (JSON that updates the decision input) and CHAT (a plain-text reply).
const llm = { requests: [], script: { EXTRACT: [], CHAT: [], PLAN: [], EXPLAIN: [] } };
const jsonReply = (res, status, body) => {
  res.writeHead(status, { 'Content-Type': 'application/json' });
  res.end(JSON.stringify(body));
};
const completion = (content) => ({ id: 'fake-1', model: 'fake-model', choices: [{ index: 0, message: { role: 'assistant', content }, finish_reason: 'stop' }], usage: { prompt_tokens: 5, completion_tokens: 5 } });
const fakeLlm = http.createServer(async (req, res) => {
  const chunks = [];
  for await (const c of req) chunks.push(c);
  const body = Buffer.concat(chunks).toString('utf8');
  llm.requests.push({ method: req.method, url: req.url, authorization: req.headers.authorization ?? null, body });
  if (req.url.endsWith('/models')) return jsonReply(res, 200, { data: [{ id: 'fake-model' }, { id: 'text-embedding-fake' }] });
  const task = body.includes('Task: extract decision data') ? 'EXTRACT' : body.includes('Task: reply to the user') ? 'CHAT' : body.includes('Task: plan an analysis') ? 'PLAN' : body.includes('Task: explain verified results') ? 'EXPLAIN' : 'OTHER';
  const next = llm.script[task]?.shift();
  return jsonReply(res, 200, completion(next ?? (task === 'EXTRACT' ? extraction() : task === 'CHAT' ? 'Noted.' : 'OK')));
});
await new Promise((resolve) => fakeLlm.listen(fakePort, '127.0.0.1', resolve));

// What the extraction task answers (task-extract.md): a value must be one the user wrote in the message.
const extraction = (...changes) => JSON.stringify({ schemaVersion: '1.0', objective: null, decisionType: null, changes, ambiguities: [], openQuestions: [] });
const setSheet = (field, value, evidence, isCorrection = false) => ({ scope: 'SHEET', item: null, field, action: 'SET', value, period: 'MONTH', certainty: 'CONFIRMED', isCorrection, evidence });

/* ------------------------------------------------------------------ a minimal API client for set-up and verification */
const jar = new Map();
async function api(method, apiPath, body) {
  const headers = { 'Content-Type': 'application/json', Accept: 'application/json' };
  if (jar.size) headers.Cookie = [...jar].map(([k, v]) => `${k}=${v}`).join('; ');
  if (method !== 'GET' && jar.has('XSRF-TOKEN')) headers['X-XSRF-TOKEN'] = jar.get('XSRF-TOKEN');
  const response = await fetch(`${backend.origin}/api/v1${apiPath}`, { method, headers, body: body === undefined ? undefined : JSON.stringify(body) });
  for (const c of response.headers.getSetCookie()) {
    const [pair] = c.split(';');
    const eq = pair.indexOf('=');
    const name = pair.slice(0, eq).trim();
    const value = pair.slice(eq + 1).trim();
    if (value === '' || /max-age=0/i.test(c)) jar.delete(name);
    else jar.set(name, value);
  }
  const text = await response.text();
  return { status: response.status, body: text ? JSON.parse(text) : null };
}

/* ------------------------------------------------------------------ static server + same-origin proxy to the backend */
const MIME = { '.html': 'text/html', '.js': 'text/javascript', '.css': 'text/css', '.svg': 'image/svg+xml', '.json': 'application/json', '.txt': 'text/plain', '.png': 'image/png', '.woff2': 'font/woff2' };
const server = http.createServer((req, res) => {
  const urlPath = decodeURIComponent((req.url ?? '/').split('?')[0]);
  if (urlPath.startsWith('/api/v1/')) {
    // Same origin for the browser. The backend is told it is called directly, so its CORS filter does not apply.
    const headers = { ...req.headers, host: backend.host };
    delete headers.origin;
    delete headers.referer;
    delete headers['accept-encoding'];
    const upstream = http.request({ host: backend.hostname, port: backend.port, path: req.url, method: req.method, headers }, (up) => {
      res.writeHead(up.statusCode ?? 502, up.headers);
      up.pipe(res);
    });
    upstream.on('error', () => { res.writeHead(502); res.end(); });
    req.pipe(upstream);
    return;
  }
  let file = path.join(dist, urlPath === '/' ? 'index.html' : urlPath);
  if (!file.startsWith(dist) || !fs.existsSync(file) || fs.statSync(file).isDirectory()) file = path.join(dist, 'index.html');
  res.writeHead(200, { 'Content-Type': MIME[path.extname(file)] ?? 'application/octet-stream' });
  fs.createReadStream(file).pipe(res);
});
await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
const origin = `http://127.0.0.1:${server.address().port}`;

const profile = fs.mkdtempSync(path.join(os.tmpdir(), 'ls-personal-profile-'));
const browser = spawn(browserExe, ['--headless=new', '--disable-gpu', '--no-first-run', '--no-default-browser-check', '--window-size=1366,900', `--user-data-dir=${profile}`, '--remote-debugging-port=0', 'about:blank'], { stdio: 'ignore' });

const problems = [];
const results = [];
const trace = [];
let accountCreated = false;

async function cleanup() {
  try {
    if (accountCreated) await api('POST', '/users/me/delete', { currentPassword: PASSWORD, confirmation: 'DELETE' });
  } catch { /* best effort */ }
  try { browser.kill(); } catch { /* already gone */ }
  server.close();
  fakeLlm.close();
  await sleep(800);
  if (profile.startsWith(os.tmpdir()) && path.basename(profile).startsWith('ls-personal-profile-')) {
    try { fs.rmSync(profile, { recursive: true, force: true }); } catch { /* browser may still hold a file */ }
  }
}

try {
  // --- an account with a goal-free plan, created through the API, then used through the UI ---
  await api('GET', '/auth/csrf');
  const registered = await api('POST', '/auth/register', {
    fullName: 'Browser Test', email: EMAIL, password: PASSWORD,
    securityQuestions: [{ questionId: 'first_school', answer: 'Oak Creek Elementary' }, { questionId: 'first_pet', answer: 'Barnaby' }, { questionId: 'childhood_city', answer: 'Seattle' }],
  });
  if (registered.status !== 201 && registered.status !== 200) throw new Error(`registration failed: ${registered.status} ${JSON.stringify(registered.body)}`);
  accountCreated = true;
  await api('POST', '/auth/login', { email: EMAIL, password: PASSWORD });

  // --- the browser ---
  let port = 0;
  for (let i = 0; i < 100 && !port; i++) {
    await sleep(200);
    const f = path.join(profile, 'DevToolsActivePort');
    if (fs.existsSync(f)) port = Number(fs.readFileSync(f, 'utf8').split(/\r?\n/)[0]);
  }
  if (!port) throw new Error('the browser did not report a DevTools port');
  let target;
  for (let i = 0; i < 50 && !target; i++) {
    const list = await (await fetch(`http://127.0.0.1:${port}/json/list`)).json();
    target = list.find((t) => t.type === 'page');
    if (!target) await sleep(200);
  }
  if (!target) throw new Error('no page target');
  const ws = new WebSocket(target.webSocketDebuggerUrl);
  await new Promise((resolve, reject) => { ws.onopen = resolve; ws.onerror = () => reject(new Error('DevTools connection failed')); });
  let nextId = 1;
  const pending = new Map();
  const listeners = [];
  ws.onmessage = (m) => {
    const msg = JSON.parse(m.data);
    if (msg.id && pending.has(msg.id)) {
      const { resolve, reject } = pending.get(msg.id);
      pending.delete(msg.id);
      msg.error ? reject(new Error(msg.error.message)) : resolve(msg.result);
    } else if (msg.method) listeners.forEach((fn) => fn(msg.method, msg.params));
  };
  const send = (method, params = {}) => new Promise((resolve, reject) => {
    const id = nextId++;
    pending.set(id, { resolve, reject });
    ws.send(JSON.stringify({ id, method, params }));
  });
  const evalJs = async (expression) => {
    const r = await send('Runtime.evaluate', { expression, returnByValue: true, awaitPromise: true });
    if (r.exceptionDetails) throw new Error(`evaluate failed: ${r.exceptionDetails.exception?.description ?? r.exceptionDetails.text}`);
    return r.result.value;
  };

  const expectedStatuses = new Set();
  // A short trace of what the page did, printed only when something failed.
  listeners.push((method, p) => {
    if (method === 'Runtime.consoleAPICalled') trace.push(`console.${p.type}: ${p.args.map((a) => a.value ?? a.description ?? '').join(' ').slice(0, 200)}`);
    if (method === 'Network.loadingFailed') trace.push(`network failed: ${p.errorText} ${p.requestId}`);
    if (method === 'Network.responseReceived' && p.response.status >= 400) trace.push(`http ${p.response.status}: ${p.response.url}`);
    if (method === 'Runtime.exceptionThrown') trace.push(`exception: ${p.exceptionDetails.exception?.description ?? p.exceptionDetails.text}`.slice(0, 300));
  });
  listeners.push((method, p) => {
    if (method === 'Runtime.exceptionThrown') problems.push(`uncaught exception: ${p.exceptionDetails.exception?.description ?? p.exceptionDetails.text}`);
    if (method === 'Runtime.consoleAPICalled' && p.type === 'error') problems.push(`console.error: ${p.args.map((a) => a.value ?? a.description ?? '').join(' ')}`);
    if (method === 'Log.entryAdded' && p.entry.level === 'error' && !/favicon/i.test(p.entry.url ?? p.entry.text)) {
      // The session check before sign-in is answered 401 by design; the browser logs every failed response.
      if (/\/api\/v1\/users\/me$/.test(p.entry.url ?? '') && /401/.test(p.entry.text)) return;
      // A refusal the test provokes on purpose (see expectedStatuses) is logged by the browser too; only while that step runs.
      if ([...expectedStatuses].some((re) => re.test(`${p.entry.text} ${p.entry.url ?? ''}`))) return;
      problems.push(`log error: ${p.entry.text} ${p.entry.url ?? ''}`);
    }
    if (method === 'Network.requestWillBeSent') {
      const url = p.request.url;
      if (url.startsWith(origin) || url.startsWith('data:') || url.startsWith('about:')) return;
      if (!/^https:\/\/fonts\.(googleapis|gstatic)\.com\//.test(url)) problems.push(`request to another origin: ${url}`);
    }
    if (method === 'Network.responseReceived' && p.response.url.startsWith(origin) && p.response.status >= 500) problems.push(`server error ${p.response.status}: ${p.response.url}`);
  });
  void expectedStatuses;
  await send('Page.enable');
  await send('Runtime.enable');
  await send('Log.enable');
  await send('Network.enable');

  const snapshot = async () => (await evalJs('document.body.innerText').catch(() => '')).replace(/\s+/g, ' ').slice(0, 500);
  const waitFor = async (what, expression, timeoutMs = 15000) => {
    const start = Date.now();
    while (Date.now() - start < timeoutMs) {
      try { if (await evalJs(expression)) return; } catch { /* page still changing */ }
      await sleep(150);
    }
    throw new Error(`timed out waiting for: ${what}. Page says: ${await snapshot()}`);
  };
  const check = (name, ok, detail = '') => { results.push({ name, ok, detail }); if (!ok) problems.push(`${name} ${detail}`); };
  const step = async (name, fn) => {
    try { await fn(); check(name, true); } catch (e) { check(name, false, e.message); }
  };
  const hasText = (re) => `new RegExp(${JSON.stringify(re.source)}, ${JSON.stringify(re.flags)}).test(document.body.innerText)`;
  const go = (route) => evalJs(`location.hash = '#${route}'`);

  // helpers living in the page
  const HELPERS = `(() => {
    const t = {
      byLabel(source, flags, nth = 0) {
        const re = new RegExp(source, flags);
        const l = [...document.querySelectorAll('label')].filter((x) => re.test(x.textContent.trim()))[nth];
        return l ? document.getElementById(l.htmlFor) : null;
      },
      set(el, value) {
        if (!el) throw new Error('control not found');
        const proto = el.tagName === 'TEXTAREA' ? HTMLTextAreaElement.prototype : el.tagName === 'SELECT' ? HTMLSelectElement.prototype : HTMLInputElement.prototype;
        Object.getOwnPropertyDescriptor(proto, 'value').set.call(el, value);
        el.dispatchEvent(new Event(el.tagName === 'SELECT' ? 'change' : 'input', { bubbles: true }));
      },
      clickLabel(source, flags) {
        const re = new RegExp(source, flags);
        const l = [...document.querySelectorAll('label')].find((x) => re.test(x.textContent.trim()));
        if (!l) throw new Error('no label matching ' + source);
        l.click();
      },
      click(source, flags, nth = 0, scopeSelector = 'body') {
        const re = new RegExp(source, flags);
        const scope = document.querySelector(scopeSelector) ?? document.body;
        const b = [...scope.querySelectorAll('button, a')].filter((x) => re.test((x.getAttribute('aria-label') ?? x.textContent).trim()) && !x.disabled)[nth];
        if (!b) throw new Error('no enabled button or link matching ' + source);
        b.click();
      },
    };
    window.__t = t;
  })()`;
  const install = () => evalJs(HELPERS);
  const setLabel = (re, value, nth = 0) => evalJs(`__t.set(__t.byLabel(${JSON.stringify(re.source)}, ${JSON.stringify(re.flags)}, ${nth}), ${JSON.stringify(value)})`);
  const clickLabel = (re) => evalJs(`__t.clickLabel(${JSON.stringify(re.source)}, ${JSON.stringify(re.flags)})`);
  const click = (re, nth = 0, scope = 'body') => evalJs(`__t.click(${JSON.stringify(re.source)}, ${JSON.stringify(re.flags)}, ${nth}, ${JSON.stringify(scope)})`);

  /* ---------------- sign in ---------------- */
  const navigation = await send('Page.navigate', { url: `${origin}/#/signin` });
  trace.push(`navigate: ${JSON.stringify(navigation)}`);
  // The first load of a cold headless browser can be slow; later waits use the shorter default.
  await waitFor('sign-in form', `!!document.querySelector('input[type=email]')`, 45000);
  await install();
  await step('sign in through the form lands on the overview', async () => {
    await evalJs(`__t.set(document.querySelector('input[type=email]'), ${JSON.stringify(EMAIL)})`);
    await evalJs(`__t.set(document.querySelector('input[type=password]'), ${JSON.stringify(PASSWORD)})`);
    await evalJs(`__t.click('^Sign in$', 'i', 0, 'form')`);
    await waitFor('overview', `location.hash === '#/overview' && !!document.querySelector('h1')`);
  });
  await install();

  /* ---------------- Agent chat ---------------- */
  await go('/assistant');
  await step('the Agent tab opens by default and shows the provider and an empty conversation', async () => {
    await waitFor('agent panel', hasText(/Tell the Agent about your situation/));
    await waitFor('provider banner', hasText(/System AI: LM Studio.*fake-model/s));
  });

  // The conversation the next steps use. Its decision input is read through the API to check what the page shows.
  const sheetOf = async () => {
    const conversation = (await api('GET', '/agent/conversations')).body[0];
    return { conversation, sheet: (await api('GET', `/agent/conversations/${conversation.id}/decision-input`)).body };
  };
  const fieldOf = (sheet, key) => sheet.fields.find((f) => f.key === key);

  await step('a message is answered in the chat and read into the Decision inputs by a separate task', async () => {
    llm.script.EXTRACT.push(extraction(setSheet('MONTHLY_INFLOW', 1800, 'I earn 1800 a month'), setSheet('WEEKLY_CAPACITY_HOURS', 40, '40 hours a week')));
    llm.script.CHAT.push('Thanks, I noted your income and your weekly time.');
    const before = llm.requests.length;
    await evalJs(`__t.set(document.getElementById('agent-input'), 'I earn 1800 a month and I have 40 hours a week for everything.')`);
    await click(/^Send$/i);
    await waitFor('the reply', hasText(/Thanks, I noted your income and your weekly time/));
    await waitFor('what was understood', hasText(/Understood: 2 changes recorded/));
    await waitFor('provider disclosure', hasText(/Answered by System AI: LM Studio/));
    await waitFor('the table', hasText(/Decision inputs/) + ' && ' + hasText(/Monthly income/) + ' && ' + hasText(/Known/));
    const tasks = llm.requests.slice(before).filter((r) => r.url.endsWith('/chat/completions')).map((r) => (r.body.includes('Task: extract decision data') ? 'EXTRACT' : r.body.includes('Task: reply to the user') ? 'CHAT' : 'OTHER'));
    if (tasks.join() !== 'EXTRACT,CHAT') throw new Error(`expected an extraction task and a reply task, got ${tasks}`);
    const { sheet } = await sheetOf();
    const inflow = fieldOf(sheet, 'MONTHLY_INFLOW');
    if (!(inflow.state === 'KNOWN' && Number(inflow.number) === 1800)) throw new Error(`income not recorded: ${JSON.stringify(inflow)}`);
    if (fieldOf(sheet, 'MONTHLY_OUTFLOW').state !== 'NOT_SUPPLIED') throw new Error('an unsaid figure must stay "not recorded"');
    const inputs = await evalJs(`[...document.querySelectorAll('input[type=number]')].map((i) => i.value)`);
    if (!inputs.includes('1800') || !inputs.includes('40')) throw new Error(`the table does not show the recorded figures: ${JSON.stringify(inputs)}`);
  });

  await step('the conversation and its Decision inputs are restored when the page is opened again', async () => {
    await go('/life-map');
    await waitFor('life map', `(document.querySelector('h1')?.textContent ?? '').length > 0`);
    await go('/assistant');
    await waitFor('conversation restored', hasText(/I earn 1800 a month/) + ' && ' + hasText(/Understood: 2 changes recorded/));
    await waitFor('table restored', hasText(/Decision inputs/) + ' && ' + hasText(/Known/));
  });

  await step('a statement that disagrees with a recorded figure waits for the person, and choosing the new one applies it', async () => {
    llm.script.EXTRACT.push(extraction(setSheet('MONTHLY_INFLOW', 2100, 'My income is 2100 a month now')));
    await evalJs(`__t.set(document.getElementById('agent-input'), 'My income is 2100 a month now.')`);
    await click(/^Send$/i);
    await waitFor('the waiting statement', hasText(/1 statement waits for your decision/) + ' && ' + hasText(/Use the new one/));
    const { sheet } = await sheetOf();
    if (Number(fieldOf(sheet, 'MONTHLY_INFLOW').number) !== 1800) throw new Error('the recorded income changed before the person decided');
    if (sheet.conflicts.length !== 1) throw new Error(`expected one open conflict, got ${sheet.conflicts.length}`);
    await click(/^Use the new one$/i);
    for (let i = 0; i < 20; i++) {
      if (Number(fieldOf((await sheetOf()).sheet, 'MONTHLY_INFLOW').number) === 2100) return;
      await sleep(250);
    }
    throw new Error('the new statement was not applied after the person chose it');
  });

  await step('a message that could not be read is "not synchronised yet", saves nothing, and Retry reads it', async () => {
    // Two unusable answers: the first try and the one repair attempt both fail, so the message is marked as failed.
    llm.script.EXTRACT.push('this is not json', 'still not json');
    await evalJs(`__t.set(document.getElementById('agent-input'), 'My rent is 700 a month.')`);
    await click(/^Send$/i);
    await waitFor('the notice', hasText(/Not synchronised yet/));
    let { sheet } = await sheetOf();
    if (fieldOf(sheet, 'MONTHLY_OUTFLOW').state !== 'NOT_SUPPLIED') throw new Error('a message that was not read must not record anything');
    if (sheet.sync.failed !== 1) throw new Error(`expected one failed message, got ${sheet.sync.failed}`);
    await waitFor('retry all', hasText(/Retry all/));
    llm.script.EXTRACT.push(extraction(setSheet('MONTHLY_OUTFLOW', 700, 'My rent is 700 a month')));
    await click(/^Retry reading this message$/i);
    await waitFor('understood after the retry', hasText(/Understood: 1 change recorded/));
    ({ sheet } = await sheetOf());
    if (!(fieldOf(sheet, 'MONTHLY_OUTFLOW').state === 'KNOWN' && Number(fieldOf(sheet, 'MONTHLY_OUTFLOW').number) === 700)) throw new Error('the retried message was not recorded');
    if (sheet.sync.failed !== 0) throw new Error('the message is still marked as failed');
  });

  /* ---------------- the original request parser still works next to the Agent ---------------- */
  await step('the original request parser and its confirmation still work in personal mode', async () => {
    await go('/assistant');
    await waitFor('agent panel', hasText(/I earn 1800 a month/));
    await click(/^Quick parser$/i);
    await waitFor('parser input', `!!document.getElementById('assistant-input')`);
    const before = (await api('GET', '/goals')).body.length;
    await evalJs(`__t.set(document.getElementById('assistant-input'), 'I want to learn piano 3 hours a week and save $900 within 6 months')`);
    await click(/^Send$/i);
    await waitFor('a draft', hasText(/I understood this as/));
    await click(/^Create/i, 0, 'main');
    await waitFor('confirmation dialog', `!!document.querySelector('[role=dialog]')`);
    await click(/^Create$/i, 0, '[role=dialog]');
    let saved = false;
    for (let i = 0; i < 20 && !saved; i++) {
      saved = (await api('GET', '/goals')).body.length === before + 1;
      if (!saved) await sleep(250);
    }
    if (!saved) throw new Error('the confirmed draft was not saved');
    await click(/^Agent$/i, 0, '[role=tablist]'); // back to the Agent tab: the page remembers the last one
    await waitFor('agent tab', hasText(/I earn 1800 a month/));
  });

  /* ---------------- Decision Lab ---------------- */
  await go('/analysis');
  await step('an analysis planned by the (simulated) model runs, is explained, kept as a decision and has a report', async () => {
    await waitFor('lab form', hasText(/New analysis/));
    llm.script.PLAN.push(JSON.stringify({ schemaVersion: '1.0', intent: 'prioritise', capability: 'GOAL_OPTIMIZATION_PRIORITIZATION', steps: [{ tool: 'get_entity_summary', args: {} }, { tool: 'prioritize_goals', args: {} }], assumptions: [], missingInformation: [], clarification: null, expectedOutputs: [] }));
    llm.script.EXPLAIN.push(JSON.stringify({ summary: 'The saved plan can be worked through in order.', keyFindings: ['The goal that fits the available time comes first.'], recommendations: ['Start with the goal that has a date.'], assumptions: [], limitations: [], followUpQuestions: [] }));
    await setLabel(/^What do you want to find out/, 'Which goal should I pursue first?');
    await setLabel(/^Keep it as a decision/, 'new');
    await waitFor('decision title field', `!!__t.byLabel('^Decision title', '')`);
    await setLabel(/^Decision title/, 'Learn guitar first?');
    await click(/^Run analysis$/i);
    await waitFor('result', hasText(/Your plan today/) + ' && ' + hasText(/Goal prioritisation/));
    await waitFor('where it came from', hasText(/AI-proposed plan, checked by the backend/));
    await waitFor('narrative', hasText(/The saved plan can be worked through in order/));
    if (!/#\/analysis\/[0-9a-f-]{36}$/.test(await evalJs('location.hash'))) throw new Error('the analysis has no address of its own');
    await click(/^Show report$/i);
    await waitFor('report', `![...document.querySelectorAll('button')].some((b) => /^Show report$/.test(b.textContent.trim()))`);
  });

  await step('an analysis can be reopened from its address exactly as stored', async () => {
    const hash = await evalJs('location.hash');
    await go('/overview');
    await go(hash.slice(1));
    await waitFor('stored analysis', hasText(/The saved plan can be worked through in order/));
  });

  await step('the builder runs a comparison the person defined, with chosen criteria, and no model is contacted', async () => {
    await go('/analysis');
    await waitFor('lab form', hasText(/New analysis/));
    const modelRequests = () => llm.requests.filter((r) => r.url.endsWith('/chat/completions')).length;
    const before = modelRequests();
    await click(/^Build it myself$/i);
    await waitFor('builder', hasText(/What should be calculated/));
    await setLabel(/^Change 1/, 'SET_MONTHLY_OUTFLOW');
    await waitFor('value field', `!!__t.byLabel('^Money per month', '')`);
    await setLabel(/^Money per month/, '100');
    await clickLabel(/Compare and score the options/);
    await waitFor('weights', hasText(/How much does each criterion matter/));
    await setLabel(/^Balance above the reserve target/, '2');
    await setLabel(/^Money out per month/, '1');
    await click(/Let the AI word the explanation/i); // off: the explanation is written by rules
    await setLabel(/^Name this analysis/, 'Cut costs against today');
    await click(/^Run analysis$/i);
    await waitFor('result', hasText(/Compare alternatives/) + ' && ' + hasText(/analysis you built yourself \(no AI planned it\)/) + ' && ' + hasText(/Cut costs against today/));
    await waitFor('criteria table', `[...document.querySelectorAll('caption')].some((c) => /Score of each option/.test(c.textContent))`);
    if (modelRequests() !== before) throw new Error('a model was contacted by an analysis the person built');
    const last = (await api('GET', '/agent/analyses?limit=1')).body[0];
    if (last.planSource !== 'DIRECT') throw new Error(`stored as ${last.planSource}`);
  });

  await step('an unfinished builder form is explained in words and sends nothing', async () => {
    await go('/overview'); // leave the page so the builder starts from its empty state again
    await waitFor('overview', `location.hash === '#/overview' && !!document.querySelector('h1')`);
    await go('/analysis');
    await waitFor('lab form', hasText(/New analysis/));
    const before = (await api('GET', '/agent/analyses?limit=50')).body.length;
    await click(/^Build it myself$/i);
    await waitFor('builder', hasText(/What should be calculated/));
    await click(/^Run analysis$/i);
    await waitFor('the reason', hasText(/enter hours per week/));
    if ((await api('GET', '/agent/analyses?limit=50')).body.length !== before) throw new Error('an incomplete form was sent');
  });

  /* ---------------- Decisions ---------------- */
  await go('/decisions');
  await step('the decision made in the lab is listed; deciding and recording an outcome works', async () => {
    await waitFor('decision list', hasText(/Learn guitar first\?/));
    await click(/Learn guitar first\?/i, 0, 'nav[aria-label="Decisions"]');
    await waitFor('decision detail', hasText(/What actually happened/));
    await setLabel(/^What did you choose/, 'Pursue it');
    await click(/^Record my decision$/i);
    await waitFor('decided', hasText(/What you chose/));
    await setLabel(/^What actually happened/, '12');
    await click(/^Record outcome$/i);
    await waitFor('outcome row', `[...document.querySelectorAll('caption')].some((c) => /Recorded outcomes/.test(c.textContent))`);
  });

  /* ---------------- Companies & platforms ---------------- */
  await go('/entities');
  await step('a company is created, gets a data point, and can be handed to the Decision Lab', async () => {
    await waitFor('empty state', hasText(/Nothing here yet/));
    await click(/^New company or platform$/i);
    await waitFor('dialog', `!!document.querySelector('[role=dialog]')`);
    await setLabel(/^Name/, 'Browser Co');
    await click(/^Save$/i, 0, '[role=dialog]');
    await waitFor('entity page', hasText(/Browser Co/) + ' && ' + hasText(/Add data point/));
    await click(/^Add data point$/i);
    await waitFor('item dialog', hasText(/Add a data point/));
    await setLabel(/^Kind/, 'INFLOW');
    await waitFor('amount field', `!!__t.byLabel('^Amount per month', '')`);
    await setLabel(/^Name/, 'Revenue');
    await setLabel(/^Amount per month/, '4000');
    await click(/^Save$/i, 0, '[role=dialog]');
    await waitFor('item listed', hasText(/Revenue/) + ' && ' + hasText(/\$4,000\.00\/mo/));
    const entityId = (await evalJs('location.hash')).split('/')[2];
    await click(/^Analyze$/i);
    await waitFor('lab with the entity', `location.hash.startsWith('#/analysis?entity=') && document.getElementById([...document.querySelectorAll('label')].find((l) => /^Analyse/.test(l.textContent.trim())).htmlFor).value === ${JSON.stringify(entityId)}`);
  });

  /* ---------------- AI provider settings ---------------- */
  await go('/settings/ai');
  await step('choosing My Custom AI before one is saved is refused with the server message, and nothing changes', async () => {
    // The server answers this request 400 on purpose, and the browser logs every failed response: tolerate exactly that one, only here.
    const provoked = /status of 400.*\/api\/v1\/ai\/personal/;
    expectedStatuses.add(provoked);
    try {
      await waitFor('settings', hasText(/Which AI answers me\?/) + ' && ' + hasText(/Use System AI/) + ' && ' + hasText(/Use My Custom AI/));
      await click(/^Use My Custom AI$/i);
      await waitFor('the refusal', hasText(/Choose a provider type before selecting your personal provider/));
      await sleep(300); // let the browser's own log entry for the 400 arrive while the exception is still in force
      if ((await api('GET', '/ai/personal')).body.providerMode === 'PERSONAL') throw new Error('My Custom AI was selected although none was saved');
    }
    finally {
      expectedStatuses.delete(provoked);
    }
  });

  await step('the AI provider settings list models, test a connection and keep the key write-only', async () => {
    await waitFor('settings', hasText(/My AI provider/) + ' && ' + hasText(/Platform AI provider \(administrator\)/));
    await setLabel(/^Provider type/, 'LM_STUDIO', 0);
    await setLabel(/^Base URL/, `http://127.0.0.1:${fakePort}/v1`, 0);
    await setLabel(/^API key/, KEY, 0);
    await click(/^List models$/i, 0);
    await waitFor('models listed', hasText(/1 model\(s\) can answer chats/));
    await click(/^Test connection$/i, 0);
    await waitFor('connection works', hasText(/Connection works/));
    await click(/^Save my provider$/i);
    await waitFor('saved', hasText(/A key is saved/));
    const visible = await evalJs(`document.body.innerText.includes(${JSON.stringify(KEY)}) || [...document.querySelectorAll('input')].some((i) => i.value.includes(${JSON.stringify(KEY)}))`);
    if (visible) throw new Error('the API key is visible on the page after saving');
    const stored = (await api('GET', '/ai/personal')).body;
    if (JSON.stringify(stored).includes(KEY)) throw new Error('the API returned the key');
    if (!stored.apiKeySet) throw new Error('the key was not stored');
    if (!llm.requests.some((r) => r.authorization === `Bearer ${KEY}`)) throw new Error('the provider never received the key');
  });

  await step('the switch takes effect at once, leaves the saved provider untouched, and routes the Agent to My Custom AI', async () => {
    const waitForMode = async (mode) => {
      for (let i = 0; i < 20 && (await api('GET', '/ai/personal')).body.providerMode !== mode; i++) await sleep(250);
      if ((await api('GET', '/ai/personal')).body.providerMode !== mode) throw new Error(`the choice ${mode} was not saved`);
    };
    await click(/^Use My Custom AI$/i);
    await waitForMode('PERSONAL');
    await click(/^Use System AI$/i);
    await waitForMode('SYSTEM');
    const kept = (await api('GET', '/ai/personal')).body;
    if (!(kept.providerType === 'LM_STUDIO' && kept.apiKeySet === true)) throw new Error(`switching changed the saved provider: ${JSON.stringify(kept)}`);
    await click(/^Use My Custom AI$/i);
    await waitForMode('PERSONAL');
    await go('/assistant');
    await waitFor('agent panel', hasText(/I earn 1800 a month/));
    const before = llm.requests.length;
    await evalJs(`__t.set(document.getElementById('agent-input'), 'Thank you.')`);
    await click(/^Send$/i);
    await waitFor('answer from my provider', hasText(/Answered by My Custom AI: LM Studio \(local\) · fake-model/));
    const chat = llm.requests.slice(before).filter((r) => r.url.endsWith('/chat/completions'));
    if (chat.length === 0 || chat.some((r) => r.authorization !== `Bearer ${KEY}`)) throw new Error('a request of the turn did not carry my key');
  });

  await step('Analyze now in the chat analyses the Decision inputs (not the last message) and opens the stored result', async () => {
    await go('/assistant');
    await waitFor('agent panel', hasText(/I earn 1800 a month/));
    const before = (await api('GET', '/agent/analyses?limit=50')).body.length;
    llm.script.EXPLAIN.push(JSON.stringify({ summary: 'Start with what is recorded.', keyFindings: [], recommendations: [], assumptions: [], limitations: [], followUpQuestions: [] }));
    await setLabel(/^What do you want to know/, 'What should I do first?');
    await click(/^Analyze now$/i);
    await waitFor('the stored analysis', `/^#\\/analysis\\/[0-9a-f-]{36}\\?conversation=[0-9a-f-]{36}$/.test(location.hash) && ` + hasText(/Built from your decision inputs/) + ' && ' + hasText(/Start with what is recorded/));
    await waitFor('what could be calculated', hasText(/figures? calculated, \d+ partly, \d+ not calculated/));
    const stored = (await api('GET', '/agent/analyses?limit=50')).body;
    if (stored.length !== before + 1) throw new Error(`expected one new stored analysis, found ${stored.length - before}`);
    if (stored[0].planSource !== 'DECISION_INPUT') throw new Error(`stored as ${stored[0].planSource}`);
    if (stored[0].objective !== 'What should I do first?') throw new Error(`the objective was "${stored[0].objective}": only what was typed in the optional field is used, never the last message`);
    const last = llm.requests.filter((r) => r.url.endsWith('/chat/completions')).at(-1);
    if (last?.authorization !== `Bearer ${KEY}`) throw new Error('the analysis did not go through the chosen provider');
  });

  await step('changing a figure afterwards marks the analysis outdated, and Analyze again makes a new one from the same conversation', async () => {
    const { conversation, sheet } = await sheetOf();
    const edit = await api('PUT', `/agent/conversations/${conversation.id}/decision-input`, {
      expectedVersion: sheet.version,
      edits: [{ itemId: null, field: 'MONTHLY_OUTFLOW', action: 'SET', number: 900, certainty: 'CONFIRMED' }],
    });
    if (edit.status !== 200) throw new Error(`the edit was refused: ${edit.status} ${JSON.stringify(edit.body)}`);
    const stale = await api('PUT', `/agent/conversations/${conversation.id}/decision-input`, { expectedVersion: sheet.version, clearObjective: true });
    if (!(stale.status === 409 && stale.body.code === 'DECISION_INPUT_STALE')) throw new Error(`an edit made on an old version must be refused with 409: ${stale.status} ${JSON.stringify(stale.body)}`);
    const hash = await evalJs('location.hash');
    await go('/overview');
    await waitFor('overview', `location.hash === '#/overview' && !!document.querySelector('h1')`);
    await go(hash.slice(1));
    await waitFor('the outdated notice', hasText(/Outdated/) + ' && ' + hasText(/Analyze again/));
    const before = (await api('GET', '/agent/analyses?limit=50')).body.length;
    llm.script.EXPLAIN.push(JSON.stringify({ summary: 'Start again from what is recorded.', keyFindings: [], recommendations: [], assumptions: [], limitations: [], followUpQuestions: [] }));
    await click(/^Analyze again$/i);
    await waitFor('a new analysis', `location.hash !== ${JSON.stringify(hash)} && !/Outdated/.test(document.body.innerText) && ` + hasText(/Start again from what is recorded/));
    if ((await api('GET', '/agent/analyses?limit=50')).body.length !== before + 1) throw new Error('Analyze again did not store one new analysis');
  });

  await step('every address of the app still renders after all of that', async () => {
    for (const route of ['/overview', '/life-map', '/schedule', '/budget', '/conflicts', '/what-if', '/assistant', '/analysis', '/decisions', '/entities', '/settings']) {
      await go(route);
      await waitFor(`heading of ${route}`, `(document.querySelector('h1')?.textContent ?? '').length > 0`);
      await sleep(300);
      const text = await evalJs('document.body.innerText');
      const bad = ['NaN', 'undefined', '[object Object]', 'Infinity'].filter((x) => text.includes(x));
      if (bad.length) throw new Error(`${route} shows ${bad.join(', ')}`);
    }
  });

  await send('Browser.close').catch(() => undefined);
} catch (e) {
  problems.push(`fatal: ${e.message}`);
} finally {
  await cleanup();
}

for (const r of results) console.log(`${r.ok ? 'PASS' : 'FAIL'}  ${r.name}${r.detail && !r.ok ? '  (' + r.detail + ')' : ''}`);
console.log(`\n${results.filter((r) => r.ok).length} / ${results.length} checks passed; ${problems.length} problem(s)`);
if (problems.length) {
  for (const p of problems) console.log(`  - ${p}`);
  if (trace.length) {
    console.log('\nwhat the page did (last 30 events):');
    for (const t of trace.slice(-30)) console.log(`  ${t}`);
  }
  process.exit(1);
}
