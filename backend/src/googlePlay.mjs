import crypto from 'node:crypto';

const ANDROID_PUBLISHER_SCOPE = 'https://www.googleapis.com/auth/androidpublisher';
const DEFAULT_TOKEN_URI = 'https://oauth2.googleapis.com/token';
const DEFAULT_API_BASE_URL = 'https://androidpublisher.googleapis.com';

const ACTIVE_SUBSCRIPTION_STATES = new Set([
  'SUBSCRIPTION_STATE_ACTIVE',
  'SUBSCRIPTION_STATE_IN_GRACE_PERIOD',
]);

export const GOOGLE_PLAY_CREDIT_PACKS = Object.freeze({
  neon_credits_10: 1000,
  neon_credits_25: 2500,
  neon_credits_50: 5000,
});

/**
 * Computes a deterministic, non-reversible identifier for storing purchase token
 * ownership and RTDN lookups without storing or logging raw Google Play tokens.
 */
export function hashPurchaseToken(purchaseToken) {
  const clean = String(purchaseToken || '').trim();
  const digest = crypto.createHash('sha256').update(clean).digest('hex');
  return `gp_${digest.slice(0, 32)}`;
}

/**
 * Computes the obfuscated account ID bound to a Google Play purchase at launch time.
 * Matches `GooglePlayBillingManager.obfuscatedAccountIdFor(accountId)` on Android.
 */
export function computeObfuscatedAccountId(accountId) {
  const clean = String(accountId || '').trim();
  return crypto.createHash('sha256').update(clean).digest('hex');
}

function base64UrlEncode(input) {
  return Buffer.from(input).toString('base64url');
}

function parseServiceAccountCredentials(rawJson) {
  const trimmed = String(rawJson || '').trim();
  if (!trimmed) return null;
  try {
    const parsed = JSON.parse(trimmed);
    const clientEmail = String(parsed?.client_email || '').trim();
    const privateKey = String(parsed?.private_key || '').trim();
    const tokenUri = String(parsed?.token_uri || DEFAULT_TOKEN_URI).trim();
    if (!clientEmail || !privateKey) return null;
    const parsedTokenUri = new URL(tokenUri);
    if (parsedTokenUri.protocol !== 'https:') return null;
    return { clientEmail, privateKey, tokenUri: parsedTokenUri.toString() };
  } catch {
    return null;
  }
}

export function resolveGooglePlayProductTier(productId, googlePlayConfig = {}) {
  const clean = String(productId || '').trim();
  if (!clean) return null;
  if (googlePlayConfig.productUltra && clean === googlePlayConfig.productUltra) return 'ULTRA';
  if (googlePlayConfig.productPro && clean === googlePlayConfig.productPro) return 'PRO';
  return null;
}

/**
 * Zero-dependency server-side verifier for Google Play Billing subscriptions using the
 * Google Play Developer API (`purchases.subscriptionsv2.get`).
 *
 * Uses Node's built-in `node:crypto` to mint RS256 OAuth2 service-account assertions
 * and caches bearer tokens in memory until shortly before expiry.
 */
