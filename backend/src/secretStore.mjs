import crypto from 'node:crypto';
import fs from 'node:fs';
import path from 'node:path';
import { loadConfig } from './config.mjs';
import { constantTimeEqualString } from './crypto.mjs';

const SCRYPT_PARAMS = Object.freeze({ N: 16384, r: 8, p: 1 });
const SCRYPT_KEY_LEN = 64; // 32 bytes authKey + 32 bytes AES-256-GCM encKey
const SESSION_TTL_MS = 30 * 60 * 1000;
const MIN_PASSPHRASE_LEN = 10;

export const SECRET_DEFINITIONS = Object.freeze([
  { key: 'PUBLIC_BASE_URL', label: 'Public Backend HTTPS URL', group: 'Server & Security', isSecret: false, placeholder: 'https://api.yourdomain.com' },
  { key: 'APP_RETURN_SCHEME', label: 'App Return Deep Link', group: 'Server & Security', isSecret: false, placeholder: 'neonai://flights/return' },
  { key: 'CORS_ALLOWED_ORIGINS', label: 'Allowed Web Origins (comma-separated)', group: 'Server & Security', isSecret: false, placeholder: 'https://app.yourdomain.com' },
  { key: 'FIREBASE_PROJECT_ID', label: 'Firebase Project ID', group: 'Server & Security', isSecret: false, placeholder: 'your-firebase-project-id' },
  { key: 'ADMIN_API_TOKEN', label: 'Admin API Token', group: 'Server & Security', isSecret: true, placeholder: 'Long random bearer token for admin routes' },
  { key: 'VAULT_BOOTSTRAP_TOKEN', label: 'One-Time Vault Bootstrap Token', group: 'Server & Security', isSecret: true, placeholder: 'Min 16 chars for initial /setup claim in production' },
  { key: 'BACKEND_CLIENT_TOKEN', label: 'Client Bearer Token', group: 'Server & Security', isSecret: true, placeholder: 'Shared bearer token required by private /v1/* endpoints' },
  { key: 'REQUIRE_CLIENT_AUTH', label: 'Fail-Closed Client Auth (true/false)', group: 'Server & Security', isSecret: false, placeholder: 'true' },
  { key: 'AUTH_TOKEN_SECRET', label: 'Per-User Session Signing Secret', group: 'Server & Security', isSecret: true, placeholder: 'HMAC secret (min 32 chars in production, 16 dev)' },
  { key: 'AUTH_TOKEN_SECRET_PREVIOUS', label: 'Previous Session Signing Secret (Rotation)', group: 'Server & Security', isSecret: true, placeholder: 'Optional prior HMAC secret during key rotation' },
  { key: 'DUFFEL_ACCESS_TOKEN', label: 'Duffel Access Token', group: 'Duffel Flights', isSecret: true, placeholder: 'duffel_live_... or duffel_test_...' },
  { key: 'DUFFEL_WEBHOOK_SECRET', label: 'Duffel Webhook Secret', group: 'Duffel Flights', isSecret: true, placeholder: 'Optional webhook signing secret' },
  { key: 'ALLOW_THIRD_PARTY_PAYMENTS', label: 'Allow Third-Party Processors (true/false, default false)', group: 'Google Play Billing (First-Party)', isSecret: false, placeholder: 'false' },
  { key: 'DEFAULT_PAYMENT_PROVIDER', label: 'Default Payment Method (google_play)', group: 'Google Play Billing (First-Party)', isSecret: false, placeholder: 'google_play' },
  { key: 'GOOGLE_PLAY_PACKAGE_NAME', label: 'Android Package Name', group: 'Google Play Billing (First-Party)', isSecret: false, placeholder: 'com.aistudio.neonai.xkqrmz' },
  { key: 'GOOGLE_PLAY_SERVICE_ACCOUNT_JSON', label: 'Google Play Service Account JSON', group: 'Google Play Billing (First-Party)', isSecret: true, placeholder: '{"client_email":"...","private_key":"..."}' },
  { key: 'GOOGLE_PLAY_PRODUCT_PRO', label: 'Play Console PRO Subscription ID', group: 'Google Play Billing (First-Party)', isSecret: false, placeholder: 'neon_pro_monthly' },
  { key: 'GOOGLE_PLAY_PRODUCT_ULTRA', label: 'Play Console ULTRA Subscription ID', group: 'Google Play Billing (First-Party)', isSecret: false, placeholder: 'neon_ultra_monthly' },
  { key: 'GOOGLE_PLAY_RTDN_SECRET', label: 'Google Play RTDN Webhook Secret', group: 'Google Play Billing (First-Party)', isSecret: true, placeholder: 'Min 16 chars secret token for Pub/Sub push' },
  { key: 'PAYPAL_ENV', label: 'PayPal Environment (disabled by default)', group: 'Third-Party Processors (Disabled)', isSecret: false, placeholder: 'sandbox' },
  { key: 'PAYPAL_CLIENT_ID', label: 'PayPal Client ID (Disabled)', group: 'Third-Party Processors (Disabled)', isSecret: false, placeholder: 'PayPal REST app Client ID' },
  { key: 'PAYPAL_CLIENT_SECRET', label: 'PayPal Client Secret (Disabled)', group: 'Third-Party Processors (Disabled)', isSecret: true, placeholder: 'PayPal REST app Secret' },
  { key: 'PAYPAL_WEBHOOK_ID', label: 'PayPal Webhook ID (Disabled)', group: 'Third-Party Processors (Disabled)', isSecret: false, placeholder: 'Webhook ID from PayPal Developer Dashboard' },
  { key: 'PAYPAL_PLAN_PRO', label: 'PayPal PRO Plan ID (Disabled)', group: 'Third-Party Processors (Disabled)', isSecret: false, placeholder: 'P-...' },
  { key: 'PAYPAL_PLAN_ULTRA', label: 'PayPal ULTRA Plan ID (Disabled)', group: 'Third-Party Processors (Disabled)', isSecret: false, placeholder: 'P-...' },
  { key: 'XAI_API_KEY', label: 'Grok (xAI) API Key', group: '6-Provider AI Router & Council', isSecret: true, placeholder: 'xai-...' },
  { key: 'XAI_MODEL', label: 'Grok Model', group: '6-Provider AI Router & Council', isSecret: false, placeholder: 'grok-3-mini' },
  { key: 'ANTHROPIC_API_KEY', label: 'Claude (Anthropic) API Key', group: '6-Provider AI Router & Council', isSecret: true, placeholder: 'sk-ant-...' },
  { key: 'ANTHROPIC_MODEL', label: 'Claude Model', group: '6-Provider AI Router & Council', isSecret: false, placeholder: 'claude-sonnet-4-20250514' },
  { key: 'ANTHROPIC_VERSION', label: 'Anthropic API Version Header', group: '6-Provider AI Router & Council', isSecret: false, placeholder: '2026-10-21' },
  { key: 'OPENAI_API_KEY', label: 'ChatGPT (OpenAI) API Key', group: '6-Provider AI Router & Council', isSecret: true, placeholder: 'sk-...' },
  { key: 'OPENAI_MODEL', label: 'OpenAI Model', group: '6-Provider AI Router & Council', isSecret: false, placeholder: 'gpt-4o-mini' },
  { key: 'MODEL_API_KEY', label: 'Meta Model API Key (Muse Spark)', group: '6-Provider AI Router & Council', isSecret: true, placeholder: 'Meta dev.meta.ai MODEL_API_KEY' },
  { key: 'META_MODEL', label: 'Meta Muse Model', group: '6-Provider AI Router & Council', isSecret: false, placeholder: 'muse-spark-1.3' },
  { key: 'META_AI_API_KEY', label: 'Meta AI Legacy Key Alias (optional)', group: '6-Provider AI Router & Council', isSecret: true, placeholder: 'Fallback alias if MODEL_API_KEY is unset' },
  { key: 'META_AI_MODEL', label: 'Meta AI Legacy Model Alias', group: '6-Provider AI Router & Council', isSecret: false, placeholder: 'muse-spark-1.3' },
  { key: 'META_AI_BASE_URL', label: 'Meta Model API Base URL', group: '6-Provider AI Router & Council', isSecret: false, placeholder: 'https://api.meta.ai' },
  { key: 'GROQ_API_KEY', label: 'Groq API Key', group: '6-Provider AI Router & Council', isSecret: true, placeholder: 'gsk_...' },
  { key: 'GROQ_MODEL', label: 'Groq Model', group: '6-Provider AI Router & Council', isSecret: false, placeholder: 'llama-3.3-70b-versatile' },
  { key: 'GEMINI_API_KEY', label: 'Gemini (Google) API Key', group: '6-Provider AI Router & Council', isSecret: true, placeholder: 'AIza...' },
  { key: 'GEMINI_MODEL', label: 'Gemini Model', group: '6-Provider AI Router & Council', isSecret: false, placeholder: 'gemini-3.5-flash-lite' },
  { key: 'AI_PROVIDER_PRIORITY', label: 'Fallback Priority Order (comma-separated)', group: '6-Provider AI Router & Council', isSecret: false, placeholder: 'gemini,openai,grok,meta_ai,groq,claude' },
  { key: 'AI_REQUEST_TIMEOUT_MS', label: 'AI Provider Timeout (ms)', group: '6-Provider AI Router & Council', isSecret: false, placeholder: '25000' },
  { key: 'AI_MAX_RETRIES', label: 'Transient Retries Before Failover (0-3)', group: '6-Provider AI Router & Council', isSecret: false, placeholder: '0' },
  { key: 'AI_FALLBACK_ENABLED', label: 'Automatic Sequential Fallback (true/false)', group: '6-Provider AI Router & Council', isSecret: false, placeholder: 'true' },
  { key: 'FOOTBALL_DATA_API_KEY', label: 'Football Data API Key (football-data.org)', group: 'Football Data API', isSecret: true, placeholder: 'Free or paid v4 X-Auth-Token' },
  { key: 'FOOTBALL_DATA_API_BASE_URL', label: 'Football Data Base URL', group: 'Football Data API', isSecret: false, placeholder: 'https://api.football-data.org/v4' },
  { key: 'BRAVE_SEARCH_API_KEY', label: 'Brave Search API Key (Optional Free Tier)', group: 'Research 2.0 ($0 Search)', isSecret: true, placeholder: 'BSA... (optional; no-key search works by default)' },
  { key: 'TAVILY_API_KEY', label: 'Tavily API Key (Optional Free Tier)', group: 'Research 2.0 ($0 Search)', isSecret: true, placeholder: 'tvly-... (optional)' },
  { key: 'EXA_API_KEY', label: 'Exa API Key (Optional Free Tier)', group: 'Research 2.0 ($0 Search)', isSecret: true, placeholder: 'Optional free-tier Exa key' },
  { key: 'SEARXNG_BASE_URL', label: 'Self-Hosted SearXNG Base URL (Optional $0)', group: 'Research 2.0 ($0 Search)', isSecret: false, placeholder: 'https://searx.yourdomain.com' },
]);

