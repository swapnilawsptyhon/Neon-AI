import { redactSecrets } from './crypto.mjs';
import { validatePublicHttpsUrl } from './validation.mjs';

const PAYPAL_SANDBOX_BASE = 'https://api-m.sandbox.paypal.com';
const PAYPAL_LIVE_BASE = 'https://api-m.paypal.com';
const SAFE_PAYPAL_ID = /^[A-Za-z0-9_-]{3,80}$/;

function fetchWithTimeout(fetchImpl, url, init, timeoutMs) {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), timeoutMs);
  if (typeof timer.unref === 'function') timer.unref();
  return fetchImpl(url, { ...init, signal: controller.signal })
    .catch((err) => {
      if (err?.name === 'AbortError') {
        const timeoutErr = new Error('PayPal request timed out.');
        timeoutErr.statusCode = 504;
        throw timeoutErr;
      }
      throw err;
    })
    .finally(() => clearTimeout(timer));
}

function findPayPalApproveUrl(links = []) {
  for (const link of Array.isArray(links) ? links : []) {
    if ((link?.rel === 'approve' || link?.rel === 'payer-action') && typeof link?.href === 'string') {
      const safe = validatePublicHttpsUrl(link.href);
      if (safe) return safe;
    }
  }
  return '';
}

function parseExactMinorUnits(amountStr) {
  const cleaned = String(amountStr || '').trim();
  if (!/^\d+(\.\d{1,2})?$/.test(cleaned)) return null;
  const [whole, frac = ''] = cleaned.split('.');
  return Number.parseInt(whole, 10) * 100 + Number.parseInt(frac.padEnd(2, '0'), 10);
}

/**
 * Zero-dependency PayPal REST API client (Orders v2 for live flight payments & Subscriptions v1 for PRO/ULTRA).
 * Customers sign in directly on PayPal's hosted checkout (or pay via debit/credit card or Venmo);
 * no raw card/CVC data ever touches Neon servers or the Android app.
 */
