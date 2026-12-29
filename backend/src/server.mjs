import crypto from 'node:crypto';
import fs from 'node:fs';
import http from 'node:http';
import os from 'node:os';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { createAgentIntentService, validateAgentIntentRequest } from './agentIntent.mjs';
import { createAiCouncilService, validateAiCouncilRequest } from './aiCouncil.mjs';
import { createAiChatProxyService, validateAiChatRequest } from './aiProxy.mjs';
import { assertProductionConfig, loadConfig } from './config.mjs';
import {
  constantTimeEqualString,
  generateOrderId,
  isValidUserAccountId,
  redactSecrets,
  signUserSessionToken,
  verifyDuffelWebhookSignature,
  verifyStripeWebhookSignature,
  verifyUserSessionToken,
} from './crypto.mjs';
import { createDuffelClient, getCarrierCheckInUrl, toPublicOffer } from './duffel.mjs';
import { createFirebaseAuthVerifier } from './firebaseAuth.mjs';
import { createFootballDataClient, FOOTBALL_COMPETITIONS } from './footballData.mjs';
import {
  computeObfuscatedAccountId,
  createGooglePlayClient,
  GOOGLE_PLAY_CREDIT_PACKS,
  hashPurchaseToken,
} from './googlePlay.mjs';
import { createPayPalClient } from './paypal.mjs';
import { createQuotaStore, normalizeQuotaSubject } from './quota.mjs';
import { createRevocationStore } from './revocationStore.mjs';
import { createSecretStore } from './secretStore.mjs';
import { renderSetupPage } from './setupPage.mjs';
import { openSqliteDb } from './sqliteDb.mjs';
import {
  createSqliteOrderStore,
  createSqliteQuotaStore,
  createSqliteRevocationStore,
  createSqliteWalletStore,
  migrateLegacyJsonIntoSqlite,
  NEON_PAY_PLAN_PRICES_CENTS,
} from './sqliteStores.mjs';
import { createOrderStore } from './store.mjs';
import { createStripeClient, summarizeStripePaymentMethod } from './stripe.mjs';
import {
  escapeHtml,
  getUtcTodayIso,
  isValidOrderId,
  validateCheckoutRequest,
  validatePublicHttpsUrl,
  validateSearchRequest,
} from './validation.mjs';

const MAX_BODY_BYTES = 1_048_576; // 1 MB
const MAX_AI_CHAT_BODY_BYTES = 6 * 1024 * 1024; // 6 MB (supports validated 4 MB base64 attachments)

export function toPublicOrder(order) {
  const passengerName = `${order.traveler?.firstName || ''} ${order.traveler?.lastName || ''}`.trim() || 'Passenger';
  const safeCheckIn = order.checkInUrl ? validatePublicHttpsUrl(order.checkInUrl) : null;
  return {
    orderId: order.orderId,
    status: order.status,
    pnrCode: order.pnrCode || '',
    eTicketNumber: order.eTicketNumber || '',
    carrierCode: order.offer?.carrierCode || 'UA',
    carrierName: order.offer?.carrierName || 'Airline',
    flightNumber: order.offer?.flightNumber || '',
    originCode: order.offer?.originCode || '',
    destCode: order.offer?.destCode || '',
    departureDate: order.offer?.departureDate || '',
    departureTime: order.offer?.departureTime || '',
    arrivalTime: order.offer?.arrivalTime || '',
    cabinClass: order.offer?.cabinClass || 'Economy',
    passengerName,
    amountPaidCents: Number(order.amountPaidCents || 0),
    expectedAmountCents: Number(order.amountCents || 0),
    currency: order.currency || 'USD',
    paymentMethodSummary: order.paymentMethodSummary || 'Stripe Hosted Checkout',
    paymentVerified: Boolean(order.paymentVerified),
    paymentStatus: order.paymentStatus || '',
    paymentTransactionId: order.paymentTransactionId || '',
    ...(safeCheckIn ? { checkInUrl: safeCheckIn } : {}),
    statusMessage: order.statusMessage || '',
  };
}

export function verifyStripeSessionPayment(stripeSession, order) {
  if (!stripeSession || typeof stripeSession !== 'object') {
    return { verified: false, outcome: 'PENDING', reason: 'Empty payment provider response.' };
  }
  if (order.stripeSessionId && stripeSession.id !== order.stripeSessionId) {
    return { verified: false, outcome: 'PENDING', reason: 'Payment provider returned a different checkout session.' };
  }
  const sessionStatus = String(stripeSession.status || '').trim().toLowerCase();
  const paymentStatus = String(stripeSession.payment_status || '').trim().toLowerCase();
  const paymentIntent = stripeSession.payment_intent;
  const piObj = paymentIntent && typeof paymentIntent === 'object' ? paymentIntent : null;
  const piStatus = String(piObj?.status || '').trim().toLowerCase();
  const transactionId = String(piObj?.id || (typeof paymentIntent === 'string' ? paymentIntent : '') || '').trim();
  const paidAmount = Number(stripeSession.amount_total);
  const paidCurrency = String(stripeSession.currency || '').trim().toUpperCase();
  const paymentMethodSummary = summarizeStripePaymentMethod(stripeSession);

  if (sessionStatus === 'expired') {
    return {
      verified: false,
      outcome: 'EXPIRED',
      paymentStatus: paymentStatus || 'unpaid',
      transactionId,
      paymentMethodSummary,
      reason: 'Checkout session expired before payment completed.',
    };
  }
  if (piStatus === 'canceled') {
    return {
      verified: false,
      outcome: 'FAILED',
      paymentStatus: 'canceled',
      transactionId,
      paymentMethodSummary,
      reason: 'Payment provider reported the transaction was canceled.',
    };
  }
  if (paymentStatus !== 'paid') {
    return {
      verified: false,
      outcome: 'PENDING',
      paymentStatus: paymentStatus || 'unpaid',
      transactionId,
      paymentMethodSummary,
      reason: `Payment provider reports status "${paymentStatus || 'unpaid'}", not paid.`,
    };
  }
  if (piStatus && piStatus !== 'succeeded') {
    return {
      verified: false,
      outcome: piStatus === 'requires_payment_method' ? 'FAILED' : 'PENDING',
      paymentStatus: piStatus,
      transactionId,
      paymentMethodSummary,
      reason: `PaymentIntent status is "${piStatus}", not succeeded.`,
    };
  }
  if (
    !Number.isSafeInteger(paidAmount) ||
    paidAmount !== order.amountCents ||
    !paidCurrency ||
    paidCurrency !== order.currency
  ) {
    return {
      verified: false,
      outcome: 'AMOUNT_MISMATCH',
      paymentStatus: 'paid',
      amountPaidCents: Number.isSafeInteger(paidAmount) ? paidAmount : 0,
      currency: paidCurrency,
      transactionId,
      paymentMethodSummary,
      reason: 'Paid amount or currency did not match quoted fare; manual review required.',
    };
  }
  return {
    verified: true,
    outcome: 'PAID',
    paymentStatus: 'paid',
    amountPaidCents: paidAmount,
    currency: paidCurrency,
    transactionId,
    paymentMethodSummary,
    reason: 'Payment verified directly with Stripe.',
  };
}

function createRateLimiter({ limitPerMinute, now, maxKeys = 10_000 }) {
  const buckets = new Map();
  let lastSweep = now();
  return function check(ip) {
    const current = now();
    if (current - lastSweep > 60_000) {
      for (const [key, entry] of buckets.entries()) {
        if (current - entry.windowStart >= 60_000) buckets.delete(key);
      }
      lastSweep = current;
    }
    const key = ip || 'unknown';
    const entry = buckets.get(key);
    if (!entry || current - entry.windowStart >= 60_000) {
      if (buckets.size >= maxKeys) {
        const oldestKey = buckets.keys().next().value;
        if (oldestKey !== undefined) buckets.delete(oldestKey);
      }
      buckets.set(key, { windowStart: current, count: 1 });
      return true;
    }
    entry.count += 1;
    return entry.count <= limitPerMinute;
  };
}

function createShortTtlSearchCache({ ttlMs = 30_000, maxEntries = 100, now }) {
  const cache = new Map();
  return {
    get(key) {
      const entry = cache.get(key);
      if (!entry) return null;
      if (now() - entry.cachedAtMs >= ttlMs) {
        cache.delete(key);
        return null;
      }
      return entry.offers;
    },
    set(key, offers) {
      if (cache.size >= maxEntries) {
        const oldestKey = cache.keys().next().value;
        if (oldestKey !== undefined) cache.delete(oldestKey);
      }
      cache.set(key, { cachedAtMs: now(), offers });
    },
  };
}

function bufferFromPreparsedBody(raw, maxBytes) {
  let buf;
  if (Buffer.isBuffer(raw)) {
    buf = raw;
  } else if (typeof raw === 'string') {
    buf = Buffer.from(raw, 'utf8');
  } else if (raw && typeof raw === 'object') {
    buf = Buffer.from(JSON.stringify(raw), 'utf8');
  } else {
    buf = Buffer.alloc(0);
  }
  if (buf.length > maxBytes) {
    const err = new Error('Request body exceeded size limit.');
    err.statusCode = 413;
    throw err;
  }
  return buf;
}

async function readBoundedBody(req, maxBytes = MAX_BODY_BYTES) {
  if (req.rawBody !== undefined) {
    return bufferFromPreparsedBody(req.rawBody, maxBytes);
  }
  if (req.readableEnded && req.body !== undefined) {
    return bufferFromPreparsedBody(req.body, maxBytes);
  }
  return new Promise((resolve, reject) => {
    const chunks = [];
    let total = 0;
    let settled = false;
    req.on('data', (chunk) => {
      if (settled) return;
      total += chunk.length;
      if (total > maxBytes) {
        settled = true;
        const err = new Error('Request body exceeded size limit.');
        err.statusCode = 413;
        if (typeof req.destroy === 'function') req.destroy();
        reject(err);
        return;
      }
      chunks.push(chunk);
    });
    req.on('end', () => {
      if (settled) return;
      settled = true;
      resolve(Buffer.concat(chunks));
    });
    req.on('error', (err) => {
      if (settled) return;
      settled = true;
      reject(err);
    });
  });
}

function parseJsonBody(rawBuffer) {
  const text = rawBuffer.toString('utf8').trim();
  if (!text) return {};
  try {
    return JSON.parse(text, (key, value) =>
      key === '__proto__' || key === 'constructor' || key === 'prototype' ? undefined : value
    );
  } catch {
    const err = new Error('Invalid JSON request body.');
    err.statusCode = 400;
    throw err;
  }
}

function applySecurityAndCorsHeaders(req, res, config) {
  res.setHeader('X-Content-Type-Options', 'nosniff');
  res.setHeader('X-Frame-Options', 'DENY');
  res.setHeader('Permissions-Policy', 'camera=(), microphone=(), geolocation=()');
  res.setHeader('Referrer-Policy', 'no-referrer');
  res.setHeader('Strict-Transport-Security', 'max-age=31536000; includeSubDomains');
  res.setHeader('Cross-Origin-Opener-Policy', 'same-origin');
  res.setHeader('Cross-Origin-Resource-Policy', 'same-origin');
  res.setHeader('X-DNS-Prefetch-Control', 'off');
  res.setHeader('X-Permitted-Cross-Domain-Policies', 'none');
  res.setHeader('Cache-Control', 'no-store');

  const origin = req.headers.origin;
  if (typeof origin === 'string' && config.allowedOrigins.includes(origin.replace(/\/+$/, ''))) {
    res.setHeader('Access-Control-Allow-Origin', origin.replace(/\/+$/, ''));
    res.setHeader('Vary', 'Origin');
    res.setHeader('Access-Control-Allow-Methods', 'GET,POST,OPTIONS');
    res.setHeader('Access-Control-Allow-Headers', 'Content-Type,Authorization,Idempotency-Key,X-Neon-Account-Id,X-Neon-Request-Id');
    res.setHeader('Access-Control-Max-Age', '600');
  }
}

function sendJson(res, statusCode, payload) {
  const body = JSON.stringify(payload);
  res.statusCode = statusCode;
  res.setHeader('Content-Type', 'application/json; charset=utf-8');
  res.end(body);
}

function sendHtml(res, statusCode, html, scriptNonce = '') {
  res.statusCode = statusCode;
  res.setHeader('Content-Type', 'text/html; charset=utf-8');
  const csp = scriptNonce
    ? `default-src 'none'; script-src 'nonce-${scriptNonce}'; style-src 'unsafe-inline'; connect-src 'self'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'`
    : "default-src 'none'; style-src 'unsafe-inline'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'";
  res.setHeader('Content-Security-Policy', csp);
  res.end(html);
}

function renderCheckoutResultPage({
  title,
  subtitle,
  badgeText,
  accent,
  orderId,
  appReturnScheme,
}) {
  const safeOrderId = isValidOrderId(orderId) ? escapeHtml(orderId) : '';
  const safeBadge = escapeHtml(badgeText || 'STATUS CHECK');
  const safeAccent = /^#[0-9A-Fa-f]{6}$/.test(String(accent || '')) ? accent : '#FFB347';
  const returnLink = appReturnScheme
    ? `<a class="btn" href="${escapeHtml(appReturnScheme)}">Return to Neon AI</a>`
    : '<p class="hint">Close this tab to return to Neon AI and check your booking status.</p>';

  return `<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8" />
<meta name="viewport" content="width=device-width,initial-scale=1" />
<title>${escapeHtml(title)}</title>
<style>
  body { margin:0; font-family: -apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, sans-serif;
    background:#090B12; color:#F2F5FA; display:flex; align-items:center; justify-content:center; min-height:100vh; padding:24px; }
  .card { max-width:440px; width:100%; background:#121726; border:1px solid ${safeAccent}66; border-radius:20px; padding:28px; text-align:center; }
  .badge { display:inline-block; padding:4px 12px; border-radius:99px; font-size:12px; font-weight:700; letter-spacing:0.06em;
    color:${safeAccent}; background:${safeAccent}22; border:1px solid ${safeAccent}66; margin-bottom:16px; }
  h1 { font-size:22px; margin:0 0 10px; }
  p { color:#B6C2D9; line-height:1.5; font-size:14px; margin:0 0 14px; }
  .order { font-family: ui-monospace, SFMono-Regular, Menlo, monospace; font-size:13px; color:#FFFFFF;
    background:#0B0E17; border:1px solid #26314A; border-radius:10px; padding:10px; margin:14px 0; }
  .btn { display:inline-block; margin-top:8px; background:${safeAccent}; color:#090B12; font-weight:700;
    text-decoration:none; padding:12px 22px; border-radius:12px; }
  .hint { font-size:13px; color:#95A3BC; margin-top:12px; }
</style>
</head>
<body>
  <div class="card">
    <div class="badge">${safeBadge}</div>
    <h1>${escapeHtml(title)}</h1>
    <p>${escapeHtml(subtitle)}</p>
    ${safeOrderId ? `<div class="order">Order ID: ${safeOrderId}</div>` : ''}
    ${returnLink}
  </div>
</body>
</html>`;
}

function safeDecodeSegment(raw) {
  try {
    return decodeURIComponent(raw).trim();
  } catch {
    return null;
  }
}

function extractBearerToken(req) {
  const header = req.headers.authorization;
  if (typeof header !== 'string') return '';
  const match = header.match(/^Bearer\s+(.+)$/i);
  return match ? match[1].trim() : '';
}

