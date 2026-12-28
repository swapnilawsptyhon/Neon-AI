import fs from 'node:fs';
import path from 'node:path';
import {
  DEFAULT_FREE_DAILY_LIMIT,
  getNextUtcResetIso,
  getUtcDayKey,
  isValidQuotaRequestId,
  normalizeQuotaSubject,
  normalizeQuotaTier,
} from './quota.mjs';

const ACTIVE_SUB_STATUSES = new Set(['active', 'trialing']);
const NON_ACTIVE_SUB_STATUSES = new Set(['canceled', 'unpaid', 'incomplete_expired']);
const DEFAULT_MAX_PROCESSED_EVENTS = 25_000;
const DEFAULT_MAX_REVOKED = 100_000;
const DEFAULT_FALLBACK_TTL_SECONDS = 86_400;

/**
 * One-time idempotent migration from legacy JSON files into the ACID SQLite database.
 * Only imports a table when that table is currently empty, so restarts never overwrite SQLite state.
 */
export function migrateLegacyJsonIntoSqlite(sqliteHandle, persistDir, { now = () => Date.now() } = {}) {
  const cleanDir = String(persistDir || '').trim();
  if (!cleanDir) return { migratedOrders: 0, migratedAccounts: 0, migratedRevoked: 0 };

  let migratedOrders = 0;
  let migratedAccounts = 0;
  let migratedRevoked = 0;
  const nowMs = now();
  const nowSec = Math.floor(nowMs / 1000);

  const flightFile = path.join(cleanDir, 'neon-flight-store.json');
  const orderCount = sqliteHandle.db.prepare('SELECT COUNT(*) AS c FROM orders;').get().c;
  if (orderCount === 0 && fs.existsSync(flightFile)) {
    try {
      const parsed = JSON.parse(fs.readFileSync(flightFile, 'utf8'));
      sqliteHandle.withTransaction((db) => {
        const insOrder = db.prepare(`
          INSERT OR IGNORE INTO orders (
            order_id, idempotency_key, stripe_session_id, duffel_order_id,
            owner_subject, status, issuance_attempt_id, issuing_started_at_iso,
            updated_at_iso, payload_json
          ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?);
        `);
        for (const order of parsed.orders || []) {
          if (!order?.orderId) continue;
          insOrder.run(
            order.orderId,
            order.idempotencyKey || null,
            order.stripeSessionId || null,
            order.duffelOrderId || null,
            order.ownerSubject || '',
            order.status || '',
            order.issuanceAttemptId || '',
            order.issuingStartedAtIso || '',
            order.updatedAtIso || new Date(nowMs).toISOString(),
            JSON.stringify(order)
          );
          migratedOrders += 1;
        }
        const insEv = db.prepare(
          'INSERT OR IGNORE INTO processed_events (event_id, processed_at_ms) VALUES (?, ?);'
        );
        for (const eventId of parsed.processedEvents || []) {
          if (typeof eventId === 'string' && eventId) {
            insEv.run(eventId, nowMs);
          }
        }
      });
    } catch {
      // Leave legacy file untouched on malformed JSON
    }
  }

  const quotaFile = path.join(cleanDir, 'neon-quota-store.json');
  const acctCount = sqliteHandle.db.prepare('SELECT COUNT(*) AS c FROM quota_accounts;').get().c;
  if (acctCount === 0 && fs.existsSync(quotaFile)) {
    try {
      const parsed = JSON.parse(fs.readFileSync(quotaFile, 'utf8'));
      const todayKey = getUtcDayKey(nowMs);
      sqliteHandle.withTransaction((db) => {
        const insAcct = db.prepare(`
          INSERT OR IGNORE INTO quota_accounts (
            subject_key, tier, day_key, used, subscription_id,
            subscription_status, current_period_end_iso, updated_at_ms
          ) VALUES (?, ?, ?, ?, ?, ?, ?, ?);
        `);
        const insReq = db.prepare(`
          INSERT OR IGNORE INTO quota_requests (
            subject_key, request_id, day_key, status, module, at_iso
          ) VALUES (?, ?, ?, ?, ?, ?);
        `);
        const entries = parsed?.accounts && typeof parsed.accounts === 'object' ? parsed.accounts : {};
        for (const [subjectKey, entry] of Object.entries(entries)) {
          if (!subjectKey || !entry || typeof entry !== 'object') continue;
          const dayKey = String(entry.dayKey || todayKey);
          insAcct.run(
            subjectKey,
            normalizeQuotaTier(entry.tier) || 'FREE',
            dayKey,
            Math.max(0, Math.trunc(Number(entry.used) || 0)),
            String(entry.subscriptionId || ''),
            String(entry.subscriptionStatus || ''),
            String(entry.currentPeriodEndIso || ''),
            nowMs
          );
          const reqs = entry.requests && typeof entry.requests === 'object' ? entry.requests : {};
          for (const [reqId, meta] of Object.entries(reqs)) {
            if (!reqId || !meta || typeof meta !== 'object') continue;
            insReq.run(
              subjectKey,
              reqId,
              dayKey,
              String(meta.status || 'committed'),
              String(meta.module || 'general'),
              String(meta.atIso || new Date(nowMs).toISOString())
            );
          }
          migratedAccounts += 1;
        }
      });
    } catch {
      // Leave legacy file untouched on malformed JSON
    }
  }

  const revFile = path.join(cleanDir, 'neon-revoked-jtis.json');
  const revCount = sqliteHandle.db.prepare('SELECT COUNT(*) AS c FROM revoked_jtis;').get().c;
  if (revCount === 0 && fs.existsSync(revFile)) {
    try {
      const parsed = JSON.parse(fs.readFileSync(revFile, 'utf8'));
      const mapObj = parsed?.revoked && typeof parsed.revoked === 'object' ? parsed.revoked : {};
      sqliteHandle.withTransaction((db) => {
        const insRev = db.prepare(
          'INSERT OR IGNORE INTO revoked_jtis (jti, expires_at_sec) VALUES (?, ?);'
        );
        for (const [jti, exp] of Object.entries(mapObj)) {
          const expSec = Number(exp);
          if (jti && Number.isFinite(expSec) && expSec > nowSec) {
            insRev.run(jti, Math.trunc(expSec));
            migratedRevoked += 1;
          }
        }
      });
    } catch {
      // Leave legacy file untouched on malformed JSON
    }
  }

  return { migratedOrders, migratedAccounts, migratedRevoked };
}

