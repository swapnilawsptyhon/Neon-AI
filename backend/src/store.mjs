import crypto from 'node:crypto';
import fs from 'node:fs';
import path from 'node:path';

/**
 * In-memory order/offer/webhook store with optional atomic file persistence.
 * Never stores raw payment card numbers or CVCs.
 */
export function createOrderStore({
  persistDir = '',
  offerCacheTtlMs = 15 * 60 * 1000,
  maxCachedOffers = 500,
  maxProcessedEvents = 5000,
  now = () => Date.now(),
} = {}) {
  const orders = new Map();
  const idempotencyIndex = new Map();
  const stripeSessionIndex = new Map();
  const duffelOrderIndex = new Map();
  const processedEvents = new Set();
  const offerCache = new Map();

  let storeFilePath = null;
  if (persistDir) {
    const resolvedBase = path.resolve(persistDir);
    fs.mkdirSync(resolvedBase, { recursive: true });
    const candidate = path.resolve(resolvedBase, 'neon-flight-store.json');
    if (!candidate.startsWith(resolvedBase + path.sep)) {
      throw new Error('Resolved order store path escapes base directory.');
    }
    storeFilePath = candidate;
    hydrate();
  }

  function hydrate() {
    if (!storeFilePath || !fs.existsSync(storeFilePath)) return;
    const raw = fs.readFileSync(storeFilePath, 'utf8');
    if (!raw.trim()) return;
    const parsed = JSON.parse(raw);
    for (const order of parsed.orders || []) {
      if (order && typeof order.orderId === 'string') {
        orders.set(order.orderId, order);
        if (order.idempotencyKey) idempotencyIndex.set(order.idempotencyKey, order.orderId);
        if (order.stripeSessionId) stripeSessionIndex.set(order.stripeSessionId, order.orderId);
        if (order.duffelOrderId) duffelOrderIndex.set(order.duffelOrderId, order.orderId);
      }
    }
    for (const eventId of parsed.processedEvents || []) {
      if (typeof eventId === 'string') processedEvents.add(eventId);
    }
  }

  function persist() {
    if (!storeFilePath) return;
    const snapshot = JSON.stringify(
      {
        version: 1,
        savedAt: new Date(now()).toISOString(),
        orders: Array.from(orders.values()),
        processedEvents: Array.from(processedEvents).slice(-maxProcessedEvents),
      },
      null,
      2
    );
    const tmpPath = `${storeFilePath}.${process.pid}.${now()}.${crypto.randomBytes(4).toString('hex')}.tmp`;
    fs.writeFileSync(tmpPath, snapshot, { encoding: 'utf8', mode: 0o600 });
    fs.renameSync(tmpPath, storeFilePath);
  }

  function cacheOffer(internalOffer) {
    if (!internalOffer || !internalOffer.offerId) return;
    if (offerCache.has(internalOffer.offerId)) {
      offerCache.delete(internalOffer.offerId);
    }
    offerCache.set(internalOffer.offerId, {
      offer: internalOffer,
      cachedAtMs: now(),
    });
    if (offerCache.size > maxCachedOffers) {
      pruneExpiredOffers();
      while (offerCache.size > maxCachedOffers) {
        const oldestKey = offerCache.keys().next().value;
        if (oldestKey === undefined) break;
        offerCache.delete(oldestKey);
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

  function pruneExpiredOffers() {
    const current = now();
    for (const [id, entry] of offerCache.entries()) {
      if (current - entry.cachedAtMs > offerCacheTtlMs) {
        offerCache.delete(id);
      }
    }
  }

  function saveOrder(order) {
    const updated = { ...order, updatedAtIso: new Date(now()).toISOString() };
    orders.set(updated.orderId, updated);
    if (updated.idempotencyKey) idempotencyIndex.set(updated.idempotencyKey, updated.orderId);
    if (updated.stripeSessionId) stripeSessionIndex.set(updated.stripeSessionId, updated.orderId);
    if (updated.duffelOrderId) duffelOrderIndex.set(updated.duffelOrderId, updated.orderId);
    persist();
    return updated;
  }

  function getOrder(orderId) {
    return orders.get(orderId) || null;
  }

  function getOrderByIdempotencyKey(key) {
    if (!key) return null;
    const orderId = idempotencyIndex.get(key);
    return orderId ? orders.get(orderId) || null : null;
  }

  function getOrderByStripeSessionId(sessionId) {
    if (!sessionId) return null;
    const orderId = stripeSessionIndex.get(sessionId);
    return orderId ? orders.get(orderId) || null : null;
  }

  function getOrderByDuffelOrderId(duffelOrderId) {
    if (!duffelOrderId) return null;
    const orderId = duffelOrderIndex.get(duffelOrderId);
    return orderId ? orders.get(orderId) || null : null;
  }

  function hasProcessedEvent(eventId) {
    return processedEvents.has(eventId);
  }

  function markEventProcessed(eventId) {
    if (!eventId) return;
    processedEvents.add(eventId);
    while (processedEvents.size > maxProcessedEvents) {
      const oldestEvent = processedEvents.values().next().value;
      if (oldestEvent === undefined) break;
      processedEvents.delete(oldestEvent);
    }
    persist();
  }

  function claimOrderForIssuance(orderId, attemptId, staleAfterMs = 2 * 60_000) {
    const order = orders.get(orderId);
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
  }

  function releaseOrderIssuanceClaim(orderId, attemptId) {
    const order = orders.get(orderId);
    if (!order || order.issuanceAttemptId !== attemptId) return order || null;
    return saveOrder({
      ...order,
      issuanceAttemptId: '',
      issuingStartedAtIso: '',
    });
  }

  function listOrders() {
    return Array.from(orders.values());
  }

  function flush() {
    persist();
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
    flush,
    storeFilePath,
  };
}
