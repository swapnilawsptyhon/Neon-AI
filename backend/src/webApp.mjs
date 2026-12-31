import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

const WEB_DIR = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..', 'web');

const WEB_APP_CSP = [
  "default-src 'self'",
  "script-src 'self'",
  "style-src 'self'",
  "img-src 'self' data: blob: https:",
  "connect-src 'self' https:",
  "font-src 'self'",
  "manifest-src 'self'",
  "worker-src 'self'",
  "object-src 'none'",
  "base-uri 'none'",
  "form-action 'self'",
  "frame-ancestors 'none'",
].join('; ');

const ALLOWLIST = Object.freeze({
  '/app': {
    file: 'index.html',
    contentType: 'text/html; charset=utf-8',
    cacheControl: 'no-cache',
    isHtml: true,
  },
  '/app/': {
    file: 'index.html',
    contentType: 'text/html; charset=utf-8',
    cacheControl: 'no-cache',
    isHtml: true,
  },
  '/app/index.html': {
    file: 'index.html',
    contentType: 'text/html; charset=utf-8',
    cacheControl: 'no-cache',
    isHtml: true,
  },
  '/app/app.css': {
    file: 'app.css',
    contentType: 'text/css; charset=utf-8',
    cacheControl: 'public, max-age=300',
    isHtml: false,
  },
  '/app/app.js': {
    file: 'app.js',
    contentType: 'application/javascript; charset=utf-8',
    cacheControl: 'public, max-age=300',
    isHtml: false,
  },
  '/manifest.webmanifest': {
    file: 'manifest.webmanifest',
    contentType: 'application/manifest+json; charset=utf-8',
    cacheControl: 'public, max-age=300',
    isHtml: false,
  },
  '/sw.js': {
    file: 'sw.js',
    contentType: 'application/javascript; charset=utf-8',
    cacheControl: 'no-cache',
    isHtml: false,
    serviceWorkerAllowed: '/app',
  },
  '/icons/neon-icon.svg': {
    file: 'neon-icon.svg',
    contentType: 'image/svg+xml; charset=utf-8',
    cacheControl: 'public, max-age=86400',
    isHtml: false,
  },
});

const assetCache = new Map();

function readAllowlistedFile(fileName) {
  const cached = assetCache.get(fileName);
  if (cached) return cached;
  const resolved = path.resolve(WEB_DIR, fileName);
  if (!resolved.startsWith(WEB_DIR + path.sep)) {
    throw new Error('Asset path escaped web directory.');
  }
  const body = fs.readFileSync(resolved);
  assetCache.set(fileName, body);
  return body;
}

export function clearWebAssetCache() {
  assetCache.clear();
}

export function maybeServeWebApp(req, res, pathname) {
  if (req.method !== 'GET' && req.method !== 'HEAD') {
    return false;
  }
  const entry = ALLOWLIST[pathname];
  if (!entry) {
    return false;
  }
  const body = readAllowlistedFile(entry.file);
  res.statusCode = 200;
  res.setHeader('Content-Type', entry.contentType);
  res.setHeader('Cache-Control', entry.cacheControl);
  if (entry.isHtml) {
    res.setHeader('Content-Security-Policy', WEB_APP_CSP);
  }
  if (entry.serviceWorkerAllowed) {
    res.setHeader('Service-Worker-Allowed', entry.serviceWorkerAllowed);
  }
  if (req.method === 'HEAD') {
    res.end();
  } else {
    res.end(body);
  }
  return true;
}

export const WEB_APP_ROUTES = Object.freeze(Object.keys(ALLOWLIST));
export const WEB_APP_SECURITY_CSP = WEB_APP_CSP;