const ALLOWED_KEYS = new Set(SECRET_DEFINITIONS.map((d) => d.key));

function resolveConfinedFile(baseDir, fileName) {
  const resolvedBase = path.resolve(baseDir);
  const candidate = path.resolve(resolvedBase, fileName);
  if (!candidate.startsWith(resolvedBase + path.sep)) {
    throw new Error('Resolved secret path escapes configured base directory.');
  }
  return candidate;
}

function writeFileAtomic(filePath, content) {
  const dir = path.dirname(filePath);
  fs.mkdirSync(dir, { recursive: true });
  const tmpPath = `${filePath}.${process.pid}.${Date.now()}.${crypto.randomBytes(4).toString('hex')}.tmp`;
  fs.writeFileSync(tmpPath, content, { encoding: 'utf8', mode: 0o600 });
  fs.renameSync(tmpPath, filePath);
}

function deriveKeys(passphrase, saltBuf, params = SCRYPT_PARAMS) {
  const derived = crypto.scryptSync(passphrase, saltBuf, SCRYPT_KEY_LEN, {
    N: params.N,
    r: params.r,
    p: params.p,
  });
  const authKey = derived.subarray(0, 32);
  const encKey = derived.subarray(32, 64);
  const passwordHashHex = crypto.createHash('sha256').update(authKey).digest('hex');
  return { passwordHashHex, encKey };
}

