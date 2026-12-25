#!/usr/bin/env node
import { pathToFileURL } from 'node:url';

function normalizeBaseUrl(rawUrl, { allowInsecureLocalhost = false } = {}) {
  const clean = String(rawUrl || '').trim().replace(/\/+$/, '');
  if (!clean) {
    throw new Error('NEON_BACKEND_URL is required (for example: https://api.example.com).');
  }
  let parsed;
  try {
    parsed = new URL(clean);
  } catch {
    throw new Error('NEON_BACKEND_URL is not a valid URL.');
  }
  if (parsed.username || parsed.password) {
    throw new Error('NEON_BACKEND_URL must not contain embedded credentials.');
  }
  const isLocal = parsed.hostname === '127.0.0.1' || parsed.hostname === 'localhost';
  if (parsed.protocol !== 'https:' && !(allowInsecureLocalhost && parsed.protocol === 'http:' && isLocal)) {
    throw new Error('NEON_BACKEND_URL must use https://.');
  }
  return parsed.origin + (parsed.pathname === '/' ? '' : parsed.pathname.replace(/\/+$/, ''));
}

async function fetchJsonWithTimeout(fetchImpl, url, { method = 'GET', headers = {}, body, timeoutMs = 10_000 } = {}) {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), timeoutMs);
  const started = Date.now();
  try {
    const res = await fetchImpl(url, {
      method,
      signal: controller.signal,
      headers: { Accept: 'application/json', ...headers },
      ...(body !== undefined ? { body: JSON.stringify(body) } : {}),
    });
    const text = await res.text();
    let json = null;
    try {
      json = text ? JSON.parse(text) : null;
    } catch {
      json = null;
    }
    return { status: res.status, headers: res.headers, json, latencyMs: Date.now() - started };
  } finally {
    clearTimeout(timer);
  }
}

/**
 * Read-only, non-destructive smoke test suite for a deployed Neon AI backend.
 * Safe to run against production: never creates checkout sessions, charges cards,
 * or prints auth tokens/secrets.
 */
