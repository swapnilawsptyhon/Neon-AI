import crypto from 'node:crypto';
import fs from 'node:fs';
import path from 'node:path';

export const DEFAULT_FREE_DAILY_LIMIT = 20;
export const ALLOWED_QUOTA_TIERS = new Set(['FREE', 'PRO', 'ULTRA']);
const REQUEST_ID_REGEX = /^[A-Za-z0-9_.:-]{4,96}$/;
const MAX_ACCOUNTS_BEFORE_PRUNE = 10_000;
const STALE_FREE_ACCOUNT_DAYS = 7;

export function getUtcDayKey(nowMs = Date.now()) {
  return new Date(nowMs).toISOString().slice(0, 10);
}

export function getNextUtcResetIso(nowMs = Date.now()) {
  const d = new Date(nowMs);
  const nextMidnightMs = Date.UTC(d.getUTCFullYear(), d.getUTCMonth(), d.getUTCDate() + 1, 0, 0, 0, 0);
  return new Date(nextMidnightMs).toISOString();
}

export function normalizeQuotaSubject(rawSubject) {
  const clean = String(rawSubject || '').trim();
  const digest = crypto
    .createHash('sha256')
    .update(clean || 'anonymous')
    .digest('hex')
    .slice(0, 24);
  return `acct_${digest}`;
}

export function normalizeQuotaTier(rawTier) {
  const upper = String(rawTier || '').trim().toUpperCase();
  return ALLOWED_QUOTA_TIERS.has(upper) ? upper : null;
}

export function isValidQuotaRequestId(requestId) {
  return REQUEST_ID_REGEX.test(String(requestId || '').trim());
}

/**
 * Concurrency-safe, idempotent server-side Free Plan quota & entitlement store.
 *
 * Guarantees:
 * - FREE tier receives 20 daily user-initiated requests shared across all AI modules.
 * - Automatic reset at 00:00:00.000Z UTC each day while preserving conversation/order history.
 * - Paid tiers (PRO / ULTRA) are unlimited, store subscription metadata, and auto-expire to FREE.
 * - 3-state request lifecycle: `reserved` -> `committed` | `released`.
 *   Committed tasks can never be refunded; released tasks cannot be refunded twice.
 */
