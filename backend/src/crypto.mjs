import crypto from 'node:crypto';

export function constantTimeEqualString(a, b) {
  if (typeof a !== 'string' || typeof b !== 'string' || !a || !b) return false;
  const bufA = Buffer.from(a, 'utf8');
  const bufB = Buffer.from(b, 'utf8');
  if (bufA.length !== bufB.length) return false;
  return crypto.timingSafeEqual(bufA, bufB);
}

const SECRET_VALUE_REGEX =
  /(?:sk_live_|sk_test_|rk_live_|rk_test_|duffel_live_|duffel_test_|whsec_|xai-|AIza|sk-|ghp_|gsk_)[A-Za-z0-9_-]{8,}|Bearer\s+[A-Za-z0-9._-]{16,}/g;

export function redactSecrets(value) {
  return String(value ?? '').replace(SECRET_VALUE_REGEX, '[REDACTED]');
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

const USER_SESSION_PREFIX = 'nt1';
const ACCOUNT_ID_REGEX = /^[A-Za-z0-9_.:-]{4,128}$/;

export function isValidUserAccountId(raw) {
  return ACCOUNT_ID_REGEX.test(String(raw || '').trim());
}

/**
 * Issues a signed stateless per-user Bearer token (`nt1.<payloadB64>.<sigB64>`)
 * using HMAC-SHA256 over base64url JSON claims `{ sub, jti, iat, exp }`.
 */
export function signUserSessionToken({
  accountId,
  secret,
  nowMs = Date.now(),
  ttlSeconds = 3600,
  isProduction = false,
}) {
  const cleanSub = String(accountId || '').trim();
  const cleanSecret = String(secret || '').trim();
  const minSecretLen = isProduction ? 32 : 16;
  const maxTtlSeconds = isProduction ? 86_400 : 30 * 86_400;
  if (!isValidUserAccountId(cleanSub)) {
    throw new Error('accountId must be 4-128 safe characters.');
  }
  if (!cleanSecret || cleanSecret.length < minSecretLen) {
    throw new Error(`AUTH_TOKEN_SECRET must be at least ${minSecretLen} characters.`);
  }
  const safeTtl = Math.max(60, Math.min(Number(ttlSeconds) || 3600, maxTtlSeconds));
  const iat = Math.floor(nowMs / 1000);
  const exp = iat + safeTtl;
  const jti = crypto.randomBytes(12).toString('base64url');
  const payloadB64 = Buffer.from(JSON.stringify({ sub: cleanSub, jti, iat, exp }), 'utf8').toString('base64url');
  const signingInput = `${USER_SESSION_PREFIX}.${payloadB64}`;
  const sigB64 = crypto
    .createHmac('sha256', `neon_auth_v1:${cleanSecret}`)
    .update(signingInput, 'utf8')
    .digest('base64url');
  return {
    token: `${signingInput}.${sigB64}`,
    accountId: cleanSub,
    jti,
    expiresAtIso: new Date(exp * 1000).toISOString(),
    expiresInSeconds: safeTtl,
  };
}

export function verifyUserSessionToken({
  token,
  secret,
  previousSecret = '',
  revokedJtis = null,
  nowMs = Date.now(),
}) {
  const cleanToken = String(token || '').trim();
  const secrets = [String(secret || '').trim(), String(previousSecret || '').trim()].filter(Boolean);
  if (secrets.length === 0) {
    return { valid: false, reason: 'Per-user session authentication is not configured.' };
  }
  const parts = cleanToken.split('.');
  if (parts.length !== 3 || parts[0] !== USER_SESSION_PREFIX || !parts[1] || !parts[2]) {
    return { valid: false, reason: 'Malformed user session token.' };
  }
  const signingInput = `${parts[0]}.${parts[1]}`;
  const sigMatched = secrets.some((candidate) => {
    const expectedSig = crypto
      .createHmac('sha256', `neon_auth_v1:${candidate}`)
      .update(signingInput, 'utf8')
      .digest('base64url');
    return constantTimeEqualString(parts[2], expectedSig);
  });
  if (!sigMatched) {
    return { valid: false, reason: 'Invalid user session signature.' };
  }
  let claims;
  try {
    claims = JSON.parse(Buffer.from(parts[1], 'base64url').toString('utf8'));
  } catch {
    return { valid: false, reason: 'Malformed user session claims.' };
  }
  const sub = String(claims?.sub || '').trim();
  const jti = typeof claims?.jti === 'string' ? claims.jti.trim() : '';
  const exp = Number(claims?.exp);
  if (!isValidUserAccountId(sub) || !Number.isFinite(exp)) {
    return { valid: false, reason: 'Invalid user session claims.' };
  }
  const nowSec = Math.floor(nowMs / 1000);
  if (exp <= nowSec) {
    return { valid: false, reason: 'User session token expired.' };
  }
  if (jti && revokedJtis && typeof revokedJtis.has === 'function' && revokedJtis.has(jti)) {
    return { valid: false, reason: 'User session token has been revoked.' };
  }
  return {
    valid: true,
    accountId: sub,
    jti,
    exp: Math.trunc(exp),
    expiresAtIso: new Date(exp * 1000).toISOString(),
  };
}