export async function runLiveSmokeCheck({
  baseUrl,
  clientToken = '',
  testIntent = false,
  timeoutMs = 10_000,
  fetchImpl = globalThis.fetch,
  allowInsecureLocalhost = false,
} = {}) {
  const origin = normalizeBaseUrl(baseUrl, { allowInsecureLocalhost });
  const authHeaders = clientToken.trim() ? { Authorization: `Bearer ${clientToken.trim()}` } : {};
  const checks = [];

  const record = (name, ok, detail, status = null, latencyMs = null) => {
    checks.push({ name, ok: Boolean(ok), detail, status, latencyMs });
  };

  // 1. /health + security headers
  const health = await fetchJsonWithTimeout(fetchImpl, `${origin}/health`, { timeoutMs });
  const nosniff = health.headers.get('x-content-type-options') === 'nosniff';
  const frameDeny = health.headers.get('x-frame-options') === 'DENY';
  const tokenLeaked = clientToken.trim() && JSON.stringify(health.json || {}).includes(clientToken.trim());
  record(
    'health_and_security_headers',
    health.status === 200 && health.json?.ok === true && nosniff && frameDeny && !tokenLeaked,
    `HTTP ${health.status}, nosniff=${nosniff}, xFrameDeny=${frameDeny}`,
    health.status,
    health.latencyMs
  );

  // 2. /v1/status readiness telemetry
  const statusRes = await fetchJsonWithTimeout(fetchImpl, `${origin}/v1/status`, { timeoutMs });
  const hasReadiness = Boolean(statusRes.json?.version && statusRes.json?.readiness && statusRes.json?.footballData);
  record(
    'status_readiness',
    statusRes.status === 200 && hasReadiness,
    hasReadiness
      ? `v${statusRes.json.version}, flights=${Boolean(statusRes.json.flights?.duffelConfigured)}, football=${Boolean(statusRes.json.footballData?.configured)}, intent=${Boolean(statusRes.json.aiIntent?.configured)}`
      : `HTTP ${statusRes.status}, missing readiness fields`,
    statusRes.status,
    statusRes.latencyMs
  );

  // 3. Football competitions allowlist (respects optional client bearer token)
  const comps = await fetchJsonWithTimeout(fetchImpl, `${origin}/v1/football/competitions`, {
    headers: authHeaders,
    timeoutMs,
  });
  const compsOk = comps.status === 200 && Array.isArray(comps.json?.competitions) && comps.json.competitions.length >= 1;
  record(
    'football_competitions',
    compsOk,
    compsOk ? `${comps.json.competitions.length} competitions listed (configured=${Boolean(comps.json.configured)})` : `HTTP ${comps.status}`,
    comps.status,
    comps.latencyMs
  );

  // 4. Input validation guard rejects unknown competition code
  const invalidComp = await fetchJsonWithTimeout(fetchImpl, `${origin}/v1/football/competitions/INVALID/standings`, {
    headers: authHeaders,
    timeoutMs,
  });
  record(
    'football_validation_guard',
    invalidComp.status === 400,
    `Expected HTTP 400 for INVALID competition, got ${invalidComp.status}`,
    invalidComp.status,
    invalidComp.latencyMs
  );

  // 5. Honest standings check: 200 (live) or 503 (unconfigured)
  const standings = await fetchJsonWithTimeout(fetchImpl, `${origin}/v1/football/competitions/PL/standings`, {
    headers: authHeaders,
    timeoutMs,
  });
  const standingsOk =
    (standings.status === 200 && Array.isArray(standings.json?.table)) || standings.status === 503;
  record(
    'football_standings_contract',
    standingsOk,
    standings.status === 200
      ? `Live table returned (${standings.json?.table?.length || 0} rows)`
      : standings.status === 503
        ? 'Honestly unconfigured (HTTP 503)'
        : `Unexpected HTTP ${standings.status}`,
    standings.status,
    standings.latencyMs
  );

  // 6. Optional Gemini intent routing check (only when explicitly opted in)
  if (testIntent) {
    const intentRes = await fetchJsonWithTimeout(fetchImpl, `${origin}/v1/ai/intent`, {
      method: 'POST',
      headers: { ...authHeaders, 'Content-Type': 'application/json' },
      body: { goal: 'Book me a flight to London.', todayIso: new Date().toISOString().slice(0, 10) },
      timeoutMs,
    });
    const routingStatus = intentRes.json?.routing?.status;
    const missingFields = intentRes.json?.routing?.missingFields || [];
    const intentOk =
      intentRes.status === 503 ||
      (intentRes.status === 200 && routingStatus === 'NEEDS_INPUT' && missingFields.includes('origin'));
    record(
      'ai_intent_needs_input_contract',
      intentOk,
      intentRes.status === 503
        ? 'Honestly unconfigured (HTTP 503)'
        : `HTTP ${intentRes.status}, routing=${routingStatus}, missing=${missingFields.join(',')}`,
      intentRes.status,
      intentRes.latencyMs
    );
  }

  const passed = checks.filter((c) => c.ok).length;
  return {
    ok: passed === checks.length,
    passed,
    total: checks.length,
    checks,
  };
}

const isDirectRun = process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href;
if (isDirectRun) {
  const baseUrl = process.env.NEON_BACKEND_URL || '';
  const clientToken = process.env.NEON_CLIENT_TOKEN || '';
  const testIntent = process.env.SMOKE_TEST_INTENT === '1';

  runLiveSmokeCheck({ baseUrl, clientToken, testIntent })
    .then((report) => {
      for (const check of report.checks) {
        const badge = check.ok ? 'PASS' : 'FAIL';
        const ms = check.latencyMs != null ? ` (${check.latencyMs}ms)` : '';
        console.log(`[${badge}] ${check.name}${ms} — ${check.detail}`);
      }
      console.log(`SMOKE_SUMMARY: ${report.passed}/${report.total} passed`);
      process.exitCode = report.ok ? 0 : 1;
    })
    .catch((err) => {
      console.error(`SMOKE_ERROR: ${err?.message || err}`);
      process.exitCode = 1;
    });
}
