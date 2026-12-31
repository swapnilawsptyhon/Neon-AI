import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { createApp } from '../src/server.mjs';
import { loadConfig } from '../src/config.mjs';
import { WEB_APP_ROUTES, WEB_APP_SECURITY_CSP } from '../src/webApp.mjs';

const BACKEND_ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..');

function makeTestConfig(overrides = {}) {
  return loadConfig({
    NODE_ENV: 'test',
    REQUIRE_CLIENT_AUTH: 'false',
    ...overrides,
  });
}

async function withServer(config, fn) {
  const server = createApp({ config });
  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
  const addr = server.address();
  const baseUrl = `http://127.0.0.1:${addr.port}`;
  try {
    await fn(baseUrl);
  } finally {
    await new Promise((resolve) => server.close(resolve));
  }
}

test('W1. Responsive Web App shell & PWA assets serve cleanly with strict CSP while preserving GET / JSON', async () => {
  await withServer(makeTestConfig(), async (baseUrl) => {
    // 1. Existing JSON health contract at GET / is completely preserved
    const rootRes = await fetch(`${baseUrl}/`);
    assert.equal(rootRes.status, 200);
    assert.match(rootRes.headers.get('content-type') || '', /application\/json/);
    const rootJson = await rootRes.json();
    assert.equal(rootJson.ok, true);
    assert.equal(rootJson.service, 'neon-ai-backend');

    // 2. HTML shell at /app has strict CSP, viewport-fit=cover, Apple PWA tags, and zero inline scripts
    const appRes = await fetch(`${baseUrl}/app`);
    assert.equal(appRes.status, 200);
    assert.match(appRes.headers.get('content-type') || '', /text\/html/);
    assert.equal(appRes.headers.get('content-security-policy'), WEB_APP_SECURITY_CSP);
    assert.equal(appRes.headers.get('x-frame-options'), 'DENY');
    assert.equal(appRes.headers.get('x-content-type-options'), 'nosniff');
    assert.equal(appRes.headers.get('cache-control'), 'no-cache');
    const html = await appRes.text();
    assert.match(html, /viewport-fit=cover/);
    assert.match(html, /apple-mobile-web-app-capable/);
    assert.match(html, /<link rel="manifest" href="\/manifest\.webmanifest"/);
    assert.match(html, /<script type="module" src="\/app\/app\.js"><\/script>/);
    assert.doesNotMatch(html, /<script(?![^>]*src=)/i, 'must not contain inline scripts');

    // 3. CSS, JS, Manifest, Service Worker, and Vector SVG Icon all return 200
    for (const route of ['/app/app.css', '/app/app.js', '/manifest.webmanifest', '/sw.js', '/icons/neon-icon.svg']) {
      assert.ok(WEB_APP_ROUTES.includes(route));
      const res = await fetch(`${baseUrl}${route}`);
      assert.equal(res.status, 200, `${route} should return 200`);
    }

    const manifestRes = await fetch(`${baseUrl}/manifest.webmanifest`);
    const manifest = await manifestRes.json();
    assert.equal(manifest.name, 'Neon AI');
    assert.equal(manifest.start_url, '/app');
    assert.equal(manifest.display, 'standalone');

    const swRes = await fetch(`${baseUrl}/sw.js`);
    assert.equal(swRes.headers.get('service-worker-allowed'), '/app');
    assert.equal(swRes.headers.get('cache-control'), 'no-cache');

    // 4. HEAD requests work cleanly for caching/CDN probes
    const headRes = await fetch(`${baseUrl}/app/app.css`, { method: 'HEAD' });
    assert.equal(headRes.status, 200);
  });
});

test('W2. Web static server blocks path traversal and unknown web paths', async () => {
  await withServer(makeTestConfig(), async (baseUrl) => {
    for (const badPath of [
      '/app/../src/server.mjs',
      '/app/%2e%2e/package.json',
      '/app/secret.env',
      '/icons/../package.json',
    ]) {
      const res = await fetch(`${baseUrl}${badPath}`);
      assert.equal(res.status, 404, `${badPath} must return 404`);
    }
  });
});

test('W3. Web client enforces DOM safety, in-memory-only tokens, responsive breakpoints, accessibility & offline rules', () => {
  const jsRaw = fs.readFileSync(path.join(BACKEND_ROOT, 'web', 'app.js'), 'utf8');
  const js = jsRaw
    .replace(/\/\*[\s\S]*?\*\//g, '')
    .replace(/^\s*\/\/.*$/gm, '');
  const css = fs.readFileSync(path.join(BACKEND_ROOT, 'web', 'app.css'), 'utf8');
  const sw = fs.readFileSync(path.join(BACKEND_ROOT, 'web', 'sw.js'), 'utf8');

  // Strict DOM safety (no innerHTML / outerHTML / eval / document.write)
  assert.doesNotMatch(js, /\.innerHTML\s*=/);
  assert.doesNotMatch(js, /\.outerHTML\s*=/);
  assert.doesNotMatch(js, /document\.write\s*\(/);
  assert.doesNotMatch(js, /\beval\s*\(/);
  assert.doesNotMatch(js, /new Function\s*\(/);

  // Only theme preference touches localStorage; auth tokens stay strictly in memory
  const lsMatches = js.match(/localStorage\.\w+\([^)]+\)/g) || [];
  assert.ok(lsMatches.length > 0);
  for (const call of lsMatches) {
    assert.match(call, /neon_theme_pref/, `Unexpected localStorage usage: ${call}`);
  }
  assert.doesNotMatch(js, /\bsessionStorage\s*[.[]/);

  // Responsive breakpoints & cross-device features
  assert.match(css, /max-width:\s*599px/);
  assert.match(css, /min-width:\s*600px/);
  assert.match(css, /min-width:\s*1440px/);
  assert.match(css, /prefers-reduced-motion:\s*reduce/);
  assert.match(css, /pointer:\s*coarse/);
  assert.match(css, /env\(safe-area-inset-bottom/);
  assert.match(css, /env\(safe-area-inset-top/);
  assert.match(css, /font-size:\s*16px/);
  assert.match(css, /:focus-visible/);
  assert.match(css, /data-theme="light"/);
  assert.match(css, /data-theme="dark"/);

  // Service worker strictly skips API and authenticated requests
  assert.match(sw, /url\.pathname\.startsWith\('\/v1\/'\)/);
  assert.match(sw, /url\.pathname\.startsWith\('\/api\/'\)/);
  assert.match(sw, /req\.headers\.has\('authorization'\)/);

  // Football Kingdom displays games/fixtures, status filters, match events, and full standings
  assert.match(js, /\/matches`/);
  assert.match(js, /\/events`/);
  assert.match(js, /Games & Fixtures/);
  assert.match(css, /\.matches-grid/);
});