function deriveKeysAsync(passphrase, saltBuf, params = SCRYPT_PARAMS) {
  return new Promise((resolve, reject) => {
    crypto.scrypt(
      passphrase,
      saltBuf,
      SCRYPT_KEY_LEN,
      { N: params.N, r: params.r, p: params.p },
      (err, derived) => {
        if (err) {
          reject(err);
          return;
        }
        const authKey = derived.subarray(0, 32);
        const encKey = derived.subarray(32, 64);
        const passwordHashHex = crypto.createHash('sha256').update(authKey).digest('hex');
        resolve({ passwordHashHex, encKey });
      }
    );
  });
}

function readSecretFromFileDirs(key, fileDirs) {
  const candidates = [key, key.toLowerCase()];
  for (const dir of fileDirs) {
    if (!dir) continue;
    let resolvedBase;
    try {
      resolvedBase = path.resolve(dir);
      if (!fs.existsSync(resolvedBase) || !fs.statSync(resolvedBase).isDirectory()) continue;
    } catch {
      continue;
    }
    for (const fileName of candidates) {
      let target;
      try {
        target = resolveConfinedFile(resolvedBase, fileName);
        if (!fs.existsSync(target) || !fs.statSync(target).isFile()) continue;
        const value = fs.readFileSync(target, 'utf8').trim();
        if (value) return value;
      } catch {
        continue;
      }
    }
  }
  return '';
}