export function createRequestHandler({
  config,
  secretStore = null,
  store,
  quotaStore,
  walletStore = null,
  revocationStore = null,
  firebaseAuthVerifier = null,
  fetchImpl = globalThis.fetch,
  now = () => Date.now(),
} = {}) {
  const getActiveConfig = () => (secretStore ? secretStore.getEffectiveConfig() : config || loadConfig());
  const initialConfig = getActiveConfig();
  const activeStore =
    store ||
    createOrderStore({
      persistDir: initialConfig.orderStoreDir,
      offerCacheTtlMs: initialConfig.offerCacheTtlMs,
      now,
    });
  const activeQuotaStore =
    quotaStore ||
    createQuotaStore({
      persistDir: initialConfig.orderStoreDir,
      dailyLimit: initialConfig.freeDailyLimit,
      now,
    });
  const activeRevocationStore =
    revocationStore ||
    createRevocationStore({
      persistDir: initialConfig.orderStoreDir,
      now,
    });
  const activeWalletStore =
    walletStore ||
    createSqliteWalletStore(
      openSqliteDb({
        persistDir: initialConfig.orderStoreDir,
        filename: initialConfig.orderStoreDir && initialConfig.storageEngine === 'sqlite' ? 'neon-ai.db' : 'neon-wallet.db',
      }),
      {
        signingSecretProvider: () => getActiveConfig().authTokenSecret || '',
        now,
      }
    );

  const allowRate = createRateLimiter({ limitPerMinute: initialConfig.rateLimitPerMinute, now });
  const allowAuthRate = createRateLimiter({ limitPerMinute: 10, now });
  const allowAiRate = createRateLimiter({ limitPerMinute: Math.min(initialConfig.rateLimitPerMinute, 30), now });
  const allowCheckoutRate = createRateLimiter({ limitPerMinute: Math.min(initialConfig.rateLimitPerMinute, 15), now });
  const allowAccountRate = createRateLimiter({ limitPerMinute: initialConfig.rateLimitPerMinute, now });
  const allowAccountAiRate = createRateLimiter({ limitPerMinute: Math.min(initialConfig.rateLimitPerMinute, 30), now });
  const allowAccountCheckoutRate = createRateLimiter({ limitPerMinute: Math.min(initialConfig.rateLimitPerMinute, 15), now });
  const searchCache = createShortTtlSearchCache({ ttlMs: 30_000, maxEntries: 100, now });
  const inFlightIssuance = new Set();
  const inFlightCheckoutKeys = new Set();
  const inFlightTopUpKeys = new Set();
  const revokedJtis = activeRevocationStore;

  let cachedFirebaseProjectId = '';
  let cachedFirebaseVerifier = firebaseAuthVerifier;

  function getFirebaseVerifier(activeConfig) {
    if (firebaseAuthVerifier) return firebaseAuthVerifier;
    const projectId = String(activeConfig.firebaseProjectId || '').trim();
    if (!cachedFirebaseVerifier || cachedFirebaseProjectId !== projectId) {
      cachedFirebaseProjectId = projectId;
      cachedFirebaseVerifier = createFirebaseAuthVerifier({
        projectId,
        fetchImpl,
        timeoutMs: activeConfig.upstreamTimeoutMs,
        now,
      });
    }
    return cachedFirebaseVerifier;
  }

  function revokeJti(jti, expiresAtSec = 0) {
    if (!jti) return;
    revokedJtis.revoke(jti, expiresAtSec);
  }

  function isPerUserAuth(req) {
    return req.authContext?.mode === 'user_token' || req.authContext?.mode === 'firebase_user';
  }

  function resolveQuotaSubject(req, clientIp, body = null, activeConfig = initialConfig) {
    if (isPerUserAuth(req)) {
      const bodyAccount = String(body?.accountId || '').trim();
      if (bodyAccount && bodyAccount !== req.authContext.accountId) {
        const err = new Error('Account identity mismatch.');
        err.statusCode = 403;
        throw err;
      }
      return req.authContext.accountId;
    }
    if (req.authContext?.mode === 'shared_token') {
      if (activeConfig.allowSharedTokenAccountHeader) {
        const headerSubject = String(req.headers['x-neon-account-id'] || '').trim();
        const bodySubject = String(body?.accountId || '').trim();
        const chosen = headerSubject || bodySubject;
        if (chosen) return chosen.slice(0, 128);
      }
      return 'shared_client';
    }
    // open mode is only reachable outside NODE_ENV=production
    const headerSubject = String(req.headers['x-neon-account-id'] || '').trim();
    const bodySubject = String(body?.accountId || '').trim();
    const chosen = headerSubject || bodySubject;
    if (chosen) return chosen.slice(0, 128);
    return `ip:${clientIp}`;
  }

  function resolveExplicitOwnerSubject(req, activeConfig = initialConfig) {
    if (isPerUserAuth(req)) {
      return normalizeQuotaSubject(req.authContext.accountId);
    }
    if (req.authContext?.mode === 'shared_token' && !activeConfig.allowSharedTokenAccountHeader) {
      return '';
    }
    if (activeConfig.isProduction) {
      return '';
    }
    const headerAccount = String(req.headers['x-neon-account-id'] || '').trim();
    return headerAccount ? normalizeQuotaSubject(headerAccount.slice(0, 128)) : '';
  }

  function canAccessOrder(req, order, activeConfig = initialConfig) {
    if (!order?.ownerSubject) {
      return !activeConfig.isProduction;
    }
    const callerOwner = resolveExplicitOwnerSubject(req, activeConfig);
    return Boolean(callerOwner) && callerOwner === order.ownerSubject;
  }

  function resolveQuotaRequestId(req, body = null) {
    const headerId = String(req.headers['x-neon-request-id'] || '').trim();
    const bodyId = String(body?.requestId || '').trim();
    return headerId || bodyId || `http_${crypto.randomUUID()}`;
  }
  const startedAtMs = now();
  let cachedFootballSignature = '';
  let cachedFootballClient = null;

  function getFootballClient(activeConfig) {
    const signature = JSON.stringify(activeConfig.football);
    if (!cachedFootballClient || cachedFootballSignature !== signature) {
      cachedFootballSignature = signature;
      cachedFootballClient = createFootballDataClient({
        config: activeConfig.football,
        fetchImpl,
        timeoutMs: activeConfig.upstreamTimeoutMs,
        now,
      });
    }
    return cachedFootballClient;
  }

  function buildServices(activeConfig) {
    return {
      duffel: createDuffelClient({
        config: activeConfig.duffel,
        fetchImpl,
        timeoutMs: activeConfig.upstreamTimeoutMs,
      }),
      googlePlay: createGooglePlayClient({
        googlePlayConfig: activeConfig.googlePlay,
        fetchImpl,
        timeoutMs: activeConfig.upstreamTimeoutMs,
        now,
      }),
      paypal: createPayPalClient({
        paypalConfig: activeConfig.paypal,
        fetchImpl,
        timeoutMs: activeConfig.upstreamTimeoutMs,
        now,
      }),
      stripe: createStripeClient({
        config: activeConfig.stripe,
        fetchImpl,
        timeoutMs: activeConfig.upstreamTimeoutMs,
      }),
      aiCouncil: createAiCouncilService({
        aiConfig: activeConfig.ai,
        fetchImpl,
        timeoutMs: activeConfig.upstreamTimeoutMs,
      }),
      agentIntent: createAgentIntentService({
        aiConfig: activeConfig.ai,
        fetchImpl,
        timeoutMs: activeConfig.upstreamTimeoutMs,
      }),
      aiChatProxy: createAiChatProxyService({
        aiConfig: activeConfig.ai,
        fetchImpl,
        timeoutMs: Math.max(activeConfig.upstreamTimeoutMs, 25_000),
      }),
      football: getFootballClient(activeConfig),
    };
  }

  async function requireClientAuth(req, res, activeConfig) {
    const token = extractBearerToken(req);
    if (activeConfig.backendClientToken && constantTimeEqualString(token, activeConfig.backendClientToken)) {
      req.authContext = { mode: 'shared_token', accountId: '' };
      return true;
    }
    if (token && token.startsWith('nt1.')) {
      const verified = verifyUserSessionToken({
        token,
        secret: activeConfig.authTokenSecret,
        previousSecret: activeConfig.authTokenSecretPrevious,
        revokedJtis,
        nowMs: now(),
      });
      if (!verified.valid) {
        sendJson(res, 401, { error: verified.reason || 'Invalid user session token.' });
        return false;
      }
      const headerAccount = String(req.headers['x-neon-account-id'] || '').trim();
      if (headerAccount && headerAccount !== verified.accountId) {
        sendJson(res, 403, { error: 'Account identity mismatch.' });
        return false;
      }
      req.authContext = {
        mode: 'user_token',
        accountId: verified.accountId,
        jti: verified.jti || '',
        exp: verified.exp || 0,
        expiresAtIso: verified.expiresAtIso,
      };
      return true;
    }
    const verifier = getFirebaseVerifier(activeConfig);
    if (token && verifier.isConfigured && token.split('.').length === 3) {
      const verified = await verifier.verifyIdToken(token);
      if (verified.unavailable) {
        sendJson(res, 503, { error: verified.reason || 'Authentication verification temporarily unavailable.' });
        return false;
      }
      if (!verified.valid) {
        sendJson(res, 401, { error: verified.reason || 'Invalid Firebase ID token.' });
        return false;
      }
      const headerAccount = String(req.headers['x-neon-account-id'] || '').trim();
      if (headerAccount && headerAccount !== verified.accountId && headerAccount !== verified.uid) {
        sendJson(res, 403, { error: 'Account identity mismatch.' });
        return false;
      }
      req.authContext = {
        mode: 'firebase_user',
        accountId: verified.accountId,
        uid: verified.uid,
        email: verified.email || '',
        expiresAtIso: verified.expiresAtIso,
      };
      return true;
    }
    const hasAnyAuthMechanism = Boolean(
      activeConfig.backendClientToken || activeConfig.authTokenSecret || verifier.isConfigured
    );
    if (activeConfig.requireClientAuth && !hasAnyAuthMechanism) {
      sendJson(res, 503, {
        error:
          'Client authentication is required but no authentication mechanism (FIREBASE_PROJECT_ID, BACKEND_CLIENT_TOKEN, or AUTH_TOKEN_SECRET) is configured.',
      });
      return false;
    }
    if (!activeConfig.backendClientToken && !activeConfig.requireClientAuth) {
      req.authContext = { mode: 'open', accountId: '' };
      return true;
    }
    sendJson(res, 401, { error: 'Unauthorized client token.' });
    return false;
  }

  function hasValidAdminToken(req, activeConfig) {
    const token = extractBearerToken(req);
    if (!token) return false;
    if (secretStore && secretStore.verifyAdminAuthToken(token)) return true;
    if (activeConfig.adminApiToken && constantTimeEqualString(token, activeConfig.adminApiToken)) {
      return true;
    }
    return false;
  }

  function requireAdminAuth(req, res, activeConfig) {
    const token = extractBearerToken(req);
    if (secretStore && secretStore.verifyAdminAuthToken(token)) return true;
    if (!activeConfig.adminApiToken) {
      if (secretStore) {
        sendJson(res, 401, { error: 'Unauthorized admin session or token.' });
      } else {
        sendJson(res, 503, { error: 'Admin endpoint is disabled (ADMIN_API_TOKEN not configured).' });
      }
      return false;
    }
    if (!constantTimeEqualString(token, activeConfig.adminApiToken)) {
      sendJson(res, 401, { error: 'Unauthorized admin token.' });
      return false;
    }
    return true;
  }

  function requireSetupSession(req, res, activeConfig) {
    if (!secretStore) {
      sendJson(res, 503, { error: 'Local secret vault is not enabled on this server.' });
      return false;
    }
    const token = extractBearerToken(req);
    if (secretStore.verifyAdminAuthToken(token)) return true;
    if (activeConfig.adminApiToken && constantTimeEqualString(token, activeConfig.adminApiToken)) {
      return true;
    }
    sendJson(res, 401, { error: 'Unlock the vault or provide a valid setup session token.' });
    return false;
  }

  async function issueAirlineOrder(order, duffel) {
    if (order.status === 'TICKETED') return order;
    if (inFlightIssuance.has(order.orderId)) return order;
    const attemptId = `iss_${crypto.randomUUID()}`;
    const claim = activeStore.claimOrderForIssuance(order.orderId, attemptId);
    if (!claim.claimed) {
      return claim.order || order;
    }
    inFlightIssuance.add(order.orderId);
    let ticketed = false;
    try {
      const issued = await duffel.createOrder({
        offer: order.offer,
        traveler: order.traveler,
        idempotencyKey: `duffel_issue_${order.orderId}`,
      });
      ticketed = true;
      return activeStore.saveOrder({
        ...(claim.order || order),
        status: 'TICKETED',
        duffelOrderId: issued.duffelOrderId,
        pnrCode: issued.pnrCode,
        eTicketNumber: issued.eTicketNumber,
        checkInUrl: issued.checkInUrl || getCarrierCheckInUrl(order.offer?.carrierCode),
        statusMessage: 'Airline ticket confirmed and issued.',
        issuanceError: '',
        issuanceAttemptId: '',
        issuingStartedAtIso: '',
      });
    } catch (err) {
      return activeStore.saveOrder({
        ...(claim.order || order),
        status: 'PAID_ISSUING',
        issuanceError: redactSecrets(err?.message || 'Airline order creation failed after payment.'),
        statusMessage:
          'Payment received. Airline ticketing is pending retry — contact support or retry issuance with your order ID.',
        issuanceAttemptId: '',
        issuingStartedAtIso: '',
      });
    } finally {
      if (!ticketed) {
        activeStore.releaseOrderIssuanceClaim(order.orderId, attemptId);
      }
      inFlightIssuance.delete(order.orderId);
    }
  }

  async function reconcileOrderWithStripe(order, services) {
    if (!order || order.status !== 'PENDING_PAYMENT') return order;
    if (!services.stripe.isConfigured || !order.stripeSessionId) return order;
    let session;
    try {
      session = await services.stripe.retrieveCheckoutSession(order.stripeSessionId);
    } catch {
      return order;
    }
    const current = activeStore.getOrder(order.orderId);
    if (current?.status !== 'PENDING_PAYMENT') return current || order;
    order = current;
    const result = verifyStripeSessionPayment(session, order);
    if (result.outcome === 'PAID') {
      const paidOrder = activeStore.saveOrder({
        ...order,
        status: 'PAID_ISSUING',
        paymentVerified: true,
        paymentStatus: result.paymentStatus,
        paymentTransactionId: result.transactionId,
        amountPaidCents: result.amountPaidCents,
        paymentMethodSummary: result.paymentMethodSummary,
        statusMessage: 'Payment verified with Stripe. Issuing airline ticket…',
      });
      return await issueAirlineOrder(paidOrder, services.duffel);
    }
    if (result.outcome === 'AMOUNT_MISMATCH') {
      return activeStore.saveOrder({
        ...order,
        status: 'PAID_ISSUING',
        paymentVerified: false,
        paymentStatus: 'amount_mismatch',
        paymentTransactionId: result.transactionId,
        amountPaidCents: result.amountPaidCents || 0,
        paymentMethodSummary: result.paymentMethodSummary,
        statusMessage: result.reason,
      });
    }
    if (result.outcome === 'EXPIRED') {
      return activeStore.saveOrder({
        ...order,
        status: 'EXPIRED',
        paymentVerified: false,
        paymentStatus: result.paymentStatus,
        paymentTransactionId: result.transactionId,
        statusMessage: result.reason,
      });
    }
    if (result.outcome === 'FAILED') {
      return activeStore.saveOrder({
        ...order,
        status: 'FAILED',
        paymentVerified: false,
        paymentStatus: result.paymentStatus,
        paymentTransactionId: result.transactionId,
        statusMessage: result.reason,
      });
    }
    return activeStore.saveOrder({
      ...order,
      paymentVerified: false,
      paymentStatus: result.paymentStatus,
      statusMessage: result.reason,
    });
  }

  function resolvePaymentProvider(requestedRaw, activeConfig, services) {
    const requested = String(requestedRaw || '').trim().toLowerCase();
    if (!activeConfig.allowThirdPartyPayments) {
      if (requested === 'google_play') return 'google_play';
      if (requested === 'neon_pay') return 'neon_pay';
      return activeConfig.defaultPaymentProvider === 'google_play' ? 'google_play' : 'neon_pay';
    }
    if (requested === 'neon_pay') return 'neon_pay';
    if (requested === 'google_play') return 'google_play';
    if (requested === 'stripe') return 'stripe';
    if (requested === 'paypal') return 'paypal';
    if (activeConfig.defaultPaymentProvider === 'stripe' && services.stripe.isConfigured) {
      return 'stripe';
    }
    if (activeConfig.defaultPaymentProvider === 'paypal' && services.paypal.isConfigured) {
      return 'paypal';
    }
    if (activeConfig.defaultPaymentProvider === 'google_play' && services.googlePlay.isConfigured) {
      return 'google_play';
    }
    return activeConfig.defaultPaymentProvider || 'neon_pay';
  }

  async function handleGooglePlayRtdnWebhook(req, res, activeConfig, services) {
    if (!activeConfig.googlePlay.rtdnSecret) {
      return sendJson(res, 503, { error: 'Google Play RTDN webhook secret is not configured.' });
    }
    const authHeader = String(req.headers.authorization || '').trim();
    const bearerToken = authHeader.toLowerCase().startsWith('bearer ')
      ? authHeader.slice(7).trim()
      : '';
    const reqUrl = new URL(req.url || '/', 'http://127.0.0.1');
    const queryToken = String(reqUrl.searchParams.get('token') || '').trim();
    const supplied = bearerToken || queryToken;
    if (!supplied || !constantTimeEqualString(supplied, activeConfig.googlePlay.rtdnSecret)) {
      return sendJson(res, 401, { error: 'Invalid Google Play RTDN webhook token.' });
    }
    const rawBody = await readBoundedBody(req);
    const body = parseJsonBody(rawBody);
    const notification = services.googlePlay.decodeRtdnNotification(body);
    if (!notification || !notification.purchaseToken) {
      return sendJson(res, 200, { received: true, ignored: true });
    }
    if (
      notification.packageName &&
      notification.packageName !== activeConfig.googlePlay.packageName
    ) {
      return sendJson(res, 400, { error: 'RTDN package name mismatch.' });
    }
    if (!services.googlePlay.isConfigured) {
      return sendJson(res, 503, { error: 'Google Play Developer API verifier is not configured.' });
    }
    const subKey = hashPurchaseToken(notification.purchaseToken);
    const eventId = notification.messageId ? `gplay_${notification.messageId}` : '';
    if (eventId && activeStore.hasProcessedEvent(eventId)) {
      return sendJson(res, 200, { received: true, duplicate: true });
    }
    const verified = await services.googlePlay.verifySubscriptionPurchase({
      purchaseToken: notification.purchaseToken,
      packageNameOverride: notification.packageName || activeConfig.googlePlay.packageName,
    });
    const ownerAccountKey = activeQuotaStore.findAccountKeyBySubscriptionId(subKey);
    if (!ownerAccountKey) {
      if (eventId) activeStore.markEventProcessed(eventId);
      return sendJson(res, 200, { received: true, unmatched: true });
    }
    if (verified.active && verified.tier) {
      activeQuotaStore.setEntitlement({
        accountKey: ownerAccountKey,
        tier: verified.tier,
        subscriptionId: subKey,
        subscriptionStatus: 'active',
        currentPeriodEndIso: verified.expiryTimeIso,
      });
    } else {
      activeQuotaStore.setEntitlement({
        accountKey: ownerAccountKey,
        tier: 'FREE',
        subscriptionId: subKey,
        subscriptionStatus:
          verified.subscriptionState === 'SUBSCRIPTION_STATE_ON_HOLD' ? 'past_due' : 'canceled',
        currentPeriodEndIso: verified.expiryTimeIso,
      });
    }
    if (eventId) activeStore.markEventProcessed(eventId);
    return sendJson(res, 200, {
      received: true,
      provider: 'google_play',
      active: verified.active,
      tier: verified.active ? verified.tier : 'FREE',
    });
  }

  function resolvePayPalPlanTier(planId, activeConfig) {
    const clean = String(planId || '').trim();
    if (!clean) return null;
    if (activeConfig.paypal.planUltra && clean === activeConfig.paypal.planUltra) return 'ULTRA';
    if (activeConfig.paypal.planPro && clean === activeConfig.paypal.planPro) return 'PRO';
    return null;
  }

  async function reconcileOrderWithPayPal(order, services, { capture = false } = {}) {
    if (!order || order.status !== 'PENDING_PAYMENT') return order;
    if (!services.paypal.isConfigured || !order.paypalOrderId) return order;
    let ppResult;
    try {
      ppResult = capture
        ? await services.paypal.captureOrder(order.paypalOrderId)
        : await services.paypal.getOrder(order.paypalOrderId);
    } catch {
      return order;
    }
    const current = activeStore.getOrder(order.orderId);
    if (current?.status !== 'PENDING_PAYMENT') return current || order;
    order = current;

    if (ppResult.status === 'COMPLETED' || ppResult.captureStatus === 'COMPLETED') {
      const amountOk = ppResult.amountPaidCents === order.amountCents;
      const currencyOk = ppResult.currency === String(order.currency || 'USD').toUpperCase();
      if (!amountOk || !currencyOk) {
        return activeStore.saveOrder({
          ...order,
          status: 'PAID_ISSUING',
          paymentVerified: false,
          paymentStatus: 'amount_mismatch',
          paymentTransactionId: ppResult.captureId || ppResult.orderId,
          amountPaidCents: ppResult.amountPaidCents || 0,
          paymentMethodSummary: 'PayPal Checkout',
          statusMessage: 'PayPal amount or currency did not match quoted fare; ticket issuance paused.',
        });
      }
      const paidOrder = activeStore.saveOrder({
        ...order,
        status: 'PAID_ISSUING',
        paymentVerified: true,
        paymentStatus: 'paid',
        paymentTransactionId: ppResult.captureId || ppResult.orderId,
        amountPaidCents: ppResult.amountPaidCents,
        paymentMethodSummary: ppResult.payerEmail ? `PayPal (${ppResult.payerEmail})` : 'PayPal Checkout',
        statusMessage: 'Payment verified with PayPal. Issuing airline ticket…',
      });
      return await issueAirlineOrder(paidOrder, services.duffel);
    }
    if (ppResult.status === 'VOIDED') {
      return activeStore.saveOrder({
        ...order,
        status: 'CANCELLED',
        paymentVerified: false,
        paymentStatus: 'voided',
        statusMessage: 'PayPal checkout was cancelled before payment completed.',
      });
    }
    return order;
  }

  async function handlePayPalWebhook(req, res, activeConfig, services) {
    if (!services.paypal.webhookConfigured) {
      return sendJson(res, 503, { error: 'PayPal webhook verification is not configured.' });
    }
    const rawBody = await readBoundedBody(req);
    const event = parseJsonBody(rawBody);
    const eventId = String(event?.id || '').trim();
    const eventType = String(event?.event_type || '').trim().toUpperCase();
    if (!eventId || !eventType) {
      return sendJson(res, 400, { error: 'Invalid PayPal webhook payload.' });
    }
    const verified = await services.paypal.verifyWebhookSignature({
      headers: req.headers,
      webhookEvent: event,
    });
    if (!verified.valid) {
      return sendJson(res, 401, { error: verified.reason || 'Invalid PayPal webhook signature.' });
    }
    if (activeStore.hasProcessedEvent(eventId)) {
      return sendJson(res, 200, { received: true, duplicate: true });
    }

    const resource = event?.resource || {};
    if (eventType === 'PAYMENT.CAPTURE.COMPLETED') {
      const orderRef = String(resource.custom_id || '').trim();
      const order = isValidOrderId(orderRef) ? activeStore.getOrder(orderRef) : null;
      if (order && order.status === 'PENDING_PAYMENT') {
        await reconcileOrderWithPayPal(order, services, { capture: false });
      }
      activeStore.markEventProcessed(eventId);
      return sendJson(res, 200, { received: true, eventType });
    }

    if (eventType === 'BILLING.SUBSCRIPTION.ACTIVATED' || eventType === 'BILLING.SUBSCRIPTION.RE-ACTIVATED') {
      const subId = String(resource.id || '').trim();
      if (!subId) {
        activeStore.markEventProcessed(eventId);
        return sendJson(res, 200, { received: true, ignored: true });
      }
      const sub = await services.paypal.getSubscription(subId);
      const tier = resolvePayPalPlanTier(sub?.plan_id, activeConfig);
      if (!tier) {
        return sendJson(res, 400, { error: 'Subscription plan does not match a configured Neon AI plan.' });
      }
      const ownerSubject = String(sub?.custom_id || '').trim();
      const status = String(sub?.status || '').toLowerCase();
      if (!ownerSubject) {
        return sendJson(res, 400, { error: 'Subscription is missing owner custom_id.' });
      }
      const nextBillingIso = String(sub?.billing_info?.next_billing_time || '').trim();
      const updated = activeQuotaStore.setEntitlement({
        rawSubject: ownerSubject,
        tier: status === 'active' ? tier : 'FREE',
        subscriptionId: subId,
        subscriptionStatus: status,
        currentPeriodEndIso: nextBillingIso,
      });
      activeStore.markEventProcessed(eventId);
      return sendJson(res, 200, { received: true, provider: 'paypal', tier: updated.status.tier });
    }

    if (
      eventType === 'BILLING.SUBSCRIPTION.CANCELLED' ||
      eventType === 'BILLING.SUBSCRIPTION.SUSPENDED' ||
      eventType === 'BILLING.SUBSCRIPTION.EXPIRED' ||
      eventType === 'PAYMENT.SALE.DENIED'
    ) {
      const subId = String(resource.billing_agreement_id || resource.id || '').trim();
      if (subId) {
        const accountKey = activeQuotaStore.findAccountKeyBySubscriptionId(subId);
        if (accountKey) {
          activeQuotaStore.setEntitlement({
            accountKey,
            tier: 'FREE',
            subscriptionId: subId,
            subscriptionStatus: eventType === 'PAYMENT.SALE.DENIED' ? 'past_due' : 'canceled',
            currentPeriodEndIso: '',
          });
        }
      }
      activeStore.markEventProcessed(eventId);
      return sendJson(res, 200, { received: true, provider: 'paypal', downgraded: true });
    }

    activeStore.markEventProcessed(eventId);
    return sendJson(res, 200, { received: true, ignored: true });
  }

  async function handleStripeWebhook(req, res, activeConfig, services) {
    const rawBody = await readBoundedBody(req);
    const verification = verifyStripeWebhookSignature({
      rawBody,
      signatureHeader: req.headers['stripe-signature'],
      webhookSecret: activeConfig.stripe.webhookSecret,
      nowMs: now(),
    });
    if (!verification.valid) {
      return sendJson(res, 400, { error: verification.reason });
    }

    const event = parseJsonBody(rawBody);
    const eventId = String(event?.id || '').trim();
    const eventType = String(event?.type || '').trim();
    if (!eventId || !eventType) {
      return sendJson(res, 400, { error: 'Malformed Stripe event payload.' });
    }
    if (activeStore.hasProcessedEvent(eventId)) {
      return sendJson(res, 200, { received: true, duplicate: true });
    }

    const obj = event?.data?.object || {};

    function resolveVerifiedSubscriptionTier(verifiedSub, fallbackObj, activeConfig) {
      const items = verifiedSub?.items?.data;
      if (Array.isArray(items) && items.length > 0) {
        const priceId = String(items[0]?.price?.id || '').trim();
        if (activeConfig.stripe.priceUltra && priceId === activeConfig.stripe.priceUltra) {
          return 'ULTRA';
        }
        if (activeConfig.stripe.pricePro && priceId === activeConfig.stripe.pricePro) {
          return 'PRO';
        }
        if (activeConfig.stripe.pricePro || activeConfig.stripe.priceUltra) {
          return 'FREE';
        }
      }
      const rawTier = String(verifiedSub?.metadata?.tier || fallbackObj?.metadata?.tier || '')
        .trim()
        .toUpperCase();
      return rawTier === 'ULTRA' || rawTier === 'PRO' ? rawTier : 'FREE';
    }

    // Subscription entitlement lifecycle webhooks (verified against Stripe API)
    if (
      eventType === 'customer.subscription.created' ||
      eventType === 'customer.subscription.updated' ||
      eventType === 'customer.subscription.deleted'
    ) {
      const subscriptionId = String(obj?.id || '').trim();
      if (!services.stripe.isConfigured) {
        return sendJson(res, 503, { error: 'Stripe verification unavailable; retry webhook.' });
      }
      let verifiedSub;
      try {
        verifiedSub = await services.stripe.retrieveSubscription(subscriptionId);
      } catch {
        return sendJson(res, 502, { error: 'Unable to verify subscription with Stripe; retry webhook.' });
      }
      const rawOwner = String(
        verifiedSub?.metadata?.owner_subject || obj?.metadata?.owner_subject || ''
      ).trim();
      const matchedAccountKey = rawOwner
        ? ''
        : activeQuotaStore.findAccountKeyBySubscriptionId(subscriptionId);
      const subStatus = String(verifiedSub?.status || '').trim().toLowerCase();
      const periodEndSec = Number(verifiedSub?.current_period_end);
      const currentPeriodEndIso = Number.isFinite(periodEndSec) && periodEndSec > 0
        ? new Date(periodEndSec * 1000).toISOString()
        : '';
      if (!rawOwner && !matchedAccountKey) {
        activeStore.markEventProcessed(eventId);
        return sendJson(res, 200, { received: true, ignored: true, reason: 'missing_owner_subject' });
      }
      const targetTier =
        eventType === 'customer.subscription.deleted'
          ? 'FREE'
          : resolveVerifiedSubscriptionTier(verifiedSub, obj, activeConfig);
      const entitlement = activeQuotaStore.setEntitlement({
        rawSubject: rawOwner,
        accountKey: matchedAccountKey,
        tier: targetTier,
        subscriptionId,
        subscriptionStatus: eventType === 'customer.subscription.deleted' ? 'canceled' : subStatus,
        currentPeriodEndIso,
      });
      activeStore.markEventProcessed(eventId);
      return sendJson(res, 200, {
        received: true,
        subscriptionId,
        tier: entitlement.status?.tier || 'FREE',
      });
    }

    if (eventType === 'invoice.payment_failed' && obj?.subscription) {
      const subscriptionId = String(obj.subscription || '').trim();
      if (!services.stripe.isConfigured) {
        return sendJson(res, 503, { error: 'Stripe verification unavailable; retry webhook.' });
      }
      let verifiedSub;
      try {
        verifiedSub = await services.stripe.retrieveSubscription(subscriptionId);
      } catch {
        return sendJson(res, 502, { error: 'Unable to verify subscription with Stripe; retry webhook.' });
      }
      const subStatus = String(verifiedSub?.status || 'past_due').trim().toLowerCase();
      const rawOwner = String(
        verifiedSub?.metadata?.owner_subject ||
          obj?.subscription_details?.metadata?.owner_subject ||
          obj?.metadata?.owner_subject ||
          ''
      ).trim();
      const matchedAccountKey = rawOwner
        ? ''
        : activeQuotaStore.findAccountKeyBySubscriptionId(subscriptionId);
      const periodEndSec = Number(verifiedSub?.current_period_end);
      const currentPeriodEndIso = Number.isFinite(periodEndSec) && periodEndSec > 0
        ? new Date(periodEndSec * 1000).toISOString()
        : '';
      const stillActive = subStatus === 'active' || subStatus === 'trialing';
      if ((rawOwner || matchedAccountKey) && !stillActive) {
        activeQuotaStore.setEntitlement({
          rawSubject: rawOwner,
          accountKey: matchedAccountKey,
          tier: 'FREE',
          subscriptionId,
          subscriptionStatus: subStatus || 'past_due',
          currentPeriodEndIso,
        });
      }
      activeStore.markEventProcessed(eventId);
      return sendJson(res, 200, {
        received: true,
        subscriptionId,
        downgraded: Boolean((rawOwner || matchedAccountKey) && !stillActive),
      });
    }

    if (eventType === 'checkout.session.completed' && obj?.mode === 'subscription') {
      const subId = String(obj?.subscription || '').trim();
      if (subId) {
        if (!services.stripe.isConfigured) {
          return sendJson(res, 503, { error: 'Stripe verification unavailable; retry webhook.' });
        }
        let verifiedSub;
        try {
          verifiedSub = await services.stripe.retrieveSubscription(subId);
        } catch {
          return sendJson(res, 502, { error: 'Unable to verify subscription with Stripe; retry webhook.' });
        }
        const rawOwner = String(
          verifiedSub?.metadata?.owner_subject ||
            obj?.metadata?.owner_subject ||
            obj?.client_reference_id ||
            ''
        ).trim();
        const matchedAccountKey = rawOwner
          ? ''
          : activeQuotaStore.findAccountKeyBySubscriptionId(subId);
        if (!rawOwner && !matchedAccountKey) {
          activeStore.markEventProcessed(eventId);
          return sendJson(res, 200, { received: true, ignored: true });
        }
        const subStatus = String(verifiedSub?.status || '').trim().toLowerCase();
        const periodEndSec = Number(verifiedSub?.current_period_end);
        const currentPeriodEndIso = Number.isFinite(periodEndSec) && periodEndSec > 0
          ? new Date(periodEndSec * 1000).toISOString()
          : '';
        const targetTier = resolveVerifiedSubscriptionTier(verifiedSub, obj, activeConfig);
        const entitlement = activeQuotaStore.setEntitlement({
          rawSubject: rawOwner,
          accountKey: matchedAccountKey,
          tier: targetTier,
          subscriptionId: subId,
          subscriptionStatus: subStatus,
          currentPeriodEndIso,
        });
        activeStore.markEventProcessed(eventId);
        return sendJson(res, 200, {
          received: true,
          subscriptionId: subId,
          tier: entitlement.status?.tier || 'FREE',
        });
      }
      activeStore.markEventProcessed(eventId);
      return sendJson(res, 200, { received: true, ignored: true });
    }

    const orderIdFromMeta = String(obj?.metadata?.order_id || obj?.client_reference_id || '').trim();
    const sessionId = String(obj?.id || '').trim();
    let order =
      (orderIdFromMeta && isValidOrderId(orderIdFromMeta) ? activeStore.getOrder(orderIdFromMeta) : null) ||
      (sessionId ? activeStore.getOrderByStripeSessionId(sessionId) : null);

    if (!order) {
      // If event references a valid flight order ID that is not yet persisted, let Stripe retry
      // rather than permanently discarding the webhook event.
      if (orderIdFromMeta && isValidOrderId(orderIdFromMeta)) {
        return sendJson(res, 503, { error: 'Order not yet persisted; retry webhook.' });
      }
      activeStore.markEventProcessed(eventId);
      return sendJson(res, 200, { received: true, ignored: true });
    }

    if (!sessionId || order.stripeSessionId !== sessionId) {
      // A provider event may arrive while a session is being saved. Let Stripe retry.
      if (order.status === 'CHECKOUT_CREATING') {
        return sendJson(res, 503, { error: 'Checkout session is being saved; retry webhook.' });
      }
      return sendJson(res, 400, { error: 'Stripe session does not match this order.' });
    }
    if (order.paymentVerified || order.status === 'TICKETED' || order.status === 'CANCELLED') {
      activeStore.markEventProcessed(eventId);
      return sendJson(res, 200, { received: true, status: order.status });
    }

    if (eventType === 'checkout.session.completed' || eventType === 'checkout.session.async_payment_succeeded') {
      if (obj.payment_status !== 'paid') {
        activeStore.saveOrder({
          ...order,
          status: 'PENDING_PAYMENT',
          paymentVerified: false,
          paymentStatus: String(obj.payment_status || 'unpaid'),
          statusMessage: 'Awaiting verified paid settlement from payment provider.',
        });
        activeStore.markEventProcessed(eventId);
        return sendJson(res, 200, { received: true, orderId: order.orderId, status: 'PENDING_PAYMENT' });
      }

      const paidAmount = Number(obj.amount_total);
      const paidCurrency = String(obj.currency || '').trim().toUpperCase();
      if (
        !Number.isSafeInteger(paidAmount) ||
        paidAmount !== order.amountCents ||
        !paidCurrency ||
        paidCurrency !== order.currency
      ) {
        const flagged = activeStore.saveOrder({
          ...order,
          status: 'PAID_ISSUING',
          paymentVerified: false,
          paymentStatus: 'amount_mismatch',
          amountPaidCents: Number.isSafeInteger(paidAmount) ? paidAmount : 0,
          paymentMethodSummary: summarizeStripePaymentMethod(obj),
          statusMessage: 'Paid amount or currency did not match quoted fare; manual review required.',
        });
        activeStore.markEventProcessed(eventId);
        return sendJson(res, 200, {
          received: true,
          orderId: flagged.orderId,
          status: flagged.status,
          flagged: true,
        });
      }

      if (!services.stripe.isConfigured) {
        return sendJson(res, 503, { error: 'Stripe verification is unavailable. Retry webhook after configuration is restored.' });
      }
      let providerSession;
      try {
        providerSession = await services.stripe.retrieveCheckoutSession(sessionId);
      } catch {
        return sendJson(res, 502, { error: 'Unable to verify payment session with Stripe; retry webhook.' });
      }
      const current = activeStore.getOrder(order.orderId);
      if (current?.paymentVerified || current?.status === 'TICKETED' || current?.status === 'CANCELLED') {
        activeStore.markEventProcessed(eventId);
        return sendJson(res, 200, { received: true, status: current.status });
      }
      if (providerSession?.id !== sessionId) {
        return sendJson(res, 502, { error: 'Stripe returned a different checkout session; retry webhook.' });
      }
      const verifiedResult = verifyStripeSessionPayment(providerSession, order);
      if (verifiedResult.outcome === 'AMOUNT_MISMATCH') {
        const flagged = activeStore.saveOrder({
          ...order,
          status: 'PAID_ISSUING',
          paymentVerified: false,
          paymentStatus: 'amount_mismatch',
          paymentTransactionId: verifiedResult.transactionId,
          amountPaidCents: verifiedResult.amountPaidCents || 0,
          paymentMethodSummary: verifiedResult.paymentMethodSummary,
          statusMessage: verifiedResult.reason,
        });
        activeStore.markEventProcessed(eventId);
        return sendJson(res, 200, {
          received: true,
          orderId: flagged.orderId,
          status: flagged.status,
          flagged: true,
        });
      }
      if (!verifiedResult.verified) {
        const nextStatus =
          verifiedResult.outcome === 'EXPIRED'
            ? 'EXPIRED'
            : verifiedResult.outcome === 'FAILED'
              ? 'FAILED'
              : 'PENDING_PAYMENT';
        activeStore.saveOrder({
          ...order,
          status: nextStatus,
          paymentVerified: false,
          paymentStatus: verifiedResult.paymentStatus,
          paymentTransactionId: verifiedResult.transactionId,
          statusMessage: verifiedResult.reason,
        });
        activeStore.markEventProcessed(eventId);
        return sendJson(res, 200, {
          received: true,
          orderId: order.orderId,
          status: nextStatus,
          verified: false,
        });
      }

      order = activeStore.saveOrder({
        ...order,
        status: 'PAID_ISSUING',
        paymentVerified: true,
        paymentStatus: verifiedResult.paymentStatus,
        paymentTransactionId: verifiedResult.transactionId,
        amountPaidCents: verifiedResult.amountPaidCents,
        paymentMethodSummary: verifiedResult.paymentMethodSummary,
        statusMessage: 'Payment verified. Issuing airline ticket…',
      });

      const updated = await issueAirlineOrder(order, services.duffel);
      activeStore.markEventProcessed(eventId);
      return sendJson(res, 200, {
        received: true,
        orderId: updated.orderId,
        status: updated.status,
        verified: true,
      });
    }

    if (eventType === 'checkout.session.expired') {
      if (order.status === 'PENDING_PAYMENT') {
        activeStore.saveOrder({
          ...order,
          status: 'EXPIRED',
          statusMessage: 'Checkout session expired before payment completed.',
        });
      }
      activeStore.markEventProcessed(eventId);
      return sendJson(res, 200, { received: true, orderId: order.orderId, status: 'EXPIRED' });
    }

    if (eventType === 'checkout.session.async_payment_failed') {
      if (order.status !== 'TICKETED') {
        activeStore.saveOrder({
          ...order,
          status: 'FAILED',
          statusMessage: 'Payment failed during settlement.',
        });
      }
      activeStore.markEventProcessed(eventId);
      return sendJson(res, 200, { received: true, orderId: order.orderId, status: 'FAILED' });
    }

    activeStore.markEventProcessed(eventId);
    return sendJson(res, 200, { received: true, unhandledEvent: eventType });
  }

  async function handleDuffelWebhook(req, res, activeConfig) {
    const rawBody = await readBoundedBody(req);
    const verification = verifyDuffelWebhookSignature({
      rawBody,
      signatureHeader: req.headers['x-duffel-signature'],
      webhookSecret: activeConfig.duffel.webhookSecret,
      nowMs: now(),
    });
    if (!verification.valid) {
      return sendJson(res, 400, { error: verification.reason });
    }
    const event = parseJsonBody(rawBody);
    const eventId = String(event?.id || '').trim();
    if (!eventId) return sendJson(res, 400, { error: 'Malformed Duffel webhook event.' });
    if (activeStore.hasProcessedEvent(`duffel_${eventId}`)) {
      return sendJson(res, 200, { received: true, duplicate: true });
    }

    const eventType = String(event?.type || '').trim();
    const duffelOrderId = String(event?.data?.id || event?.data?.object?.id || '').trim();
    const order = duffelOrderId ? activeStore.getOrderByDuffelOrderId(duffelOrderId) : null;
    if (order) {
      if (eventType === 'order.cancelled') {
        activeStore.saveOrder({
          ...order,
          status: 'CANCELLED',
          statusMessage: 'Airline order was cancelled.',
        });
      } else if (eventType === 'order.airline_initiated_change_detected') {
        activeStore.saveOrder({
          ...order,
          statusMessage: 'Airline updated your itinerary — check carrier manage-booking page.',
        });
      }
    }
    activeStore.markEventProcessed(`duffel_${eventId}`);
    return sendJson(res, 200, { received: true });
  }

  async function handler(req, res) {
    let activeConfig = config || { nodeEnv: 'production' };
    try {
      activeConfig = getActiveConfig();
      const services = buildServices(activeConfig);
      applySecurityAndCorsHeaders(req, res, activeConfig);

      if (req.method === 'OPTIONS') {
        res.statusCode = 204;
        res.end();
        return;
      }

      const url = new URL(req.url || '/', 'http://localhost');
      const pathname = url.pathname;
      const forwardedList = String(req.headers?.['x-forwarded-for'] || '')
        .split(',')
        .map((part) => part.trim())
        .filter(Boolean);
      const trustForwarded = Boolean(activeConfig.trustProxy) || isServerlessRuntime(process.env);
      const clientIp =
        (trustForwarded && forwardedList.length > 0
          ? forwardedList[forwardedList.length - 1]
          : '') ||
        req.socket?.remoteAddress ||
        'unknown';

      // Non-env-variable encrypted secret setup dashboard & API
      if (req.method === 'GET' && pathname === '/setup') {
        const { html, nonce } = renderSetupPage();
        return sendHtml(res, 200, html, nonce);
      }

      if (req.method === 'GET' && pathname === '/api/setup/status') {
        if (!secretStore) {
          return sendJson(res, 200, {
            vaultState: 'disabled',
            envAdminOverride: Boolean(activeConfig.adminApiToken),
            fileDirsConfigured: false,
            items: [],
          });
        }
        return sendJson(res, 200, secretStore.getPublicStatus());
      }

      if (req.method === 'POST' && pathname === '/api/setup/claim') {
        if (!allowAuthRate(clientIp)) {
          res.setHeader('Retry-After', '60');
          return sendJson(res, 429, { error: 'Too many setup attempts. Please wait a minute.' });
        }
        if (!secretStore) {
          return sendJson(res, 503, { error: 'Local secret vault is not enabled on this server.' });
        }
        const body = parseJsonBody(await readBoundedBody(req));
        const bootstrapToken =
          String(req.headers['x-setup-bootstrap-token'] || '').trim() ||
          extractBearerToken(req) ||
          String(body?.bootstrapToken || '').trim();
        const session = await secretStore.claimAdminAsync(body?.passphrase, { bootstrapToken });
        return sendJson(res, 201, session);
      }

      if (req.method === 'POST' && pathname === '/api/setup/unlock') {
        if (!allowAuthRate(clientIp)) {
          res.setHeader('Retry-After', '60');
          return sendJson(res, 429, { error: 'Too many unlock attempts. Please wait a minute.' });
        }
        if (!secretStore) {
          return sendJson(res, 503, { error: 'Local secret vault is not enabled on this server.' });
        }
        const body = parseJsonBody(await readBoundedBody(req));
        try {
          const session = await secretStore.unlockVaultAsync(body?.passphrase, { sourceKey: clientIp });
          return sendJson(res, 200, session);
        } catch (err) {
          if (err?.statusCode === 429 && err.retryAfterSeconds) {
            res.setHeader('Retry-After', String(err.retryAfterSeconds));
          }
          throw err;
        }
      }

      if (req.method === 'POST' && pathname === '/api/setup/secrets') {
        if (!allowAuthRate(clientIp)) {
          res.setHeader('Retry-After', '60');
          return sendJson(res, 429, { error: 'Too many setup requests. Please wait a minute.' });
        }
        if (!requireSetupSession(req, res, activeConfig)) return;
        const body = parseJsonBody(await readBoundedBody(req));
        const result = secretStore.updateSecrets(body?.updates);
        return sendJson(res, 200, { ok: true, ...result });
      }

      if (req.method === 'POST' && pathname === '/api/setup/lock') {
        if (!allowAuthRate(clientIp)) {
          res.setHeader('Retry-After', '60');
          return sendJson(res, 429, { error: 'Too many setup requests. Please wait a minute.' });
        }
        if (!requireSetupSession(req, res, activeConfig)) return;
        secretStore.lockVault();
        return sendJson(res, 200, { ok: true, vaultState: secretStore.getVaultState() });
      }

      if (req.method === 'GET' && pathname === '/api/setup/wallet') {
        if (!allowAuthRate(clientIp)) {
          res.setHeader('Retry-After', '60');
          return sendJson(res, 429, { error: 'Too many setup requests. Please wait a minute.' });
        }
        if (!requireSetupSession(req, res, activeConfig)) return;
        return sendJson(res, 200, {
          ok: true,
          pendingRequests: activeWalletStore.listPendingFundingRequests(),
          planPricesCents: NEON_PAY_PLAN_PRICES_CENTS,
        });
      }

      if (req.method === 'POST' && pathname === '/api/setup/vouchers') {
        if (!allowAuthRate(clientIp)) {
          res.setHeader('Retry-After', '60');
          return sendJson(res, 429, { error: 'Too many setup requests. Please wait a minute.' });
        }
        if (!requireSetupSession(req, res, activeConfig)) return;
        const body = parseJsonBody(await readBoundedBody(req));
        const voucher = activeWalletStore.createVoucher({
          code: body?.code || '',
          amountCents: body?.amountCents,
          label: body?.label || 'Neon Pay Gift Voucher',
        });
        return sendJson(res, 201, { ok: true, voucher });
      }

      if (req.method === 'POST' && pathname === '/api/setup/wallet/requests/resolve') {
        if (!allowAuthRate(clientIp)) {
          res.setHeader('Retry-After', '60');
          return sendJson(res, 429, { error: 'Too many setup requests. Please wait a minute.' });
        }
        if (!requireSetupSession(req, res, activeConfig)) return;
        const body = parseJsonBody(await readBoundedBody(req));
        const result = activeWalletStore.resolveFundingRequest({
          requestId: body?.requestId,
          approve: body?.approve !== false,
        });
        if (!result.ok) {
          const status = result.code === 'REQUEST_NOT_FOUND' ? 404 : result.code === 'REQUEST_ALREADY_RESOLVED' ? 409 : 400;
          return sendJson(res, status, result);
        }
        return sendJson(res, 200, result);
      }

      if (req.method === 'POST' && pathname === '/api/setup/wallet/credit') {
        if (!allowAuthRate(clientIp)) {
          res.setHeader('Retry-After', '60');
          return sendJson(res, 429, { error: 'Too many setup requests. Please wait a minute.' });
        }
        if (!requireSetupSession(req, res, activeConfig)) return;
        const body = parseJsonBody(await readBoundedBody(req));
        const targetSubject = String(body?.accountId || '').trim();
        if (!targetSubject) {
          return sendJson(res, 400, { error: 'accountId is required.' });
        }
        const credited = activeWalletStore.creditWallet({
          rawSubject: targetSubject,
          amountCents: body?.amountCents,
          description: body?.description || 'Owner Credit',
          idempotencyKey: body?.idempotencyKey || '',
        });
        return sendJson(res, 200, credited);
      }

      // Health & configuration status (booleans only, never leaks secrets)
      if (req.method === 'GET' && (pathname === '/' || pathname === '/health' || pathname === '/v1/status')) {
        const aiCouncilStatus = services.aiCouncil.getStatus();
        const aiCouncilReadyCount = Object.values(aiCouncilStatus).filter(Boolean).length;
        const publicUrlOk = Boolean(validatePublicHttpsUrl(activeConfig.publicBaseUrl));
        const minSecretLen = activeConfig.isProduction ? 32 : 16;
        const perUserSessionsReady = Boolean(
          activeConfig.authTokenSecret && activeConfig.authTokenSecret.length >= minSecretLen
        );
        const firebaseAuthReady = getFirebaseVerifier(activeConfig).isConfigured;
        const clientAuthEnabled = Boolean(
          activeConfig.backendClientToken ||
            firebaseAuthReady ||
            (activeConfig.requireClientAuth && perUserSessionsReady)
        );
        return sendJson(res, 200, {
          ok: true,
          service: 'neon-ai-backend',
          version: '1.0.0',
          uptimeSeconds: Math.max(0, Math.floor((now() - startedAtMs) / 1000)),
          serverTimeIso: new Date(now()).toISOString(),
          vaultState: secretStore ? secretStore.getVaultState() : 'disabled',
          auth: {
            clientAuthRequired: clientAuthEnabled || Boolean(activeConfig.requireClientAuth),
            failClosedAuth: Boolean(activeConfig.requireClientAuth),
            firebaseAuthConfigured: firebaseAuthReady,
            perUserSessionsReady,
            adminAuthConfigured: Boolean(activeConfig.adminApiToken || secretStore?.isClaimed()),
            vaultBootstrapConfigured: Boolean(secretStore?.hasBootstrapToken?.() || activeConfig.vaultBootstrapToken),
          },
          flights: {
            duffelConfigured: services.duffel.isConfigured,
            defaultPaymentProvider: resolvePaymentProvider('', activeConfig, services),
            thirdPartyPaymentsEnabled: activeConfig.allowThirdPartyPayments,
            neonPayConfigured: true,
            neonPayRequiresCredentials: false,
            googlePlayConfigured: services.googlePlay.isConfigured,
            googlePlayVerifierReady: services.googlePlay.isVerifierReady,
            googlePlayRtdnConfigured: services.googlePlay.rtdnConfigured,
            googlePlayPackageName: activeConfig.googlePlay.packageName,
            googlePlayProductPro: activeConfig.googlePlay.productPro,
            googlePlayProductUltra: activeConfig.googlePlay.productUltra,
            paypalConfigured: activeConfig.allowThirdPartyPayments && services.paypal.isConfigured,
            paypalWebhookConfigured:
              activeConfig.allowThirdPartyPayments && services.paypal.webhookConfigured,
            paypalEnv: activeConfig.paypal.env,
            stripeConfigured: activeConfig.allowThirdPartyPayments && services.stripe.isConfigured,
            stripeWebhookConfigured:
              activeConfig.allowThirdPartyPayments && Boolean(activeConfig.stripe.webhookSecret),
            duffelWebhookConfigured: Boolean(activeConfig.duffel.webhookSecret),
            publicBaseUrlConfigured: publicUrlOk,
            persistentStoreEnabled: Boolean(activeStore.storeFilePath),
            storageEngine: activeStore.storageEngine || 'json',
            storageMode:
              activeStore.storageEngine === 'sqlite'
                ? 'sqlite-wal-single-node'
                : 'json-single-node',
            multiInstanceSafe: false,
            clientAuthEnabled,
          },
          aiCouncil: aiCouncilStatus,
          aiIntent: {
            configured: services.agentIntent.isConfigured,
            model: activeConfig.ai.geminiModel,
          },
          footballData: {
            configured: services.football.isConfigured,
            provider: services.football.provider,
            apiKeyConfigured: services.football.footballDataOrgConfigured,
            competitions: FOOTBALL_COMPETITIONS.map((c) => c.code),
          },
          freePlan: {
            dailyLimit: activeQuotaStore.dailyLimit,
            quotaStoreEnabled: Boolean(activeQuotaStore.storeFilePath),
          },
          readiness: {
            flightBookingReady: activeConfig.allowThirdPartyPayments
              ? services.duffel.isConfigured &&
                (services.paypal.isConfigured || services.stripe.isConfigured) &&
                publicUrlOk
              : false,
            subscriptionBillingReady: true,
            neonPayReady: true,
            credentialsRequired: false,
            aiCouncilReadyCount,
            aiIntentReady: services.agentIntent.isConfigured,
            footballDataReady: services.football.isConfigured,
            freePlanQuotaReady: true,
          },
        });
      }

      // Checkout redirect landing pages (XSS-safe HTML, verified against PayPal or Stripe server-side)
      if (req.method === 'GET' && pathname === '/v1/flights/checkout/return') {
        const orderId = url.searchParams.get('order_id') || '';
        const providerParam = String(url.searchParams.get('provider') || '').trim().toLowerCase();
        const querySessionId = String(url.searchParams.get('session_id') || '').trim();
        const paypalToken = String(url.searchParams.get('token') || '').trim();
        let order = isValidOrderId(orderId) ? activeStore.getOrder(orderId) : null;
        if (order && providerParam === 'paypal' && paypalToken && order.paypalOrderId && paypalToken !== order.paypalOrderId) {
          return sendHtml(
            res,
            400,
            renderCheckoutResultPage({
              title: 'Verification Mismatch',
              subtitle:
                'The PayPal approval token did not match this order. Return to Neon AI to check your real order status before retrying.',
              badgeText: 'UNVERIFIED RETURN',
              accent: '#FF6B6B',
              orderId,
              appReturnScheme: activeConfig.appReturnScheme,
            })
          );
        }
        if (order && querySessionId && order.stripeSessionId && querySessionId !== order.stripeSessionId) {
          return sendHtml(
            res,
            400,
            renderCheckoutResultPage({
              title: 'Verification Mismatch',
              subtitle:
                'The checkout session did not match this order. Return to Neon AI to check your real order status before retrying.',
              badgeText: 'UNVERIFIED RETURN',
              accent: '#FF6B6B',
              orderId,
              appReturnScheme: activeConfig.appReturnScheme,
            })
          );
        }
        if (order && order.status === 'PENDING_PAYMENT') {
          if (order.paymentProvider === 'paypal' || providerParam === 'paypal') {
            order = await reconcileOrderWithPayPal(order, services, { capture: true });
          } else {
            order = await reconcileOrderWithStripe(order, services);
          }
        }

        let title = 'Payment Verification Pending';
        let subtitle =
          'We have not yet confirmed a completed payment from the provider. Return to Neon AI and tap Verify PNR to check live status.';
        let badgeText = 'NOT YET CONFIRMED';
        let accent = '#FFB347';

        if (order) {
          if (order.status === 'TICKETED' && order.paymentVerified) {
            title = 'Payment Verified & Ticketed';
            subtitle =
              'The payment provider confirmed your charge and your airline ticket is issued. Return to Neon AI to view your PNR receipt.';
            badgeText = 'PAYMENT VERIFIED';
            accent = '#3DF5B0';
          } else if (order.status === 'PAID_ISSUING' && order.paymentVerified) {
            title = 'Payment Verified';
            subtitle =
              'Stripe confirmed your payment and we are issuing your airline ticket. Return to Neon AI and tap Verify PNR shortly.';
            badgeText = 'PAYMENT VERIFIED';
            accent = '#3DF5B0';
          } else if (order.status === 'PAID_ISSUING' && !order.paymentVerified) {
            title = 'Payment Under Review';
            subtitle = order.statusMessage || 'Amount or currency did not match the quoted fare; ticket issuance is paused.';
            badgeText = 'VERIFICATION REQUIRED';
            accent = '#FF6B6B';
          } else if (order.status === 'EXPIRED') {
            title = 'Checkout Expired';
            subtitle = 'This checkout session expired before payment completed. No ticket was issued.';
            badgeText = 'SESSION EXPIRED';
            accent = '#FF6B6B';
          } else if (order.status === 'FAILED' || order.status === 'CANCELLED') {
            title = 'Payment Not Completed';
            subtitle = order.statusMessage || 'The payment provider did not complete this transaction.';
            badgeText = 'PAYMENT FAILED';
            accent = '#FF6B6B';
          }
        }

        return sendHtml(
          res,
          200,
          renderCheckoutResultPage({
            title,
            subtitle,
            badgeText,
            accent,
            orderId,
            appReturnScheme: activeConfig.appReturnScheme,
          })
        );
      }

      if (req.method === 'GET' && pathname === '/v1/flights/checkout/cancel') {
        const orderId = url.searchParams.get('order_id') || '';
        return sendHtml(
          res,
          200,
          renderCheckoutResultPage({
            title: 'Checkout Closed',
            subtitle: 'This page does not verify whether payment completed. Check your order in Neon AI before trying to pay again.',
            badgeText: 'CHECKOUT PAUSED',
            accent: '#FFB347',
            orderId,
            appReturnScheme: activeConfig.appReturnScheme,
          })
        );
      }

      // Provider webhooks (signature-authenticated)
      if (req.method === 'POST' && pathname === '/v1/webhooks/google-play') {
        return await handleGooglePlayRtdnWebhook(req, res, activeConfig, services);
      }
      if (req.method === 'POST' && pathname === '/v1/webhooks/paypal') {
        return await handlePayPalWebhook(req, res, activeConfig, services);
      }
      if (req.method === 'POST' && pathname === '/v1/webhooks/stripe') {
        return await handleStripeWebhook(req, res, activeConfig, services);
      }
      if (req.method === 'POST' && pathname === '/v1/webhooks/duffel') {
        return await handleDuffelWebhook(req, res, activeConfig);
      }

      // Rate limit API endpoints
      if (!allowRate(clientIp)) {
        res.setHeader('Retry-After', '60');
        return sendJson(res, 429, { error: 'Too many requests. Please slow down and try again.' });
      }

      // Per-user signed session issuance, revocation & inspection
      if (req.method === 'POST' && pathname === '/v1/auth/session') {
        if (!allowAuthRate(clientIp)) {
          res.setHeader('Retry-After', '60');
          return sendJson(res, 429, { error: 'Too many session requests. Please wait a minute.' });
        }
        const isAdminCaller = hasValidAdminToken(req, activeConfig);
        if (!isAdminCaller) {
          if (!(await requireClientAuth(req, res, activeConfig))) return;
          if (activeConfig.isProduction && req.authContext?.mode !== 'firebase_user') {
            return sendJson(res, 403, {
              error: 'In production, issuing a per-user session requires a verified Firebase ID token or admin authorization.',
            });
          }
        }
        const body = parseJsonBody(await readBoundedBody(req));
        const requestedAccount = isAdminCaller
          ? String(req.headers['x-neon-account-id'] || body?.accountId || '').trim()
          : isPerUserAuth(req)
            ? req.authContext.accountId
            : String(req.headers['x-neon-account-id'] || body?.accountId || '').trim();
        if (!isValidUserAccountId(requestedAccount)) {
          return sendJson(res, 400, { error: 'accountId must be 4-128 safe characters.' });
        }
        if (isPerUserAuth(req)) {
          const explicitBodyAcct = String(body?.accountId || '').trim();
          if (explicitBodyAcct && explicitBodyAcct !== req.authContext.accountId && explicitBodyAcct !== req.authContext.uid) {
            return sendJson(res, 403, { error: 'Account identity mismatch.' });
          }
        }
        const minSecretLen = activeConfig.isProduction ? 32 : 16;
        if (!activeConfig.authTokenSecret || activeConfig.authTokenSecret.length < minSecretLen) {
          return sendJson(res, 503, {
            error: `Per-user session tokens require AUTH_TOKEN_SECRET (min ${minSecretLen} chars) on the server.`,
          });
        }
        const issued = signUserSessionToken({
          accountId: requestedAccount,
          secret: activeConfig.authTokenSecret,
          nowMs: now(),
          ttlSeconds: body?.ttlSeconds,
          isProduction: activeConfig.isProduction,
        });
        return sendJson(res, 200, { ok: true, tokenType: 'Bearer', ...issued });
      }

      if (req.method === 'POST' && pathname === '/v1/auth/revoke') {
        if (!(await requireClientAuth(req, res, activeConfig))) return;
        if (req.authContext?.mode !== 'user_token' || !req.authContext?.jti) {
          return sendJson(res, 400, { error: 'Only revocable session tokens (nt1.*) can be revoked here.' });
        }
        revokeJti(req.authContext.jti, req.authContext.exp || 0);
        return sendJson(res, 200, { ok: true, revoked: true });
      }

      if (req.method === 'GET' && pathname === '/v1/auth/me') {
        if (!(await requireClientAuth(req, res, activeConfig))) return;
        const subject = resolveQuotaSubject(req, clientIp, null, activeConfig);
        if (!allowAccountRate(subject)) {
          res.setHeader('Retry-After', '60');
          return sendJson(res, 429, { error: 'Too many requests for this account.' });
        }
        const quota = activeQuotaStore.getStatus(subject);
        return sendJson(res, 200, {
          ok: true,
          authMode: req.authContext?.mode || 'open',
          accountId: req.authContext?.accountId || null,
          expiresAtIso: req.authContext?.expiresAtIso || null,
          quota,
        });
      }

      // Payment provider discovery (zero-credential Neon Pay first-party; Play/third-party only when configured)
      if (req.method === 'GET' && pathname === '/v1/billing/providers') {
        const defaultProvider = resolvePaymentProvider('', activeConfig, services);
        const providers = [
          {
            id: 'neon_pay',
            label: 'Neon Pay',
            configured: true,
            subscriptionReady: true,
            requiresCredentials: false,
            firstParty: true,
            fundingModes: ['topup_request', 'voucher', 'p2p_transfer'],
            pricesCents: NEON_PAY_PLAN_PRICES_CENTS,
            optional: false,
          },
        ];
        if (services.googlePlay.isConfigured) {
          providers.push({
            id: 'google_play',
            label: 'Google Play Billing',
            configured: services.googlePlay.isConfigured,
            subscriptionReady: services.googlePlay.isConfigured,
            verifierReady: services.googlePlay.isVerifierReady,
            requiresCredentials: true,
            firstParty: true,
            products: {
              PRO: activeConfig.googlePlay.productPro,
              ULTRA: activeConfig.googlePlay.productUltra,
            },
            creditPacks: GOOGLE_PLAY_CREDIT_PACKS,
            optional: true,
          });
        }
        if (activeConfig.allowThirdPartyPayments) {
          providers.push(
            {
              id: 'paypal',
              label: 'PayPal (Sign in & Pay)',
              configured: services.paypal.isConfigured,
              subscriptionReady: Boolean(
                services.paypal.isConfigured &&
                  (activeConfig.paypal.planPro || activeConfig.paypal.planUltra)
              ),
              env: activeConfig.paypal.env,
              firstParty: false,
              optional: true,
            },
            {
              id: 'stripe',
              label: 'Stripe Checkout',
              configured: services.stripe.isConfigured,
              subscriptionReady: Boolean(
                services.stripe.isConfigured &&
                  (activeConfig.stripe.pricePro || activeConfig.stripe.priceUltra)
              ),
              firstParty: false,
              optional: true,
            }
          );
        }
        return sendJson(res, 200, {
          defaultProvider,
          thirdPartyPaymentsEnabled: activeConfig.allowThirdPartyPayments,
          providers,
        });
      }

      // First-party Neon Pay closed-loop wallet & signed receipt ledger
      if (req.method === 'GET' && pathname === '/v1/wallet') {
        if (!(await requireClientAuth(req, res, activeConfig))) return;
        if (!isPerUserAuth(req)) {
          return sendJson(res, 403, { error: 'Verified per-user sign-in is required to view your Neon Pay wallet.' });
        }
        const subject = req.authContext.accountId;
        if (!allowAccountRate(subject)) {
          res.setHeader('Retry-After', '60');
          return sendJson(res, 429, { error: 'Too many wallet requests for this account.' });
        }
        const wallet = activeWalletStore.getWallet(subject);
        return sendJson(res, 200, {
          ok: true,
          ...wallet,
          planPricesCents: NEON_PAY_PLAN_PRICES_CENTS,
          creditPacks: GOOGLE_PLAY_CREDIT_PACKS,
        });
      }

      if (req.method === 'POST' && pathname === '/v1/wallet/redeem') {
        if (!allowCheckoutRate(clientIp)) {
          res.setHeader('Retry-After', '60');
          return sendJson(res, 429, { error: 'Too many voucher redemption attempts.' });
        }
        if (!(await requireClientAuth(req, res, activeConfig))) return;
        if (!isPerUserAuth(req)) {
          return sendJson(res, 403, { error: 'Verified per-user sign-in is required to redeem a voucher.' });
        }
        const subject = req.authContext.accountId;
        if (!allowAccountCheckoutRate(subject)) {
          res.setHeader('Retry-After', '60');
          return sendJson(res, 429, { error: 'Too many voucher requests for this account.' });
        }
        const body = parseJsonBody(await readBoundedBody(req));
        const outcome = activeWalletStore.redeemVoucher({
          rawSubject: subject,
          code: body?.code,
        });
        if (!outcome.ok) {
          const status =
            outcome.code === 'VOUCHER_NOT_FOUND'
              ? 404
              : outcome.code === 'VOUCHER_ALREADY_REDEEMED'
                ? 409
                : 400;
          return sendJson(res, status, { ok: false, error: outcome.error, code: outcome.code });
        }
        return sendJson(res, 200, outcome);
      }

      if (req.method === 'POST' && pathname === '/v1/wallet/topup/google-play') {
        if (!allowCheckoutRate(clientIp)) {
          res.setHeader('Retry-After', '60');
          return sendJson(res, 429, { error: 'Too many top-up verification requests.' });
        }
        if (!(await requireClientAuth(req, res, activeConfig))) return;
        if (!isPerUserAuth(req)) {
          return sendJson(res, 403, { error: 'Verified per-user sign-in is required to verify a top-up.' });
        }
        const subject = req.authContext.accountId;
        if (!allowAccountCheckoutRate(subject)) {
          res.setHeader('Retry-After', '60');
          return sendJson(res, 429, { error: 'Too many top-up verification requests for this account.' });
        }
        if (!services.googlePlay.isVerifierReady) {
          return sendJson(res, 503, {
            error: 'Google Play Billing server verification is not configured yet.',
            code: 'GOOGLE_PLAY_NOT_CONFIGURED',
          });
        }
        const body = parseJsonBody(await readBoundedBody(req));
        const purchaseToken = String(body?.purchaseToken || '').trim();
        const productId = String(body?.productId || '').trim();
        const packageName = String(body?.packageName || activeConfig.googlePlay.packageName).trim();
        if (!purchaseToken || purchaseToken.length < 10) {
          return sendJson(res, 400, { error: 'purchaseToken is required.' });
        }
        if (!GOOGLE_PLAY_CREDIT_PACKS[productId]) {
          return sendJson(res, 400, { error: 'Unrecognized Google Play credit pack product ID.', code: 'UNKNOWN_PRODUCT_ID' });
        }
        const eventKey = `gp_inapp_${hashPurchaseToken(purchaseToken)}`;
        if (activeStore.hasProcessedEvent(eventKey)) {
          return sendJson(res, 409, {
            error: 'This Google Play top-up has already been credited.',
            code: 'TOPUP_ALREADY_CREDITED',
          });
        }
        if (inFlightTopUpKeys.has(eventKey)) {
          return sendJson(res, 409, {
            error: 'This top-up is already being verified.',
            code: 'TOPUP_IN_PROGRESS',
          });
        }
        inFlightTopUpKeys.add(eventKey);
        try {
          const verified = await services.googlePlay.verifyProductPurchase({
            purchaseToken,
            productId,
            packageNameOverride: packageName,
          });
          if (!verified.found) {
            return sendJson(res, 404, {
              error: 'Credit pack purchase was not found in Google Play.',
              code: 'PURCHASE_NOT_FOUND',
            });
          }
          if (!verified.purchased) {
            return sendJson(res, 402, {
              error: 'Google Play purchase is still pending or canceled.',
              code: 'PURCHASE_NOT_COMPLETED',
            });
          }
          const expectedObfuscated = computeObfuscatedAccountId(subject);
          if (
            verified.obfuscatedExternalAccountId &&
            !constantTimeEqualString(
              verified.obfuscatedExternalAccountId.toLowerCase(),
              expectedObfuscated.toLowerCase()
            )
          ) {
            return sendJson(res, 403, {
              error: 'Google Play purchase account identifier does not match signed-in user.',
              code: 'PURCHASE_ACCOUNT_MISMATCH',
            });
          }
          if (activeStore.hasProcessedEvent(eventKey)) {
            return sendJson(res, 409, {
              error: 'This Google Play top-up has already been credited.',
              code: 'TOPUP_ALREADY_CREDITED',
            });
          }
          const credited = activeWalletStore.creditWallet({
            rawSubject: subject,
            amountCents: verified.creditCents,
            description: `Google Play Top-Up (${productId})`,
            idempotencyKey: eventKey,
          });
          activeStore.markEventProcessed(eventKey);
          return sendJson(res, 200, {
            ok: true,
            provider: 'google_play',
            productId,
            amountCents: verified.creditCents,
            balanceCents: credited.balanceCents,
            currency: credited.currency,
            receipt: credited.transaction.receipt,
            transaction: credited.transaction,
          });
        } finally {
          inFlightTopUpKeys.delete(eventKey);
        }
      }

      if (req.method === 'POST' && pathname === '/v1/wallet/charge') {
        if (!allowCheckoutRate(clientIp)) {
          res.setHeader('Retry-After', '60');
          return sendJson(res, 429, { error: 'Too many Neon Pay charge requests.' });
        }
        if (!(await requireClientAuth(req, res, activeConfig))) return;
        if (!isPerUserAuth(req)) {
          return sendJson(res, 403, { error: 'Verified per-user sign-in is required to pay with Neon Pay.' });
        }
        const subject = req.authContext.accountId;
        if (!allowAccountCheckoutRate(subject)) {
          res.setHeader('Retry-After', '60');
          return sendJson(res, 429, { error: 'Too many Neon Pay requests for this account.' });
        }
        const body = parseJsonBody(await readBoundedBody(req));
        const kind = String(body?.kind || '').trim().toLowerCase();
        const idempotencyKey = String(req.headers['idempotency-key'] || body?.idempotencyKey || '')
          .trim()
          .slice(0, 128);

        let amountCents = 0;
        let description = '';
        let grantTier = null;

        if (kind === 'subscription') {
          const tier = String(body?.tier || '').trim().toUpperCase();
          if (tier !== 'PRO' && tier !== 'ULTRA') {
            return sendJson(res, 400, { error: 'tier must be PRO or ULTRA.' });
          }
          amountCents = NEON_PAY_PLAN_PRICES_CENTS[tier];
          description = `Neon AI ${tier} Plan (30 days)`;
          grantTier = tier;
        } else if (kind === 'order') {
          amountCents = Math.trunc(Number(body?.amountCents));
          if (!Number.isFinite(amountCents) || amountCents <= 0 || amountCents > 500_000) {
            return sendJson(res, 400, { error: 'amountCents must be an integer between 1 and 500000.' });
          }
          description = String(body?.description || 'Neon Store Order').trim().slice(0, 160);
          if (!description) {
            return sendJson(res, 400, { error: 'description is required.' });
          }
        } else {
          return sendJson(res, 400, { error: 'kind must be subscription or order.' });
        }

        const outcome = activeWalletStore.chargeWallet({
          rawSubject: subject,
          amountCents,
          description,
          idempotencyKey,
          grantTier,
          quotaStore: grantTier ? activeQuotaStore : null,
        });
        if (!outcome.ok && outcome.code === 'INSUFFICIENT_FUNDS') {
          return sendJson(res, 402, {
            ok: false,
            error: 'Insufficient Neon Pay balance. Redeem a Neon Pay voucher or add funds via Google Play.',
            code: 'INSUFFICIENT_FUNDS',
            balanceCents: outcome.balanceCents,
            requiredCents: outcome.requiredCents,
            currency: outcome.currency,
          });
        }
        return sendJson(res, 200, {
          ok: true,
          provider: 'neon_pay',
          replayed: outcome.replayed,
          balanceCents: outcome.balanceCents,
          currency: outcome.currency,
          receipt: outcome.transaction.receipt,
          transaction: outcome.transaction,
          ...(outcome.grantedTier ? { tier: outcome.grantedTier } : {}),
          ...(outcome.quotaStatus ? { quota: outcome.quotaStatus } : {}),
        });
      }

      if (req.method === 'POST' && pathname === '/v1/wallet/requests') {
        if (!allowCheckoutRate(clientIp)) {
          res.setHeader('Retry-After', '60');
          return sendJson(res, 429, { error: 'Too many top-up requests.' });
        }
        if (!(await requireClientAuth(req, res, activeConfig))) return;
        if (!isPerUserAuth(req)) {
          return sendJson(res, 403, { error: 'Verified per-user sign-in is required to request Neon Pay top-up.' });
        }
        const subject = req.authContext.accountId;
        if (!allowAccountCheckoutRate(subject)) {
          res.setHeader('Retry-After', '60');
          return sendJson(res, 429, { error: 'Too many top-up requests for this account.' });
        }
        const body = parseJsonBody(await readBoundedBody(req));
        const outcome = activeWalletStore.createFundingRequest({
          rawSubject: subject,
          amountCents: body?.amountCents,
          note: body?.note || '',
        });
        if (!outcome.ok) {
          const status = outcome.code === 'TOO_MANY_PENDING_REQUESTS' ? 429 : 400;
          return sendJson(res, status, outcome);
        }
        return sendJson(res, 201, outcome);
      }

      if (req.method === 'POST' && pathname === '/v1/wallet/transfer') {
        if (!allowCheckoutRate(clientIp)) {
          res.setHeader('Retry-After', '60');
          return sendJson(res, 429, { error: 'Too many Neon Pay transfer requests.' });
        }
        if (!(await requireClientAuth(req, res, activeConfig))) return;
        if (!isPerUserAuth(req)) {
          return sendJson(res, 403, { error: 'Verified per-user sign-in is required to transfer Neon Pay credits.' });
        }
        const subject = req.authContext.accountId;
        if (!allowAccountCheckoutRate(subject)) {
          res.setHeader('Retry-After', '60');
          return sendJson(res, 429, { error: 'Too many Neon Pay transfer requests for this account.' });
        }
        const body = parseJsonBody(await readBoundedBody(req));
        const idempotencyKey = String(req.headers['idempotency-key'] || body?.idempotencyKey || '')
          .trim()
          .slice(0, 128);
        const outcome = activeWalletStore.transferWallet({
          rawFromSubject: subject,
          rawToSubject: body?.recipientAccountId || body?.toAccountId || '',
          amountCents: body?.amountCents,
          note: body?.note || '',
          idempotencyKey,
        });
        if (!outcome.ok) {
          const status = outcome.code === 'INSUFFICIENT_FUNDS' ? 402 : 400;
          return sendJson(res, status, outcome);
        }
        return sendJson(res, 200, { ok: true, provider: 'neon_pay', ...outcome });
      }

      if (req.method === 'POST' && pathname === '/v1/admin/vouchers') {
        if (!requireAdminAuth(req, res, activeConfig)) return;
        const body = parseJsonBody(await readBoundedBody(req));
        const voucher = activeWalletStore.createVoucher({
          code: body?.code || '',
          amountCents: body?.amountCents,
          label: body?.label || 'Neon Pay Voucher',
        });
        return sendJson(res, 201, { ok: true, voucher });
      }

      if (req.method === 'GET' && pathname === '/v1/admin/wallet/requests') {
        if (!requireAdminAuth(req, res, activeConfig)) return;
        return sendJson(res, 200, {
          ok: true,
          pendingRequests: activeWalletStore.listPendingFundingRequests(),
        });
      }

      if (req.method === 'POST' && pathname === '/v1/admin/wallet/requests/resolve') {
        if (!requireAdminAuth(req, res, activeConfig)) return;
        const body = parseJsonBody(await readBoundedBody(req));
        const outcome = activeWalletStore.resolveFundingRequest({
          requestId: body?.requestId,
          approve: body?.approve !== false,
        });
        if (!outcome.ok) {
          const status = outcome.code === 'REQUEST_NOT_FOUND' ? 404 : outcome.code === 'REQUEST_ALREADY_RESOLVED' ? 409 : 400;
          return sendJson(res, status, outcome);
        }
        return sendJson(res, 200, outcome);
      }

      if (req.method === 'POST' && pathname === '/v1/admin/wallet/credit') {
        if (!requireAdminAuth(req, res, activeConfig)) return;
        const body = parseJsonBody(await readBoundedBody(req));
        const targetSubject = String(body?.accountId || '').trim();
        if (!targetSubject) {
          return sendJson(res, 400, { error: 'accountId is required.' });
        }
        const credited = activeWalletStore.creditWallet({
          rawSubject: targetSubject,
          amountCents: body?.amountCents,
          description: body?.description || 'Owner Admin Credit',
          idempotencyKey: body?.idempotencyKey || '',
        });
        return sendJson(res, 200, credited);
      }

      // First-party Google Play Billing purchase verification (authoritative server-side check)
      if (req.method === 'POST' && pathname === '/v1/billing/google-play/verify') {
        if (!allowCheckoutRate(clientIp)) {
          res.setHeader('Retry-After', '60');
          return sendJson(res, 429, { error: 'Too many billing verification requests.' });
        }
        if (!(await requireClientAuth(req, res, activeConfig))) return;
        if (!isPerUserAuth(req)) {
          return sendJson(res, 403, { error: 'Verified per-user sign-in is required to verify a purchase.' });
        }
        const subject = req.authContext.accountId;
        if (!allowAccountCheckoutRate(subject)) {
          res.setHeader('Retry-After', '60');
          return sendJson(res, 429, { error: 'Too many billing verification requests for this account.' });
        }
        if (!services.googlePlay.isConfigured) {
          return sendJson(res, 503, {
            error: 'Google Play Billing server verification is not configured yet.',
            code: 'GOOGLE_PLAY_NOT_CONFIGURED',
          });
        }
        const body = parseJsonBody(await readBoundedBody(req));
        const purchaseToken = String(body?.purchaseToken || '').trim();
        const packageName = String(body?.packageName || activeConfig.googlePlay.packageName).trim();
        if (!purchaseToken || purchaseToken.length < 10) {
          return sendJson(res, 400, { error: 'purchaseToken is required.' });
        }

        const subKey = hashPurchaseToken(purchaseToken);
        const existingOwner = activeQuotaStore.findAccountKeyBySubscriptionId(subKey);
        const callerKey = normalizeQuotaSubject(subject);
        if (existingOwner && existingOwner !== callerKey) {
          return sendJson(res, 409, {
            error: 'This Google Play purchase is already linked to another account.',
            code: 'PURCHASE_TOKEN_ALREADY_LINKED',
          });
        }

        const verified = await services.googlePlay.verifySubscriptionPurchase({
          purchaseToken,
          packageNameOverride: packageName,
        });
        if (!verified.found) {
          return sendJson(res, 404, {
            error: 'Subscription purchase was not found in Google Play.',
            code: 'PURCHASE_NOT_FOUND',
          });
        }
        const expectedObfuscated = computeObfuscatedAccountId(subject);
        if (
          verified.obfuscatedExternalAccountId &&
          !constantTimeEqualString(
            verified.obfuscatedExternalAccountId.toLowerCase(),
            expectedObfuscated.toLowerCase()
          )
        ) {
          return sendJson(res, 403, {
            error: 'Google Play purchase account identifier does not match signed-in user.',
            code: 'PURCHASE_ACCOUNT_MISMATCH',
          });
        }
        if (!verified.tier) {
          return sendJson(res, 400, {
            error: 'Unrecognized Google Play subscription product ID.',
            code: 'UNKNOWN_PRODUCT_ID',
          });
        }

        if (verified.active) {
          const updated = activeQuotaStore.setEntitlement({
            rawSubject: subject,
            tier: verified.tier,
            subscriptionId: subKey,
            subscriptionStatus: 'active',
            currentPeriodEndIso: verified.expiryTimeIso,
          });
          return sendJson(res, 200, {
            ok: true,
            verified: true,
            provider: 'google_play',
            tier: updated.status.tier,
            subscriptionId: subKey,
            subscriptionStatus: 'active',
            currentPeriodEndIso: verified.expiryTimeIso,
            acknowledgementState: verified.acknowledgementState,
            quota: updated.status,
          });
        }

        const updated = activeQuotaStore.setEntitlement({
          rawSubject: subject,
          tier: 'FREE',
          subscriptionId: subKey,
          subscriptionStatus:
            verified.subscriptionState === 'SUBSCRIPTION_STATE_ON_HOLD' ? 'past_due' : 'canceled',
          currentPeriodEndIso: verified.expiryTimeIso,
        });
        return sendJson(res, 200, {
          ok: true,
          verified: false,
          provider: 'google_play',
          tier: updated.status.tier,
          subscriptionId: subKey,
          subscriptionStatus: verified.subscriptionState,
          currentPeriodEndIso: verified.expiryTimeIso,
          quota: updated.status,
        });
      }

      // Subscription checkout (blocked when third-party processors are disabled)
      if (req.method === 'POST' && pathname === '/v1/billing/subscription/checkout') {
        if (!activeConfig.allowThirdPartyPayments) {
          return sendJson(res, 403, {
            error:
              'Third-party payment methods are disabled. Subscriptions use Google Play Billing via POST /v1/billing/google-play/verify.',
            code: 'THIRD_PARTY_PAYMENTS_DISABLED',
          });
        }
        if (!allowCheckoutRate(clientIp)) {
          res.setHeader('Retry-After', '60');
          return sendJson(res, 429, { error: 'Too many checkout requests. Please wait a minute.' });
        }
        if (!(await requireClientAuth(req, res, activeConfig))) return;
        if (!isPerUserAuth(req)) {
          return sendJson(res, 403, { error: 'Verified per-user sign-in is required to subscribe.' });
        }
        const subject = req.authContext.accountId;
        if (!allowAccountCheckoutRate(subject)) {
          res.setHeader('Retry-After', '60');
          return sendJson(res, 429, { error: 'Too many checkout requests for this account.' });
        }
        const body = parseJsonBody(await readBoundedBody(req));
        const tier = String(body?.tier || '').trim().toUpperCase();
        if (tier !== 'PRO' && tier !== 'ULTRA') {
          return sendJson(res, 400, { error: 'tier must be PRO or ULTRA.' });
        }
        const rawProvider = String(body?.provider || body?.paymentProvider || '').trim().toLowerCase();
        if (rawProvider && rawProvider !== 'paypal' && rawProvider !== 'stripe') {
          return sendJson(res, 400, { error: 'provider must be paypal or stripe.' });
        }
        const provider = resolvePaymentProvider(rawProvider, activeConfig, services);
        const idempotencyKey = String(req.headers['idempotency-key'] || '').trim().slice(0, 128);

        if (provider === 'paypal') {
          const planId = tier === 'ULTRA' ? activeConfig.paypal.planUltra : activeConfig.paypal.planPro;
          if (!services.paypal.isConfigured || !planId) {
            return sendJson(res, 503, { error: `PayPal subscription billing for ${tier} is not configured.` });
          }
          const session = await services.paypal.createSubscription({
            ownerSubject: subject,
            tier,
            planId,
            publicBaseUrl: activeConfig.publicBaseUrl,
            customerEmail: req.authContext.email || '',
            idempotencyKey,
          });
          return sendJson(res, 201, { ok: true, ...session });
        }

        const priceId = tier === 'ULTRA' ? activeConfig.stripe.priceUltra : activeConfig.stripe.pricePro;
        if (!services.stripe.isConfigured || !priceId) {
          return sendJson(res, 503, { error: `Stripe subscription billing for ${tier} is not configured.` });
        }
        const session = await services.stripe.createSubscriptionCheckoutSession({
          ownerSubject: subject,
          tier,
          priceId,
          publicBaseUrl: activeConfig.publicBaseUrl,
          customerEmail: req.authContext.email || '',
          idempotencyKey,
        });
        return sendJson(res, 201, { ok: true, provider: 'stripe', ...session });
      }

      if (req.method === 'GET' && pathname === '/v1/billing/subscription/return') {
        const status = url.searchParams.get('status') || '';
        const provider = String(url.searchParams.get('provider') || '').trim().toLowerCase();
        const paypalSubId = String(url.searchParams.get('subscription_id') || '').trim();
        let verifiedActive = false;

        if (status === 'success' && provider === 'paypal' && paypalSubId && services.paypal.isConfigured) {
          try {
            const sub = await services.paypal.getSubscription(paypalSubId);
            const tier = resolvePayPalPlanTier(sub?.plan_id, activeConfig);
            const ownerSubject = String(sub?.custom_id || '').trim();
            if (tier && ownerSubject && String(sub?.status || '').toUpperCase() === 'ACTIVE') {
              activeQuotaStore.setEntitlement({
                rawSubject: ownerSubject,
                tier,
                subscriptionId: paypalSubId,
                subscriptionStatus: 'active',
                currentPeriodEndIso: String(sub?.billing_info?.next_billing_time || '').trim(),
              });
              verifiedActive = true;
            }
          } catch {
            verifiedActive = false;
          }
        }

        const isSuccess = status === 'success';
        const providerLabel = provider === 'paypal' ? 'PayPal' : 'Stripe';
        return sendHtml(
          res,
          200,
          renderCheckoutResultPage({
            title: verifiedActive
              ? 'Subscription Active'
              : isSuccess
                ? 'Subscription Received'
                : 'Subscription Checkout Closed',
            subtitle: verifiedActive
              ? 'PayPal confirmed your active subscription. Return to Neon AI to enjoy your upgraded plan.'
              : isSuccess
                ? `Return to Neon AI. Your plan updates automatically once ${providerLabel} confirms your subscription.`
                : 'No subscription was activated. Return to Neon AI whenever you are ready.',
            badgeText: verifiedActive
              ? 'SUBSCRIPTION VERIFIED'
              : isSuccess
                ? `VERIFYING WITH ${providerLabel.toUpperCase()}`
                : 'CHECKOUT PAUSED',
            accent: isSuccess ? '#3DF5B0' : '#FFB347',
            orderId: '',
            appReturnScheme: activeConfig.appReturnScheme,
          })
        );
      }

      // 1) Live flight offer search (short-TTL cache reduces duplicate upstream calls)
      if (req.method === 'POST' && pathname === '/v1/flights/offers/search') {
        if (!(await requireClientAuth(req, res, activeConfig))) return;
        const body = parseJsonBody(await readBoundedBody(req));
        const { value, error } = validateSearchRequest(body, { todayIso: getUtcTodayIso(now()) });
        if (error) return sendJson(res, 400, { error });

        const cacheKey = JSON.stringify([
          value.originCode,
          value.destCode,
          value.departureDate,
          value.returnDate || '',
          value.cabinClass,
          value.adults,
          value.preferredCarrierCode || '',
        ]);
        const cachedOffers = searchCache.get(cacheKey);
        const offers = cachedOffers || (await services.duffel.searchOffers(value));
        if (!cachedOffers) {
          searchCache.set(cacheKey, offers);
        }
        for (const offer of offers) {
          activeStore.cacheOffer(offer);
        }
        return sendJson(res, 200, {
          offers: offers.map(toPublicOffer),
          cached: Boolean(cachedOffers),
        });
      }

      // 2) Create hosted checkout session (blocked unless third-party processors are explicitly enabled)
      if (req.method === 'POST' && pathname === '/v1/flights/checkout') {
        if (!activeConfig.allowThirdPartyPayments) {
          return sendJson(res, 403, {
            error:
              'Third-party payment methods are disabled. Book flights directly on the airline’s official HTTPS checkout.',
            code: 'THIRD_PARTY_PAYMENTS_DISABLED',
          });
        }
        if (!allowCheckoutRate(clientIp)) {
          res.setHeader('Retry-After', '60');
          return sendJson(res, 429, { error: 'Too many checkout requests. Please wait a minute before retrying.' });
        }
        if (!(await requireClientAuth(req, res, activeConfig))) return;
        const body = parseJsonBody(await readBoundedBody(req));
        const subject = resolveQuotaSubject(req, clientIp, body, activeConfig);
        if (!allowAccountCheckoutRate(subject)) {
          res.setHeader('Retry-After', '60');
          return sendJson(res, 429, { error: 'Too many checkout requests for this account.' });
        }
        const idempotencyHeader = req.headers['idempotency-key'];
        const { value, error } = validateCheckoutRequest(body, idempotencyHeader, {
          todayIso: getUtcTodayIso(now()),
        });
        if (error) return sendJson(res, 400, { error });

        const key = value.idempotencyKey;
        if (key && inFlightCheckoutKeys.has(key)) {
          return sendJson(res, 409, { error: 'Checkout is still being prepared. Retry this same request shortly.' });
        }
        if (key) inFlightCheckoutKeys.add(key);

        try {
          let order = key ? activeStore.getOrderByIdempotencyKey(key) : null;
          if (order && !canAccessOrder(req, order, activeConfig)) {
            return sendJson(res, 403, { error: 'You are not authorized to access this flight order.' });
          }
          if (order && (order.offerId !== value.offerId ||
              Object.keys({ ...order.traveler, ...value.traveler }).some((field) =>
                order.traveler?.[field] !== value.traveler[field]))) {
            return sendJson(res, 409, { error: 'This checkout key was already used with different booking details.' });
          }
          const offer = order?.offer || activeStore.getCachedOffer(value.offerId) ||
            await services.duffel.getOffer(value.offerId);
          if (offer.offerId !== value.offerId || !offer.checkoutSupported) {
            return sendJson(res, 422, { error: 'This fare cannot be booked through Neon. Check the fare directly with the airline.' });
          }
          if (value.reviewedFare && (value.reviewedFare.amountCents !== offer.totalAmountCents ||
              value.reviewedFare.currency !== offer.currency)) {
            return sendJson(res, 409, { error: 'The fare changed. Search again and review the updated price.' });
          }
          function reply(statusCode, booking) {
            return sendJson(res, statusCode, {
              orderId: booking.orderId,
              offerId: booking.offerId,
              provider: booking.paymentProvider || 'stripe',
              checkoutUrl: booking.checkoutUrl,
              amountCents: booking.amountCents,
              currency: booking.currency,
              expiresAtIso: booking.expiresAtIso || '',
              status: booking.status,
            });
          }
          if (order?.checkoutUrl) return reply(200, order);
          const provider = resolvePaymentProvider(
            order?.paymentProvider || value.paymentProvider,
            activeConfig,
            services
          );
          const providerReady = provider === 'paypal' ? services.paypal.isConfigured : services.stripe.isConfigured;
          if (!providerReady || !services.duffel.isConfigured ||
              !validatePublicHttpsUrl(order?.checkoutBaseUrl ?? activeConfig.publicBaseUrl)) {
            return sendJson(res, 503, {
              error: provider === 'paypal'
                ? 'PayPal flight checkout is not configured.'
                : 'Stripe flight checkout is not configured.',
            });
          }
          if (offer.expiresAtIso && Date.parse(offer.expiresAtIso) <= now()) {
            return sendJson(res, 409, { error: 'The fare expired. Search again and review a new fare.' });
          }
          // Stay within provider idempotency key retention window when recovering a lost response.
          if (order && now() - Date.parse(order.createdAtIso) >= 23 * 60 * 60 * 1000) {
            return sendJson(res, 409, { error: 'Could not recover this checkout. Contact support before starting another payment.' });
          }
          if (!order) {
            const ownerSubject = resolveExplicitOwnerSubject(req, activeConfig);
            order = {
              orderId: generateOrderId(),
              offerId: offer.offerId,
              idempotencyKey: key || '',
              ownerSubject,
              paymentProvider: provider,
              status: 'CHECKOUT_CREATING',
              amountCents: offer.totalAmountCents,
              amountPaidCents: 0,
              currency: offer.currency,
              offer,
              traveler: value.traveler,
              checkoutBaseUrl: activeConfig.publicBaseUrl,
              paymentMethodSummary: provider === 'paypal' ? 'PayPal Checkout' : 'Stripe Hosted Checkout',
              pnrCode: '',
              eTicketNumber: '',
              checkInUrl: offer.checkInUrl || getCarrierCheckInUrl(offer.carrierCode),
              statusMessage: 'Preparing secure checkout.',
              createdAtIso: new Date(now()).toISOString(),
            };
            // Persist the order reference before the provider sees it, so a retry sends the same payload.
            if (key) order = activeStore.saveOrder(order);
          }
          if (provider === 'paypal') {
            const session = await services.paypal.createOrder({
              orderId: order.orderId,
              offer,
              publicBaseUrl: order.checkoutBaseUrl,
              idempotencyKey: key || `pp_checkout_${order.orderId}`,
            });
            const ready = activeStore.saveOrder({
              ...order,
              paymentProvider: 'paypal',
              status: 'PENDING_PAYMENT',
              paypalOrderId: session.sessionId,
              checkoutUrl: session.checkoutUrl,
              expiresAtIso: session.expiresAtIso,
              statusMessage: 'Sign in and complete payment in the secure PayPal Checkout window.',
            });
            return reply(201, ready);
          }
          const session = await services.stripe.createCheckoutSession({
            orderId: order.orderId,
            offer,
            traveler: order.traveler,
            publicBaseUrl: order.checkoutBaseUrl,
            idempotencyKey: key || `checkout_${order.orderId}`,
          });
          const ready = activeStore.saveOrder({
            ...order,
            paymentProvider: 'stripe',
            status: 'PENDING_PAYMENT',
            stripeSessionId: session.sessionId,
            checkoutUrl: session.checkoutUrl,
            expiresAtIso: session.expiresAtIso,
            statusMessage: 'Complete payment in the secure Stripe Checkout window.',
          });
          return reply(201, ready);
        } finally {
          if (key) inFlightCheckoutKeys.delete(key);
        }
      }

      // 3) Admin retry issuance for paid orders where carrier ticketing failed transiently
      const retryMatch = pathname.match(/^\/v1\/flights\/orders\/([^/]+)\/retry-issue$/);
      if (req.method === 'POST' && retryMatch) {
        if (!requireAdminAuth(req, res, activeConfig)) return;
        const orderId = safeDecodeSegment(retryMatch[1]);
        if (!orderId || !isValidOrderId(orderId)) return sendJson(res, 400, { error: 'Invalid order identifier.' });
        const order = activeStore.getOrder(orderId);
        if (!order) return sendJson(res, 404, { error: 'Order not found.' });
        if (order.status !== 'PAID_ISSUING') {
          return sendJson(res, 409, {
            error: `Order status ${order.status} is not eligible for ticketing retry.`,
          });
        }
        if (!order.paymentVerified || order.amountPaidCents !== order.amountCents) {
          return sendJson(res, 409, {
            error: 'Payment is not verified or paid amount does not match quoted fare; cannot auto-issue ticket.',
          });
        }
        const updated = await issueAirlineOrder(order, services.duffel);
        return sendJson(res, 200, toPublicOrder(updated));
      }

      // 4) Poll order status & confirmed PNR (reconciles pending orders directly with Stripe, PII scrubbed)
      const orderMatch = pathname.match(/^\/v1\/flights\/orders\/([^/]+)$/);
      if (req.method === 'GET' && orderMatch) {
        if (!(await requireClientAuth(req, res, activeConfig))) return;
        const orderId = safeDecodeSegment(orderMatch[1]);
        if (!orderId || !isValidOrderId(orderId)) return sendJson(res, 400, { error: 'Invalid order identifier.' });
        let order = activeStore.getOrder(orderId);
        if (!order) return sendJson(res, 404, { error: 'Flight order not found.' });
        if (!canAccessOrder(req, order, activeConfig)) {
          return sendJson(res, 403, { error: 'You are not authorized to access this flight order.' });
        }
        if (order.status === 'PENDING_PAYMENT') {
          if (order.paymentProvider === 'paypal') {
            order = await reconcileOrderWithPayPal(order, services, { capture: false });
          } else {
            order = await reconcileOrderWithStripe(order, services);
          }
        }
        return sendJson(res, 200, toPublicOrder(order));
      }

      // Free Plan 20/day unified quota & entitlement endpoints
      if (req.method === 'GET' && pathname === '/v1/quota') {
        if (!(await requireClientAuth(req, res, activeConfig))) return;
        const subject = resolveQuotaSubject(req, clientIp, null, activeConfig);
        if (!allowAccountRate(subject)) {
          res.setHeader('Retry-After', '60');
          return sendJson(res, 429, { error: 'Too many requests for this account.' });
        }
        const snapshot = activeQuotaStore.getStatus(subject);
        return sendJson(res, 200, { ok: true, ...snapshot });
      }

      if (req.method === 'POST' && pathname === '/v1/quota/consume') {
        if (!(await requireClientAuth(req, res, activeConfig))) return;
        const body = parseJsonBody(await readBoundedBody(req));
        const subject = resolveQuotaSubject(req, clientIp, body, activeConfig);
        if (!allowAccountRate(subject)) {
          res.setHeader('Retry-After', '60');
          return sendJson(res, 429, { error: 'Too many requests for this account.' });
        }
        const requestId = String(req.headers['x-neon-request-id'] || body?.requestId || '').trim();
        const moduleName = String(body?.module || 'general').trim();
        const outcome = activeQuotaStore.consumeRequest({
          rawSubject: subject,
          requestId,
          module: moduleName,
        });
        if (!outcome.allowed) {
          const codeStatus = outcome.code === 'INVALID_REQUEST_ID' ? 400 : 429;
          if (codeStatus === 429 && outcome.status?.resetAtIso) {
            res.setHeader('Retry-After', String(Math.max(1, Math.ceil((Date.parse(outcome.status.resetAtIso) - now()) / 1000))));
          }
          return sendJson(res, codeStatus, {
            error: outcome.error,
            code: outcome.code,
            ...(outcome.status || {}),
          });
        }
        return sendJson(res, 200, {
          ok: true,
          duplicate: outcome.duplicate,
          charged: outcome.charged,
          ...outcome.status,
        });
      }

      if (req.method === 'POST' && pathname === '/v1/quota/release') {
        const isAdminCaller = hasValidAdminToken(req, activeConfig);
        if (!isAdminCaller) {
          if (!activeConfig.allowClientQuotaRelease) {
            if (!requireAdminAuth(req, res, activeConfig)) return;
          } else if (!(await requireClientAuth(req, res, activeConfig))) {
            return;
          }
        }
        const body = parseJsonBody(await readBoundedBody(req));
        const subject = isAdminCaller && body?.accountId
          ? String(body.accountId).trim()
          : resolveQuotaSubject(req, clientIp, body, activeConfig);
        const requestId = String(req.headers['x-neon-request-id'] || body?.requestId || '').trim();
        const outcome = activeQuotaStore.releaseRequest({ rawSubject: subject, requestId });
        if (
          !outcome.released &&
          (outcome.code === 'REQUEST_ALREADY_COMMITTED' || outcome.code === 'REQUEST_ALREADY_RELEASED')
        ) {
          return sendJson(res, 409, {
            ok: false,
            released: false,
            code: outcome.code,
            error:
              outcome.code === 'REQUEST_ALREADY_COMMITTED'
                ? 'Completed requests cannot be refunded.'
                : 'Request was already released.',
            ...outcome.status,
          });
        }
        return sendJson(res, 200, {
          ok: true,
          released: outcome.released,
          ...(outcome.code ? { code: outcome.code } : {}),
          ...outcome.status,
        });
      }

      if (req.method === 'POST' && pathname === '/v1/entitlements/tier') {
        if (!requireAdminAuth(req, res, activeConfig)) return;
        const body = parseJsonBody(await readBoundedBody(req));
        const targetSubject = String(body?.accountId || '').trim();
        if (!targetSubject) {
          return sendJson(res, 400, { error: 'accountId is required.' });
        }
        const updated = activeQuotaStore.setTier({ rawSubject: targetSubject, tier: body?.tier });
        if (updated.error) return sendJson(res, 400, { error: updated.error });
        return sendJson(res, 200, { ok: true, ...updated.status });
      }

      // 5) Optional 5-platform AI Council backend endpoint (shares unified Free Plan quota)
      if (req.method === 'POST' && pathname === '/v1/ai/council') {
        if (!allowAiRate(clientIp)) {
          res.setHeader('Retry-After', '60');
          return sendJson(res, 429, { error: 'Too many AI research requests. Please wait a minute.' });
        }
        if (!(await requireClientAuth(req, res, activeConfig))) return;
        const body = parseJsonBody(await readBoundedBody(req));
        const { value, error } = validateAiCouncilRequest(body);
        if (error) return sendJson(res, 400, { error });

        const subject = resolveQuotaSubject(req, clientIp, body, activeConfig);
        if (!allowAccountAiRate(subject)) {
          res.setHeader('Retry-After', '60');
          return sendJson(res, 429, { error: 'Too many AI requests for this account. Please wait a minute.' });
        }
        const requestId = resolveQuotaRequestId(req, body);
        const quota = activeQuotaStore.consumeRequest({
          rawSubject: subject,
          requestId,
          module: 'ai_council',
        });
        if (!quota.allowed) {
          if (quota.status?.resetAtIso) {
            res.setHeader('Retry-After', String(Math.max(1, Math.ceil((Date.parse(quota.status.resetAtIso) - now()) / 1000))));
          }
          return sendJson(res, 429, {
            error: quota.error,
            code: quota.code,
            ...quota.status,
          });
        }
        try {
          const result = await services.aiCouncil.runCouncil(value);
          if (quota.charged) {
            if (!result || Number(result.completedCount || 0) === 0) {
              activeQuotaStore.releaseRequest({ rawSubject: subject, requestId });
            } else {
              activeQuotaStore.commitRequest({ rawSubject: subject, requestId });
            }
          }
          return sendJson(res, 200, result);
        } catch (err) {
          if (quota.charged) {
            activeQuotaStore.releaseRequest({ rawSubject: subject, requestId });
          }
          throw err;
        }
      }

      // 6) Backend Gemini structured JSON intent classification endpoint (shares unified Free Plan quota)
      if (req.method === 'POST' && pathname === '/v1/ai/intent') {
        if (!allowAiRate(clientIp)) {
          res.setHeader('Retry-After', '60');
          return sendJson(res, 429, { error: 'Too many AI intent requests. Please wait a minute.' });
        }
        if (!(await requireClientAuth(req, res, activeConfig))) return;
        const body = parseJsonBody(await readBoundedBody(req));
        const { value, error } = validateAgentIntentRequest(body, { todayIso: getUtcTodayIso(now()) });
        if (error) return sendJson(res, 400, { error });

        const subject = resolveQuotaSubject(req, clientIp, body, activeConfig);
        if (!allowAccountAiRate(subject)) {
          res.setHeader('Retry-After', '60');
          return sendJson(res, 429, { error: 'Too many AI requests for this account. Please wait a minute.' });
        }
        const requestId = resolveQuotaRequestId(req, body);
        const quota = activeQuotaStore.consumeRequest({
          rawSubject: subject,
          requestId,
          module: 'agent_intent',
        });
        if (!quota.allowed) {
          if (quota.status?.resetAtIso) {
            res.setHeader('Retry-After', String(Math.max(1, Math.ceil((Date.parse(quota.status.resetAtIso) - now()) / 1000))));
          }
          return sendJson(res, 429, {
            error: quota.error,
            code: quota.code,
            ...quota.status,
          });
        }
        try {
          const result = await services.agentIntent.classifyIntent(value);
          if (quota.charged) {
            if (!result?.intent) {
              activeQuotaStore.releaseRequest({ rawSubject: subject, requestId });
            } else {
              activeQuotaStore.commitRequest({ rawSubject: subject, requestId });
            }
          }
          return sendJson(res, 200, result);
        } catch (err) {
          if (quota.charged) {
            activeQuotaStore.releaseRequest({ rawSubject: subject, requestId });
          }
          throw err;
        }
      }

      // 6b) Authenticated server-side Gemini chat proxy (authoritative shared quota enforcement)
      if (req.method === 'POST' && pathname === '/v1/ai/chat') {
        if (!allowAiRate(clientIp)) {
          res.setHeader('Retry-After', '60');
          return sendJson(res, 429, { error: 'Too many AI requests. Please wait a minute.' });
        }
        if (!(await requireClientAuth(req, res, activeConfig))) return;
        const body = parseJsonBody(await readBoundedBody(req, MAX_AI_CHAT_BODY_BYTES));
        const { value, error } = validateAiChatRequest(body);
        if (error) return sendJson(res, 400, { error });

        if (!services.aiChatProxy.isConfigured) {
          return sendJson(res, 503, { error: 'GEMINI_API_KEY is not configured on the backend server.' });
        }

        const subject = resolveQuotaSubject(req, clientIp, body, activeConfig);
        if (!allowAccountAiRate(subject)) {
          res.setHeader('Retry-After', '60');
          return sendJson(res, 429, { error: 'Too many AI requests for this account. Please wait a minute.' });
        }
        const requestId = resolveQuotaRequestId(req, body);
        const quota = activeQuotaStore.consumeRequest({
          rawSubject: subject,
          requestId,
          module: value.module,
        });
        if (!quota.allowed) {
          if (quota.status?.resetAtIso) {
            res.setHeader('Retry-After', String(Math.max(1, Math.ceil((Date.parse(quota.status.resetAtIso) - now()) / 1000))));
          }
          return sendJson(res, 429, {
            error: quota.error,
            code: quota.code,
            ...quota.status,
          });
        }
        try {
          const result = await services.aiChatProxy.generateReply(value);
          if (quota.charged) {
            if (!result?.text) {
              activeQuotaStore.releaseRequest({ rawSubject: subject, requestId });
            } else {
              activeQuotaStore.commitRequest({ rawSubject: subject, requestId });
            }
          }
          return sendJson(res, 200, {
            ok: true,
            ...result,
            quota: activeQuotaStore.getStatus(subject),
          });
        } catch (err) {
          if (quota.charged) {
            activeQuotaStore.releaseRequest({ rawSubject: subject, requestId });
          }
          throw err;
        }
      }

      // 7) Live football data endpoints (WorldCup26 + OpenFootball zero-key + optional football-data.org)
      if (req.method === 'GET' && pathname === '/v1/football/competitions') {
        if (!(await requireClientAuth(req, res, activeConfig))) return;
        return sendJson(res, 200, {
          configured: services.football.isConfigured,
          provider: services.football.provider,
          apiKeyConfigured: services.football.footballDataOrgConfigured,
          competitions: FOOTBALL_COMPETITIONS,
        });
      }

      const standingsMatch = pathname.match(/^\/v1\/football\/competitions\/([^/]+)\/standings$/);
      if (req.method === 'GET' && standingsMatch) {
        if (!(await requireClientAuth(req, res, activeConfig))) return;
        const code = safeDecodeSegment(standingsMatch[1]);
        if (!code) return sendJson(res, 400, { error: 'Invalid competition code.' });
        const result = await services.football.getStandings(code);
        return sendJson(res, 200, result);
      }

      const matchEventsMatch = pathname.match(
        /^\/v1\/football\/competitions\/([^/]+)\/matches\/([^/]+)\/events$/
      );
      if (req.method === 'GET' && matchEventsMatch) {
        if (!(await requireClientAuth(req, res, activeConfig))) return;
        const code = safeDecodeSegment(matchEventsMatch[1]);
        const matchId = safeDecodeSegment(matchEventsMatch[2]);
        if (!code || !matchId) return sendJson(res, 400, { error: 'Invalid competition or matchId.' });
        const result = await services.football.getMatchEvents(code, matchId);
        return sendJson(res, 200, result);
      }

      const matchesMatch = pathname.match(/^\/v1\/football\/competitions\/([^/]+)\/matches$/);
      if (req.method === 'GET' && matchesMatch) {
        if (!(await requireClientAuth(req, res, activeConfig))) return;
        const code = safeDecodeSegment(matchesMatch[1]);
        if (!code) return sendJson(res, 400, { error: 'Invalid competition code.' });
        const status = url.searchParams.get('status') || '';
        const season = url.searchParams.get('season') || 'current';
        const result = await services.football.getMatches(code, { status, season });
        return sendJson(res, 200, result);
      }

      return sendJson(res, 404, { error: 'Endpoint not found.' });
    } catch (err) {
      const status =
        Number.isInteger(err?.statusCode) && err.statusCode >= 400 && err.statusCode <= 599
          ? err.statusCode
          : 500;
      const rawMessage = String(err?.message || 'Unexpected server error.');
      const redactedMessage = redactSecrets(rawMessage);
      const safeMessage =
        status === 500 && activeConfig.nodeEnv === 'production'
          ? 'Internal server error.'
          : redactedMessage;
      return sendJson(res, status, { error: safeMessage });
    }
  }

  return handler;
}