/**
 * ACID SQLite-backed flight order & webhook idempotency store matching `createOrderStore`.
 */
export function createSqliteOrderStore(
  sqliteHandle,
  {
    offerCacheTtlMs = 15 * 60 * 1000,
    maxCachedOffers = 500,
    maxProcessedEvents = DEFAULT_MAX_PROCESSED_EVENTS,
    now = () => Date.now(),
  } = {}
) {
  const { db, withTransaction } = sqliteHandle;
  const offerCache = new Map();

  function parseRow(row) {
    if (!row?.payload_json) return null;
    try {
      return JSON.parse(row.payload_json);
    } catch {
      return null;
    }
  }

  function cacheOffer(internalOffer) {
    if (!internalOffer || !internalOffer.offerId) return;
    if (offerCache.has(internalOffer.offerId)) offerCache.delete(internalOffer.offerId);
    offerCache.set(internalOffer.offerId, { offer: internalOffer, cachedAtMs: now() });
    if (offerCache.size > maxCachedOffers) {
      const current = now();
      for (const [id, entry] of offerCache.entries()) {
        if (current - entry.cachedAtMs > offerCacheTtlMs) offerCache.delete(id);
      }
      while (offerCache.size > maxCachedOffers) {
        const oldest = offerCache.keys().next().value;
        if (oldest === undefined) break;
        offerCache.delete(oldest);
      }
    }
  }

  function getCachedOffer(offerId) {
    const entry = offerCache.get(offerId);
    if (!entry) return null;
    if (now() - entry.cachedAtMs > offerCacheTtlMs) {
      offerCache.delete(offerId);
      return null;
    }
    if (entry.offer.expiresAtIso) {
      const expiresMs = Date.parse(entry.offer.expiresAtIso);
      if (Number.isFinite(expiresMs) && expiresMs <= now()) {
        offerCache.delete(offerId);
        return null;
      }
    }
    return entry.offer;
  }

  function saveOrder(order) {
    const updated = { ...order, updatedAtIso: new Date(now()).toISOString() };
    db.prepare(`
      INSERT INTO orders (
        order_id, idempotency_key, stripe_session_id, duffel_order_id,
        owner_subject, status, issuance_attempt_id, issuing_started_at_iso,
        updated_at_iso, payload_json
      ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
      ON CONFLICT(order_id) DO UPDATE SET
        idempotency_key = excluded.idempotency_key,
        stripe_session_id = excluded.stripe_session_id,
        duffel_order_id = excluded.duffel_order_id,
        owner_subject = excluded.owner_subject,
        status = excluded.status,
        issuance_attempt_id = excluded.issuance_attempt_id,
        issuing_started_at_iso = excluded.issuing_started_at_iso,
        updated_at_iso = excluded.updated_at_iso,
        payload_json = excluded.payload_json;
    `).run(
      updated.orderId,
      updated.idempotencyKey || null,
      updated.stripeSessionId || null,
      updated.duffelOrderId || null,
      updated.ownerSubject || '',
      updated.status || '',
      updated.issuanceAttemptId || '',
      updated.issuingStartedAtIso || '',
      updated.updatedAtIso,
      JSON.stringify(updated)
    );
    return updated;
  }

  function getOrder(orderId) {
    if (!orderId) return null;
    return parseRow(db.prepare('SELECT payload_json FROM orders WHERE order_id = ?;').get(orderId));
  }

  function getOrderByIdempotencyKey(key) {
    if (!key) return null;
    return parseRow(db.prepare('SELECT payload_json FROM orders WHERE idempotency_key = ?;').get(key));
  }

  function getOrderByStripeSessionId(sessionId) {
    if (!sessionId) return null;
    return parseRow(db.prepare('SELECT payload_json FROM orders WHERE stripe_session_id = ?;').get(sessionId));
  }

  function getOrderByDuffelOrderId(duffelOrderId) {
    if (!duffelOrderId) return null;
    return parseRow(db.prepare('SELECT payload_json FROM orders WHERE duffel_order_id = ?;').get(duffelOrderId));
  }

  function hasProcessedEvent(eventId) {
    if (!eventId) return false;
    return Boolean(db.prepare('SELECT 1 FROM processed_events WHERE event_id = ?;').get(eventId));
  }

  function markEventProcessed(eventId) {
    if (!eventId) return;
    withTransaction(() => {
      db.prepare('INSERT OR IGNORE INTO processed_events (event_id, processed_at_ms) VALUES (?, ?);').run(
        eventId,
        now()
      );
      const count = db.prepare('SELECT COUNT(*) AS c FROM processed_events;').get().c;
      if (count > maxProcessedEvents) {
        const overflow = count - maxProcessedEvents;
        db.prepare(`
          DELETE FROM processed_events WHERE event_id IN (
            SELECT event_id FROM processed_events ORDER BY processed_at_ms ASC LIMIT ?
          );
        `).run(overflow);
      }
    });
  }

  function claimOrderForIssuance(orderId, attemptId, staleAfterMs = 2 * 60_000) {
    return withTransaction(() => {
      const row = db.prepare('SELECT payload_json FROM orders WHERE order_id = ?;').get(orderId);
      const order = parseRow(row);
      if (!order) return { claimed: false, reason: 'NOT_FOUND', order: null };
      if (order.status === 'TICKETED') {
        return { claimed: false, reason: 'ALREADY_TICKETED', order };
      }
      const currentMs = now();
      const existingClaimMs = order.issuingStartedAtIso ? Date.parse(order.issuingStartedAtIso) : NaN;
      if (
        order.issuanceAttemptId &&
        order.issuanceAttemptId !== attemptId &&
        Number.isFinite(existingClaimMs) &&
        currentMs - existingClaimMs < staleAfterMs
      ) {
        return { claimed: false, reason: 'IN_PROGRESS', order };
      }
      const updated = saveOrder({
        ...order,
        issuanceAttemptId: attemptId,
        issuingStartedAtIso: new Date(currentMs).toISOString(),
      });
      return { claimed: true, reason: 'CLAIMED', order: updated };
    });
  }

  function releaseOrderIssuanceClaim(orderId, attemptId) {
    return withTransaction(() => {
      const order = getOrder(orderId);
      if (!order || order.issuanceAttemptId !== attemptId) return order || null;
      return saveOrder({
        ...order,
        issuanceAttemptId: '',
        issuingStartedAtIso: '',
      });
    });
  }

  function listOrders() {
    return db
      .prepare('SELECT payload_json FROM orders ORDER BY updated_at_iso DESC;')
      .all()
      .map(parseRow)
      .filter(Boolean);
  }

  return {
    cacheOffer,
    getCachedOffer,
    saveOrder,
    getOrder,
    getOrderByIdempotencyKey,
    getOrderByStripeSessionId,
    getOrderByDuffelOrderId,
    claimOrderForIssuance,
    releaseOrderIssuanceClaim,
    hasProcessedEvent,
    markEventProcessed,
    listOrders,
    flush() {},
    storeFilePath: sqliteHandle.dbFilePath,
    storageEngine: 'sqlite',
  };
}

