import crypto from 'node:crypto';

export function constantTimeEqualString(a, b) {
  if (typeof a !== 'string' || typeof b !== 'string' || !a || !b) return false;
  const bufA = Buffer.from(a, 'utf8');
  const bufB = Buffer.from(b, 'utf8');
  if (bufA.length !== bufB.length) return false;
  return crypto.timingSafeEqual(bufA, bufB);
}

export function generateOrderId() {
  return `ord_${crypto.randomBytes(9).toString('base64url').replace(/[^A-Za-z0-9_-]/g, '')}`;
}

/**
 * Verifies Stripe's `Stripe-Signature` header (`t=<unix>,v1=<hex_hmac_sha256>`)
 * against the exact raw request body with a 5-minute replay tolerance.
 */
export function verifyStripeWebhookSignature({
  rawBody,
  signatureHeader,
  webhookSecret,
  nowMs = Date.now(),
  toleranceSeconds = 300,
}) {
  if (!webhookSecret) {
    return { valid: false, reason: 'Stripe webhook secret is not configured.' };
  }
  if (typeof signatureHeader !== 'string' || !signatureHeader.trim()) {
    return { valid: false, reason: 'Missing Stripe-Signature header.' };
  }
  const bodyBuf = Buffer.isBuffer(rawBody) ? rawBody : Buffer.from(String(rawBody || ''), 'utf8');

  let timestamp = '';
  const signatures = [];
  for (const part of signatureHeader.split(',')) {
    const eqIndex = part.indexOf('=');
    if (eqIndex <= 0) continue;
    const key = part.slice(0, eqIndex).trim();
    const value = part.slice(eqIndex + 1).trim();
    if (key === 't') timestamp = value;
    if (key === 'v1' && /^[0-9a-f]{64}$/i.test(value)) {
      signatures.push(value.toLowerCase());
    }
  }

  if (!/^\d{10,12}$/.test(timestamp) || signatures.length === 0) {
    return { valid: false, reason: 'Malformed Stripe-Signature header.' };
  }

  const timestampSec = Number.parseInt(timestamp, 10);
  const nowSec = Math.floor(nowMs / 1000);
  if (Math.abs(nowSec - timestampSec) > toleranceSeconds) {
    return { valid: false, reason: 'Stripe webhook timestamp is outside tolerance window.' };
  }

  const signedPayload = Buffer.concat([
    Buffer.from(`${timestamp}.`, 'utf8'),
    bodyBuf,
  ]);
  const expectedHex = crypto
    .createHmac('sha256', webhookSecret)
    .update(signedPayload)
    .digest('hex');
  const expectedBuf = Buffer.from(expectedHex, 'hex');

  const matched = signatures.some((sig) => {
    const sigBuf = Buffer.from(sig, 'hex');
    return sigBuf.length === expectedBuf.length && crypto.timingSafeEqual(sigBuf, expectedBuf);
  });

  if (!matched) {
    return { valid: false, reason: 'Invalid Stripe webhook signature.' };
  }
  return { valid: true };
}

/**
 * Verifies Duffel's `X-Duffel-Signature` header (`t=<unix>,v1=<hex_hmac_sha256>`).
 */
export function verifyDuffelWebhookSignature({
  rawBody,
  signatureHeader,
  webhookSecret,
  nowMs = Date.now(),
  toleranceSeconds = 300,
}) {
  if (!webhookSecret) {
    return { valid: false, reason: 'Duffel webhook secret is not configured.' };
  }
  if (typeof signatureHeader !== 'string' || !signatureHeader.trim()) {
    return { valid: false, reason: 'Missing X-Duffel-Signature header.' };
  }
  const bodyBuf = Buffer.isBuffer(rawBody) ? rawBody : Buffer.from(String(rawBody || ''), 'utf8');

  let timestamp = '';
  let signature = '';
  for (const part of signatureHeader.split(',')) {
    const eqIndex = part.indexOf('=');
    if (eqIndex <= 0) continue;
    const key = part.slice(0, eqIndex).trim();
    const value = part.slice(eqIndex + 1).trim();
    if (key === 't') timestamp = value;
    if (key === 'v1' && /^[0-9a-f]{64}$/i.test(value)) signature = value.toLowerCase();
  }

  if (!/^\d{10,12}$/.test(timestamp) || !signature) {
    return { valid: false, reason: 'Malformed X-Duffel-Signature header.' };
  }

  const nowSec = Math.floor(nowMs / 1000);
  if (Math.abs(nowSec - Number.parseInt(timestamp, 10)) > toleranceSeconds) {
    return { valid: false, reason: 'Duffel webhook timestamp is outside tolerance window.' };
  }

  const expectedHex = crypto
    .createHmac('sha256', webhookSecret)
    .update(Buffer.concat([Buffer.from(`${timestamp}.`, 'utf8'), bodyBuf]))
    .digest('hex');

  const expectedBuf = Buffer.from(expectedHex, 'hex');
  const sigBuf = Buffer.from(signature, 'hex');
  if (sigBuf.length !== expectedBuf.length || !crypto.timingSafeEqual(sigBuf, expectedBuf)) {
    return { valid: false, reason: 'Invalid Duffel webhook signature.' };
  }
  return { valid: true };
}