export function createApp(options = {}) {
  const requestHandler = createRequestHandler(options);
  const server = http.createServer((req, res) => {
    requestHandler(req, res).catch(() => {
      if (!res.headersSent) {
        sendJson(res, 500, { error: 'Internal server error.' });
      }
    });
  });
  server.headersTimeout = 15_000;
  server.requestTimeout = 30_000;
  server.keepAliveTimeout = 5_000;
  server.maxHeadersCount = 64;
  server.maxRequestsPerSocket = 100;
  return server;
}

export function isServerlessRuntime(env = process.env) {
  return Boolean(
    env.VERCEL ||
      env.VERCEL_ENV ||
      env.VERCEL_URL ||
      env.NOW_REGION ||
      env.AWS_LAMBDA_FUNCTION_NAME
  );
}

function tryEnsureWritableDir(dirPath) {
  if (!dirPath) return '';
  try {
    const resolved = path.resolve(dirPath);
    fs.mkdirSync(resolved, { recursive: true });
    fs.accessSync(resolved, fs.constants.W_OK);
    return resolved;
  } catch {
    return '';
  }
}

export function resolveWritableDataDir({
  requestedDir = '',
  backendRoot = '',
  env = process.env,
  tmpRoot = os.tmpdir(),
} = {}) {
  const cleanRequested = String(requestedDir || env.ORDER_STORE_DIR || '').trim();
  const serverless = isServerlessRuntime(env);
  const resolvedTmpFallback = path.join(path.resolve(tmpRoot || '/tmp'), 'neon-ai-data');

  if (serverless) {
    if (cleanRequested) {
      const candidate = path.resolve(cleanRequested);
      const tmpBase = path.resolve(tmpRoot || '/tmp');
      if (candidate === tmpBase || candidate.startsWith(tmpBase + path.sep)) {
        const writable = tryEnsureWritableDir(candidate);
        if (writable) return writable;
      }
    }
    return tryEnsureWritableDir(resolvedTmpFallback);
  }

  const primary = cleanRequested
    ? path.resolve(cleanRequested)
    : backendRoot
      ? path.resolve(backendRoot, 'data')
      : '';
  const writablePrimary = tryEnsureWritableDir(primary);
  if (writablePrimary) return writablePrimary;

  if (String(env.NODE_ENV || '').trim() === 'production') {
    const err = new Error(
      'Production requires a writable persistent ORDER_STORE_DIR; refusing ephemeral /tmp fallback.'
    );
    err.code = 'PERSISTENT_STORE_REQUIRED';
    throw err;
  }
  return tryEnsureWritableDir(resolvedTmpFallback);
}

