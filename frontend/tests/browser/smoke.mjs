// Browser smoke test of the PRODUCTION build in the demo workspace. No dependencies: it serves a build directory,
// starts Chrome or Edge headless and drives it over the Chrome DevTools Protocol with Node's built-in WebSocket.
//
//   node tests/browser/smoke.mjs <distDir> <browserExecutable>
//
// It proves that the app starts, that "Enter Demo Workspace" works, that all eight pages render with their
// heading and real content, and that the whole session throws no uncaught exception, logs no console error and
// makes no request to anything but the page's own origin (the demo workspace must work offline).
// It does NOT cover personal mode (needs a backend; see scripts/run-fullstack-test.ps1) or visual layout.
import http from 'node:http';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { spawn } from 'node:child_process';

const [distArg, browserExe] = process.argv.slice(2);
if (!distArg || !browserExe) {
  console.error('usage: node tests/browser/smoke.mjs <distDir> <browserExecutable>');
  process.exit(2);
}
const dist = path.resolve(distArg);
if (!fs.existsSync(path.join(dist, 'index.html'))) {
  console.error(`no index.html in ${dist}`);
  process.exit(2);
}

const MIME = { '.html': 'text/html', '.js': 'text/javascript', '.css': 'text/css', '.svg': 'image/svg+xml', '.json': 'application/json', '.txt': 'text/plain', '.png': 'image/png', '.woff2': 'font/woff2' };
const server = http.createServer((req, res) => {
  const urlPath = decodeURIComponent((req.url ?? '/').split('?')[0]);
  let file = path.join(dist, urlPath === '/' ? 'index.html' : urlPath);
  if (!file.startsWith(dist) || !fs.existsSync(file) || fs.statSync(file).isDirectory()) file = path.join(dist, 'index.html');
  res.writeHead(200, { 'Content-Type': MIME[path.extname(file)] ?? 'application/octet-stream' });
  fs.createReadStream(file).pipe(res);
});
await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
const origin = `http://127.0.0.1:${server.address().port}`;

const profile = fs.mkdtempSync(path.join(os.tmpdir(), 'ls-smoke-profile-'));
const browser = spawn(
  browserExe,
  ['--headless=new', '--disable-gpu', '--no-first-run', '--no-default-browser-check', '--window-size=1366,900',
    `--user-data-dir=${profile}`, '--remote-debugging-port=0', 'about:blank'],
  { stdio: 'ignore' },
);

const problems = [];
const results = [];
const externalFonts = new Set();
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

async function cleanup() {
  try { browser.kill(); } catch { /* already gone */ }
  server.close();
  await sleep(800);
  // Only the throw-away profile this script created is removed.
  if (profile.startsWith(os.tmpdir()) && path.basename(profile).startsWith('ls-smoke-profile-')) {
    try { fs.rmSync(profile, { recursive: true, force: true }); } catch { /* browser may still hold a file */ }
  }
}