/**
 * ACID SQLite-backed unified 20/UTC-day Free Plan quota & subscription entitlement store.
 */
export function createSqliteQuotaStore(
  sqliteHandle,
  {
    dailyLimit = DEFAULT_FREE_DAILY_LIMIT,
    now = () => Date.now(),
  } = {}
) {
  const { db, withTransaction } = sqliteHandle;
  const effectiveDailyLimit =
    Number.isInteger(dailyLimit) && dailyLimit >= 1 ? dailyLimit : DEFAULT_FREE_DAILY_LIMIT;

  function buildStatus(entry, currentMs) {
    const tier = normalizeQuotaTier(entry.tier) || 'FREE';
    const isUnlimited = tier !== 'FREE';
    const limit = isUnlimited ? null : effectiveDailyLimit;
    const used = isUnlimited ? 0 : Math.min(Math.max(0, Number(entry.used) || 0), effectiveDailyLimit);
    const remaining = isUnlimited ? null : Math.max(0, effectiveDailyLimit - used);
    return {
      tier,
      dailyLimit: limit,
      used,
      remaining,
      usedToday: used,
      remainingToday: remaining,
      dayKeyUtc: entry.day_key || getUtcDayKey(currentMs),
      resetAtIso: getNextUtcResetIso(currentMs),
      subscriptionStatus: entry.subscription_status || '',
      currentPeriodEndIso: entry.current_period_end_iso || '',
      exhausted: !isUnlimited && used >= effectiveDailyLimit,
      storageEngine: 'sqlite',
    };
  }

  function applyExpiry(entry, currentMs) {
    if (entry.tier === 'FREE') return false;
    const endMs = entry.current_period_end_iso ? Date.parse(entry.current_period_end_iso) : NaN;
    if (Number.isFinite(endMs) && endMs <= currentMs) {
      entry.tier = 'FREE';
      entry.subscription_status = 'expired';
      return true;
    }
    if (NON_ACTIVE_SUB_STATUSES.has(entry.subscription_status)) {
      entry.tier = 'FREE';
      return true;
    }
    return false;
  }

  function getOrRollEntry(subjectKey, { create = true } = {}) {
    const currentMs = now();
    const todayKey = getUtcDayKey(currentMs);
    let entry = db.prepare('SELECT * FROM quota_accounts WHERE subject_key = ?;').get(subjectKey);

    if (!entry) {
      entry = {
        subject_key: subjectKey,
        tier: 'FREE',
        day_key: todayKey,
        used: 0,
        subscription_id: '',
        subscription_status: '',
        current_period_end_iso: '',
        updated_at_ms: currentMs,
      };
      if (create) {
        db.prepare(`
          INSERT INTO quota_accounts (
            subject_key, tier, day_key, used, subscription_id,
            subscription_status, current_period_end_iso, updated_at_ms
          ) VALUES (?, ?, ?, ?, ?, ?, ?, ?);
        `).run(subjectKey, 'FREE', todayKey, 0, '', '', '', currentMs);
      }
      return { entry, currentMs, todayKey };
    }

    let dirty = applyExpiry(entry, currentMs);
    if (entry.day_key !== todayKey) {
      entry.day_key = todayKey;
      entry.used = 0;
      db.prepare('DELETE FROM quota_requests WHERE subject_key = ? AND day_key != ?;').run(
        subjectKey,
        todayKey
      );
      dirty = true;
    }
    if (dirty) {
      db.prepare(`
        UPDATE quota_accounts
        SET tier = ?, day_key = ?, used = ?, subscription_status = ?, updated_at_ms = ?
        WHERE subject_key = ?;
      `).run(entry.tier, entry.day_key, entry.used, entry.subscription_status, currentMs, subjectKey);
    }
    return { entry, currentMs, todayKey };
  }

  function getStatus(rawSubject) {
    const subjectKey = normalizeQuotaSubject(rawSubject);
    return withTransaction(() => {
      const { entry, currentMs } = getOrRollEntry(subjectKey, { create: false });
      return buildStatus(entry, currentMs);
    });
  }

  function consumeRequest({ rawSubject, requestId, module = 'general' } = {}) {
    const cleanRequestId = String(requestId || '').trim();
    const subjectKey = normalizeQuotaSubject(rawSubject);
    return withTransaction(() => {
      const { entry, currentMs, todayKey } = getOrRollEntry(subjectKey, { create: true });
      if (!isValidQuotaRequestId(cleanRequestId)) {
        return {
          allowed: false,
          code: 'INVALID_REQUEST_ID',
          error: 'requestId must be 4-96 safe characters.',
          status: buildStatus(entry, currentMs),
        };
      }

      if (entry.tier !== 'FREE') {
        return {
          allowed: true,
          charged: false,
          duplicate: false,
          status: buildStatus(entry, currentMs),
        };
      }

      const existing = db
        .prepare('SELECT status FROM quota_requests WHERE subject_key = ? AND request_id = ?;')
        .get(subjectKey, cleanRequestId);
      if (existing) {
        return {
          allowed: true,
          charged: false,
          duplicate: true,
          status: buildStatus(entry, currentMs),
        };
      }

      if (entry.used >= effectiveDailyLimit) {
        const status = buildStatus(entry, currentMs);
        return {
          allowed: false,
          code: 'QUOTA_EXCEEDED',
          error: `Daily Free Plan limit reached (${effectiveDailyLimit}/${effectiveDailyLimit}). Resets automatically at ${status.resetAtIso}.`,
          status,
        };
      }

      entry.used += 1;
      db.prepare('UPDATE quota_accounts SET used = ?, updated_at_ms = ? WHERE subject_key = ?;').run(
        entry.used,
        currentMs,
        subjectKey
      );
      db.prepare(`
        INSERT INTO quota_requests (subject_key, request_id, day_key, status, module, at_iso)
        VALUES (?, ?, ?, 'reserved', ?, ?);
      `).run(
        subjectKey,
        cleanRequestId,
        todayKey,
        String(module || 'general').trim().slice(0, 48),
        new Date(currentMs).toISOString()
      );

      return {
        allowed: true,
        charged: true,
        duplicate: false,
        status: buildStatus(entry, currentMs),
      };
    });
  }

  function commitRequest({ rawSubject, requestId } = {}) {
    const cleanRequestId = String(requestId || '').trim();
    const subjectKey = normalizeQuotaSubject(rawSubject);
    return withTransaction(() => {
      const { entry, currentMs } = getOrRollEntry(subjectKey, { create: false });
      if (!cleanRequestId) {
        return { committed: false, status: buildStatus(entry, currentMs) };
      }
      const existing = db
        .prepare('SELECT status FROM quota_requests WHERE subject_key = ? AND request_id = ?;')
        .get(subjectKey, cleanRequestId);
      if (!existing) {
        return { committed: false, code: 'REQUEST_NOT_FOUND', status: buildStatus(entry, currentMs) };
      }
      if (existing.status === 'committed') {
        return { committed: true, alreadyCommitted: true, status: buildStatus(entry, currentMs) };
      }
      if (existing.status !== 'reserved') {
        return { committed: false, code: 'REQUEST_ALREADY_RELEASED', status: buildStatus(entry, currentMs) };
      }
      db.prepare(
        "UPDATE quota_requests SET status = 'committed', at_iso = ? WHERE subject_key = ? AND request_id = ?;"
      ).run(new Date(currentMs).toISOString(), subjectKey, cleanRequestId);
      return { committed: true, status: buildStatus(entry, currentMs) };
    });
  }

  function releaseRequest({ rawSubject, requestId } = {}) {
    const cleanRequestId = String(requestId || '').trim();
    const subjectKey = normalizeQuotaSubject(rawSubject);
    return withTransaction(() => {
      const { entry, currentMs } = getOrRollEntry(subjectKey, { create: false });
      if (!cleanRequestId) {
        return { released: false, status: buildStatus(entry, currentMs) };
      }
      const existing = db
        .prepare('SELECT status FROM quota_requests WHERE subject_key = ? AND request_id = ?;')
        .get(subjectKey, cleanRequestId);
      if (!existing) {
        return { released: false, code: 'REQUEST_NOT_FOUND', status: buildStatus(entry, currentMs) };
      }
      if (existing.status === 'committed') {
        return { released: false, code: 'REQUEST_ALREADY_COMMITTED', status: buildStatus(entry, currentMs) };
      }
      if (existing.status !== 'reserved') {
        return { released: false, code: 'REQUEST_ALREADY_RELEASED', status: buildStatus(entry, currentMs) };
      }
      db.prepare(
        "UPDATE quota_requests SET status = 'released', at_iso = ? WHERE subject_key = ? AND request_id = ?;"
      ).run(new Date(currentMs).toISOString(), subjectKey, cleanRequestId);
      if (entry.used > 0) {
        entry.used -= 1;
        db.prepare('UPDATE quota_accounts SET used = ?, updated_at_ms = ? WHERE subject_key = ?;').run(
          entry.used,
          currentMs,
          subjectKey
        );
      }
      return { released: true, status: buildStatus(entry, currentMs) };
    });
  }

  function setTier({ rawSubject, tier } = {}) {
    const normalizedTier = normalizeQuotaTier(tier);
    if (!normalizedTier) {
      return { error: 'tier must be FREE, PRO, or ULTRA.' };
    }
    const subjectKey = normalizeQuotaSubject(rawSubject);
    return withTransaction(() => {
      const { entry, currentMs } = getOrRollEntry(subjectKey, { create: true });
      entry.tier = normalizedTier;
      if (normalizedTier === 'FREE') {
        entry.subscription_id = '';
        entry.subscription_status = 'downgraded';
        entry.current_period_end_iso = '';
      }
      db.prepare(`
        UPDATE quota_accounts
        SET tier = ?, subscription_id = ?, subscription_status = ?, current_period_end_iso = ?, updated_at_ms = ?
        WHERE subject_key = ?;
      `).run(
        entry.tier,
        entry.subscription_id,
        entry.subscription_status,
        entry.current_period_end_iso,
        currentMs,
        subjectKey
      );
      return { status: buildStatus(entry, currentMs) };
    });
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
    const subjectKey = accountKey ? String(accountKey).trim() : normalizeQuotaSubject(rawSubject);
    return withTransaction(() => {
      const { entry, currentMs } = getOrRollEntry(subjectKey, { create: true });
      entry.subscription_id = String(subscriptionId || '').trim().slice(0, 128);
      entry.subscription_status = String(subscriptionStatus || '').trim().toLowerCase().slice(0, 48);
      entry.current_period_end_iso = String(currentPeriodEndIso || '').trim().slice(0, 48);
      const endMs = entry.current_period_end_iso ? Date.parse(entry.current_period_end_iso) : NaN;
      const isExpired = Number.isFinite(endMs) && endMs <= currentMs;
      if (
        normalizedTier === 'FREE' ||
        isExpired ||
        (entry.subscription_status && !ACTIVE_SUB_STATUSES.has(entry.subscription_status))
      ) {
        entry.tier = 'FREE';
      } else {
        entry.tier = normalizedTier;
      }
      db.prepare(`
        UPDATE quota_accounts
        SET tier = ?, subscription_id = ?, subscription_status = ?, current_period_end_iso = ?, updated_at_ms = ?
        WHERE subject_key = ?;
      `).run(
        entry.tier,
        entry.subscription_id,
        entry.subscription_status,
        entry.current_period_end_iso,
        currentMs,
        subjectKey
      );
      return { status: buildStatus(entry, currentMs) };
    });
  }

  function findAccountKeyBySubscriptionId(subscriptionId) {
    const cleanId = String(subscriptionId || '').trim();
    if (!cleanId) return '';
    const row = db
      .prepare('SELECT subject_key FROM quota_accounts WHERE subscription_id = ? LIMIT 1;')
      .get(cleanId);
    return row?.subject_key || '';
  }

  return {
    getStatus,
    consumeRequest,
    commitRequest,
    releaseRequest,
    setTier,
    setEntitlement,
    findAccountKeyBySubscriptionId,
    flush() {},
    dailyLimit: effectiveDailyLimit,
    storeFilePath: sqliteHandle.dbFilePath,
    storageEngine: 'sqlite',
  };
}

