export function loadConfig(env = process.env) {
  const port = parsePositiveInt(env.PORT, 8080, 1, 65535);
  const publicBaseUrl = normalizeOptionalHttpsOrLocalBase(env.PUBLIC_BASE_URL || '');
  const allowedOrigins = String(env.CORS_ALLOWED_ORIGINS || '')
    .split(',')
    .map((origin) => origin.trim().replace(/\/+$/, ''))
    .filter(Boolean);

  const nodeEnv = String(env.NODE_ENV || 'development').trim() || 'development';
  const isProduction = nodeEnv === 'production';
  const requireClientAuthEnv = String(env.REQUIRE_CLIENT_AUTH || '').trim().toLowerCase();
  const requireClientAuth = isProduction ? true : requireClientAuthEnv === 'true';

  return Object.freeze({
    port,
    host: env.HOST || '0.0.0.0',
    nodeEnv,
    isProduction,
    publicBaseUrl,
    allowedOrigins,
    appReturnScheme: sanitizeAppScheme(env.APP_RETURN_SCHEME || ''),
    orderStoreDir: String(env.ORDER_STORE_DIR || '').trim(),
    storageEngine:
      String(env.STORAGE_ENGINE || 'sqlite').trim().toLowerCase() === 'json'
        ? 'json'
        : 'sqlite',
    multiInstance: String(env.MULTI_INSTANCE || '').trim().toLowerCase() === 'true',
    instanceCount: parsePositiveInt(env.INSTANCE_COUNT, 1, 1, 1000),
    backendClientToken: String(env.BACKEND_CLIENT_TOKEN || '').trim(),
    requireClientAuth,
    firebaseProjectId: String(env.FIREBASE_PROJECT_ID || '').trim(),
    authTokenSecret: String(env.AUTH_TOKEN_SECRET || '').trim(),
    authTokenSecretPrevious: String(env.AUTH_TOKEN_SECRET_PREVIOUS || '').trim(),
    adminApiToken: String(env.ADMIN_API_TOKEN || '').trim(),
    vaultBootstrapToken: String(env.VAULT_BOOTSTRAP_TOKEN || '').trim(),
    allowSharedTokenAccountHeader:
      !isProduction &&
      String(env.ALLOW_SHARED_TOKEN_ACCOUNT_HEADER || '').trim().toLowerCase() === 'true',
    allowClientQuotaRelease:
      !isProduction &&
      String(env.ALLOW_CLIENT_QUOTA_RELEASE || '').trim().toLowerCase() === 'true',
    trustProxy: String(env.TRUST_PROXY || '').trim().toLowerCase() === 'true',
    rateLimitPerMinute: parsePositiveInt(env.RATE_LIMIT_PER_MINUTE, 60, 1, 10000),
    freeDailyLimit: parsePositiveInt(env.FREE_DAILY_LIMIT, 20, 1, 1000),
    offerCacheTtlMs: parsePositiveInt(env.OFFER_CACHE_TTL_MS, 15 * 60 * 1000, 30_000, 60 * 60 * 1000),
    upstreamTimeoutMs: parsePositiveInt(env.UPSTREAM_TIMEOUT_MS, 15_000, 1_000, 60_000),
    duffel: Object.freeze({
      accessToken: String(env.DUFFEL_ACCESS_TOKEN || '').trim(),
      baseUrl: normalizeUpstreamBase(env.DUFFEL_API_BASE_URL, 'https://api.duffel.com'),
      version: String(env.DUFFEL_API_VERSION || 'v2').trim() || 'v2',
      webhookSecret: String(env.DUFFEL_WEBHOOK_SECRET || '').trim(),
    }),
    hotels: Object.freeze({
      clientId: String(env.AMADEUS_CLIENT_ID || '').trim(),
      clientSecret: String(env.AMADEUS_CLIENT_SECRET || '').trim(),
      baseUrl: normalizeUpstreamBase(env.AMADEUS_API_BASE_URL, 'https://test.api.amadeus.com'),
    }),
    allowThirdPartyPayments:
      String(env.ALLOW_THIRD_PARTY_PAYMENTS || '').trim().toLowerCase() === 'true',
    defaultPaymentProvider: normalizeDefaultProvider(env.DEFAULT_PAYMENT_PROVIDER),
    googlePlay: Object.freeze({
      packageName: String(env.GOOGLE_PLAY_PACKAGE_NAME || 'com.aistudio.neonai.xkqrmz').trim(),
      serviceAccountJson: String(env.GOOGLE_PLAY_SERVICE_ACCOUNT_JSON || '').trim(),
      productPro: String(env.GOOGLE_PLAY_PRODUCT_PRO || 'neon_pro_monthly').trim(),
      productUltra: String(env.GOOGLE_PLAY_PRODUCT_ULTRA || 'neon_ultra_monthly').trim(),
      rtdnSecret: String(env.GOOGLE_PLAY_RTDN_SECRET || '').trim(),
      apiBaseUrl: normalizeUpstreamBase(
        env.GOOGLE_PLAY_API_BASE_URL,
        'https://androidpublisher.googleapis.com'
      ),
    }),
    paypal: Object.freeze({
      clientId: String(env.PAYPAL_CLIENT_ID || '').trim(),
      clientSecret: String(env.PAYPAL_CLIENT_SECRET || '').trim(),
      webhookId: String(env.PAYPAL_WEBHOOK_ID || '').trim(),
      env: String(env.PAYPAL_ENV || 'sandbox').trim().toLowerCase() === 'live' ? 'live' : 'sandbox',
      baseUrl: normalizeUpstreamBase(
        env.PAYPAL_API_BASE_URL,
        String(env.PAYPAL_ENV || 'sandbox').trim().toLowerCase() === 'live'
          ? 'https://api-m.paypal.com'
          : 'https://api-m.sandbox.paypal.com'
      ),
      planPro: String(env.PAYPAL_PLAN_PRO || '').trim(),
      planUltra: String(env.PAYPAL_PLAN_ULTRA || '').trim(),
    }),
    ai: Object.freeze({
      grokApiKey: String(env.XAI_API_KEY || '').trim(),
      grokModel: String(env.XAI_MODEL || 'grok-3-mini').trim(),
      grokBaseUrl: normalizeUpstreamBase(env.XAI_API_BASE_URL, 'https://api.x.ai'),
      claudeApiKey: String(env.ANTHROPIC_API_KEY || '').trim(),
      claudeModel: String(env.ANTHROPIC_MODEL || 'claude-sonnet-4-20250514').trim(),
      claudeVersion: String(env.ANTHROPIC_VERSION || '2026-10-21').trim() || '2026-10-21',
      claudeBaseUrl: normalizeUpstreamBase(env.ANTHROPIC_API_BASE_URL, 'https://api.anthropic.com'),
      openaiApiKey: String(env.OPENAI_API_KEY || '').trim(),
      openaiModel: String(env.OPENAI_MODEL || 'gpt-4o-mini').trim(),
      openaiBaseUrl: normalizeUpstreamBase(env.OPENAI_API_BASE_URL, 'https://api.openai.com'),
      metaApiKey: String(env.MODEL_API_KEY || env.META_AI_API_KEY || '').trim(),
      metaModel: String(env.META_MODEL || env.META_AI_MODEL || 'muse-spark-1.3').trim(),
      metaBaseUrl: normalizeUpstreamBase(
        env.META_AI_BASE_URL || env.META_BASE_URL,
        'https://api.meta.ai'
      ),
      groqApiKey: String(env.GROQ_API_KEY || '').trim(),
      groqModel: String(env.GROQ_MODEL || 'llama-3.3-70b-versatile').trim(),
      groqBaseUrl: normalizeUpstreamBase(env.GROQ_API_BASE_URL, 'https://api.groq.com'),
      geminiApiKey: String(env.GEMINI_API_KEY || '').trim(),
      geminiModel: String(env.GEMINI_MODEL || 'gemini-3.5-flash-lite').trim(),
      geminiBaseUrl: normalizeUpstreamBase(
        env.GEMINI_API_BASE_URL,
        'https://generativelanguage.googleapis.com'
      ),
      providerPriority: String(
        env.AI_PROVIDER_PRIORITY || 'gemini,openai,grok,meta_ai,groq,claude'
      ).trim(),
      requestTimeoutMs: parsePositiveInt(
        env.AI_REQUEST_TIMEOUT_MS,
        parsePositiveInt(env.UPSTREAM_TIMEOUT_MS, 25_000, 1_000, 60_000),
        500,
        120_000
      ),
      maxRetries: parsePositiveInt(env.AI_MAX_RETRIES, 0, 0, 3),
      fallbackEnabled: String(env.AI_FALLBACK_ENABLED ?? 'true').trim().toLowerCase() !== 'false',
    }),
    football: Object.freeze({
      apiKey: String(env.FOOTBALL_DATA_API_KEY || '').trim(),
      baseUrl: normalizeUpstreamBase(
        env.FOOTBALL_DATA_API_BASE_URL,
        'https://api.football-data.org/v4'
      ),
      worldcup26Enabled: String(env.WORLDCUP26_ENABLED ?? 'true').trim().toLowerCase() !== 'false',
      worldcup26BaseUrl: normalizeUpstreamBase(
        env.WORLDCUP26_API_BASE_URL,
        'https://worldcup26.ir'
      ),
      openFootballEnabled: String(env.OPENFOOTBALL_ENABLED ?? 'true').trim().toLowerCase() !== 'false',
      openFootballBaseUrl: normalizeUpstreamBase(
        env.OPENFOOTBALL_BASE_URL,
        'https://raw.githubusercontent.com/openfootball/football.json/master'
      ),
    }),
    search: Object.freeze({
      braveApiKey: String(env.BRAVE_SEARCH_API_KEY || '').trim(),
      tavilyApiKey: String(env.TAVILY_API_KEY || '').trim(),
      exaApiKey: String(env.EXA_API_KEY || '').trim(),
      searxngBaseUrl: normalizeOptionalHttpsOrLocalBase(env.SEARXNG_BASE_URL || ''),
      timeoutMs: parsePositiveInt(env.SEARCH_TIMEOUT_MS, 8_000, 1_000, 30_000),
    }),
  });
}

