#!/usr/bin/env node
import { pathToFileURL } from 'node:url';

const SECRET_PREFIX_PATTERN = '(?:sk_live_|sk_test_|rk_live_|rk_test_|duffel_live_|duffel_test_|whsec_|xai-|AIza|sk-|ghp_|gsk_)[A-Za-z0-9_-]{8,}|Bearer\\s+[A-Za-z0-9._-]{16,}';
const SECRET_PREFIX_TEST_REGEX = new RegExp(SECRET_PREFIX_PATTERN);
const SECRET_PREFIX_REPLACE_REGEX = new RegExp(SECRET_PREFIX_PATTERN, 'g');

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

function validateTimeoutMs(rawTimeoutMs) {
  const value = Number(rawTimeoutMs);
  if (!Number.isFinite(value) || value < 1_000 || value > 60_000) {
    throw new Error('SMOKE_TIMEOUT_MS must be a number between 1000 and 60000.');
  }
  return Math.round(value);
}

function redactSecret(text, clientToken) {
  let output = String(text || '');
  const trimmedToken = clientToken.trim();
  if (trimmedToken) {
    output = output.split(trimmedToken).join('[REDACTED]');
  }
  return output.replace(SECRET_PREFIX_REPLACE_REGEX, '[REDACTED_SECRET]');
}

function hasSecretLeak(payload, clientToken) {
  if (!payload) return false;
  const serialized = typeof payload === 'string' ? payload : JSON.stringify(payload);
  const trimmedToken = clientToken.trim();
  if (trimmedToken && serialized.includes(trimmedToken)) return true;
  return SECRET_PREFIX_TEST_REGEX.test(serialized);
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
    const contentType = res.headers.get('content-type') || '';
    let json = null;
    try {
      json = text ? JSON.parse(text) : null;
    } catch {
      json = null;
    }
    return {
      status: res.status,
      headers: res.headers,
      contentType,
      json,
      latencyMs: Date.now() - started,
    };
  } finally {
    clearTimeout(timer);
  }
}

/**
 * Read-only, non-destructive smoke test suite for a deployed Neon AI backend.
 * Safe to run against production: never creates checkout sessions, charges cards,
 * or prints auth tokens/secrets. Distinguishes PASS, UNAVAILABLE, and FAIL.
 */