/**
 * ACID SQLite-backed session revocation store matching `createRevocationStore`.
 */
export function createSqliteRevocationStore(
  sqliteHandle,
  { maxEntries = DEFAULT_MAX_REVOKED, now = () => Date.now() } = {}
) {
  const { db, withTransaction } = sqliteHandle;

  function pruneExpired(nowSec = Math.floor(now() / 1000)) {
    db.prepare('DELETE FROM revoked_jtis WHERE expires_at_sec <= ?;').run(nowSec);
  }

  function revoke(jti, expiresAtSec = 0) {
    const cleanJti = String(jti || '').trim();
    if (!cleanJti || cleanJti.length > 128) return false;
    const nowSec = Math.floor(now() / 1000);
    const parsedExp = Number(expiresAtSec);
    const safeExp =
      Number.isFinite(parsedExp) && parsedExp > nowSec
        ? Math.trunc(parsedExp)
        : nowSec + DEFAULT_FALLBACK_TTL_SECONDS;
    withTransaction(() => {
      pruneExpired(nowSec);
      db.prepare(`
        INSERT INTO revoked_jtis (jti, expires_at_sec) VALUES (?, ?)
        ON CONFLICT(jti) DO UPDATE SET expires_at_sec = excluded.expires_at_sec;
      `).run(cleanJti, safeExp);
      const count = db.prepare('SELECT COUNT(*) AS c FROM revoked_jtis;').get().c;
      if (count > maxEntries) {
        db.prepare(`
          DELETE FROM revoked_jtis WHERE jti IN (
            SELECT jti FROM revoked_jtis ORDER BY expires_at_sec ASC LIMIT ?
          );
        `).run(count - maxEntries);
      }
    });
    return true;
  }

  function has(jti) {
    const cleanJti = String(jti || '').trim();
    if (!cleanJti) return false;
    const row = db.prepare('SELECT expires_at_sec FROM revoked_jtis WHERE jti = ?;').get(cleanJti);
    if (!row) return false;
    const nowSec = Math.floor(now() / 1000);
    if (Number(row.expires_at_sec) <= nowSec) {
      db.prepare('DELETE FROM revoked_jtis WHERE jti = ?;').run(cleanJti);
      return false;
    }
    return true;
  }

  function size() {
    pruneExpired();
    return db.prepare('SELECT COUNT(*) AS c FROM revoked_jtis;').get().c;
  }

  return {
    revoke,
    has,
    size,
    flush() {},
    storeFilePath: sqliteHandle.dbFilePath,
    storageEngine: 'sqlite',
  };
}