function parsePositiveInt(raw, fallback, min, max) {
  const parsed = Number.parseInt(String(raw ?? ''), 10);
  if (!Number.isFinite(parsed) || parsed < min || parsed > max) return fallback;
  return parsed;
}

function normalizeDefaultProvider(raw) {
  const clean = String(raw || '').trim().toLowerCase();
  if (clean === 'google_play') return 'google_play';
  if (clean === 'paypal') return 'paypal';
  return 'neon_pay';
}

function normalizeUpstreamBase(raw, fallback) {
  const value = String(raw || '').trim().replace(/\/+$/, '');
  if (!value) return fallback;
  try {
    const parsed = new URL(value);
    if (parsed.protocol !== 'https:') return fallback;
    if (parsed.username || parsed.password) return fallback;
    return value;
  } catch {
    return fallback;
  }
}

function normalizeOptionalHttpsOrLocalBase(raw) {
  const value = String(raw || '').trim().replace(/\/+$/, '');
  if (!value) return '';
  try {
    const parsed = new URL(value);
    if (parsed.username || parsed.password) return '';
    if (parsed.protocol === 'https:') return value;
    if (
      parsed.protocol === 'http:' &&
      (parsed.hostname === 'localhost' || parsed.hostname === '127.0.0.1')
    ) {
      return value;
    }
    return '';
  } catch {
    return '';
  }
}