export function buildDefaultRuntime({
  env = process.env,
  backendRoot = path.resolve(path.dirname(fileURLToPath(import.meta.url)), '..'),
  fetchImpl = globalThis.fetch,
  now = () => Date.now(),
} = {}) {
  const dataDir = resolveWritableDataDir({
    requestedDir: env.ORDER_STORE_DIR,
    backendRoot,
    env,
  });
  const secretFileDirs = [
    String(env.SECRETS_DIR || '').trim(),
    path.resolve(backendRoot, 'secrets'),
    '/run/secrets',
  ].filter(Boolean);
  const secretStore = createSecretStore({
    vaultDir: dataDir,
    secretFileDirs,
    baseEnv: env,
    now,
  });
  const bootConfig = secretStore.getEffectiveConfig();
  const useSqlite = bootConfig.storageEngine !== 'json';
  let sqliteDb = null;
  let store;
  let quotaStore;
  let revocationStore;
  let walletStore;

  if (useSqlite) {
    sqliteDb = openSqliteDb({ persistDir: dataDir });
    migrateLegacyJsonIntoSqlite(sqliteDb, dataDir, { now });
    store = createSqliteOrderStore(sqliteDb, {
      offerCacheTtlMs: bootConfig.offerCacheTtlMs,
      now,
    });
    quotaStore = createSqliteQuotaStore(sqliteDb, {
      dailyLimit: bootConfig.freeDailyLimit,
      now,
    });
    revocationStore = createSqliteRevocationStore(sqliteDb, { now });
    walletStore = createSqliteWalletStore(sqliteDb, {
      signingSecretProvider: () => secretStore.getEffectiveConfig().authTokenSecret || '',
      now,
    });
  } else {
    store = createOrderStore({
      persistDir: dataDir,
      offerCacheTtlMs: bootConfig.offerCacheTtlMs,
      now,
    });
    quotaStore = createQuotaStore({
      persistDir: dataDir,
      dailyLimit: bootConfig.freeDailyLimit,
      now,
    });
    revocationStore = createRevocationStore({
      persistDir: dataDir,
      now,
    });
    sqliteDb = openSqliteDb({ persistDir: dataDir, filename: 'neon-wallet.db' });
    walletStore = createSqliteWalletStore(sqliteDb, {
      signingSecretProvider: () => secretStore.getEffectiveConfig().authTokenSecret || '',
      now,
    });
  }

  const requestHandler = createRequestHandler({
    secretStore,
    store,
    quotaStore,
    walletStore,
    revocationStore,
    fetchImpl,
    now,
  });
  return {
    dataDir,
    bootConfig,
    secretStore,
    sqliteDb,
    store,
    quotaStore,
    walletStore,
    revocationStore,
    requestHandler,
  };
}

