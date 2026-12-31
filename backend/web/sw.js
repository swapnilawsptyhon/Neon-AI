'use strict';

// Conservative static-shell-only service worker.
// Strictly bypasses /v1/*, /api/*, /health, and any authenticated/non-GET request
// so user conversations, tokens, quota, and wallet/payment data are never cached.
const SHELL_CACHE = 'neon-ai-shell-v1';
const SHELL_ASSETS = [
  '/app',
  '/app/app.css',
  '/app/app.js',
  '/manifest.webmanifest',
  '/icons/neon-icon.svg',
];

self.addEventListener('install', (event) => {
  event.waitUntil(
    caches.open(SHELL_CACHE).then((cache) => cache.addAll(SHELL_ASSETS)).then(() => self.skipWaiting())
  );
});

self.addEventListener('activate', (event) => {
  event.waitUntil(
    caches
      .keys()
      .then((keys) => Promise.all(keys.filter((k) => k !== SHELL_CACHE).map((k) => caches.delete(k))))
      .then(() => self.clients.claim())
  );
});

self.addEventListener('fetch', (event) => {
  const req = event.request;
  if (req.method !== 'GET') return;
  if (req.headers.has('authorization')) return;

  const url = new URL(req.url);
  if (url.origin !== self.location.origin) return;
  if (
    url.pathname.startsWith('/v1/') ||
    url.pathname.startsWith('/api/') ||
    url.pathname === '/health' ||
    url.pathname === '/setup'
  ) {
    return;
  }

  const isShellAsset =
    SHELL_ASSETS.includes(url.pathname) ||
    url.pathname === '/app/' ||
    req.mode === 'navigate';

  if (!isShellAsset) return;

  event.respondWith(
    fetch(req)
      .then((res) => {
        if (res && res.status === 200 && res.type === 'basic') {
          const clone = res.clone();
          caches.open(SHELL_CACHE).then((cache) => cache.put(req, clone)).catch(() => {});
        }
        return res;
      })
      .catch(() => caches.match(req).then((hit) => hit || caches.match('/app')))
  );
});