export function createQuotaStore({
  persistDir = '',
  dailyLimit = DEFAULT_FREE_DAILY_LIMIT,
  now = () => Date.now(),
} = {}) {
  const effectiveDailyLimit =
    Number.isInteger(dailyLimit) && dailyLimit >= 1 ? dailyLimit : DEFAULT_FREE_DAILY_LIMIT;
  const accounts = new Map();

  let storeFilePath = null;
  if (persistDir) {
    const resolvedBase = path.resolve(persistDir);
    fs.mkdirSync(resolvedBase, { recursive: true });
    const candidate = path.resolve(resolvedBase, 'neon-quota-store.json');
    if (!candidate.startsWith(resolvedBase + path.sep)) {
      throw new Error('Resolved quota store path escapes base directory.');
    }
    storeFilePath = candidate;
    hydrate();
  }

  function hydrate() {
    if (!storeFilePath || !fs.existsSync(storeFilePath)) return;
    const raw = fs.readFileSync(storeFilePath, 'utf8');
    if (!raw.trim()) return;
    const parsed = JSON.parse(raw);
    for (const [subjectKey, entry] of Object.entries(parsed.accounts || {})) {
      if (!entry || typeof entry !== 'object') continue;
      const tier = normalizeQuotaTier(entry.tier) || 'FREE';
      const dayKey = typeof entry.dayKey === 'string' ? entry.dayKey : getUtcDayKey(now());
      const used = Number.isInteger(entry.used) && entry.used >= 0 ? entry.used : 0;
      const requests = {};
      if (entry.requests && typeof entry.requests === 'object') {
        for (const [reqId, rec] of Object.entries(entry.requests)) {
          if (
            rec &&
            typeof rec === 'object' &&
            (rec.status === 'reserved' || rec.status === 'committed' || rec.status === 'released')
          ) {
            requests[reqId] = {
              module: String(rec.module || 'general').slice(0, 48),
              status: rec.status,
              atIso: String(rec.atIso || ''),
            };
          }
        }
      }
      accounts.set(subjectKey, {
        tier,
        dayKey,
        used,
        requests,
        subscriptionId: typeof entry.subscriptionId === 'string' ? entry.subscriptionId : '',
        subscriptionStatus: typeof entry.subscriptionStatus === 'string' ? entry.subscriptionStatus : '',
        currentPeriodEndIso: typeof entry.currentPeriodEndIso === 'string' ? entry.currentPeriodEndIso : '',
      });
    }
  }

  function pruneStaleAccounts(currentMs) {
    if (accounts.size <= MAX_ACCOUNTS_BEFORE_PRUNE) return;
    const cutoffMs = currentMs - STALE_FREE_ACCOUNT_DAYS * 86_400_000;
    for (const [key, entry] of accounts.entries()) {
      if (accounts.size <= MAX_ACCOUNTS_BEFORE_PRUNE) break;
      if (entry.tier !== 'FREE' || entry.subscriptionId) continue;
      const dayMs = Date.parse(`${entry.dayKey}T00:00:00.000Z`);
      if (Number.isFinite(dayMs) && dayMs < cutoffMs) {
        accounts.delete(key);
      }
    }
  }

  function persist() {
    if (!storeFilePath) return;
    pruneStaleAccounts(now());
    const serializedAccounts = {};
    for (const [subjectKey, entry] of accounts.entries()) {
      serializedAccounts[subjectKey] = {
        tier: entry.tier,
        dayKey: entry.dayKey,
        used: entry.used,
        requests: entry.requests,
        ...(entry.subscriptionId ? { subscriptionId: entry.subscriptionId } : {}),
        ...(entry.subscriptionStatus ? { subscriptionStatus: entry.subscriptionStatus } : {}),
        ...(entry.currentPeriodEndIso ? { currentPeriodEndIso: entry.currentPeriodEndIso } : {}),
      };
    }
    const snapshot = JSON.stringify(
      {
        version: 2,
        savedAt: new Date(now()).toISOString(),
        accounts: serializedAccounts,
      },
      null,
      2
    );
    const tmpPath = `${storeFilePath}.${process.pid}.${now()}.${crypto.randomBytes(4).toString('hex')}.tmp`;
    fs.writeFileSync(tmpPath, snapshot, { encoding: 'utf8', mode: 0o600 });
    fs.renameSync(tmpPath, storeFilePath);
  }

  function applyEntitlementExpiry(entry, currentMs) {
    if (entry.tier === 'FREE') return false;
    const endMs = entry.currentPeriodEndIso ? Date.parse(entry.currentPeriodEndIso) : NaN;
    if (Number.isFinite(endMs) && endMs <= currentMs) {
      entry.tier = 'FREE';
      entry.subscriptionStatus = 'expired';
      return true;
    }
    if (
      entry.subscriptionStatus === 'canceled' ||
      entry.subscriptionStatus === 'unpaid' ||
      entry.subscriptionStatus === 'incomplete_expired'
    ) {
      entry.tier = 'FREE';
      return true;
    }
    return false;
  }

  function getOrRollDayEntry(rawSubject, { create = true } = {}) {
    const subjectKey = normalizeQuotaSubject(rawSubject);
    const currentMs = now();
    const todayKey = getUtcDayKey(currentMs);
    let entry = accounts.get(subjectKey);
    let changed = false;

    if (!entry) {
      entry = {
        tier: 'FREE',
        dayKey: todayKey,
        used: 0,
        requests: {},
        subscriptionId: '',
        subscriptionStatus: '',
        currentPeriodEndIso: '',
      };
      if (create) {
        accounts.set(subjectKey, entry);
        changed = true;
      }
      return { subjectKey, entry, changed, currentMs };
    }

    if (applyEntitlementExpiry(entry, currentMs)) {
      changed = true;
    }

    if (entry.dayKey !== todayKey) {
      // Automatic daily reset at UTC day boundary; preserve account tier & subscription metadata.
      entry = {
        tier: entry.tier,
        dayKey: todayKey,
        used: 0,
        requests: {},
        subscriptionId: entry.subscriptionId || '',
        subscriptionStatus: entry.subscriptionStatus || '',
        currentPeriodEndIso: entry.currentPeriodEndIso || '',
      };
      accounts.set(subjectKey, entry);
      changed = true;
    }

    return { subjectKey, entry, changed, currentMs };
  }

  function buildStatus(entry, currentMs) {
    const isFree = entry.tier === 'FREE';
    const limit = isFree ? effectiveDailyLimit : null;
    const used = entry.used;
    const remaining = isFree ? Math.max(0, effectiveDailyLimit - entry.used) : null;
    return {
      tier: entry.tier,
      dayKeyUtc: entry.dayKey,
      dailyLimit: limit,
      used,
      remaining,
      exhausted: isFree && entry.used >= effectiveDailyLimit,
      resetAtIso: getNextUtcResetIso(currentMs),
      enforcedByServer: true,
      ...(entry.subscriptionStatus ? { subscriptionStatus: entry.subscriptionStatus } : {}),
      ...(entry.currentPeriodEndIso ? { currentPeriodEndIso: entry.currentPeriodEndIso } : {}),
    };
  }

  function getStatus(rawSubject) {
    const { entry, changed, currentMs } = getOrRollDayEntry(rawSubject, { create: false });
    if (changed && storeFilePath) {
      persist();
    }
    return buildStatus(entry, currentMs);
  }

  function consumeRequest({ rawSubject, requestId, module = 'general' } = {}) {
    const cleanRequestId = String(requestId || '').trim();
    if (!isValidQuotaRequestId(cleanRequestId)) {
      return {
        allowed: false,
        code: 'INVALID_REQUEST_ID',
        error: 'A valid requestId (4-96 safe characters) is required.',
      };
    }

    const cleanModule = String(module || 'general').trim().slice(0, 48) || 'general';
    const { entry, changed, currentMs } = getOrRollDayEntry(rawSubject, { create: true });
    const existing = entry.requests[cleanRequestId];

    // Paid tiers remain unlimited and unaffected.
    if (entry.tier !== 'FREE') {
      if (changed) persist();
      return {
        allowed: true,
        duplicate: Boolean(existing),
        charged: false,
        status: buildStatus(entry, currentMs),
      };
    }

    // Idempotent hit: already counted for this task / internal agent delegation.
    if (existing?.status === 'reserved' || existing?.status === 'committed') {
      if (changed) persist();
      return {
        allowed: true,
        duplicate: true,
        charged: false,
        status: buildStatus(entry, currentMs),
      };
    }

    // Enforce strict server-side limit (20/day on FREE).
    if (entry.used >= effectiveDailyLimit) {
      if (changed) persist();
      const status = buildStatus(entry, currentMs);
      return {
        allowed: false,
        duplicate: false,
        charged: false,
        code: 'FREE_QUOTA_EXCEEDED',
        error: `Free Plan daily limit reached (${effectiveDailyLimit}/${effectiveDailyLimit}). Conversations are saved; your quota resets at ${status.resetAtIso}.`,
        status,
      };
    }

    entry.used += 1;
    entry.requests[cleanRequestId] = {
      module: cleanModule,
      status: 'reserved',
      atIso: new Date(currentMs).toISOString(),
    };
    pruneReleasedRequests(entry);
    persist();

    return {
      allowed: true,
      duplicate: false,
      charged: true,
      status: buildStatus(entry, currentMs),
    };
  }

  function pruneReleasedRequests(entry, maxEntries = 200) {
    const keys = Object.keys(entry.requests);
    if (keys.length <= maxEntries) return;
    const released = keys
      .filter((k) => entry.requests[k]?.status === 'released')
      .sort((a, b) => String(entry.requests[a]?.atIso || '').localeCompare(String(entry.requests[b]?.atIso || '')));
    const excess = keys.length - maxEntries;
    for (let i = 0; i < Math.min(excess, released.length); i++) {
      delete entry.requests[released[i]];
    }
  }

  function commitRequest({ rawSubject, requestId } = {}) {
    const cleanRequestId = String(requestId || '').trim();
    const { entry, changed, currentMs } = getOrRollDayEntry(rawSubject, { create: false });
    if (!cleanRequestId) {
      if (changed) persist();
      return { committed: false, status: buildStatus(entry, currentMs) };
    }
    const existing = entry.requests[cleanRequestId];
    if (!existing) {
      if (changed) persist();
      return { committed: false, code: 'REQUEST_NOT_FOUND', status: buildStatus(entry, currentMs) };
    }
    if (existing.status === 'committed') {
      if (changed) persist();
      return { committed: true, alreadyCommitted: true, status: buildStatus(entry, currentMs) };
    }
    if (existing.status !== 'reserved') {
      if (changed) persist();
      return { committed: false, code: 'REQUEST_ALREADY_RELEASED', status: buildStatus(entry, currentMs) };
    }
    existing.status = 'committed';
    existing.atIso = new Date(currentMs).toISOString();
    persist();
    return { committed: true, status: buildStatus(entry, currentMs) };
  }

  function releaseRequest({ rawSubject, requestId } = {}) {
    const cleanRequestId = String(requestId || '').trim();
    const { entry, changed, currentMs } = getOrRollDayEntry(rawSubject, { create: false });
    if (!cleanRequestId) {
      if (changed) persist();
      return { released: false, status: buildStatus(entry, currentMs) };
    }

    const existing = entry.requests[cleanRequestId];
    if (!existing) {
      if (changed) persist();
      return { released: false, code: 'REQUEST_NOT_FOUND', status: buildStatus(entry, currentMs) };
    }
    if (existing.status === 'committed') {
      if (changed) persist();
      return { released: false, code: 'REQUEST_ALREADY_COMMITTED', status: buildStatus(entry, currentMs) };
    }
    if (existing.status !== 'reserved') {
      if (changed) persist();
      return { released: false, code: 'REQUEST_ALREADY_RELEASED', status: buildStatus(entry, currentMs) };
    }

    existing.status = 'released';
    existing.atIso = new Date(currentMs).toISOString();
    if (entry.used > 0) {
      entry.used -= 1;
    }
    pruneReleasedRequests(entry);
    persist();
    return { released: true, status: buildStatus(entry, currentMs) };
  }

  function setTier({ rawSubject, tier } = {}) {
    const normalizedTier = normalizeQuotaTier(tier);
    if (!normalizedTier) {
      return { error: 'tier must be FREE, PRO, or ULTRA.' };
    }
    const { entry, currentMs } = getOrRollDayEntry(rawSubject, { create: true });
    entry.tier = normalizedTier;
    if (normalizedTier === 'FREE') {
      entry.subscriptionId = '';
      entry.subscriptionStatus = 'downgraded';
      entry.currentPeriodEndIso = '';
    }
    persist();
    return { status: buildStatus(entry, currentMs) };
  }

  function setEntitlement({
    rawSubject = '',
    accountKey = '',
    tier,
    subscriptionId = '',
    subscriptionStatus = 'active',
    currentPeriodEndIso = '',
  } = {}) {
    const normalizedTier = normalizeQuotaTier(tier);
    if (!normalizedTier) {
      return { error: 'tier must be FREE, PRO, or ULTRA.' };
    }
    const currentMs = now();
    const todayKey = getUtcDayKey(currentMs);
    const subjectKey = accountKey ? String(accountKey).trim() : normalizeQuotaSubject(rawSubject);
    let entry = accounts.get(subjectKey);
    if (!entry) {
      entry = {
        tier: 'FREE',
        dayKey: todayKey,
        used: 0,
        requests: {},
        subscriptionId: '',
        subscriptionStatus: '',
        currentPeriodEndIso: '',
      };
      accounts.set(subjectKey, entry);
    } else if (entry.dayKey !== todayKey) {
      entry = {
        tier: entry.tier,
        dayKey: todayKey,
        used: 0,
        requests: {},
        subscriptionId: entry.subscriptionId || '',
        subscriptionStatus: entry.subscriptionStatus || '',
        currentPeriodEndIso: entry.currentPeriodEndIso || '',
      };
      accounts.set(subjectKey, entry);
    }
    entry.subscriptionId = String(subscriptionId || '').trim().slice(0, 128);
    entry.subscriptionStatus = String(subscriptionStatus || '').trim().toLowerCase().slice(0, 48);
    entry.currentPeriodEndIso = String(currentPeriodEndIso || '').trim().slice(0, 48);
    const activeStatuses = new Set(['active', 'trialing']);
    const endMs = entry.currentPeriodEndIso ? Date.parse(entry.currentPeriodEndIso) : NaN;
    const isExpired = Number.isFinite(endMs) && endMs <= currentMs;
    if (normalizedTier === 'FREE' || isExpired || (entry.subscriptionStatus && !activeStatuses.has(entry.subscriptionStatus))) {
      entry.tier = 'FREE';
    } else {
      entry.tier = normalizedTier;
    }
    persist();
    return { status: buildStatus(entry, currentMs) };
  }

  function findAccountKeyBySubscriptionId(subscriptionId) {
    const cleanId = String(subscriptionId || '').trim();
    if (!cleanId) return '';
    for (const [subjectKey, entry] of accounts.entries()) {
      if (entry.subscriptionId === cleanId) return subjectKey;
    }
    return '';
  }

  function flush() {
    persist();
  }

  return {
    getStatus,
    consumeRequest,
    commitRequest,
    releaseRequest,
    setTier,
    setEntitlement,
    findAccountKeyBySubscriptionId,
    flush,
    dailyLimit: effectiveDailyLimit,
    storeFilePath,
  };
}
