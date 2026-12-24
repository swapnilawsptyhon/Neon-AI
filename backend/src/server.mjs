import http from 'node:http';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { createAiCouncilService, validateAiCouncilRequest } from './aiCouncil.mjs';
import { loadConfig } from './config.mjs';
import {
  constantTimeEqualString,
  generateOrderId,
  verifyDuffelWebhookSignature,
  verifyStripeWebhookSignature,
} from './crypto.mjs';
import { createDuffelClient, getCarrierCheckInUrl, toPublicOffer } from './duffel.mjs';
import { createSecretStore } from './secretStore.mjs';
import { renderSetupPage } from './setupPage.mjs';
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
    currency: order.currency || 'USD',
    paymentMethodSummary: order.paymentMethodSummary || 'Stripe Hosted Checkout',
    ...(safeCheckIn ? { checkInUrl: safeCheckIn } : {}),
    statusMessage: order.statusMessage || '',
  };
}

function createRateLimiter({ limitPerMinute, now }) {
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
      buckets.set(key, { windowStart: current, count: 1 });
      return true;
    }
    entry.count += 1;
    return entry.count <= limitPerMinute;
  };
}

async function readBoundedBody(req, maxBytes = MAX_BODY_BYTES) {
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
        req.destroy();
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
    return JSON.parse(text);
  } catch {
    const err = new Error('Invalid JSON request body.');
    err.statusCode = 400;
    throw err;
  }
}