try {
  // The browser writes its chosen debugging port into the profile directory.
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
    if (r.exceptionDetails) throw new Error(`evaluate failed: ${r.exceptionDetails.text} ${r.exceptionDetails.exception?.description ?? ''}`);
    return r.result.value;
  };

  listeners.push((method, p) => {
    if (method === 'Runtime.exceptionThrown') problems.push(`uncaught exception: ${p.exceptionDetails.exception?.description ?? p.exceptionDetails.text}`);
    if (method === 'Runtime.consoleAPICalled' && p.type === 'error') problems.push(`console.error: ${p.args.map((a) => a.value ?? a.description ?? '').join(' ')}`);
    if (method === 'Log.entryAdded' && p.entry.level === 'error' && !/favicon/i.test(p.entry.url ?? p.entry.text)) problems.push(`log error: ${p.entry.text} ${p.entry.url ?? ''}`);
    if (method === 'Network.requestWillBeSent') {
      const url = p.request.url;
      if (url.startsWith(origin) || url.startsWith('data:') || url.startsWith('about:')) return;
      // The stylesheet asks Google Fonts for the Geist typeface; offline the browser falls back to a system font.
      // That is a privacy / offline observation, not a failure. Every other foreign request IS a failure
      // (above all any call to the backend: the demo workspace must work without one).
      if (/^https:\/\/fonts\.(googleapis|gstatic)\.com\//.test(url)) externalFonts.add(new URL(url).host);
      else problems.push(`request to another origin (the demo workspace must not call anything): ${url}`);
    }
  });
  await send('Page.enable');
  await send('Runtime.enable');
  await send('Log.enable');
  await send('Network.enable');

  const waitFor = async (what, expression, timeoutMs = 10000) => {
    const start = Date.now();
    while (Date.now() - start < timeoutMs) {
      try { if (await evalJs(expression)) return; } catch { /* page still loading */ }
      await sleep(150);
    }
    throw new Error(`timed out waiting for: ${what}`);
  };
  const check = (name, ok, detail = '') => { results.push({ name, ok, detail }); if (!ok) problems.push(`${name} ${detail}`); };

  await send('Page.navigate', { url: `${origin}/#/welcome` });
  await waitFor('welcome page', `[...document.querySelectorAll('button')].some(b => /Enter Demo Workspace/i.test(b.textContent))`);
  check('welcome page shows the demo entry', true);

  await evalJs(`[...document.querySelectorAll('button')].find(b => /Enter Demo Workspace/i.test(b.textContent)).click()`);
  await waitFor('overview after entering the demo', `location.hash === '#/overview' && !!document.querySelector('h1')`);
  check('entering the demo workspace opens the overview', true);

  const pages = [
    ['overview', null], ['life-map', 'Life Map'], ['schedule', 'Schedule'], ['budget', 'Budget'],
    ['conflicts', 'Conflict Center'], ['what-if', 'What If?'], ['assistant', 'AI Assistant'], ['settings', 'Profile & Settings'],
    // Decision Lab and AI settings run on the local demo agent (lib/demoAgent.ts) in the demo workspace.
    ['analysis', 'Analysis'], ['settings/ai', 'Profile & Settings'],
    // Server-backed pages: in the demo workspace they must explain that they need an account, make no request and show no error.
    ['decisions', 'Decisions'], ['entities', 'Companies & platforms'],
  ];
  for (const [route, title] of pages) {
    await evalJs(`location.hash = '#/${route}'`);
    try {
      await waitFor(`heading of ${route}`, title
        ? `(document.querySelector('h1')?.textContent ?? '').includes(${JSON.stringify(title)})`
        : `(document.querySelector('h1')?.textContent ?? '').length > 0`);
    } catch (e) {
      check(`page ${route} renders its heading`, false, e.message);
      continue;
    }
    check(`page ${route} renders its heading`, true);
    await sleep(500); // let effects settle (calculations, debounced requests)
    const text = await evalJs(`document.body.innerText`);
    const bad = ['NaN', 'undefined', '[object Object]', 'Infinity'].filter((t) => text.includes(t));
    check(`page ${route} has content`, text.length > 300, `length=${text.length}`);
    check(`page ${route} shows no NaN / undefined / [object Object]`, bad.length === 0, bad.join(', '));
  }

  // A page that does not exist must show the not-found page, not a blank screen.
  await evalJs(`location.hash = '#/no-such-page'`);
  await sleep(500);
  const notFound = await evalJs(`document.body.innerText.length`);
  check('an unknown route still renders something', notFound > 50, `length=${notFound}`);

  await send('Browser.close').catch(() => undefined);
} catch (e) {
  problems.push(`harness: ${e.message}`);
} finally {
  await cleanup();
}

for (const r of results) console.log(`${r.ok ? 'PASS' : 'FAIL'}  ${r.name}${r.detail && !r.ok ? '  (' + r.detail + ')' : ''}`);
const passed = results.filter((r) => r.ok).length;
console.log(`\n${passed} / ${results.length} checks passed; ${problems.length} problem(s)`);
if (externalFonts.size) console.log(`note: the page requested web fonts from ${[...externalFonts].join(', ')} (allowed, see the comment in this file)`);
if (problems.length) {
  console.log('\nProblems:');
  [...new Set(problems)].forEach((p) => console.log(`  - ${p}`));
  process.exit(1);
}
process.exit(0);