export function createPayPalClient({
  paypalConfig,
  fetchImpl = globalThis.fetch,
  timeoutMs = 15_000,
  now = () => Date.now(),
}) {
  const clientId = String(paypalConfig?.clientId || '').trim();
  const clientSecret = String(paypalConfig?.clientSecret || '').trim();
  const webhookId = String(paypalConfig?.webhookId || '').trim();
  const env = String(paypalConfig?.env || 'sandbox').trim().toLowerCase() === 'live' ? 'live' : 'sandbox';
  const baseUrl = String(paypalConfig?.baseUrl || '').trim().replace(/\/+$/, '') ||
    (env === 'live' ? PAYPAL_LIVE_BASE : PAYPAL_SANDBOX_BASE);

  const isConfigured = Boolean(clientId && clientSecret);
  let cachedToken = '';
  let cachedTokenExpiryMs = 0;

  async function getAccessToken() {
    if (!isConfigured) {
      const err = new Error('PayPal is not configured on this server.');
      err.statusCode = 503;
      throw err;
    }
    if (cachedToken && now() < cachedTokenExpiryMs) {
      return cachedToken;
    }
    const basicAuth = Buffer.from(`${clientId}:${clientSecret}`, 'utf8').toString('base64');
    const res = await fetchWithTimeout(
      fetchImpl,
      `${baseUrl}/v1/oauth2/token`,
      {
        method: 'POST',
        headers: {
          Authorization: `Basic ${basicAuth}`,
          'Content-Type': 'application/x-www-form-urlencoded',
          Accept: 'application/json',
        },
        body: 'grant_type=client_credentials',
      },
      timeoutMs
    );
    const data = await res.json().catch(() => ({}));
    if (!res.ok || !data?.access_token) {
      const err = new Error(
        `PayPal auth failed (HTTP ${res.status}): ${redactSecrets(data?.error_description || data?.error || 'no token')}`
      );
      err.statusCode = 502;
      throw err;
    }
    const expiresInSec = Math.max(60, Number(data.expires_in) || 300);
    cachedToken = String(data.access_token);
    cachedTokenExpiryMs = now() + (expiresInSec - 30) * 1000;
    return cachedToken;
  }

  async function paypalRequest(method, apiPath, { body = null, idempotencyKey = '' } = {}) {
    const token = await getAccessToken();
    const headers = {
      Authorization: `Bearer ${token}`,
      Accept: 'application/json',
    };
    if (body !== null) {
      headers['Content-Type'] = 'application/json';
    }
    if (idempotencyKey) {
      headers['PayPal-Request-Id'] = String(idempotencyKey).slice(0, 108);
    }
    const res = await fetchWithTimeout(
      fetchImpl,
      `${baseUrl}${apiPath}`,
      {
        method,
        headers,
        ...(body !== null ? { body: JSON.stringify(body) } : {}),
      },
      timeoutMs
    );
    const data = await res.json().catch(() => ({}));
    if (!res.ok) {
      const detail =
        data?.details?.[0]?.description ||
        data?.message ||
        data?.error_description ||
        `HTTP ${res.status}`;
      const err = new Error(`PayPal request failed (HTTP ${res.status}): ${redactSecrets(detail)}`);
      err.statusCode = res.status >= 400 && res.status < 500 ? res.status : 502;
      err.paypalDebugId = data?.debug_id || '';
      throw err;
    }
    return data;
  }

  async function createOrder({ orderId, offer, publicBaseUrl, idempotencyKey = '' }) {
    const cleanBase = String(publicBaseUrl || '').replace(/\/+$/, '');
    const valueStr = (Number(offer.totalAmountCents) / 100).toFixed(2);
    const currency = String(offer.currency || 'USD').toUpperCase();
    const returnUrl = `${cleanBase}/v1/flights/checkout/return?provider=paypal&order_id=${encodeURIComponent(orderId)}`;
    const cancelUrl = `${cleanBase}/v1/flights/checkout/cancel?provider=paypal&order_id=${encodeURIComponent(orderId)}`;
    const payload = {
      intent: 'CAPTURE',
      purchase_units: [
        {
          reference_id: orderId,
          custom_id: orderId,
          description: `Flight ${offer.originCode}-${offer.destCode} (${offer.carrierCode} ${offer.flightNumber || ''})`.trim().slice(0, 120),
          amount: {
            currency_code: currency,
            value: valueStr,
          },
        },
      ],
      payment_source: {
        paypal: {
          experience_context: {
            brand_name: 'Neon AI',
            user_action: 'PAY_NOW',
            shipping_preference: 'NO_SHIPPING',
            return_url: returnUrl,
            cancel_url: cancelUrl,
          },
        },
      },
    };
    const data = await paypalRequest('POST', '/v2/checkout/orders', {
      body: payload,
      idempotencyKey: idempotencyKey || `pp_ord_${orderId}`,
    });
    const checkoutUrl = findPayPalApproveUrl(data?.links);
    if (!data?.id || !checkoutUrl) {
      const err = new Error('PayPal did not return a valid approval URL.');
      err.statusCode = 502;
      throw err;
    }
    return {
      provider: 'paypal',
      sessionId: String(data.id),
      checkoutUrl,
      expiresAtIso: new Date(now() + 3 * 60 * 60 * 1000).toISOString(),
    };
  }

  async function captureOrder(paypalOrderId) {
    const cleanId = String(paypalOrderId || '').trim();
    if (!SAFE_PAYPAL_ID.test(cleanId)) {
      const err = new Error('Invalid PayPal order ID.');
      err.statusCode = 400;
      throw err;
    }
    const data = await paypalRequest('POST', `/v2/checkout/orders/${encodeURIComponent(cleanId)}/capture`, {
      body: {},
      idempotencyKey: `pp_cap_${cleanId}`,
    });
    const unit = data?.purchase_units?.[0] || {};
    const capture = unit?.payments?.captures?.[0] || {};
    const amountObj = capture?.amount || unit?.amount || {};
    const amountPaidCents = parseExactMinorUnits(amountObj.value);
    const currency = String(amountObj.currency_code || '').toUpperCase();
    return {
      orderId: String(data?.id || cleanId),
      status: String(data?.status || '').toUpperCase(),
      captureId: String(capture?.id || ''),
      captureStatus: String(capture?.status || '').toUpperCase(),
      customId: String(unit?.custom_id || unit?.reference_id || ''),
      amountPaidCents: amountPaidCents ?? 0,
      currency,
      payerEmail: String(data?.payer?.email_address || ''),
    };
  }

  async function getOrder(paypalOrderId) {
    const cleanId = String(paypalOrderId || '').trim();
    if (!SAFE_PAYPAL_ID.test(cleanId)) {
      const err = new Error('Invalid PayPal order ID.');
      err.statusCode = 400;
      throw err;
    }
    const data = await paypalRequest('GET', `/v2/checkout/orders/${encodeURIComponent(cleanId)}`);
    const unit = data?.purchase_units?.[0] || {};
    const capture = unit?.payments?.captures?.[0] || {};
    const amountObj = capture?.amount || unit?.amount || {};
    return {
      orderId: String(data?.id || cleanId),
      status: String(data?.status || '').toUpperCase(),
      captureId: String(capture?.id || ''),
      captureStatus: String(capture?.status || '').toUpperCase(),
      customId: String(unit?.custom_id || unit?.reference_id || ''),
      amountPaidCents: parseExactMinorUnits(amountObj.value) ?? 0,
      currency: String(amountObj.currency_code || '').toUpperCase(),
      payerEmail: String(data?.payer?.email_address || ''),
    };
  }

  async function createSubscription({ ownerSubject, tier, planId, publicBaseUrl, customerEmail = '', idempotencyKey = '' }) {
    const cleanBase = String(publicBaseUrl || '').replace(/\/+$/, '');
    const payload = {
      plan_id: planId,
      custom_id: String(ownerSubject || '').slice(0, 127),
      ...(customerEmail
        ? { subscriber: { email_address: String(customerEmail).trim().slice(0, 120) } }
        : {}),
      application_context: {
        brand_name: 'Neon AI',
        shipping_preference: 'NO_SHIPPING',
        user_action: 'SUBSCRIBE_NOW',
        return_url: `${cleanBase}/v1/billing/subscription/return?provider=paypal&status=success`,
        cancel_url: `${cleanBase}/v1/billing/subscription/return?provider=paypal&status=cancel`,
      },
    };
    const data = await paypalRequest('POST', '/v1/billing/subscriptions', {
      body: payload,
      idempotencyKey: idempotencyKey || `pp_sub_${tier}_${Date.now()}`,
    });
    const checkoutUrl = findPayPalApproveUrl(data?.links);
    if (!data?.id || !checkoutUrl) {
      const err = new Error('PayPal did not return a valid subscription approval URL.');
      err.statusCode = 502;
      throw err;
    }
    return {
      provider: 'paypal',
      sessionId: String(data.id),
      checkoutUrl,
      tier,
      expiresAtIso: new Date(now() + 3 * 60 * 60 * 1000).toISOString(),
    };
  }

  async function getSubscription(subscriptionId) {
    const cleanId = String(subscriptionId || '').trim();
    if (!SAFE_PAYPAL_ID.test(cleanId)) {
      const err = new Error('Invalid PayPal subscription ID.');
      err.statusCode = 400;
      throw err;
    }
    return paypalRequest('GET', `/v1/billing/subscriptions/${encodeURIComponent(cleanId)}`);
  }

  async function verifyWebhookSignature({ headers = {}, webhookEvent }) {
    if (!isConfigured || !webhookId) {
      return { valid: false, reason: 'PayPal webhook verification is not configured (missing PAYPAL_WEBHOOK_ID).' };
    }
    const authAlgo = String(headers['paypal-auth-algo'] || '').trim();
    const certUrl = String(headers['paypal-cert-url'] || '').trim();
    const transmissionId = String(headers['paypal-transmission-id'] || '').trim();
    const transmissionSig = String(headers['paypal-transmission-sig'] || '').trim();
    const transmissionTime = String(headers['paypal-transmission-time'] || '').trim();
    if (!authAlgo || !certUrl || !transmissionId || !transmissionSig || !transmissionTime) {
      return { valid: false, reason: 'Missing required PayPal webhook signature headers.' };
    }
    const safeCert = validatePublicHttpsUrl(certUrl);
    if (!safeCert || !/\.paypal\.com$/i.test(new URL(safeCert).hostname)) {
      return { valid: false, reason: 'Untrusted PayPal cert URL.' };
    }
    const data = await paypalRequest('POST', '/v1/notifications/verify-webhook-signature', {
      body: {
        auth_algo: authAlgo,
        cert_url: safeCert,
        transmission_id: transmissionId,
        transmission_sig: transmissionSig,
        transmission_time: transmissionTime,
        webhook_id: webhookId,
        webhook_event: webhookEvent,
      },
    });
    return {
      valid: String(data?.verification_status || '').toUpperCase() === 'SUCCESS',
      reason: String(data?.verification_status || 'FAILURE'),
    };
  }

  return {
    isConfigured,
    webhookConfigured: Boolean(isConfigured && webhookId),
    env,
    baseUrl,
    createOrder,
    captureOrder,
    getOrder,
    createSubscription,
    getSubscription,
    verifyWebhookSignature,
  };
}