function sanitizeAppScheme(raw) {
  const value = String(raw || '').trim();
  if (!value) return '';
  return /^[a-z][a-z0-9+.-]{1,30}:\/\/[a-zA-Z0-9._~:/?#[\]@!$&'()*+,;=-]*$/.test(value)
    ? value
    : '';
}

export function assertProductionConfig(
  config,
  { vaultEnabled = false, vaultState = 'disabled', throwOnError = false } = {}
) {
  if (!config || config.nodeEnv !== 'production') {
    return { ok: true, errors: [] };
  }
  const errors = [];
  const hasAuthMechanism = Boolean(
    config.firebaseProjectId || config.backendClientToken || config.authTokenSecret
  );
  const canBootstrapVault =
    vaultEnabled &&
    (vaultState === 'locked' ||
      (vaultState === 'uninitialized' &&
        (Boolean(config.adminApiToken) || config.vaultBootstrapToken.length >= 16)));
  if (!hasAuthMechanism && !canBootstrapVault) {
    errors.push(
      'Production requires at least one client authentication mechanism (FIREBASE_PROJECT_ID, BACKEND_CLIENT_TOKEN, or AUTH_TOKEN_SECRET).'
    );
  }
  if (config.authTokenSecret && config.authTokenSecret.length < 32) {
    errors.push('AUTH_TOKEN_SECRET must be at least 32 characters in production.');
  }
  if (
    vaultEnabled &&
    vaultState !== 'locked' &&
    !config.adminApiToken &&
    config.vaultBootstrapToken.length < 16
  ) {
    errors.push(
      'Production requires ADMIN_API_TOKEN or VAULT_BOOTSTRAP_TOKEN (min 16 chars) when the secret vault is enabled.'
    );
  }
  if (config.multiInstance || (config.instanceCount || 1) > 1) {
    errors.push(
      `Storage engine "${config.storageEngine || 'sqlite'}" is single-instance only; MULTI_INSTANCE=true or INSTANCE_COUNT>1 is unsupported without a shared transactional database.`
    );
  }
  const hasPayPalClientId = Boolean(config.paypal?.clientId);
  const hasPayPalClientSecret = Boolean(config.paypal?.clientSecret);
  if (hasPayPalClientId !== hasPayPalClientSecret) {
    errors.push(
      'PayPal configuration is incomplete: both PAYPAL_CLIENT_ID and PAYPAL_CLIENT_SECRET must be set together.'
    );
  }
  if (config.paypal?.env === 'live' && hasPayPalClientId && !config.paypal?.webhookId) {
    errors.push(
      'PAYPAL_WEBHOOK_ID is required in production when PAYPAL_ENV=live to cryptographically verify PayPal webhooks.'
    );
  }
  if (throwOnError && errors.length > 0) {
    const err = new Error(`Invalid production configuration: ${errors.join(' ')}`);
    err.code = 'INVALID_PRODUCTION_CONFIG';
    throw err;
  }
  return { ok: errors.length === 0, errors };
}