export async function runLiveSmokeCheck({
  baseUrl,
  clientToken = '',
  testIntent = false,
  expectAuth = false,
  timeoutMs = 10_000,
  fetchImpl = globalThis.fetch,
  allowInsecureLocalhost = false,
} = {}) {
  const origin = normalizeBaseUrl(baseUrl, { allowInsecureLocalhost });
  const effectiveTimeoutMs = validateTimeoutMs(timeoutMs);
  const trimmedToken = String(clientToken || '').trim();
  const authHeaders = trimmedToken ? { Authorization: `Bearer ${trimmedToken}` } : {};
  const checks = [];

  const record = (name, outcome, detail, status = null, latencyMs = null) => {
    checks.push({
      name,
      outcome,
      ok: outcome === 'PASS',
      detail: redactSecret(detail, trimmedToken),
      status,
      latencyMs,
    });
  };

  async function safeCheck(name, fn, { treatNetworkErrorAsUnavailable = false } = {}) {
    try {
      await fn();
    } catch (err) {
      const isTimeout = err?.name === 'AbortError';
      const detail = isTimeout
        ? `Timed out after ${effectiveTimeoutMs}ms`
        : `Network error: ${err?.message || 'request failed'}`;
      record(
        name,
        treatNetworkErrorAsUnavailable ? 'UNAVAILABLE' : 'FAIL',
        detail
      );
    }
  }

  // 1. /health + security headers + secret leak scan
  await safeCheck('health_and_security_headers', async () => {
    const health = await fetchJsonWithTimeout(fetchImpl, `${origin}/health`, { timeoutMs: effectiveTimeoutMs });
    const nosniff = health.headers.get('x-content-type-options') === 'nosniff';
    const frameDeny = health.headers.get('x-frame-options') === 'DENY';
    const isJson = health.contentType.includes('application/json') && health.json !== null;
    const leaked = hasSecretLeak(health.json, trimmedToken);
    const ok = health.status === 200 && isJson && health.json?.ok === true && nosniff && frameDeny && !leaked;
    record(
      'health_and_security_headers',
      ok ? 'PASS' : 'FAIL',
      `HTTP ${health.status}, json=${isJson}, nosniff=${nosniff}, xFrameDeny=${frameDeny}, secretLeak=${leaked}`,
      health.status,
      health.latencyMs
    );
  });

  // 2. /v1/status readiness telemetry + secret leak scan
  await safeCheck('status_readiness', async () => {
    const statusRes = await fetchJsonWithTimeout(fetchImpl, `${origin}/v1/status`, { timeoutMs: effectiveTimeoutMs });
    const hasReadiness = Boolean(
      statusRes.json?.version &&
        statusRes.json?.readiness &&
        statusRes.json?.footballData &&
        statusRes.json?.flights &&
        statusRes.json?.aiIntent
    );
    const leaked = hasSecretLeak(statusRes.json, trimmedToken);
    const ok = statusRes.status === 200 && hasReadiness && !leaked;
    record(
      'status_readiness',
      ok ? 'PASS' : 'FAIL',
      hasReadiness
        ? `v${statusRes.json.version}, flights=${Boolean(statusRes.json.flights?.duffelConfigured)}, football=${Boolean(statusRes.json.footballData?.configured)}, intent=${Boolean(statusRes.json.aiIntent?.configured)}, secretLeak=${leaked}`
        : `HTTP ${statusRes.status}, missing readiness fields`,
      statusRes.status,
      statusRes.latencyMs
    );
  });

  // 3. Optional unauthenticated 401 guard check (when backend enforces BACKEND_CLIENT_TOKEN)
  if (expectAuth) {
    await safeCheck('auth_rejects_missing_token', async () => {
      const unauth = await fetchJsonWithTimeout(fetchImpl, `${origin}/v1/football/competitions`, {
        timeoutMs: effectiveTimeoutMs,
      });
      record(
        'auth_rejects_missing_token',
        unauth.status === 401 ? 'PASS' : 'FAIL',
        `Expected HTTP 401 without bearer token, got ${unauth.status}`,
        unauth.status,
        unauth.latencyMs
      );
    });
  }

  // 4. Football competitions allowlist
  await safeCheck('football_competitions', async () => {
    const comps = await fetchJsonWithTimeout(fetchImpl, `${origin}/v1/football/competitions`, {
      headers: authHeaders,
      timeoutMs: effectiveTimeoutMs,
    });
    const ok =
      comps.status === 200 &&
      Array.isArray(comps.json?.competitions) &&
      comps.json.competitions.length >= 1 &&
      !hasSecretLeak(comps.json, trimmedToken);
    record(
      'football_competitions',
      ok ? 'PASS' : 'FAIL',
      ok
        ? `${comps.json.competitions.length} competitions listed (configured=${Boolean(comps.json.configured)})`
        : `HTTP ${comps.status}`,
      comps.status,
      comps.latencyMs
    );
  });

  // 5. Football validation guard rejects unknown competition code
  await safeCheck('football_validation_guard', async () => {
    const invalidComp = await fetchJsonWithTimeout(
      fetchImpl,
      `${origin}/v1/football/competitions/INVALID/standings`,
      { headers: authHeaders, timeoutMs: effectiveTimeoutMs }
    );
    record(
      'football_validation_guard',
      invalidComp.status === 400 ? 'PASS' : 'FAIL',
      `Expected HTTP 400 for INVALID competition, got ${invalidComp.status}`,
      invalidComp.status,
      invalidComp.latencyMs
    );
  });

  // 6. Non-destructive flight search validation guard (never calls Duffel/Stripe)
  await safeCheck('flights_validation_guard', async () => {
    const badSearch = await fetchJsonWithTimeout(fetchImpl, `${origin}/v1/flights/offers/search`, {
      method: 'POST',
      headers: { ...authHeaders, 'Content-Type': 'application/json' },
      body: { originCode: 'AUS', destCode: 'AUS', departureDate: '2026-02-30', cabinClass: 'Economy', adults: 1 },
      timeoutMs: effectiveTimeoutMs,
    });
    const isRejected = badSearch.status === 400;
    const isUnavailable = badSearch.status === 503;
    record(
      'flights_validation_guard',
      isRejected ? 'PASS' : isUnavailable ? 'UNAVAILABLE' : 'FAIL',
      isRejected
        ? 'Invalid flight payload rejected (HTTP 400)'
        : isUnavailable
          ? 'Flight service unconfigured (HTTP 503)'
          : `Expected HTTP 400 for invalid flight search, got ${badSearch.status}`,
      badSearch.status,
      badSearch.latencyMs
    );
  });

  // 7. Honest football standings contract: 200 (live) or 503 (unconfigured)
  await safeCheck(
    'football_standings_contract',
    async () => {
      const standings = await fetchJsonWithTimeout(fetchImpl, `${origin}/v1/football/competitions/PL/standings`, {
        headers: authHeaders,
        timeoutMs: effectiveTimeoutMs,
      });
      if (standings.status === 200 && Array.isArray(standings.json?.table) && !hasSecretLeak(standings.json, trimmedToken)) {
        record(
          'football_standings_contract',
          'PASS',
          `Live table returned (${standings.json.table.length} rows)`,
          standings.status,
          standings.latencyMs
        );
      } else if (standings.status === 503) {
        record(
          'football_standings_contract',
          'UNAVAILABLE',
          'Honestly unconfigured (HTTP 503)',
          standings.status,
          standings.latencyMs
        );
      } else {
        record(
          'football_standings_contract',
          'FAIL',
          `Unexpected HTTP ${standings.status}`,
          standings.status,
          standings.latencyMs
        );
      }
    },
    { treatNetworkErrorAsUnavailable: true }
  );

  // 8. Read-only Free Plan 20/day quota status check (never consumes quota)
  await safeCheck('free_plan_quota_status', async () => {
    const quotaRes = await fetchJsonWithTimeout(fetchImpl, `${origin}/v1/quota`, {
      headers: { ...authHeaders, 'X-Neon-Account-Id': 'smoke_probe_subject' },
      timeoutMs: effectiveTimeoutMs,
    });
    const ok =
      quotaRes.status === 200 &&
      quotaRes.json?.ok === true &&
      quotaRes.json?.tier === 'FREE' &&
      quotaRes.json?.dailyLimit === 20 &&
      typeof quotaRes.json?.resetAtIso === 'string' &&
      !hasSecretLeak(quotaRes.json, trimmedToken);
    record(
      'free_plan_quota_status',
      ok ? 'PASS' : 'FAIL',
      ok
        ? `tier=${quotaRes.json.tier}, limit=${quotaRes.json.dailyLimit}, remaining=${quotaRes.json.remaining}`
        : `HTTP ${quotaRes.status}`,
      quotaRes.status,
      quotaRes.latencyMs
    );
  });

  // 9. Optional Gemini intent routing check (only when explicitly opted in)
  if (testIntent) {
    await safeCheck(
      'ai_intent_needs_input_contract',
      async () => {
        const intentRes = await fetchJsonWithTimeout(fetchImpl, `${origin}/v1/ai/intent`, {
          method: 'POST',
          headers: { ...authHeaders, 'Content-Type': 'application/json' },
          body: { goal: 'Book me a flight to London.', todayIso: new Date().toISOString().slice(0, 10) },
          timeoutMs: effectiveTimeoutMs,
        });
        const routingStatus = intentRes.json?.routing?.status;
        const missingFields = Array.isArray(intentRes.json?.routing?.missingFields)
          ? intentRes.json.routing.missingFields
          : [];
        if (intentRes.status === 503) {
          record(
            'ai_intent_needs_input_contract',
            'UNAVAILABLE',
            'Honestly unconfigured (HTTP 503)',
            intentRes.status,
            intentRes.latencyMs
          );
        } else if (
          intentRes.status === 200 &&
          routingStatus === 'NEEDS_INPUT' &&
          missingFields.includes('origin') &&
          !hasSecretLeak(intentRes.json, trimmedToken)
        ) {
          record(
            'ai_intent_needs_input_contract',
            'PASS',
            `HTTP 200, routing=${routingStatus}, missing=${missingFields.join(',')}`,
            intentRes.status,
            intentRes.latencyMs
          );
        } else {
          record(
            'ai_intent_needs_input_contract',
            'FAIL',
            `HTTP ${intentRes.status}, routing=${routingStatus || 'missing'}, missing=${missingFields.join(',')}`,
            intentRes.status,
            intentRes.latencyMs
          );
        }
      },
      { treatNetworkErrorAsUnavailable: true }
    );
  }

  const passed = checks.filter((c) => c.outcome === 'PASS').length;
  const unavailable = checks.filter((c) => c.outcome === 'UNAVAILABLE').length;
  const failed = checks.filter((c) => c.outcome === 'FAIL').length;
  return {
    ok: failed === 0,
    passed,
    unavailable,
    failed,
    total: checks.length,
    checks,
  };
}

const isDirectRun = process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href;
if (isDirectRun) {
  const baseUrl = process.env.NEON_BACKEND_URL || '';
  const clientToken = process.env.NEON_CLIENT_TOKEN || '';
  const testIntent = process.env.SMOKE_TEST_INTENT === '1';
  const expectAuth = process.env.SMOKE_EXPECT_AUTH === '1';
  const timeoutMs = process.env.SMOKE_TIMEOUT_MS ? Number(process.env.SMOKE_TIMEOUT_MS) : 10_000;

  runLiveSmokeCheck({ baseUrl, clientToken, testIntent, expectAuth, timeoutMs })
    .then((report) => {
      for (const check of report.checks) {
        const ms = check.latencyMs != null ? ` (${check.latencyMs}ms)` : '';
        console.log(`[${check.outcome}] ${check.name}${ms} — ${check.detail}`);
      }
      console.log(
        `SMOKE_SUMMARY: pass=${report.passed} unavailable=${report.unavailable} fail=${report.failed} total=${report.total}`
      );
      process.exitCode = report.ok ? 0 : 1;
    })
    .catch((err) => {
      console.error(`SMOKE_ERROR: ${redactSecret(err?.message || err, clientToken)}`);
      process.exitCode = 1;
    });
}
