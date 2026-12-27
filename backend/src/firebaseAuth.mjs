import crypto from 'node:crypto';

const DEFAULT_CERTS_URL =
  'https://www.googleapis.com/robot/v1/metadata/x509/securetoken@system.gserviceaccount.com';
const MAX_TOKEN_LENGTH = 8192;
const CLOCK_SKEW_SECONDS = 300;
const MIN_CACHE_TTL_MS = 60 * 1000;
const DEFAULT_CACHE_TTL_MS = 60 * 60 * 1000;
const MAX_CACHE_TTL_MS = 24 * 60 * 60 * 1000;

function parseMaxAgeMs(cacheControlHeader) {
  const match = String(cacheControlHeader || '').match(/max-age\s*=\s*(\d+)/i);
  if (!match) return DEFAULT_CACHE_TTL_MS;
  const seconds = Number.parseInt(match[1], 10);
  if (!Number.isFinite(seconds) || seconds <= 0) return DEFAULT_CACHE_TTL_MS;
  return Math.max(MIN_CACHE_TTL_MS, Math.min(seconds * 1000, MAX_CACHE_TTL_MS));
}

function decodeJwtPart(segment) {
  if (typeof segment !== 'string' || !segment || !/^[A-Za-z0-9_-]+$/.test(segment)) {
    return null;
  }
  try {
    return JSON.parse(Buffer.from(segment, 'base64url').toString('utf8'));
  } catch {
    return null;
  }
}

/**
 * Zero-dependency Firebase Auth ID token verifier (RS256 against Google securetoken X.509 certs).
 * Verifies algorithm, key id, cryptographic signature, issuer, audience, subject, iat, auth_time, and exp.
 */
export function createFirebaseAuthVerifier({
  projectId = '',
  certsUrl = DEFAULT_CERTS_URL,
  fetchImpl = globalThis.fetch,
  certsProvider = null,
  timeoutMs = 10_000,
  now = () => Date.now(),
} = {}) {
  const cleanProjectId = String(projectId || '').trim();
  const isConfigured = Boolean(cleanProjectId && /^[a-z0-9-]{4,64}$/.test(cleanProjectId));
  let cachedCerts = null;
  let cacheExpiresAtMs = 0;

  async function loadCerts(forceRefresh = false) {
    const currentMs = now();
    if (!forceRefresh && cachedCerts && currentMs < cacheExpiresAtMs) {
      return cachedCerts;
    }

    if (typeof certsProvider === 'function') {
      const provided = await certsProvider({ forceRefresh });
      if (provided && typeof provided === 'object' && !Array.isArray(provided)) {
        cachedCerts = provided;
        cacheExpiresAtMs = currentMs + DEFAULT_CACHE_TTL_MS;
        return cachedCerts;
      }
      throw new Error('Firebase certificate provider returned invalid data.');
    }

    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), timeoutMs);
    try {
      const response = await fetchImpl(certsUrl, {
        method: 'GET',
        signal: controller.signal,
        headers: { Accept: 'application/json' },
      });
      if (!response.ok) {
        throw new Error(`Unable to fetch Firebase public certificates (HTTP ${response.status}).`);
      }
      const parsed = await response.json();
      if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) {
        throw new Error('Invalid Firebase certificate map.');
      }
      cachedCerts = parsed;
      cacheExpiresAtMs = currentMs + parseMaxAgeMs(response.headers?.get?.('cache-control'));
      return cachedCerts;
    } finally {
      clearTimeout(timer);
    }
  }

  async function verifyIdToken(token) {
    if (!isConfigured) {
      return { valid: false, reason: 'Firebase Auth project ID is not configured.' };
    }
    const cleanToken = String(token || '').trim();
    if (!cleanToken || cleanToken.length > MAX_TOKEN_LENGTH) {
      return { valid: false, reason: 'Invalid Firebase ID token.' };
    }
    const parts = cleanToken.split('.');
    if (parts.length !== 3 || !parts[0] || !parts[1] || !parts[2]) {
      return { valid: false, reason: 'Malformed Firebase ID token.' };
    }

    const header = decodeJwtPart(parts[0]);
    const payload = decodeJwtPart(parts[1]);
    if (!header || !payload) {
      return { valid: false, reason: 'Malformed Firebase ID token encoding.' };
    }
    if (header.alg !== 'RS256') {
      return { valid: false, reason: 'Unsupported Firebase token algorithm.' };
    }
    const kid = typeof header.kid === 'string' ? header.kid.trim() : '';
    if (!kid || kid.length > 128) {
      return { valid: false, reason: 'Missing Firebase token key identifier.' };
    }

    let certs;
    try {
      certs = await loadCerts(false);
    } catch {
      return { valid: false, unavailable: true, reason: 'Unable to load Firebase signing certificates.' };
    }

    let certPem = typeof certs[kid] === 'string' ? certs[kid] : '';
    if (!certPem) {
      try {
        certs = await loadCerts(true);
        certPem = typeof certs[kid] === 'string' ? certs[kid] : '';
      } catch {
        return { valid: false, unavailable: true, reason: 'Unable to refresh Firebase signing certificates.' };
      }
    }
    if (!certPem) {
      return { valid: false, reason: 'Unknown Firebase signing key.' };
    }

    const signingInput = `${parts[0]}.${parts[1]}`;
    let signatureValid = false;
    try {
      const signatureBuf = Buffer.from(parts[2], 'base64url');
      signatureValid = crypto
        .createVerify('RSA-SHA256')
        .update(signingInput, 'utf8')
        .end()
        .verify(certPem, signatureBuf);
    } catch {
      signatureValid = false;
    }
    if (!signatureValid) {
      return { valid: false, reason: 'Invalid Firebase ID token signature.' };
    }

    const expectedIssuer = `https://securetoken.google.com/${cleanProjectId}`;
    if (payload.iss !== expectedIssuer) {
      return { valid: false, reason: 'Invalid Firebase ID token issuer.' };
    }
    if (payload.aud !== cleanProjectId) {
      return { valid: false, reason: 'Invalid Firebase ID token audience.' };
    }

    const nowSec = Math.floor(now() / 1000);
    const exp = Number(payload.exp);
    const iat = Number(payload.iat);
    if (!Number.isFinite(exp) || exp <= nowSec) {
      return { valid: false, reason: 'Firebase ID token expired.' };
    }
    if (!Number.isFinite(iat) || iat > nowSec + CLOCK_SKEW_SECONDS) {
      return { valid: false, reason: 'Firebase ID token issued-at time is invalid.' };
    }
    if (payload.auth_time !== undefined) {
      const authTime = Number(payload.auth_time);
      if (!Number.isFinite(authTime) || authTime > nowSec + CLOCK_SKEW_SECONDS) {
        return { valid: false, reason: 'Firebase ID token auth_time is invalid.' };
      }
    }

    const uid = typeof payload.sub === 'string' ? payload.sub.trim() : '';
    if (!uid || uid.length > 128 || !/^[A-Za-z0-9_.:-]+$/.test(uid)) {
      return { valid: false, reason: 'Invalid Firebase ID token subject.' };
    }

    return {
      valid: true,
      uid,
      accountId: `fb_${uid}`.slice(0, 128),
      email: typeof payload.email === 'string' ? payload.email.trim().slice(0, 254) : '',
      emailVerified: Boolean(payload.email_verified),
      expiresAtIso: new Date(exp * 1000).toISOString(),
    };
  }

  return {
    isConfigured,
    projectId: cleanProjectId,
    verifyIdToken,
  };
}