function applySecurityAndCorsHeaders(req, res, config) {
  res.setHeader('X-Content-Type-Options', 'nosniff');
  res.setHeader('Referrer-Policy', 'no-referrer');
  res.setHeader('Strict-Transport-Security', 'max-age=31536000; includeSubDomains');
  res.setHeader('Cache-Control', 'no-store');

  const origin = req.headers.origin;
  if (typeof origin === 'string' && config.allowedOrigins.includes(origin.replace(/\/+$/, ''))) {
    res.setHeader('Access-Control-Allow-Origin', origin.replace(/\/+$/, ''));
    res.setHeader('Vary', 'Origin');
    res.setHeader('Access-Control-Allow-Methods', 'GET,POST,OPTIONS');
    res.setHeader('Access-Control-Allow-Headers', 'Content-Type,Authorization,Idempotency-Key');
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

function renderCheckoutResultPage({ title, subtitle, orderId, isCancel, appReturnScheme }) {
  const safeOrderId = isValidOrderId(orderId) ? escapeHtml(orderId) : '';
  const accent = isCancel ? '#FFB347' : '#3DF5B0';
  const returnLink = appReturnScheme
    ? `<a class="btn" href="${escapeHtml(appReturnScheme)}">Return to Neon AI</a>`
    : '<p class="hint">Close this tab to return to Neon AI and verify your booking.</p>';

  return `<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8" />
<meta name="viewport" content="width=device-width,initial-scale=1" />
<title>${escapeHtml(title)}</title>
<style>
  body { margin:0; font-family: -apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, sans-serif;
    background:#090B12; color:#F2F5FA; display:flex; align-items:center; justify-content:center; min-height:100vh; padding:24px; }
  .card { max-width:440px; width:100%; background:#121726; border:1px solid ${accent}66; border-radius:20px; padding:28px; text-align:center; }
  .badge { display:inline-block; padding:4px 12px; border-radius:99px; font-size:12px; font-weight:700; letter-spacing:0.06em;
    color:${accent}; background:${accent}22; border:1px solid ${accent}66; margin-bottom:16px; }
  h1 { font-size:22px; margin:0 0 10px; }
  p { color:#B6C2D9; line-height:1.5; font-size:14px; margin:0 0 14px; }
  .order { font-family: ui-monospace, SFMono-Regular, Menlo, monospace; font-size:13px; color:#FFFFFF;
    background:#0B0E17; border:1px solid #26314A; border-radius:10px; padding:10px; margin:14px 0; }
  .btn { display:inline-block; margin-top:8px; background:${accent}; color:#090B12; font-weight:700;
    text-decoration:none; padding:12px 22px; border-radius:12px; }
  .hint { font-size:13px; color:#95A3BC; margin-top:12px; }
</style>
</head>
<body>
  <div class="card">
    <div class="badge">${isCancel ? 'CHECKOUT PAUSED' : 'PAYMENT SUBMITTED'}</div>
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

export function createApp({
  config,
  secretStore = null,
  store,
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

  const allowRate = createRateLimiter({ limitPerMinute: initialConfig.rateLimitPerMinute, now });
  const allowAuthRate = createRateLimiter({ limitPerMinute: 10, now });
  const inFlightIssuance = new Set();

  function buildServices(activeConfig) {
    return {
      duffel: createDuffelClient({
        config: activeConfig.duffel,
        fetchImpl,
        timeoutMs: activeConfig.upstreamTimeoutMs,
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
    };
  }

  function requireClientAuth(req, res, activeConfig) {
    if (!activeConfig.backendClientToken) return true;
    const token = extractBearerToken(req);
    if (!constantTimeEqualString(token, activeConfig.backendClientToken)) {
      sendJson(res, 401, { error: 'Unauthorized client token.' });
      return false;
    }
    return true;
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
    inFlightIssuance.add(order.orderId);
    try {
      const issued = await duffel.createOrder({
        offer: order.offer,
        traveler: order.traveler,
      });
      return activeStore.saveOrder({
        ...order,
        status: 'TICKETED',
        duffelOrderId: issued.duffelOrderId,
        pnrCode: issued.pnrCode,
        eTicketNumber: issued.eTicketNumber,
        checkInUrl: issued.checkInUrl || getCarrierCheckInUrl(order.offer?.carrierCode),
        statusMessage: 'Airline ticket confirmed and issued.',
        issuanceError: '',
      });
    } catch (err) {
      return activeStore.saveOrder({
        ...order,
        status: 'PAID_ISSUING',
        issuanceError: err?.message || 'Airline order creation failed after payment.',
        statusMessage:
          'Payment received. Airline ticketing is pending retry — contact support or retry issuance with your order ID.',
      });
    } finally {
      inFlightIssuance.delete(order.orderId);
    }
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
    const orderIdFromMeta = String(obj?.metadata?.order_id || obj?.client_reference_id || '').trim();
    const sessionId = String(obj?.id || '').trim();
    let order =
      (orderIdFromMeta && isValidOrderId(orderIdFromMeta) ? activeStore.getOrder(orderIdFromMeta) : null) ||
      (sessionId ? activeStore.getOrderByStripeSessionId(sessionId) : null);

    if (!order) {
      activeStore.markEventProcessed(eventId);
      return sendJson(res, 200, { received: true, ignored: true });
    }

    if (eventType === 'checkout.session.completed' || eventType === 'checkout.session.async_payment_succeeded') {
      if (obj.payment_status && obj.payment_status !== 'paid') {
        activeStore.saveOrder({
          ...order,
          status: 'PENDING_PAYMENT',
          statusMessage: 'Awaiting asynchronous payment settlement from provider.',
        });
        activeStore.markEventProcessed(eventId);
        return sendJson(res, 200, { received: true, orderId: order.orderId, status: 'PENDING_PAYMENT' });
      }

      const paidAmount = Number(obj.amount_total);
      const paidCurrency = String(obj.currency || '').trim().toUpperCase();
      if (
        !Number.isSafeInteger(paidAmount) ||
        paidAmount !== order.amountCents ||
        (paidCurrency && paidCurrency !== order.currency)
      ) {
        const flagged = activeStore.saveOrder({
          ...order,
          status: 'PAID_ISSUING',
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

      let paymentMethodSummary = summarizeStripePaymentMethod(obj);
      if (services.stripe.isConfigured && sessionId) {
        try {
          const expanded = await services.stripe.retrieveCheckoutSession(sessionId);
          paymentMethodSummary = summarizeStripePaymentMethod(expanded);
        } catch {
          // Keep summary derived from the signed webhook payload if expansion fails.
        }
      }

      order = activeStore.saveOrder({
        ...order,
        status: 'PAID_ISSUING',
        amountPaidCents: paidAmount,
        paymentMethodSummary,
        statusMessage: 'Payment verified. Issuing airline ticket…',
      });

      const updated = await issueAirlineOrder(order, services.duffel);
      activeStore.markEventProcessed(eventId);
      return sendJson(res, 200, {
        received: true,
        orderId: updated.orderId,
        status: updated.status,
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
    const activeConfig = getActiveConfig();
    const services = buildServices(activeConfig);
    applySecurityAndCorsHeaders(req, res, activeConfig);

    if (req.method === 'OPTIONS') {
      res.statusCode = 204;
      res.end();
      return;
    }

    const url = new URL(req.url || '/', 'http://localhost');
    const pathname = url.pathname;
    const clientIp =
      String(req.headers['x-forwarded-for'] || '').split(',')[0].trim() ||
      req.socket?.remoteAddress ||
      'unknown';

    try {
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
          return sendJson(res, 429, { error: 'Too many setup attempts. Please wait a minute.' });
        }
        if (!secretStore) {
          return sendJson(res, 503, { error: 'Local secret vault is not enabled on this server.' });
        }
        const body = parseJsonBody(await readBoundedBody(req));
        const session = secretStore.claimAdmin(body?.passphrase);
        return sendJson(res, 201, session);
      }

      if (req.method === 'POST' && pathname === '/api/setup/unlock') {
        if (!allowAuthRate(clientIp)) {
          return sendJson(res, 429, { error: 'Too many unlock attempts. Please wait a minute.' });
        }
        if (!secretStore) {
          return sendJson(res, 503, { error: 'Local secret vault is not enabled on this server.' });
        }
        const body = parseJsonBody(await readBoundedBody(req));
        const session = secretStore.unlockVault(body?.passphrase);
        return sendJson(res, 200, session);
      }

      if (req.method === 'POST' && pathname === '/api/setup/secrets') {
        if (!requireSetupSession(req, res, activeConfig)) return;
        const body = parseJsonBody(await readBoundedBody(req));
        const result = secretStore.updateSecrets(body?.updates);
        return sendJson(res, 200, { ok: true, ...result });
      }

      if (req.method === 'POST' && pathname === '/api/setup/lock') {
        if (!requireSetupSession(req, res, activeConfig)) return;
        secretStore.lockVault();
        return sendJson(res, 200, { ok: true, vaultState: secretStore.getVaultState() });
      }

      // Health & configuration status (booleans only, never leaks secrets)
      if (req.method === 'GET' && (pathname === '/health' || pathname === '/v1/status')) {
        return sendJson(res, 200, {
          ok: true,
          service: 'neon-ai-backend',
          vaultState: secretStore ? secretStore.getVaultState() : 'disabled',
          flights: {
            duffelConfigured: services.duffel.isConfigured,
            stripeConfigured: services.stripe.isConfigured,
            stripeWebhookConfigured: Boolean(activeConfig.stripe.webhookSecret),
            duffelWebhookConfigured: Boolean(activeConfig.duffel.webhookSecret),
            publicBaseUrlConfigured: Boolean(validatePublicHttpsUrl(activeConfig.publicBaseUrl)),
            persistentStoreEnabled: Boolean(activeStore.storeFilePath),
            clientAuthEnabled: Boolean(activeConfig.backendClientToken),
          },
          aiCouncil: services.aiCouncil.getStatus(),
        });
      }

      // Stripe Checkout redirect landing pages (XSS-safe HTML)
      if (req.method === 'GET' && pathname === '/v1/flights/checkout/return') {
        const orderId = url.searchParams.get('order_id') || '';
        return sendHtml(
          res,
          200,
          renderCheckoutResultPage({
            title: 'Payment Received',
            subtitle:
              'Your booking is being confirmed with the airline. Return to Neon AI and tap Verify PNR to save your live e-ticket receipt.',
            orderId,
            isCancel: false,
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
            title: 'Checkout Cancelled',
            subtitle: 'No charge was completed. You can return to Neon AI to pick another fare or retry payment.',
            orderId,
            isCancel: true,
            appReturnScheme: activeConfig.appReturnScheme,
          })
        );
      }

      // Provider webhooks (signature-authenticated)
      if (req.method === 'POST' && pathname === '/v1/webhooks/stripe') {
        return await handleStripeWebhook(req, res, activeConfig, services);
      }
      if (req.method === 'POST' && pathname === '/v1/webhooks/duffel') {
        return await handleDuffelWebhook(req, res, activeConfig);
      }

      // Rate limit API endpoints
      if (!allowRate(clientIp)) {
        return sendJson(res, 429, { error: 'Too many requests. Please slow down and try again.' });
      }

      // 1) Live flight offer search
      if (req.method === 'POST' && pathname === '/v1/flights/offers/search') {
        if (!requireClientAuth(req, res, activeConfig)) return;
        const body = parseJsonBody(await readBoundedBody(req));
        const { value, error } = validateSearchRequest(body, { todayIso: getUtcTodayIso(now()) });
        if (error) return sendJson(res, 400, { error });

        const offers = await services.duffel.searchOffers(value);
        for (const offer of offers) {
          activeStore.cacheOffer(offer);
        }
        return sendJson(res, 200, {
          offers: offers.map(toPublicOffer),
        });
      }

      // 2) Create hosted Stripe Checkout session (authoritative Duffel fare only)
      if (req.method === 'POST' && pathname === '/v1/flights/checkout') {
        if (!requireClientAuth(req, res, activeConfig)) return;
        const body = parseJsonBody(await readBoundedBody(req));
        const idempotencyHeader = req.headers['idempotency-key'];
        const { value, error } = validateCheckoutRequest(body, idempotencyHeader, {
          todayIso: getUtcTodayIso(now()),
        });
        if (error) return sendJson(res, 400, { error });

        if (value.idempotencyKey) {
          const existing = activeStore.getOrderByIdempotencyKey(value.idempotencyKey);
          if (existing && existing.checkoutUrl) {
            return sendJson(res, 200, {
              orderId: existing.orderId,
              offerId: existing.offerId,
              checkoutUrl: existing.checkoutUrl,
              amountCents: existing.amountCents,
              currency: existing.currency,
              expiresAtIso: existing.expiresAtIso || '',
              status: existing.status,
            });
          }
        }

        // Always fetch authoritative offer price from Duffel (or validated short-lived cache).
        let offer = activeStore.getCachedOffer(value.offerId);
        if (!offer) {
          offer = await services.duffel.getOffer(value.offerId);
          activeStore.cacheOffer(offer);
        }

        const orderId = generateOrderId();
        const session = await services.stripe.createCheckoutSession({
          orderId,
          offer,
          traveler: value.traveler,
          publicBaseUrl: activeConfig.publicBaseUrl,
          idempotencyKey: value.idempotencyKey || `checkout_${orderId}`,
        });

        const order = activeStore.saveOrder({
          orderId,
          offerId: offer.offerId,
          idempotencyKey: value.idempotencyKey || '',
          status: 'PENDING_PAYMENT',
          amountCents: offer.totalAmountCents,
          amountPaidCents: 0,
          currency: offer.currency,
          stripeSessionId: session.sessionId,
          checkoutUrl: session.checkoutUrl,
          expiresAtIso: session.expiresAtIso,
          offer,
          traveler: value.traveler,
          paymentMethodSummary: 'Stripe Hosted Checkout',
          pnrCode: '',
          eTicketNumber: '',
          checkInUrl: offer.checkInUrl || getCarrierCheckInUrl(offer.carrierCode),
          statusMessage: 'Complete payment in the secure Stripe Checkout window.',
          createdAtIso: new Date(now()).toISOString(),
        });

        return sendJson(res, 201, {
          orderId: order.orderId,
          offerId: order.offerId,
          checkoutUrl: order.checkoutUrl,
          amountCents: order.amountCents,
          currency: order.currency,
          expiresAtIso: order.expiresAtIso,
          status: order.status,
        });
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
        if (order.amountPaidCents !== order.amountCents) {
          return sendJson(res, 409, {
            error: 'Paid amount does not match quoted fare; cannot auto-issue ticket.',
          });
        }
        const updated = await issueAirlineOrder(order, services.duffel);
        return sendJson(res, 200, toPublicOrder(updated));
      }

      // 4) Poll order status & confirmed PNR (PII scrubbed)
      const orderMatch = pathname.match(/^\/v1\/flights\/orders\/([^/]+)$/);
      if (req.method === 'GET' && orderMatch) {
        if (!requireClientAuth(req, res, activeConfig)) return;
        const orderId = safeDecodeSegment(orderMatch[1]);
        if (!orderId || !isValidOrderId(orderId)) return sendJson(res, 400, { error: 'Invalid order identifier.' });
        const order = activeStore.getOrder(orderId);
        if (!order) return sendJson(res, 404, { error: 'Flight order not found.' });
        return sendJson(res, 200, toPublicOrder(order));
      }

      // 5) Optional 5-platform AI Council backend endpoint
      if (req.method === 'POST' && pathname === '/v1/ai/council') {
        if (!requireClientAuth(req, res, activeConfig)) return;
        const body = parseJsonBody(await readBoundedBody(req));
        const { value, error } = validateAiCouncilRequest(body);
        if (error) return sendJson(res, 400, { error });
        const result = await services.aiCouncil.runCouncil(value);
        return sendJson(res, 200, result);
      }

      return sendJson(res, 404, { error: 'Endpoint not found.' });
    } catch (err) {
      const status =
        Number.isInteger(err?.statusCode) && err.statusCode >= 400 && err.statusCode <= 599
          ? err.statusCode
          : 500;
      const safeMessage =
        status >= 500 && activeConfig.nodeEnv === 'production'
          ? 'Internal server error.'
          : err?.message || 'Unexpected server error.';
      return sendJson(res, status, { error: safeMessage });
    }
  }

  return http.createServer((req, res) => {
    handler(req, res).catch(() => {
      if (!res.headersSent) {
        sendJson(res, 500, { error: 'Internal server error.' });
      }
    });
  });
}

// Start standalone HTTP server when executed directly (works with ZERO environment variables).
const currentFile = fileURLToPath(import.meta.url);
if (process.argv[1] && path.resolve(process.argv[1]) === currentFile) {
  const backendRoot = path.resolve(path.dirname(currentFile), '..');
  const dataDir = String(process.env.ORDER_STORE_DIR || '').trim() || path.resolve(backendRoot, 'data');
  const secretFileDirs = [
    String(process.env.SECRETS_DIR || '').trim(),
    path.resolve(backendRoot, 'secrets'),
    '/run/secrets',
  ].filter(Boolean);
  const secretStore = createSecretStore({
    vaultDir: dataDir,
    secretFileDirs,
    baseEnv: process.env,
  });
  const bootConfig = secretStore.getEffectiveConfig();
  const store = createOrderStore({
    persistDir: dataDir,
    offerCacheTtlMs: bootConfig.offerCacheTtlMs,
  });
  const server = createApp({ secretStore, store });
  server.listen(bootConfig.port, bootConfig.host, () => {
    console.log(
      JSON.stringify({
        event: 'server_started',
        host: bootConfig.host,
        port: bootConfig.port,
        vaultState: secretStore.getVaultState(),
        setupUrl: `/setup`,
        duffelConfigured: Boolean(bootConfig.duffel.accessToken),
        stripeConfigured: Boolean(bootConfig.stripe.secretKey),
        webhookConfigured: Boolean(bootConfig.stripe.webhookSecret),
      })
    );
  });
  for (const signal of ['SIGINT', 'SIGTERM']) {
    process.on(signal, () => {
      server.close(() => process.exit(0));
    });
  }
}
