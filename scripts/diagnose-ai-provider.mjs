// Standalone connectivity check of the configured OpenAI-compatible provider (OpenRouter by default).
// Runs outside the application. Never prints the API key; any echo of it in an error is redacted.
// Usage: node scripts/diagnose-ai-provider.mjs [--json]   (each run spends 1 request, 2 with --json)
const key = process.env.OPENROUTER_API_KEY ?? '';
const model = process.env.OPENROUTER_MODEL || 'recursive/flint-v1.0:free';
const base = (process.env.OPENROUTER_BASE_URL || 'https://openrouter.ai/api/v1').replace(/\/+$/, '');
const redact = (s) => (key ? String(s).split(key).join('***') : String(s)).replace(/sk-or-v1-[0-9a-f]{8,}/gi, 'sk-or-v1-***');

if (!key) {
  console.log('RESULT=NOT_CONFIGURED  OPENROUTER_API_KEY is not set in this environment.');
  process.exit(2);
}
console.log(`provider=${base}  model=${model}  key=set(length ${key.length})`);

async function call(label, body, timeoutMs = 180_000) {
  const ctrl = new AbortController();
  const timer = setTimeout(() => ctrl.abort(), timeoutMs);
  const t0 = performance.now();
  try {
    const res = await fetch(`${base}/chat/completions`, {
      method: 'POST',
      signal: ctrl.signal,
      headers: { Authorization: `Bearer ${key}`, 'Content-Type': 'application/json', 'X-Title': 'Life Simulator diagnostics' },
      body: JSON.stringify({ model, stream: false, ...body }),
    });
    const ms = Math.round(performance.now() - t0);
    const text = await res.text();
    let data = null;
    try { data = JSON.parse(text); } catch { /* not JSON */ }
    const content = String(data?.choices?.[0]?.message?.content ?? '').replace(/<think>[\s\S]*?<\/think>/gi, '').trim();
    const err = data?.error ? `${data.error.code ?? ''} ${data.error.message ?? ''}`.trim() : null;
    const ok = res.ok && !err && content.length > 0;
    console.log(`\n[${label}] http=${res.status} time_ms=${ms} answered_model=${data?.model ?? '-'} finish=${data?.choices?.[0]?.finish_reason ?? '-'}`);
    console.log(`[${label}] usage=${JSON.stringify(data?.usage ?? null)}`);
    if (err) console.log(`[${label}] provider_error=${redact(err)}`);
    console.log(`[${label}] content(${content.length} chars)=${redact(content.slice(0, 600))}`);
    console.log(`[${label}] RESULT=${ok ? 'OK' : 'FAILED'}`);
    return { ok, content, ms };
  } catch (e) {
    console.log(`\n[${label}] RESULT=FAILED after ${Math.round(performance.now() - t0)} ms: ${redact(e?.name === 'AbortError' ? 'client timeout' : e?.message ?? e)}`);
    return { ok: false };
  } finally {
    clearTimeout(timer);
  }
}

const plain = await call('plain', { messages: [{ role: 'user', content: 'Reply with one short sentence confirming you can read this.' }], max_tokens: 200 });
let jsonOk = null;
if (process.argv.includes('--json')) {
  const r = await call('json', {
    response_format: { type: 'json_object' },
    max_tokens: 600,
    messages: [
      { role: 'system', content: 'Answer with ONE JSON object only: {"chatResponse": string, "extracted": [{"field": string, "value": number, "period": "MONTH"|"WEEK"|"YEAR"|null}]}' },
      { role: 'user', content: 'My monthly income is 15,000 EGP.' },
    ],
  });
  try {
    const obj = JSON.parse(r.content.replace(/^```(?:json)?/i, '').replace(/```$/, '').trim());
    jsonOk = typeof obj.chatResponse === 'string' && Array.isArray(obj.extracted);
  } catch { jsonOk = false; }
  console.log(`[json] parsed_as_contract=${jsonOk}`);
}
process.exit(plain.ok && jsonOk !== false ? 0 : 1);