export function createGooglePlayClient({
  googlePlayConfig = {},
  fetchImpl = globalThis.fetch,
  timeoutMs = 15_000,
  now = () => Date.now(),
} = {}) {
  const packageName = String(googlePlayConfig.packageName || '').trim();
  const productPro = String(googlePlayConfig.productPro || '').trim();
  const productUltra = String(googlePlayConfig.productUltra || '').trim();
  const rtdnSecret = String(googlePlayConfig.rtdnSecret || '').trim();
  const apiBaseUrl = String(googlePlayConfig.apiBaseUrl || DEFAULT_API_BASE_URL)
    .trim()
    .replace(/\/+$/, '');
  const serviceAccount = parseServiceAccountCredentials(googlePlayConfig.serviceAccountJson);

  const isConfigured = Boolean(packageName && serviceAccount && (productPro || productUltra));

  let cachedAccessToken = '';
  let cachedTokenExpiresAtMs = 0;

  async function fetchWithTimeout(url, options = {}) {
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), timeoutMs);
    try {
      return await fetchImpl(url, { ...options, signal: controller.signal });
    } finally {
      clearTimeout(timer);
    }
  }

  async function getAccessToken() {
    if (!serviceAccount) {
      const err = new Error('Google Play service account credentials are not configured.');
      err.code = 'GOOGLE_PLAY_NOT_CONFIGURED';
      err.status = 503;
      throw err;
    }
    const nowMs = now();
    if (cachedAccessToken && nowMs < cachedTokenExpiresAtMs - 60_000) {
      return cachedAccessToken;
    }

    const nowSec = Math.floor(nowMs / 1000);
    const header = base64UrlEncode(JSON.stringify({ alg: 'RS256', typ: 'JWT' }));
    const payload = base64UrlEncode(
      JSON.stringify({
        iss: serviceAccount.clientEmail,
        scope: ANDROID_PUBLISHER_SCOPE,
        aud: serviceAccount.tokenUri,
        iat: nowSec,
        exp: nowSec + 3600,
      })
    );
    const signingInput = `${header}.${payload}`;
    const signature = crypto
      .createSign('RSA-SHA256')
      .update(signingInput)
      .end()
      .sign(serviceAccount.privateKey)
      .toString('base64url');
    const assertion = `${signingInput}.${signature}`;

    const formBody = new URLSearchParams({
      grant_type: 'urn:ietf:params:oauth:grant-type:jwt-bearer',
      assertion,
    }).toString();

    const response = await fetchWithTimeout(serviceAccount.tokenUri, {
      method: 'POST',
      headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
      body: formBody,
    });
    const text = await response.text();
    let data = {};
    try {
      data = JSON.parse(text);
    } catch {
      data = {};
    }
    if (!response.ok || !data.access_token) {
      const err = new Error(`Google Play OAuth2 token exchange failed (HTTP ${response.status}).`);
      err.code = 'GOOGLE_PLAY_AUTH_FAILED';
      err.status = 502;
      throw err;
    }
    const expiresInSec = Math.max(60, Number(data.expires_in) || 3600);
    cachedAccessToken = String(data.access_token);
    cachedTokenExpiresAtMs = nowMs + expiresInSec * 1000;
    return cachedAccessToken;
  }

  async function verifySubscriptionPurchase({ purchaseToken, packageNameOverride = '' }) {
    if (!isConfigured) {
      const err = new Error('Google Play Billing verification is not configured on the server.');
      err.code = 'GOOGLE_PLAY_NOT_CONFIGURED';
      err.status = 503;
      throw err;
    }
    const cleanToken = String(purchaseToken || '').trim();
    if (!cleanToken || cleanToken.length < 10 || cleanToken.length > 4096) {
      const err = new Error('Invalid Google Play purchase token.');
      err.code = 'INVALID_PURCHASE_TOKEN';
      err.status = 400;
      throw err;
    }
    const targetPackage = String(packageNameOverride || packageName).trim();
    if (targetPackage !== packageName) {
      const err = new Error('Package name does not match configured Android application ID.');
      err.code = 'PACKAGE_MISMATCH';
      err.status = 400;
      throw err;
    }

    const accessToken = await getAccessToken();
    const url =
      `${apiBaseUrl}/androidpublisher/v3/applications/` +
      `${encodeURIComponent(packageName)}/purchases/subscriptionsv2/tokens/` +
      `${encodeURIComponent(cleanToken)}`;

    const response = await fetchWithTimeout(url, {
      method: 'GET',
      headers: {
        Authorization: `Bearer ${accessToken}`,
        Accept: 'application/json',
      },
    });
    const text = await response.text();
    let data = null;
    try {
      data = JSON.parse(text);
    } catch {
      data = null;
    }
    if (response.status === 404 || response.status === 410) {
      return {
        found: false,
        active: false,
        subscriptionState: 'SUBSCRIPTION_STATE_EXPIRED',
        productId: '',
        tier: null,
        expiryTimeIso: '',
        obfuscatedExternalAccountId: '',
        acknowledgementState: '',
      };
    }
    if (!response.ok || !data || typeof data !== 'object') {
      const err = new Error(`Google Play subscription lookup failed (HTTP ${response.status}).`);
      err.code = 'GOOGLE_PLAY_LOOKUP_FAILED';
      err.status = response.status === 400 ? 400 : 502;
      throw err;
    }

    const subscriptionState = String(data.subscriptionState || '').trim().toUpperCase();
    const lineItems = Array.isArray(data.lineItems) ? data.lineItems : [];
    const primaryItem =
      lineItems.find((item) => resolveGooglePlayProductTier(item?.productId, googlePlayConfig)) ||
      lineItems[0] ||
      {};
    const productId = String(primaryItem?.productId || '').trim();
    const tier = resolveGooglePlayProductTier(productId, googlePlayConfig);
    const expiryTimeIso = String(primaryItem?.expiryTime || '').trim();
    const expiryMs = expiryTimeIso ? Date.parse(expiryTimeIso) : NaN;
    const notExpired = !Number.isFinite(expiryMs) || expiryMs > now();
    const active = Boolean(
      tier && ACTIVE_SUBSCRIPTION_STATES.has(subscriptionState) && notExpired
    );

    const extIds = data.externalAccountIdentifiers || {};
    const obfuscatedExternalAccountId = String(extIds.obfuscatedExternalAccountId || '').trim();
    const acknowledgementState = String(data.acknowledgementState || '').trim();
    const latestOrderId = String(data.latestOrderId || '').trim();

    return {
      found: true,
      active,
      subscriptionState,
      productId,
      tier,
      expiryTimeIso,
      obfuscatedExternalAccountId,
      acknowledgementState,
      latestOrderId,
    };
  }

  function decodeRtdnNotification(body) {
    const rawData = String(body?.message?.data || '').trim();
    if (!rawData) return null;
    try {
      const jsonText = Buffer.from(rawData, 'base64').toString('utf8');
      const parsed = JSON.parse(jsonText);
      const subNote = parsed?.subscriptionNotification;
      if (!subNote || typeof subNote !== 'object') return null;
      return {
        packageName: String(parsed?.packageName || '').trim(),
        eventTimeMillis: Number(parsed?.eventTimeMillis) || 0,
        notificationType: Number(subNote.notificationType) || 0,
        purchaseToken: String(subNote.purchaseToken || '').trim(),
        subscriptionId: String(subNote.subscriptionId || '').trim(),
        messageId: String(body?.message?.messageId || '').trim(),
      };
    } catch {
      return null;
    }
  }

  async function verifyProductPurchase({ purchaseToken, productId, packageNameOverride = '' }) {
    if (!packageName || !serviceAccount) {
      const err = new Error('Google Play Billing verification is not configured on the server.');
      err.code = 'GOOGLE_PLAY_NOT_CONFIGURED';
      err.status = 503;
      throw err;
    }
    const cleanToken = String(purchaseToken || '').trim();
    const cleanProductId = String(productId || '').trim();
    if (!cleanToken || cleanToken.length < 10 || cleanToken.length > 4096) {
      const err = new Error('Invalid Google Play purchase token.');
      err.code = 'INVALID_PURCHASE_TOKEN';
      err.status = 400;
      throw err;
    }
    const creditCents = GOOGLE_PLAY_CREDIT_PACKS[cleanProductId] || 0;
    if (!creditCents) {
      const err = new Error('Unrecognized Google Play credit pack product ID.');
      err.code = 'UNKNOWN_PRODUCT_ID';
      err.status = 400;
      throw err;
    }
    const targetPackage = String(packageNameOverride || packageName).trim();
    if (targetPackage !== packageName) {
      const err = new Error('Package name does not match configured Android application ID.');
      err.code = 'PACKAGE_MISMATCH';
      err.status = 400;
      throw err;
    }

    const accessToken = await getAccessToken();
    const url =
      `${apiBaseUrl}/androidpublisher/v3/applications/` +
      `${encodeURIComponent(packageName)}/purchases/products/` +
      `${encodeURIComponent(cleanProductId)}/tokens/` +
      `${encodeURIComponent(cleanToken)}`;

    const response = await fetchWithTimeout(url, {
      method: 'GET',
      headers: {
        Authorization: `Bearer ${accessToken}`,
        Accept: 'application/json',
      },
    });
    const text = await response.text();
    let data = null;
    try {
      data = JSON.parse(text);
    } catch {
      data = null;
    }
    if (response.status === 404 || response.status === 410) {
      return { found: false, purchased: false, creditCents: 0, orderId: '', obfuscatedExternalAccountId: '' };
    }
    if (!response.ok || !data || typeof data !== 'object') {
      const err = new Error(`Google Play product lookup failed (HTTP ${response.status}).`);
      err.code = 'GOOGLE_PLAY_LOOKUP_FAILED';
      err.status = response.status === 400 ? 400 : 502;
      throw err;
    }

    const purchaseState = Number(data.purchaseState);
    return {
      found: true,
      purchased: purchaseState === 0,
      creditCents,
      productId: cleanProductId,
      orderId: String(data.orderId || '').trim(),
      obfuscatedExternalAccountId: String(data.obfuscatedExternalAccountId || '').trim(),
    };
  }

  return Object.freeze({
    isConfigured,
    isVerifierReady: Boolean(packageName && serviceAccount),
    packageName,
    rtdnConfigured: Boolean(rtdnSecret),
    productPro,
    productUltra,
    verifySubscriptionPurchase,
    verifyProductPurchase,
    decodeRtdnNotification,
  });
}
