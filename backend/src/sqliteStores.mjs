import crypto from 'node:crypto';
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
            order_id, idempotency_key, duffel_order_id,
            owner_subject, status, issuance_attempt_id, issuing_started_at_iso,
            updated_at_iso, payload_json
          ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?);
        `);
        for (const order of parsed.orders || []) {
          if (!order?.orderId) continue;
          insOrder.run(
            order.orderId,
            order.idempotencyKey || null,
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
        order_id, idempotency_key, duffel_order_id,
        owner_subject, status, issuance_attempt_id, issuing_started_at_iso,
        updated_at_iso, payload_json
      ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
      ON CONFLICT(order_id) DO UPDATE SET
        idempotency_key = excluded.idempotency_key,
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

export const NEON_PAY_PLAN_PRICES_CENTS = Object.freeze({
  PRO: 1999,
  ULTRA: 4999,
});

export function createSqliteWalletStore(
  sqliteHandle,
  {
    signingSecretProvider = () => '',
    now = () => Date.now(),
  } = {}
) {
  const { db, withTransaction } = sqliteHandle;
  let persistedFallbackKey = null;

  function resolveSigningKey() {
    const configured = String(signingSecretProvider?.() || '').trim();
    if (configured.length >= 16) return configured;
    if (persistedFallbackKey) return persistedFallbackKey;
    const row = db
      .prepare("SELECT value FROM wallet_meta WHERE key = 'wallet_signing_secret';")
      .get();
    if (row?.value && String(row.value).length >= 32) {
      persistedFallbackKey = String(row.value);
      return persistedFallbackKey;
    }
    const generated = crypto.randomBytes(32).toString('hex');
    db.prepare(
      "INSERT INTO wallet_meta (key, value) VALUES ('wallet_signing_secret', ?) ON CONFLICT(key) DO NOTHING;"
    ).run(generated);
    const committed = db
      .prepare("SELECT value FROM wallet_meta WHERE key = 'wallet_signing_secret';")
      .get();
    persistedFallbackKey = String(committed?.value || generated);
    return persistedFallbackKey;
  }

  function signReceipt({ txId, subjectKey, txType, amountCents, balanceAfterCents, createdAtIso }) {
    const payload = `${txId}|${subjectKey}|${txType}|${amountCents}|${balanceAfterCents}|${createdAtIso}`;
    const sig = crypto
      .createHmac('sha256', resolveSigningKey())
      .update(payload)
      .digest('base64url');
    return `NP1.${txId}.${sig}`;
  }

  function verifyReceipt(transactionOrReceipt, { accountKey = '' } = {}) {
    const receiptStr =
      typeof transactionOrReceipt === 'string'
        ? transactionOrReceipt.trim()
        : String(transactionOrReceipt?.receipt || '').trim();
    if (!receiptStr.startsWith('NP1.')) {
      return { valid: false, reason: 'Invalid receipt format.' };
    }
    const parts = receiptStr.split('.');
    if (parts.length !== 3 || !parts[1] || !parts[2]) {
      return { valid: false, reason: 'Malformed receipt token.' };
    }
    const txId = parts[1];
    const row = db
      .prepare(
        'SELECT tx_id, subject_key, tx_type, amount_cents, balance_after_cents, description, receipt_sig, created_at_iso FROM wallet_transactions WHERE tx_id = ?;'
      )
      .get(txId);
    if (!row) {
      return { valid: false, reason: 'Receipt transaction not found.' };
    }
    if (accountKey && row.subject_key !== resolveWalletSubjectKey(accountKey)) {
      return { valid: false, reason: 'Receipt belongs to a different wallet account.' };
    }
    const expected = signReceipt({
      txId: String(row.tx_id),
      subjectKey: String(row.subject_key),
      txType: String(row.tx_type),
      amountCents: Number(row.amount_cents),
      balanceAfterCents: Number(row.balance_after_cents),
      createdAtIso: String(row.created_at_iso),
    });
    const a = Buffer.from(receiptStr, 'utf8');
    const b = Buffer.from(expected, 'utf8');
    const valid = a.length === b.length && crypto.timingSafeEqual(a, b);
    return valid
      ? {
          valid: true,
          txId: String(row.tx_id),
          accountKey: String(row.subject_key),
          transaction: formatTx(row),
        }
      : { valid: false, reason: 'Receipt HMAC signature mismatch.' };
  }

  function hashVoucherCode(rawCode) {
    const normalized = String(rawCode || '')
      .trim()
      .toUpperCase()
      .replace(/\s+/g, '');
    return crypto.createHash('sha256').update(`neon_voucher:${normalized}`).digest('hex');
  }

  function formatTx(row) {
    if (!row) return null;
    return {
      txId: String(row.tx_id),
      type: String(row.tx_type),
      amountCents: Number(row.amount_cents),
      balanceAfterCents: Number(row.balance_after_cents),
      description: String(row.description),
      receipt: String(row.receipt_sig),
      createdAtIso: String(row.created_at_iso),
    };
  }

  const WALLET_KEY_REGEX = /^acct_[a-f0-9]{24}$/;
  function resolveWalletSubjectKey(rawInput) {
    const clean = String(rawInput || '').trim();
    if (WALLET_KEY_REGEX.test(clean)) return clean;
    return normalizeQuotaSubject(clean);
  }

  function formatFundingRequest(row) {
    if (!row) return null;
    return {
      requestId: String(row.request_id),
      accountKey: String(row.subject_key),
      amountCents: Number(row.amount_cents),
      referenceCode: String(row.reference_code),
      note: String(row.note || ''),
      status: String(row.status || 'PENDING'),
      createdAtIso: String(row.created_at_iso),
      resolvedAtIso: String(row.resolved_at_iso || ''),
    };
  }

  function getWallet(rawSubject, { limit = 25 } = {}) {
    const subjectKey = resolveWalletSubjectKey(rawSubject);
    const acct = db
      .prepare('SELECT balance_cents, currency FROM wallet_accounts WHERE subject_key = ?;')
      .get(subjectKey);
    const rows = db
      .prepare(
        'SELECT tx_id, tx_type, amount_cents, balance_after_cents, description, receipt_sig, created_at_iso FROM wallet_transactions WHERE subject_key = ? ORDER BY rowid DESC LIMIT ?;'
      )
      .all(subjectKey, Math.max(1, Math.min(100, Number(limit) || 25)));
    const reqRows = db
      .prepare(
        'SELECT request_id, subject_key, amount_cents, reference_code, note, status, created_at_iso, resolved_at_iso FROM wallet_funding_requests WHERE subject_key = ? ORDER BY rowid DESC LIMIT 15;'
      )
      .all(subjectKey);
    return {
      accountKey: subjectKey,
      balanceCents: acct ? Number(acct.balance_cents) : 0,
      currency: acct?.currency || 'USD',
      transactions: rows.map(formatTx),
      fundingRequests: reqRows.map(formatFundingRequest),
    };
  }

  function ensureWalletAccountTx(subjectKey, nowMs) {
    db.prepare(`
      INSERT INTO wallet_accounts (subject_key, balance_cents, currency, updated_at_ms)
      VALUES (?, 0, 'USD', ?)
      ON CONFLICT(subject_key) DO NOTHING;
    `).run(subjectKey, nowMs);
    return Number(
      db.prepare('SELECT balance_cents FROM wallet_accounts WHERE subject_key = ?;').get(subjectKey)
        .balance_cents
    );
  }

  function creditWallet({
    rawSubject,
    amountCents,
    description = 'Neon Pay Credit',
    idempotencyKey = '',
  }) {
    const parsedAmount = Math.trunc(Number(amountCents));
    if (!Number.isFinite(parsedAmount) || parsedAmount <= 0 || parsedAmount > 1_000_000) {
      throw new Error('amountCents must be a positive integer between 1 and 1000000.');
    }
    const subjectKey = resolveWalletSubjectKey(rawSubject);
    const cleanIdem = String(idempotencyKey || '').trim().slice(0, 128);
    const cleanDesc = String(description || 'Neon Pay Credit').trim().slice(0, 160);
    const nowMs = now();
    const createdAtIso = new Date(nowMs).toISOString();

    return withTransaction(() => {
      if (cleanIdem) {
        const existing = db
          .prepare(
            'SELECT tx_id, tx_type, amount_cents, balance_after_cents, description, receipt_sig, created_at_iso FROM wallet_transactions WHERE subject_key = ? AND idempotency_key = ?;'
          )
          .get(subjectKey, cleanIdem);
        if (existing) {
          const currentBalance = ensureWalletAccountTx(subjectKey, nowMs);
          return {
            ok: true,
            replayed: true,
            balanceCents: currentBalance,
            currency: 'USD',
            transaction: formatTx(existing),
          };
        }
      }

      const priorBalance = ensureWalletAccountTx(subjectKey, nowMs);
      const nextBalance = priorBalance + parsedAmount;
      const txId = `np_cr_${crypto.randomBytes(8).toString('hex')}`;
      const receipt = signReceipt({
        txId,
        subjectKey,
        txType: 'CREDIT',
        amountCents: parsedAmount,
        balanceAfterCents: nextBalance,
        createdAtIso,
      });

      db.prepare(
        'UPDATE wallet_accounts SET balance_cents = ?, updated_at_ms = ? WHERE subject_key = ?;'
      ).run(nextBalance, nowMs, subjectKey);

      db.prepare(`
        INSERT INTO wallet_transactions (
          tx_id, idempotency_key, subject_key, tx_type, amount_cents,
          balance_after_cents, description, receipt_sig, created_at_iso
        ) VALUES (?, ?, ?, 'CREDIT', ?, ?, ?, ?, ?);
      `).run(txId, cleanIdem, subjectKey, parsedAmount, nextBalance, cleanDesc, receipt, createdAtIso);

      return {
        ok: true,
        replayed: false,
        balanceCents: nextBalance,
        currency: 'USD',
        transaction: {
          txId,
          type: 'CREDIT',
          amountCents: parsedAmount,
          balanceAfterCents: nextBalance,
          description: cleanDesc,
          receipt,
          createdAtIso,
        },
      };
    });
  }

  function chargeWallet({
    rawSubject,
    amountCents,
    description = 'Neon Pay Purchase',
    idempotencyKey = '',
    grantTier = null,
    quotaStore = null,
  }) {
    const parsedAmount = Math.trunc(Number(amountCents));
    if (!Number.isFinite(parsedAmount) || parsedAmount <= 0 || parsedAmount > 1_000_000) {
      throw new Error('amountCents must be a positive integer between 1 and 1000000.');
    }
    const subjectKey = normalizeQuotaSubject(rawSubject);
    const cleanIdem = String(idempotencyKey || '').trim().slice(0, 128);
    const cleanDesc = String(description || 'Neon Pay Purchase').trim().slice(0, 160);
    const nowMs = now();
    const createdAtIso = new Date(nowMs).toISOString();
    const cleanTier = grantTier === 'PRO' || grantTier === 'ULTRA' ? grantTier : null;

    return withTransaction(() => {
      if (cleanIdem) {
        const existing = db
          .prepare(
            'SELECT tx_id, tx_type, amount_cents, balance_after_cents, description, receipt_sig, created_at_iso FROM wallet_transactions WHERE subject_key = ? AND idempotency_key = ?;'
          )
          .get(subjectKey, cleanIdem);
        if (existing) {
          if (
            String(existing.tx_type) !== 'DEBIT' ||
            Number(existing.amount_cents) !== parsedAmount ||
            String(existing.description) !== cleanDesc
          ) {
            return {
              ok: false,
              code: 'IDEMPOTENCY_CONFLICT',
              error: 'Idempotency key was already used with different charge details.',
            };
          }
          const currentBalance = ensureWalletAccountTx(subjectKey, nowMs);
          return {
            ok: true,
            replayed: true,
            balanceCents: currentBalance,
            currency: 'USD',
            transaction: formatTx(existing),
            grantedTier: cleanTier,
          };
        }
      }

      const priorBalance = ensureWalletAccountTx(subjectKey, nowMs);
      if (priorBalance < parsedAmount) {
        return {
          ok: false,
          code: 'INSUFFICIENT_FUNDS',
          balanceCents: priorBalance,
          requiredCents: parsedAmount,
          currency: 'USD',
        };
      }

      const nextBalance = priorBalance - parsedAmount;
      const txId = `np_db_${crypto.randomBytes(8).toString('hex')}`;
      const receipt = signReceipt({
        txId,
        subjectKey,
        txType: 'DEBIT',
        amountCents: parsedAmount,
        balanceAfterCents: nextBalance,
        createdAtIso,
      });

      db.prepare(
        'UPDATE wallet_accounts SET balance_cents = ?, updated_at_ms = ? WHERE subject_key = ?;'
      ).run(nextBalance, nowMs, subjectKey);

      db.prepare(`
        INSERT INTO wallet_transactions (
          tx_id, idempotency_key, subject_key, tx_type, amount_cents,
          balance_after_cents, description, receipt_sig, created_at_iso
        ) VALUES (?, ?, ?, 'DEBIT', ?, ?, ?, ?, ?);
      `).run(txId, cleanIdem, subjectKey, parsedAmount, nextBalance, cleanDesc, receipt, createdAtIso);

      let quotaStatus = null;
      if (cleanTier && quotaStore) {
        const periodEndIso = new Date(nowMs + 30 * 86_400_000).toISOString();
        const updated = quotaStore.setEntitlement({
          accountKey: subjectKey,
          tier: cleanTier,
          subscriptionId: txId,
          subscriptionStatus: 'active',
          currentPeriodEndIso: periodEndIso,
        });
        quotaStatus = updated?.status || null;
      }

      return {
        ok: true,
        replayed: false,
        balanceCents: nextBalance,
        currency: 'USD',
        transaction: {
          txId,
          type: 'DEBIT',
          amountCents: parsedAmount,
          balanceAfterCents: nextBalance,
          description: cleanDesc,
          receipt,
          createdAtIso,
        },
        grantedTier: cleanTier,
        quotaStatus,
      };
    });
  }

  function createVoucher({ code = '', amountCents, label = 'Neon Pay Voucher' } = {}) {
    const parsedAmount = Math.trunc(Number(amountCents));
    if (!Number.isFinite(parsedAmount) || parsedAmount <= 0 || parsedAmount > 1_000_000) {
      throw new Error('Voucher amountCents must be between 1 and 1000000.');
    }
    const cleanCode = String(
      code || `NEON-${crypto.randomBytes(3).toString('hex').toUpperCase()}-${crypto.randomBytes(3).toString('hex').toUpperCase()}`
    )
      .trim()
      .toUpperCase();
    if (cleanCode.length < 8 || cleanCode.length > 64) {
      throw new Error('Voucher code must be 8 to 64 characters.');
    }
    const codeHash = hashVoucherCode(cleanCode);
    const createdAtIso = new Date(now()).toISOString();
    const cleanLabel = String(label || 'Neon Pay Voucher').trim().slice(0, 120);
    withTransaction(() => {
      db.prepare(`
        INSERT INTO wallet_vouchers (code_hash, amount_cents, label, created_at_iso)
        VALUES (?, ?, ?, ?);
      `).run(codeHash, parsedAmount, cleanLabel, createdAtIso);
    });
    return { code: cleanCode, amountCents: parsedAmount, label: cleanLabel, createdAtIso };
  }

  function redeemVoucher({ rawSubject, code }) {
    const cleanCode = String(code || '').trim();
    if (cleanCode.length < 8 || cleanCode.length > 64) {
      return { ok: false, code: 'INVALID_VOUCHER', error: 'Enter a valid Neon Pay voucher code.' };
    }
    const codeHash = hashVoucherCode(cleanCode);
    const subjectKey = normalizeQuotaSubject(rawSubject);
    const nowMs = now();
    const redeemedAtIso = new Date(nowMs).toISOString();

    return withTransaction(() => {
      const voucher = db
        .prepare('SELECT code_hash, amount_cents, label, redeemed_by FROM wallet_vouchers WHERE code_hash = ?;')
        .get(codeHash);
      if (!voucher) {
        return { ok: false, code: 'VOUCHER_NOT_FOUND', error: 'Voucher code was not found.' };
      }
      if (voucher.redeemed_by) {
        return {
          ok: false,
          code: 'VOUCHER_ALREADY_REDEEMED',
          error: 'This voucher code has already been redeemed.',
        };
      }
      db.prepare(
        'UPDATE wallet_vouchers SET redeemed_by = ?, redeemed_at_iso = ? WHERE code_hash = ?;'
      ).run(subjectKey, redeemedAtIso, codeHash);

      const credited = creditWallet({
        rawSubject,
        amountCents: Number(voucher.amount_cents),
        description: `Voucher: ${voucher.label || 'Neon Pay Credit'}`,
        idempotencyKey: `voucher_${codeHash}`,
      });
      return {
        ok: true,
        amountCents: Number(voucher.amount_cents),
        balanceCents: credited.balanceCents,
        currency: 'USD',
        transaction: credited.transaction,
      };
    });
  }

  function transferWallet({
    rawFromSubject,
    rawToSubject,
    amountCents,
    note = '',
    idempotencyKey = '',
  }) {
    const parsedAmount = Math.trunc(Number(amountCents));
    if (!Number.isFinite(parsedAmount) || parsedAmount <= 0 || parsedAmount > 500_000) {
      return { ok: false, code: 'INVALID_AMOUNT', error: 'amountCents must be between 1 and 500000.' };
    }
    const cleanTo = String(rawToSubject || '').trim();
    if (cleanTo.length < 4) {
      return { ok: false, code: 'INVALID_RECIPIENT', error: 'Enter a valid recipient Wallet ID or account.' };
    }
    const fromKey = resolveWalletSubjectKey(rawFromSubject);
    const toKey = resolveWalletSubjectKey(cleanTo);
    if (fromKey === toKey) {
      return { ok: false, code: 'SELF_TRANSFER_NOT_ALLOWED', error: 'Cannot transfer Neon Pay credits to your own wallet.' };
    }
    const cleanIdem = String(idempotencyKey || '').trim().slice(0, 128);
    const cleanNote = String(note || '').trim().slice(0, 120);
    const nowMs = now();
    const createdAtIso = new Date(nowMs).toISOString();

    return withTransaction(() => {
      if (cleanIdem) {
        const existing = db
          .prepare(
            'SELECT tx_id, tx_type, amount_cents, balance_after_cents, description, receipt_sig, created_at_iso FROM wallet_transactions WHERE subject_key = ? AND idempotency_key = ?;'
          )
          .get(fromKey, cleanIdem);
        if (existing) {
          const senderBal = ensureWalletAccountTx(fromKey, nowMs);
          return {
            ok: true,
            replayed: true,
            balanceCents: senderBal,
            currency: 'USD',
            recipientAccountKey: toKey,
            transaction: formatTx(existing),
          };
        }
      }

      const senderPrior = ensureWalletAccountTx(fromKey, nowMs);
      if (senderPrior < parsedAmount) {
        return {
          ok: false,
          code: 'INSUFFICIENT_FUNDS',
          balanceCents: senderPrior,
          requiredCents: parsedAmount,
          currency: 'USD',
          error: 'Insufficient Neon Pay balance for this transfer.',
        };
      }

      const recipientPrior = ensureWalletAccountTx(toKey, nowMs);
      const senderNext = senderPrior - parsedAmount;
      const recipientNext = recipientPrior + parsedAmount;

      const debitTxId = `np_trd_${crypto.randomBytes(8).toString('hex')}`;
      const creditTxId = `np_trc_${crypto.randomBytes(8).toString('hex')}`;
      const debitDesc = cleanNote ? `Sent to ${toKey}: ${cleanNote}` : `Sent to ${toKey}`;
      const creditDesc = cleanNote ? `Received from ${fromKey}: ${cleanNote}` : `Received from ${fromKey}`;

      const debitReceipt = signReceipt({
        txId: debitTxId,
        subjectKey: fromKey,
        txType: 'DEBIT',
        amountCents: parsedAmount,
        balanceAfterCents: senderNext,
        createdAtIso,
      });
      const creditReceipt = signReceipt({
        txId: creditTxId,
        subjectKey: toKey,
        txType: 'CREDIT',
        amountCents: parsedAmount,
        balanceAfterCents: recipientNext,
        createdAtIso,
      });

      db.prepare('UPDATE wallet_accounts SET balance_cents = ?, updated_at_ms = ? WHERE subject_key = ?;')
        .run(senderNext, nowMs, fromKey);
      db.prepare('UPDATE wallet_accounts SET balance_cents = ?, updated_at_ms = ? WHERE subject_key = ?;')
        .run(recipientNext, nowMs, toKey);

      db.prepare(`
        INSERT INTO wallet_transactions (
          tx_id, idempotency_key, subject_key, tx_type, amount_cents,
          balance_after_cents, description, receipt_sig, created_at_iso
        ) VALUES (?, ?, ?, 'DEBIT', ?, ?, ?, ?, ?);
      `).run(debitTxId, cleanIdem, fromKey, parsedAmount, senderNext, debitDesc.slice(0, 160), debitReceipt, createdAtIso);

      db.prepare(`
        INSERT INTO wallet_transactions (
          tx_id, idempotency_key, subject_key, tx_type, amount_cents,
          balance_after_cents, description, receipt_sig, created_at_iso
        ) VALUES (?, ?, ?, 'CREDIT', ?, ?, ?, ?, ?);
      `).run(
        creditTxId,
        cleanIdem ? `xfer_in_${cleanIdem}` : '',
        toKey,
        parsedAmount,
        recipientNext,
        creditDesc.slice(0, 160),
        creditReceipt,
        createdAtIso
      );

      return {
        ok: true,
        replayed: false,
        balanceCents: senderNext,
        currency: 'USD',
        recipientAccountKey: toKey,
        transaction: {
          txId: debitTxId,
          type: 'DEBIT',
          amountCents: parsedAmount,
          balanceAfterCents: senderNext,
          description: debitDesc.slice(0, 160),
          receipt: debitReceipt,
          createdAtIso,
        },
      };
    });
  }

  function createFundingRequest({ rawSubject, amountCents, note = '' }) {
    const parsedAmount = Math.trunc(Number(amountCents));
    if (!Number.isFinite(parsedAmount) || parsedAmount < 100 || parsedAmount > 500_000) {
      return { ok: false, code: 'INVALID_AMOUNT', error: 'Top-up request must be between $1.00 and $5,000.00.' };
    }
    const subjectKey = resolveWalletSubjectKey(rawSubject);
    const cleanNote = String(note || '').trim().slice(0, 140);
    const createdAtIso = new Date(now()).toISOString();

    return withTransaction(() => {
      const openCount = db
        .prepare("SELECT COUNT(*) AS c FROM wallet_funding_requests WHERE subject_key = ? AND status = 'PENDING';")
        .get(subjectKey).c;
      if (openCount >= 5) {
        return {
          ok: false,
          code: 'TOO_MANY_PENDING_REQUESTS',
          error: 'You already have 5 pending top-up requests waiting for approval.',
        };
      }
      const requestId = `npreq_${crypto.randomBytes(8).toString('hex')}`;
      const referenceCode = `NPR-${crypto.randomBytes(3).toString('hex').toUpperCase()}`;
      db.prepare(`
        INSERT INTO wallet_funding_requests (
          request_id, subject_key, amount_cents, reference_code, note, status, created_at_iso, resolved_at_iso
        ) VALUES (?, ?, ?, ?, ?, 'PENDING', ?, '');
      `).run(requestId, subjectKey, parsedAmount, referenceCode, cleanNote, createdAtIso);
      return {
        ok: true,
        request: {
          requestId,
          accountKey: subjectKey,
          amountCents: parsedAmount,
          referenceCode,
          note: cleanNote,
          status: 'PENDING',
          createdAtIso,
          resolvedAtIso: '',
        },
      };
    });
  }

  function listPendingFundingRequests({ limit = 50 } = {}) {
    const rows = db
      .prepare(
        "SELECT request_id, subject_key, amount_cents, reference_code, note, status, created_at_iso, resolved_at_iso FROM wallet_funding_requests WHERE status = 'PENDING' ORDER BY rowid ASC LIMIT ?;"
      )
      .all(Math.max(1, Math.min(200, Number(limit) || 50)));
    return rows.map(formatFundingRequest);
  }

  function resolveFundingRequest({ requestId, approve = true }) {
    const cleanId = String(requestId || '').trim();
    if (!cleanId) {
      return { ok: false, code: 'INVALID_REQUEST_ID', error: 'requestId is required.' };
    }
    const resolvedAtIso = new Date(now()).toISOString();
    return withTransaction(() => {
      const existing = db
        .prepare(
          'SELECT request_id, subject_key, amount_cents, reference_code, note, status, created_at_iso, resolved_at_iso FROM wallet_funding_requests WHERE request_id = ?;'
        )
        .get(cleanId);
      if (!existing) {
        return { ok: false, code: 'REQUEST_NOT_FOUND', error: 'Top-up request not found.' };
      }
      if (existing.status !== 'PENDING') {
        return {
          ok: false,
          code: 'REQUEST_ALREADY_RESOLVED',
          error: `Top-up request was already ${existing.status.toLowerCase()}.`,
          request: formatFundingRequest(existing),
        };
      }
      const nextStatus = approve ? 'APPROVED' : 'DECLINED';
      db.prepare(
        'UPDATE wallet_funding_requests SET status = ?, resolved_at_iso = ? WHERE request_id = ?;'
      ).run(nextStatus, resolvedAtIso, cleanId);

      let credited = null;
      if (approve) {
        credited = creditWallet({
          rawSubject: existing.subject_key,
          amountCents: Number(existing.amount_cents),
          description: `Approved Top-Up (${existing.reference_code})`,
          idempotencyKey: `req_${cleanId}`,
        });
      }
      return {
        ok: true,
        status: nextStatus,
        request: formatFundingRequest({ ...existing, status: nextStatus, resolved_at_iso: resolvedAtIso }),
        ...(credited ? { balanceCents: credited.balanceCents, transaction: credited.transaction } : {}),
      };
    });
  }

  return {
    getWallet,
    creditWallet,
    chargeWallet,
    transferWallet,
    createVoucher,
    redeemVoucher,
    createFundingRequest,
    listPendingFundingRequests,
    resolveFundingRequest,
    verifyReceipt,
    resolveWalletSubjectKey,
    resolveSigningKey,
    sqliteHandle,
    storeFilePath: sqliteHandle.dbFilePath,
    storageEngine: 'sqlite',
  };
}