/**
 * Non-environment-variable secret store supporting:
 * 1) Encrypted local vault (`vault.meta.json` + AES-256-GCM `secrets.enc.json`) managed via /setup or CLI
 * 2) Mounted secret files (`./secrets/<KEY>` or `/run/secrets/<key>` for Docker/Cloud Run/K8s)
 * 3) Optional fallback to `process.env` for backwards compatibility
 *
 * Priority: unlocked vault > mounted secret files > process.env.
 */
export function createSecretStore({
  vaultDir = '',
  secretFileDirs = [],
  baseEnv = process.env,
  now = () => Date.now(),
} = {}) {
  const resolvedVaultDir = vaultDir ? path.resolve(vaultDir) : '';
  const metaPath = resolvedVaultDir ? resolveConfinedFile(resolvedVaultDir, 'vault.meta.json') : null;
  const vaultPath = resolvedVaultDir ? resolveConfinedFile(resolvedVaultDir, 'secrets.enc.json') : null;

  let activeEncKey = null;
  let unlockedSecrets = null; // Plain object when unlocked, null when locked
  const sessions = new Map(); // token -> expiresAtMs
  const MAX_UNLOCK_BUCKETS = 10_000;
  const unlockBuckets = new Map(); // sourceKey -> { failedCount, backoffStage, cooldownUntilMs, lastSeenMs }

  function normalizeSourceKey(sourceKey) {
    const raw = String(sourceKey || '').trim().slice(0, 128);
    return raw || 'global';
  }

  function pruneUnlockBuckets(currentMs) {
    if (unlockBuckets.size < MAX_UNLOCK_BUCKETS) return;
    for (const [key, entry] of unlockBuckets.entries()) {
      if (entry.cooldownUntilMs <= currentMs && currentMs - entry.lastSeenMs > 15 * 60_000) {
        unlockBuckets.delete(key);
      }
      if (unlockBuckets.size < MAX_UNLOCK_BUCKETS) return;
    }
    while (unlockBuckets.size >= MAX_UNLOCK_BUCKETS) {
      const oldestKey = unlockBuckets.keys().next().value;
      if (oldestKey === undefined) break;
      unlockBuckets.delete(oldestKey);
    }
  }

  function readMeta() {
    if (!metaPath || !fs.existsSync(metaPath)) return null;
    try {
      const parsed = JSON.parse(fs.readFileSync(metaPath, 'utf8'));
      if (parsed?.saltHex && parsed?.passwordHashHex) return parsed;
      return null;
    } catch {
      return null;
    }
  }

  function hasEnvAdminOverride() {
    return Boolean(String(baseEnv.ADMIN_API_TOKEN || '').trim());
  }

  function isClaimed() {
    return readMeta() !== null;
  }

  function getVaultState() {
    if (!resolvedVaultDir) return 'disabled';
    if (unlockedSecrets !== null) return 'unlocked';
    if (isClaimed()) return 'locked';
    if (hasEnvAdminOverride()) return 'env_managed';
    return 'unclaimed';
  }

  function createSession(maxSessions = 50) {
    pruneSessions();
    while (sessions.size >= maxSessions) {
      const oldestToken = sessions.keys().next().value;
      if (oldestToken === undefined) break;
      sessions.delete(oldestToken);
    }
    const token = crypto.randomBytes(32).toString('base64url');
    sessions.set(token, now() + SESSION_TTL_MS);
    return { token, expiresInSeconds: Math.floor(SESSION_TTL_MS / 1000) };
  }

  function pruneSessions() {
    const current = now();
    for (const [token, exp] of sessions.entries()) {
      if (exp <= current) sessions.delete(token);
    }
  }

  function verifySessionToken(token) {
    if (typeof token !== 'string' || !token.trim()) return false;
    pruneSessions();
    const clean = token.trim();
    for (const [storedToken, exp] of sessions.entries()) {
      if (exp > now() && constantTimeEqualString(clean, storedToken)) {
        return true;
      }
    }
    return false;
  }

  function verifyAdminAuthToken(token) {
    if (verifySessionToken(token)) return true;
    const envAdmin = String(baseEnv.ADMIN_API_TOKEN || '').trim();
    if (envAdmin && constantTimeEqualString(token, envAdmin)) return true;
    return false;
  }

  function writeEncryptedVault(secretsObj, encKey) {
    if (!vaultPath || !encKey) {
      throw new Error('Vault is locked or disabled.');
    }
    const iv = crypto.randomBytes(12);
    const cipher = crypto.createCipheriv('aes-256-gcm', encKey, iv);
    const plaintext = Buffer.from(JSON.stringify(secretsObj), 'utf8');
    const ciphertext = Buffer.concat([cipher.update(plaintext), cipher.final()]);
    const tag = cipher.getAuthTag();
    const envelope = {
      version: 1,
      alg: 'aes-256-gcm',
      ivHex: iv.toString('hex'),
      tagHex: tag.toString('hex'),
      ciphertextHex: ciphertext.toString('hex'),
      updatedAt: new Date(now()).toISOString(),
    };
    writeFileAtomic(vaultPath, JSON.stringify(envelope, null, 2));
  }

  function readEncryptedVault(encKey) {
    if (!vaultPath || !fs.existsSync(vaultPath)) return {};
    const envelope = JSON.parse(fs.readFileSync(vaultPath, 'utf8'));
    const iv = Buffer.from(envelope.ivHex, 'hex');
    const tag = Buffer.from(envelope.tagHex, 'hex');
    const ciphertext = Buffer.from(envelope.ciphertextHex, 'hex');
    const decipher = crypto.createDecipheriv('aes-256-gcm', encKey, iv);
    decipher.setAuthTag(tag);
    const plaintext = Buffer.concat([decipher.update(ciphertext), decipher.final()]);
    const parsed = JSON.parse(plaintext.toString('utf8'));
    return parsed && typeof parsed === 'object' && !Array.isArray(parsed) ? parsed : {};
  }

  function getBootstrapToken() {
    const fileVal = readSecretFromFileDirs('VAULT_BOOTSTRAP_TOKEN', secretFileDirs);
    if (fileVal) return fileVal;
    return String(baseEnv.VAULT_BOOTSTRAP_TOKEN || '').trim();
  }

  function validateClaimPreconditions(passphrase, bootstrapToken = '') {
    if (!resolvedVaultDir || !metaPath) {
      const err = new Error('Local secret vault is not enabled on this server.');
      err.statusCode = 503;
      throw err;
    }
    if (hasEnvAdminOverride()) {
      const err = new Error('Admin access is already managed by ADMIN_API_TOKEN; first-run claim is disabled.');
      err.statusCode = 409;
      throw err;
    }
    if (isClaimed()) {
      const err = new Error('Admin vault passphrase has already been claimed.');
      err.statusCode = 409;
      throw err;
    }
    const isProduction = String(baseEnv.NODE_ENV || '').trim() === 'production';
    const expectedBootstrap = getBootstrapToken();
    if (isProduction && expectedBootstrap.length < 16) {
      const err = new Error(
        'First-run vault claim in production requires VAULT_BOOTSTRAP_TOKEN (min 16 chars) or ADMIN_API_TOKEN.'
      );
      err.statusCode = 503;
      throw err;
    }
    if (expectedBootstrap) {
      const provided = String(bootstrapToken || '').trim();
      if (!provided || !constantTimeEqualString(provided, expectedBootstrap)) {
        const err = new Error('Valid VAULT_BOOTSTRAP_TOKEN is required to claim this vault.');
        err.statusCode = 403;
        throw err;
      }
    }
    const clean = String(passphrase || '');
    if (clean.length < MIN_PASSPHRASE_LEN || clean.length > 256) {
      const err = new Error(`Passphrase must be between ${MIN_PASSPHRASE_LEN} and 256 characters.`);
      err.statusCode = 400;
      throw err;
    }
    return clean;
  }

  function finishClaim(saltBuf, passwordHashHex, encKey, bootstrapUsed = false) {
    const meta = {
      version: 1,
      kdf: 'scrypt',
      params: SCRYPT_PARAMS,
      saltHex: saltBuf.toString('hex'),
      passwordHashHex,
      bootstrapUsed: Boolean(bootstrapUsed),
      claimedAt: new Date(now()).toISOString(),
    };
    writeFileAtomic(metaPath, JSON.stringify(meta, null, 2));
    activeEncKey = encKey;
    unlockedSecrets = {};
    writeEncryptedVault(unlockedSecrets, activeEncKey);
    return createSession();
  }

  function claimAdmin(passphrase, { bootstrapToken = '' } = {}) {
    const clean = validateClaimPreconditions(passphrase, bootstrapToken);
    const usedBootstrap = Boolean(getBootstrapToken());
    const saltBuf = crypto.randomBytes(16);
    const { passwordHashHex, encKey } = deriveKeys(clean, saltBuf, SCRYPT_PARAMS);
    return finishClaim(saltBuf, passwordHashHex, encKey, usedBootstrap);
  }

  async function claimAdminAsync(passphrase, { bootstrapToken = '' } = {}) {
    const clean = validateClaimPreconditions(passphrase, bootstrapToken);
    const usedBootstrap = Boolean(getBootstrapToken());
    const saltBuf = crypto.randomBytes(16);
    const { passwordHashHex, encKey } = await deriveKeysAsync(clean, saltBuf, SCRYPT_PARAMS);
    return finishClaim(saltBuf, passwordHashHex, encKey, usedBootstrap);
  }

  function validateUnlockPreconditions(passphrase, sourceKey = 'global') {
    const meta = readMeta();
    if (!meta) {
      const err = new Error('Vault has not been claimed yet.');
      err.statusCode = 409;
      throw err;
    }
    const key = normalizeSourceKey(sourceKey);
    const currentMs = now();
    const bucket = unlockBuckets.get(key);
    if (bucket && bucket.cooldownUntilMs > currentMs) {
      const retrySec = Math.max(1, Math.ceil((bucket.cooldownUntilMs - currentMs) / 1000));
      const err = new Error(`Too many failed unlock attempts. Wait ${retrySec}s and try again.`);
      err.statusCode = 429;
      err.retryAfterSeconds = retrySec;
      throw err;
    }
    const clean = String(passphrase || '');
    if (!clean) {
      const err = new Error('Passphrase is required.');
      err.statusCode = 400;
      throw err;
    }
    return { meta, clean, sourceKey: key };
  }

  function finishUnlock(meta, passwordHashHex, encKey, sourceKey = 'global') {
    const key = normalizeSourceKey(sourceKey);
    const currentMs = now();
    if (!constantTimeEqualString(passwordHashHex, meta.passwordHashHex)) {
      pruneUnlockBuckets(currentMs);
      const bucket = unlockBuckets.get(key) || {
        failedCount: 0,
        backoffStage: 0,
        cooldownUntilMs: 0,
        lastSeenMs: currentMs,
      };
      bucket.failedCount += 1;
      bucket.lastSeenMs = currentMs;
      if (bucket.failedCount >= 5) {
        const cooldownMs = Math.min(15 * 60_000, 60_000 * Math.pow(2, bucket.backoffStage));
        bucket.cooldownUntilMs = currentMs + cooldownMs;
        bucket.backoffStage = Math.min(bucket.backoffStage + 1, 4);
        bucket.failedCount = 0;
      }
      unlockBuckets.set(key, bucket);
      const err = new Error('Incorrect vault passphrase.');
      err.statusCode = 401;
      throw err;
    }
    unlockBuckets.delete(key);
    const decrypted = readEncryptedVault(encKey);
    activeEncKey = encKey;
    unlockedSecrets = decrypted;
    return createSession();
  }

  function unlockVault(passphrase, { sourceKey = 'global' } = {}) {
    const { meta, clean, sourceKey: key } = validateUnlockPreconditions(passphrase, sourceKey);
    const saltBuf = Buffer.from(meta.saltHex, 'hex');
    const { passwordHashHex, encKey } = deriveKeys(clean, saltBuf, meta.params || SCRYPT_PARAMS);
    return finishUnlock(meta, passwordHashHex, encKey, key);
  }

  async function unlockVaultAsync(passphrase, { sourceKey = 'global' } = {}) {
    const { meta, clean, sourceKey: key } = validateUnlockPreconditions(passphrase, sourceKey);
    const saltBuf = Buffer.from(meta.saltHex, 'hex');
    const { passwordHashHex, encKey } = await deriveKeysAsync(clean, saltBuf, meta.params || SCRYPT_PARAMS);
    return finishUnlock(meta, passwordHashHex, encKey, key);
  }

  function lockVault() {
    if (activeEncKey) {
      activeEncKey.fill(0);
    }
    activeEncKey = null;
    unlockedSecrets = null;
    sessions.clear();
  }

  function updateSecrets(updates) {
    if (!updates || typeof updates !== 'object' || Array.isArray(updates)) {
      const err = new Error('Updates must be a JSON object.');
      err.statusCode = 400;
      throw err;
    }
    if (unlockedSecrets === null || !activeEncKey) {
      const err = new Error('Unlock the encrypted vault before updating secrets.');
      err.statusCode = 423;
      throw err;
    }

    const next = { ...unlockedSecrets };
    const updatedKeys = [];
    for (const [key, rawValue] of Object.entries(updates)) {
      if (!ALLOWED_KEYS.has(key)) continue;
      if (rawValue === null) {
        delete next[key];
        updatedKeys.push(key);
        continue;
      }
      if (typeof rawValue !== 'string') continue;
      const trimmed = rawValue.trim();
      if (!trimmed) continue; // Blank input leaves existing value unchanged
      if (trimmed.length > 4096) {
        const err = new Error(`Value for ${key} exceeds maximum length.`);
        err.statusCode = 400;
        throw err;
      }
      next[key] = trimmed;
      updatedKeys.push(key);
    }

    unlockedSecrets = next;
    writeEncryptedVault(unlockedSecrets, activeEncKey);
    return { updatedKeys };
  }

  function resolveEntry(key) {
    if (unlockedSecrets && typeof unlockedSecrets[key] === 'string' && unlockedSecrets[key].trim()) {
      return { value: unlockedSecrets[key].trim(), source: 'vault' };
    }
    const fileVal = readSecretFromFileDirs(key, secretFileDirs);
    if (fileVal) {
      return { value: fileVal, source: 'file' };
    }
    const envVal = String(baseEnv[key] || '').trim();
    if (envVal) {
      return { value: envVal, source: 'env' };
    }
    return { value: '', source: 'none' };
  }

  function getEffectiveEnv() {
    const merged = { ...baseEnv };
    for (const def of SECRET_DEFINITIONS) {
      const entry = resolveEntry(def.key);
      if (entry.value) {
        merged[def.key] = entry.value;
      } else {
        delete merged[def.key];
      }
    }
    return merged;
  }

  function getEffectiveConfig() {
    return loadConfig(getEffectiveEnv());
  }

  function getPublicStatus() {
    const items = SECRET_DEFINITIONS.map((def) => {
      const entry = resolveEntry(def.key);
      return {
        key: def.key,
        label: def.label,
        group: def.group,
        isSecret: def.isSecret,
        placeholder: def.placeholder,
        configured: Boolean(entry.value),
        source: entry.source,
      };
    });
    return {
      vaultState: getVaultState(),
      envAdminOverride: hasEnvAdminOverride(),
      fileDirsConfigured: secretFileDirs.length > 0,
      items,
    };
  }

  return {
    getVaultState,
    isClaimed,
    hasEnvAdminOverride,
    hasBootstrapToken: () => Boolean(getBootstrapToken()) && !isClaimed(),
    claimAdmin,
    claimAdminAsync,
    unlockVault,
    unlockVaultAsync,
    lockVault,
    updateSecrets,
    verifySessionToken,
    verifyAdminAuthToken,
    getEffectiveEnv,
    getEffectiveConfig,
    getPublicStatus,
    resolveEntry,
  };
}