let cachedDefaultRuntime = null;

function getDefaultRuntime() {
  if (!cachedDefaultRuntime) {
    cachedDefaultRuntime = buildDefaultRuntime();
  }
  return cachedDefaultRuntime;
}

// Vercel Node.js serverless function entrypoint (lazy initialization, no top-level listen).
export default async function vercelHandler(req, res) {
  try {
    const { requestHandler } = getDefaultRuntime();
    return await requestHandler(req, res);
  } catch {
    if (res && !res.headersSent) {
      sendJson(res, 500, { error: 'Internal server error.' });
    }
  }
}

// Start standalone HTTP server when executed directly (Docker / Render / Fly.io / Railway / local dev).
const currentFile = fileURLToPath(import.meta.url);
if (process.argv[1] && path.resolve(process.argv[1]) === currentFile) {
  const runtime = getDefaultRuntime();
  const { bootConfig, secretStore, sqliteDb, store, quotaStore, walletStore, revocationStore } = runtime;
  assertProductionConfig(bootConfig, {
    vaultEnabled: true,
    vaultState: secretStore.getVaultState(),
    throwOnError: true,
  });
  const server = createApp({ secretStore, store, quotaStore, walletStore, revocationStore });
  server.listen(bootConfig.port, bootConfig.host, () => {
    console.log(
      JSON.stringify({
        event: 'server_started',
        host: bootConfig.host,
        port: bootConfig.port,
        storageEngine: store.storageEngine || 'json',
        storageMode:
          store.storageEngine === 'sqlite' ? 'sqlite-wal-single-node' : 'json-single-node',
        multiInstanceSafe: false,
        defaultPaymentProvider: bootConfig.defaultPaymentProvider,
        vaultState: secretStore.getVaultState(),
        setupUrl: '/setup',
        duffelConfigured: Boolean(bootConfig.duffel.accessToken),
        paypalConfigured: Boolean(bootConfig.paypal.clientId && bootConfig.paypal.clientSecret),
        paypalWebhookConfigured: Boolean(bootConfig.paypal.webhookId),
        stripeConfigured: Boolean(bootConfig.stripe.secretKey),
        webhookConfigured: Boolean(bootConfig.stripe.webhookSecret),
      })
    );
  });
  for (const signal of ['SIGINT', 'SIGTERM']) {
    process.on(signal, () => {
      try {
        store.flush?.();
        quotaStore.flush?.();
        revocationStore.flush?.();
      } catch {
        // Best-effort flush during shutdown
      }
      const forceTimer = setTimeout(() => process.exit(1), 10_000);
      if (typeof forceTimer.unref === 'function') forceTimer.unref();
      server.close(() => {
        try {
          sqliteDb?.close?.();
        } catch {
          // Best-effort SQLite close during shutdown
        }
        clearTimeout(forceTimer);
        process.exit(0);
      });
    });
  }
}
