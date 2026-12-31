import crypto from 'node:crypto';
import { normalizeQuotaSubject } from './quota.mjs';

export const DEFAULT_MAX_SINGLE_PAYMENT_CENTS = 100_000; // $1,000.00
export const DEFAULT_DAILY_LIMIT_CENTS = 250_000; // $2,500.00
export const DEFAULT_MAX_HOURLY_COUNT = 20;
export const DEFAULT_MAX_RECENT_DECLINES = 5;
export const DEFAULT_UNUSUAL_AMOUNT_FLAG_CENTS = 75_000; // $750.00
export const SUPPORTED_CURRENCIES = Object.freeze(['USD', 'EUR', 'GBP']);
export const SANDBOX_DEFAULT_MERCHANT_ID = 'neon_store_sandbox';

const MERCHANT_ID_REGEX = /^[a-z0-9][a-z0-9_-]{2,63}$/;
const IDEMPOTENCY_KEY_REGEX = /^[A-Za-z0-9._:-]{8,128}$/;
const RAW_PAN_REGEX = /^(?:\d[ -]*?){13,19}$/;

/**
 * Strictly parses a monetary amount into integer minor units (cents) without floating-point math.
 * Accepts either integer `amount_cents` / `amountCents` or exact string/number `amount` with at most 2 decimals.
 */
export function parseAmountToCents(input) {
  if (input && typeof input === 'object') {
    const rawMinor = input.amount_cents ?? input.amountCents;
    if (rawMinor !== undefined && rawMinor !== null && rawMinor !== '') {
      if (typeof rawMinor === 'string' && !/^\d+$/.test(rawMinor.trim())) {
        return { error: 'amount_cents must be a positive integer.' };
      }
      if (typeof rawMinor === 'number' && !Number.isInteger(rawMinor)) {
        return { error: 'amount_cents must be a positive integer.' };
      }
      const parsed = Number(rawMinor);
      if (!Number.isSafeInteger(parsed) || parsed <= 0) {
        return { error: 'amount_cents must be a positive integer greater than zero.' };
      }
      return { amountCents: parsed };
    }
    input = input.amount;
  }

  if (input === undefined || input === null || input === '') {
    return { error: 'amount is required.' };
  }
  const str = typeof input === 'number' ? (Number.isFinite(input) ? String(input) : '') : String(input).trim();
  if (!str || !/^\d+(?:\.\d{1,2})?$/.test(str)) {
    return { error: 'amount must be a positive decimal with at most 2 decimal places.' };
  }
  const [wholePart, fracPart = ''] = str.split('.');
  const cents = Number(wholePart) * 100 + Number(fracPart.padEnd(2, '0'));
  if (!Number.isSafeInteger(cents) || cents <= 0) {
    return { error: 'amount must be greater than zero.' };
  }
  return { amountCents: cents };
}

export function formatCentsDecimal(amountCents) {
  const safe = Math.trunc(Number(amountCents) || 0);
  const sign = safe < 0 ? '-' : '';
  const abs = Math.abs(safe);
  const whole = Math.floor(abs / 100);
  const frac = String(abs % 100).padStart(2, '0');
  return `${sign}${whole}.${frac}`;
}

function sha256Hex(value) {
  return crypto.createHash('sha256').update(String(value || ''), 'utf8').digest('hex');
}

function computeRequestFingerprint({ merchantId, amountCents, currency, paymentMethod, tokenHash }) {
  const canonical = JSON.stringify({
    merchant_id: String(merchantId || ''),
    amount_cents: Math.trunc(Number(amountCents) || 0),
    currency: String(currency || '').toUpperCase(),
    payment_method: String(paymentMethod || '').toUpperCase(),
    token_hash: String(tokenHash || ''),
  });
  return sha256Hex(`neon_pay_req_v1:${canonical}`);
}

export function createPaymentService(
  sqliteHandle,
  {
    signingSecretProvider = () => '',
    now = () => Date.now(),
    policy = {},
    beforeCreditHook = null,
    externalTokenValidator = null,
  } = {}
) {
  const { db, withTransaction } = sqliteHandle;
  const maxSinglePaymentCents =
    Number.isSafeInteger(policy.maxSinglePaymentCents) && policy.maxSinglePaymentCents > 0
      ? policy.maxSinglePaymentCents
      : DEFAULT_MAX_SINGLE_PAYMENT_CENTS;
  const defaultDailyLimitCents =
    Number.isSafeInteger(policy.defaultDailyLimitCents) && policy.defaultDailyLimitCents > 0
      ? policy.defaultDailyLimitCents
      : DEFAULT_DAILY_LIMIT_CENTS;
  const maxHourlyCount =
    Number.isSafeInteger(policy.maxHourlyCount) && policy.maxHourlyCount > 0
      ? policy.maxHourlyCount
      : DEFAULT_MAX_HOURLY_COUNT;
  const maxRecentDeclines =
    Number.isSafeInteger(policy.maxRecentDeclines) && policy.maxRecentDeclines > 0
      ? policy.maxRecentDeclines
      : DEFAULT_MAX_RECENT_DECLINES;
  const unusualAmountFlagCents =
    Number.isSafeInteger(policy.unusualAmountFlagCents) && policy.unusualAmountFlagCents > 0
      ? policy.unusualAmountFlagCents
      : DEFAULT_UNUSUAL_AMOUNT_FLAG_CENTS;

  const WALLET_KEY_REGEX = /^acct_[a-f0-9]{24}$/;
  let fallbackKey = null;

  function resolveSubjectKey(rawInput) {
    const clean = String(rawInput || '').trim();
    if (WALLET_KEY_REGEX.test(clean)) return clean;
    return normalizeQuotaSubject(clean);
  }

  function resolveSigningKey() {
    const configured = String(signingSecretProvider?.() || '').trim();
    if (configured.length >= 16) return configured;
    if (fallbackKey) return fallbackKey;
    const row = db
      .prepare("SELECT value FROM wallet_meta WHERE key = 'wallet_signing_secret';")
      .get();
    if (row?.value && String(row.value).length >= 32) {
      fallbackKey = String(row.value);
      return fallbackKey;
    }
    const generated = crypto.randomBytes(32).toString('hex');
    db.prepare(
      "INSERT INTO wallet_meta (key, value) VALUES ('wallet_signing_secret', ?) ON CONFLICT(key) DO NOTHING;"
    ).run(generated);
    const committed = db
      .prepare("SELECT value FROM wallet_meta WHERE key = 'wallet_signing_secret';")
      .get();
    fallbackKey = String(committed?.value || generated);
    return fallbackKey;
  }

  function signPaymentReceipt({ receiptId, transactionId, status, approvalCode, buyerKey, merchantId, amountCents, currency, issuedAtIso }) {
    const payload = `${receiptId}|${transactionId}|${status}|${approvalCode}|${buyerKey}|${merchantId}|${amountCents}|${currency}|${issuedAtIso}`;
    const sig = crypto
      .createHmac('sha256', resolveSigningKey())
      .update(payload)
      .digest('base64url');
    return `NP2.${receiptId}.${sig}`;
  }

  function ensureWalletRowTx(subjectKey, nowMs, { currency = 'USD', ownerType = 'BUYER' } = {}) {
    db.prepare(`
      INSERT INTO wallet_accounts (subject_key, balance_cents, currency, status, daily_limit_cents, owner_type, updated_at_ms)
      VALUES (?, 0, ?, 'ACTIVE', ?, ?, ?)
      ON CONFLICT(subject_key) DO NOTHING;
    `).run(subjectKey, currency, defaultDailyLimitCents, ownerType, nowMs);
    return db
      .prepare('SELECT subject_key, balance_cents, currency, status, daily_limit_cents, owner_type, updated_at_ms FROM wallet_accounts WHERE subject_key = ?;')
      .get(subjectKey);
  }

  function writeAuditTx({ actorSubject, actorRole, action, targetType, targetId, outcome, detail = {}, createdAtIso }) {
    const auditId = `aud_${crypto.randomBytes(8).toString('hex')}`;
    db.prepare(`
      INSERT INTO audit_logs (
        audit_id, actor_subject, actor_role, action, target_type, target_id, outcome, detail_json, created_at_iso
      ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?);
    `).run(
      auditId,
      String(actorSubject || 'system').slice(0, 128),
      String(actorRole || 'system').slice(0, 32),
      String(action || '').slice(0, 64),
      String(targetType || '').slice(0, 32),
      String(targetId || '').slice(0, 128),
      String(outcome || '').slice(0, 32),
      JSON.stringify(detail || {}).slice(0, 2000),
      createdAtIso
    );
    return auditId;
  }

  function writeRiskEventTx({ subjectKey, transactionId = '', ruleCode, decision, metadata = {}, createdAtIso }) {
    const eventId = `rsk_${crypto.randomBytes(8).toString('hex')}`;
    db.prepare(`
      INSERT INTO risk_events (event_id, subject_key, transaction_id, rule_code, decision, metadata_json, created_at_iso)
      VALUES (?, ?, ?, ?, ?, ?, ?);
    `).run(
      eventId,
      String(subjectKey || '').slice(0, 128),
      String(transactionId || '').slice(0, 128),
      String(ruleCode || '').slice(0, 64),
      decision,
      JSON.stringify(metadata || {}).slice(0, 1000),
      createdAtIso
    );
    return eventId;
  }

  function recordSecurityEvent({
    actorSubject = '',
    actorRole = 'buyer',
    action = 'PAYMENT_AUTH_DENIED',
    targetType = 'payment',
    targetId = '',
    outcome = 'DENIED',
    ruleCode = 'UNAUTHORIZED_WALLET_ACCESS',
    decision = 'BLOCK',
    detail = {},
  }) {
    const createdAtIso = new Date(now()).toISOString();
    const subjectKey = actorSubject ? resolveSubjectKey(actorSubject) : 'anonymous';
    withTransaction(() => {
      writeRiskEventTx({
        subjectKey,
        transactionId: targetId,
        ruleCode,
        decision,
        metadata: detail,
        createdAtIso,
      });
      writeAuditTx({
        actorSubject: subjectKey,
        actorRole,
        action,
        targetType,
        targetId,
        outcome,
        detail,
        createdAtIso,
      });
    });
  }

  function registerMerchant({
    merchantId,
    ownerSubject,
    displayName,
    currency = 'USD',
    maxSinglePaymentCents: merchantMax = maxSinglePaymentCents,
    actorSubject = 'system',
    actorRole = 'admin',
  }) {
    const cleanId = String(merchantId || '').trim().toLowerCase();
    if (!MERCHANT_ID_REGEX.test(cleanId)) {
      return { ok: false, code: 'INVALID_MERCHANT_ID', error: 'merchant_id must be 3-64 lowercase alphanumeric/underscore/hyphen characters.' };
    }
    const cleanName = String(displayName || '').trim().slice(0, 120);
    if (cleanName.length < 2) {
      return { ok: false, code: 'INVALID_MERCHANT_NAME', error: 'display_name is required.' };
    }
    const cleanCurrency = String(currency || 'USD').trim().toUpperCase();
    if (!SUPPORTED_CURRENCIES.includes(cleanCurrency)) {
      return { ok: false, code: 'UNSUPPORTED_CURRENCY', error: `Unsupported currency: ${cleanCurrency}.` };
    }
    const cleanMax = Math.trunc(Number(merchantMax) || maxSinglePaymentCents);
    if (!Number.isSafeInteger(cleanMax) || cleanMax <= 0 || cleanMax > 10_000_000) {
      return { ok: false, code: 'INVALID_LIMIT', error: 'max_single_payment_cents must be between 1 and 10000000.' };
    }
    const ownerKey = resolveSubjectKey(ownerSubject || `merchant_owner_${cleanId}`);
    const walletKey = resolveSubjectKey(`merchant_wallet:${cleanId}`);
    const nowMs = now();
    const nowIso = new Date(nowMs).toISOString();

    return withTransaction(() => {
      const existing = db.prepare('SELECT merchant_id FROM merchants WHERE merchant_id = ?;').get(cleanId);
      if (existing) {
        return { ok: false, code: 'MERCHANT_EXISTS', error: 'Merchant ID already exists.' };
      }
      ensureWalletRowTx(walletKey, nowMs, { currency: cleanCurrency, ownerType: 'MERCHANT' });
      db.prepare(`
        INSERT INTO merchants (
          merchant_id, owner_subject_key, display_name, status, currency,
          max_single_payment_cents, wallet_subject_key, created_at_iso, updated_at_iso
        ) VALUES (?, ?, ?, 'ACTIVE', ?, ?, ?, ?, ?);
      `).run(cleanId, ownerKey, cleanName, cleanCurrency, cleanMax, walletKey, nowIso, nowIso);

      writeAuditTx({
        actorSubject: actorSubject === 'system' ? 'system' : resolveSubjectKey(actorSubject),
        actorRole,
        action: 'MERCHANT_REGISTERED',
        targetType: 'merchant',
        targetId: cleanId,
        outcome: 'OK',
        detail: { currency: cleanCurrency, maxSinglePaymentCents: cleanMax },
        createdAtIso: nowIso,
      });

      return {
        ok: true,
        merchant: formatMerchant(db.prepare('SELECT * FROM merchants WHERE merchant_id = ?;').get(cleanId)),
      };
    });
  }

  function formatMerchant(row) {
    if (!row) return null;
    return {
      merchantId: String(row.merchant_id),
      ownerSubjectKey: String(row.owner_subject_key),
      displayName: String(row.display_name),
      status: String(row.status),
      currency: String(row.currency),
      maxSinglePaymentCents: Number(row.max_single_payment_cents),
      walletAccountKey: String(row.wallet_subject_key),
      createdAtIso: String(row.created_at_iso),
      updatedAtIso: String(row.updated_at_iso),
    };
  }

  function getMerchant(merchantId) {
    const cleanId = String(merchantId || '').trim().toLowerCase();
    const row = db.prepare('SELECT * FROM merchants WHERE merchant_id = ?;').get(cleanId);
    return formatMerchant(row);
  }

  function listMerchants({ activeOnly = true } = {}) {
    const rows = activeOnly
      ? db.prepare("SELECT * FROM merchants WHERE status = 'ACTIVE' ORDER BY display_name ASC;").all()
      : db.prepare('SELECT * FROM merchants ORDER BY display_name ASC;').all();
    return rows.map((m) => ({
      merchantId: String(m.merchant_id),
      displayName: String(m.display_name),
      status: String(m.status),
      currency: String(m.currency),
      maxSinglePaymentCents: Number(m.max_single_payment_cents),
    }));
  }

  function setMerchantStatus({ merchantId, status, actorSubject = 'system', actorRole = 'admin' }) {
    const cleanId = String(merchantId || '').trim().toLowerCase();
    const cleanStatus = String(status || '').trim().toUpperCase();
    if (!['ACTIVE', 'SUSPENDED', 'CLOSED'].includes(cleanStatus)) {
      return { ok: false, code: 'INVALID_STATUS', error: 'status must be ACTIVE, SUSPENDED, or CLOSED.' };
    }
    const nowIso = new Date(now()).toISOString();
    return withTransaction(() => {
      const existing = db.prepare('SELECT * FROM merchants WHERE merchant_id = ?;').get(cleanId);
      if (!existing) {
        return { ok: false, code: 'MERCHANT_NOT_FOUND', error: 'Merchant not found.' };
      }
      db.prepare('UPDATE merchants SET status = ?, updated_at_iso = ? WHERE merchant_id = ?;').run(
        cleanStatus,
        nowIso,
        cleanId
      );
      writeAuditTx({
        actorSubject: actorSubject === 'system' ? 'system' : resolveSubjectKey(actorSubject),
        actorRole,
        action: 'MERCHANT_STATUS_CHANGED',
        targetType: 'merchant',
        targetId: cleanId,
        outcome: 'OK',
        detail: { previousStatus: existing.status, status: cleanStatus },
        createdAtIso: nowIso,
      });
      return {
        ok: true,
        merchant: formatMerchant(db.prepare('SELECT * FROM merchants WHERE merchant_id = ?;').get(cleanId)),
      };
    });
  }

  function setWalletStatus({
    rawSubject,
    status,
    dailyLimitCents = null,
    currency = 'USD',
    actorSubject = 'system',
    actorRole = 'admin',
  }) {
    const cleanStatus = String(status || '').trim().toUpperCase();
    if (!['ACTIVE', 'FROZEN', 'CLOSED'].includes(cleanStatus)) {
      return { ok: false, code: 'INVALID_STATUS', error: 'status must be ACTIVE, FROZEN, or CLOSED.' };
    }
    const subjectKey = resolveSubjectKey(rawSubject);
    const nowMs = now();
    const nowIso = new Date(nowMs).toISOString();
    return withTransaction(() => {
      const wallet = ensureWalletRowTx(subjectKey, nowMs, { currency });
      const nextDaily =
        dailyLimitCents !== null && dailyLimitCents !== undefined
          ? Math.trunc(Number(dailyLimitCents))
          : Number(wallet.daily_limit_cents);
      if (!Number.isSafeInteger(nextDaily) || nextDaily <= 0 || nextDaily > 10_000_000) {
        return { ok: false, code: 'INVALID_LIMIT', error: 'dailyLimitCents must be between 1 and 10000000.' };
      }
      db.prepare('UPDATE wallet_accounts SET status = ?, daily_limit_cents = ?, updated_at_ms = ? WHERE subject_key = ?;').run(
        cleanStatus,
        nextDaily,
        nowMs,
        subjectKey
      );
      writeAuditTx({
        actorSubject: actorSubject === 'system' ? 'system' : resolveSubjectKey(actorSubject),
        actorRole,
        action: 'WALLET_POLICY_UPDATED',
        targetType: 'wallet',
        targetId: subjectKey,
        outcome: 'OK',
        detail: { status: cleanStatus, dailyLimitCents: nextDaily },
        createdAtIso: nowIso,
      });
      return { ok: true, wallet: getWalletSummary(subjectKey) };
    });
  }

  function getDailySpentCentsTx(buyerKey, nowMs) {
    const dayPrefix = new Date(nowMs).toISOString().slice(0, 10);
    const row = db
      .prepare(
        `SELECT COALESCE(SUM(amount_cents), 0) AS total
         FROM payments
         WHERE buyer_subject_key = ?
           AND status IN ('APPROVED', 'REVERSED')
           AND created_at_iso LIKE ?;`
      )
      .get(buyerKey, `${dayPrefix}%`);
    return Number(row?.total || 0);
  }

  function getWalletSummary(rawSubject) {
    const subjectKey = resolveSubjectKey(rawSubject);
    const nowMs = now();
    const wallet = db
      .prepare('SELECT subject_key, balance_cents, currency, status, daily_limit_cents, owner_type, updated_at_ms FROM wallet_accounts WHERE subject_key = ?;')
      .get(subjectKey);
    const dailyLimitCents = wallet ? Number(wallet.daily_limit_cents) : defaultDailyLimitCents;
    const spentTodayCents = getDailySpentCentsTx(subjectKey, nowMs);
    return {
      accountKey: subjectKey,
      balanceCents: wallet ? Number(wallet.balance_cents) : 0,
      balance: formatCentsDecimal(wallet ? Number(wallet.balance_cents) : 0),
      currency: wallet?.currency || 'USD',
      status: wallet?.status || 'ACTIVE',
      ownerType: wallet?.owner_type || 'BUYER',
      limits: {
        maxSinglePaymentCents,
        dailyLimitCents,
        spentTodayCents,
        remainingDailyCents: Math.max(0, dailyLimitCents - spentTodayCents),
      },
      mode: 'SANDBOX_INTERNAL',
    };
  }

  function getWalletLedgerTransactions(rawSubject, { limit = 50, offset = 0 } = {}) {
    const subjectKey = resolveSubjectKey(rawSubject);
    const safeLimit = Math.max(1, Math.min(100, Math.trunc(Number(limit) || 50)));
    const safeOffset = Math.max(0, Math.trunc(Number(offset) || 0));
    const rows = db
      .prepare(
        `SELECT
           e.entry_id,
           e.ledger_tx_id,
           e.direction,
           e.amount_cents,
           e.currency,
           e.balance_after_cents,
           e.created_at_iso,
           t.reference_type,
           t.reference_id,
           p.merchant_id,
           p.status AS payment_status,
           p.receipt_id
         FROM ledger_entries e
         JOIN ledger_transactions t ON t.ledger_tx_id = e.ledger_tx_id
         LEFT JOIN payments p ON p.transaction_id = t.reference_id
         WHERE e.account_subject_key = ?
         ORDER BY e.rowid DESC
         LIMIT ? OFFSET ?;`
      )
      .all(subjectKey, safeLimit, safeOffset);

    return rows.map((r) => ({
      entryId: String(r.entry_id),
      ledgerTxId: String(r.ledger_tx_id),
      direction: String(r.direction),
      amountCents: Number(r.amount_cents),
      amount: formatCentsDecimal(Number(r.amount_cents)),
      currency: String(r.currency),
      balanceAfterCents: Number(r.balance_after_cents),
      balanceAfter: formatCentsDecimal(Number(r.balance_after_cents)),
      referenceType: String(r.reference_type),
      transactionId: String(r.reference_id),
      merchantId: r.merchant_id ? String(r.merchant_id) : '',
      paymentStatus: r.payment_status ? String(r.payment_status) : '',
      receiptId: r.receipt_id ? String(r.receipt_id) : '',
      createdAtIso: String(r.created_at_iso),
    }));
  }

  function formatReceiptPayload(row) {
    if (!row) return null;
    const isApproved = row.status === 'APPROVED' || row.status === 'REVERSED';
    return {
      status: String(row.status),
      ...(isApproved
        ? { approval_code: String(row.approval_code) }
        : { decline_code: String(row.approval_code) }),
      transaction_id: String(row.transaction_id),
      receipt_id: String(row.receipt_id),
      buyer_id: String(row.buyer_subject_key),
      merchant_id: String(row.merchant_id),
      amount: Number(formatCentsDecimal(Number(row.amount_cents))),
      amount_cents: Number(row.amount_cents),
      currency: String(row.currency),
      message: String(row.safe_message),
      receipt_signature: String(row.receipt_sig),
      timestamp: String(row.issued_at_iso),
      mode: 'SANDBOX_INTERNAL',
    };
  }

  function formatPaymentRecord(row) {
    if (!row) return null;
    return {
      transaction_id: String(row.transaction_id),
      buyer_id: String(row.buyer_subject_key),
      merchant_id: String(row.merchant_id),
      payment_method: String(row.payment_method),
      amount: Number(formatCentsDecimal(Number(row.amount_cents))),
      amount_cents: Number(row.amount_cents),
      currency: String(row.currency),
      status: String(row.status),
      response_code: String(row.response_code),
      message: String(row.safe_message),
      ledger_tx_id: row.ledger_tx_id ? String(row.ledger_tx_id) : null,
      receipt_id: row.receipt_id ? String(row.receipt_id) : null,
      reversed_by_tx_id: row.reversed_by_tx_id ? String(row.reversed_by_tx_id) : null,
      created_at: String(row.created_at_iso),
      updated_at: String(row.updated_at_iso),
      mode: 'SANDBOX_INTERNAL',
    };
  }

  function finalizeDeclineTx({
    txId,
    idempotencyKey,
    scopeKey,
    fingerprint,
    buyerKey,
    merchantId,
    paymentMethod,
    tokenHash,
    amountCents,
    currency,
    responseCode,
    declineReason,
    safeMessage,
    httpStatus,
    ruleCode,
    riskDecision = 'BLOCK',
    riskMeta = {},
    nowIso,
  }) {
    const receiptId = `rcp_${crypto.randomBytes(8).toString('hex')}`;
    const receiptSig = signPaymentReceipt({
      receiptId,
      transactionId: txId,
      status: 'DECLINED',
      approvalCode: responseCode,
      buyerKey,
      merchantId,
      amountCents,
      currency,
      issuedAtIso: nowIso,
    });

    db.prepare(`
      INSERT INTO payments (
        transaction_id, idempotency_key, buyer_subject_key, merchant_id,
        payment_method, token_hash, amount_cents, currency, status,
        response_code, decline_reason, safe_message, receipt_id,
        created_at_iso, updated_at_iso
      ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'DECLINED', ?, ?, ?, ?, ?, ?);
    `).run(
      txId,
      idempotencyKey,
      buyerKey,
      merchantId,
      paymentMethod,
      tokenHash,
      amountCents,
      currency,
      responseCode,
      declineReason,
      safeMessage,
      receiptId,
      nowIso,
      nowIso
    );

    db.prepare(`
      INSERT INTO payment_receipts (
        receipt_id, transaction_id, status, approval_code, buyer_subject_key,
        merchant_id, amount_cents, currency, receipt_sig, safe_message, issued_at_iso
      ) VALUES (?, ?, 'DECLINED', ?, ?, ?, ?, ?, ?, ?, ?);
    `).run(receiptId, txId, responseCode, buyerKey, merchantId, amountCents, currency, receiptSig, safeMessage, nowIso);

    if (ruleCode) {
      writeRiskEventTx({
        subjectKey: buyerKey,
        transactionId: txId,
        ruleCode,
        decision: riskDecision,
        metadata: riskMeta,
        createdAtIso: nowIso,
      });
    }

    writeAuditTx({
      actorSubject: buyerKey,
      actorRole: 'buyer',
      action: 'PAYMENT_DECLINED',
      targetType: 'payment',
      targetId: txId,
      outcome: 'DECLINED',
      detail: { merchantId, amountCents, currency, responseCode, declineReason },
      createdAtIso: nowIso,
    });

    const responseBody = {
      ok: false,
      status: 'DECLINED',
      decline_code: responseCode,
      transaction_id: txId,
      receipt_id: receiptId,
      buyer_id: buyerKey,
      merchant_id: merchantId,
      amount: Number(formatCentsDecimal(amountCents)),
      amount_cents: amountCents,
      currency,
      message: safeMessage,
      retryable: declineReason === 'VELOCITY_LIMIT_EXCEEDED' || declineReason === 'DECLINE_COOLDOWN',
      receipt_signature: receiptSig,
      timestamp: nowIso,
      mode: 'SANDBOX_INTERNAL',
    };

    const expiresAtIso = new Date(Date.parse(nowIso) + 7 * 86_400_000).toISOString();
    db.prepare(`
      INSERT INTO idempotency_records (
        scope_key, idempotency_key, request_fingerprint, transaction_id, status_code, response_json, created_at_iso, expires_at_iso
      ) VALUES (?, ?, ?, ?, ?, ?, ?, ?);
    `).run(scopeKey, idempotencyKey, fingerprint, txId, httpStatus, JSON.stringify(responseBody), nowIso, expiresAtIso);

    return { statusCode: httpStatus, body: responseBody };
  }

  /**
   * 6-step atomic payment workflow:
   * 1. Validate request & buyer/merchant identity
   * 2. Enforce idempotency & request fingerprint inside BEGIN IMMEDIATE transaction
   * 3. Validate payment method (internal wallet or non-PAN external token boundary)
   * 4. Run risk, limit, velocity & balance checks
   * 5. Execute atomic double-entry ledger transfer with invariant assertion
   * 6. Persist immutable receipt, idempotency record & audit log and return result
   */
  function processPayment({
    authenticatedBuyerSubject,
    suppliedBuyerId = '',
    merchantId,
    amount,
    amountCents: explicitAmountCents,
    currency = 'USD',
    paymentMethod = '',
    paymentMethodToken = '',
    idempotencyKey = '',
  }) {
    // 1. Strict authentication & authorization boundary
    const buyerKey = resolveSubjectKey(authenticatedBuyerSubject);
    if (suppliedBuyerId) {
      const cleanSupplied = String(suppliedBuyerId).trim();
      const suppliedKey = resolveSubjectKey(cleanSupplied);
      if (cleanSupplied !== buyerKey && suppliedKey !== buyerKey) {
        recordSecurityEvent({
          actorSubject: buyerKey,
          actorRole: 'buyer',
          action: 'PAYMENT_IMPERSONATION_ATTEMPT',
          targetType: 'wallet',
          targetId: suppliedKey,
          outcome: 'DENIED',
          ruleCode: 'BUYER_IDENTITY_MISMATCH',
          decision: 'BLOCK',
          detail: { merchantId: String(merchantId || '').slice(0, 64) },
        });
        return {
          statusCode: 403,
          body: {
            ok: false,
            code: 'UNAUTHORIZED_WALLET',
            error: 'You are not authorized to initiate payments from another account.',
          },
        };
      }
    }

    const cleanIdem = String(idempotencyKey || '').trim();
    if (!IDEMPOTENCY_KEY_REGEX.test(cleanIdem)) {
      return {
        statusCode: 400,
        body: {
          ok: false,
          code: 'INVALID_IDEMPOTENCY_KEY',
          error: 'idempotency_key is required (8-128 safe characters).',
        },
      };
    }

    const cleanMerchantId = String(merchantId || '').trim().toLowerCase();
    if (!MERCHANT_ID_REGEX.test(cleanMerchantId)) {
      return {
        statusCode: 400,
        body: { ok: false, code: 'INVALID_MERCHANT_ID', error: 'A valid merchant_id is required.' },
      };
    }

    const parsedAmt = parseAmountToCents({
      amount_cents: explicitAmountCents,
      amount,
    });
    if (parsedAmt.error) {
      return {
        statusCode: 400,
        body: { ok: false, code: 'INVALID_AMOUNT', error: parsedAmt.error },
      };
    }
    const amountCents = parsedAmt.amountCents;

    const cleanCurrency = String(currency || 'USD').trim().toUpperCase();
    if (!SUPPORTED_CURRENCIES.includes(cleanCurrency)) {
      return {
        statusCode: 400,
        body: { ok: false, code: 'UNSUPPORTED_CURRENCY', error: `Unsupported currency: ${cleanCurrency}.` },
      };
    }

    // Never accept raw card PANs/CVVs into the backend
    const rawToken = String(paymentMethodToken || '').trim();
    if (rawToken && RAW_PAN_REGEX.test(rawToken)) {
      recordSecurityEvent({
        actorSubject: buyerKey,
        actorRole: 'buyer',
        action: 'RAW_CARD_DATA_REJECTED',
        targetType: 'payment',
        targetId: cleanMerchantId,
        outcome: 'REJECTED',
        ruleCode: 'RAW_CARD_DATA_FORBIDDEN',
        decision: 'BLOCK',
      });
      return {
        statusCode: 400,
        body: {
          ok: false,
          code: 'RAW_CARD_DATA_FORBIDDEN',
          error: 'Raw card numbers cannot be submitted to this server. Use your internal wallet or a tokenized provider method.',
        },
      };
    }

    const normalizedMethod = (() => {
      const explicit = String(paymentMethod || '').trim().toUpperCase();
      if (explicit === 'INTERNAL_WALLET' || explicit === 'EXTERNAL_TOKEN') return explicit;
      if (rawToken && !rawToken.startsWith('wallet_')) return 'EXTERNAL_TOKEN';
      return 'INTERNAL_WALLET';
    })();

    const tokenHash = rawToken ? sha256Hex(`tok:${rawToken}`) : '';
    const scopeKey = `pay:${buyerKey}`;
    const fingerprint = computeRequestFingerprint({
      merchantId: cleanMerchantId,
      amountCents,
      currency: cleanCurrency,
      paymentMethod: normalizedMethod,
      tokenHash,
    });

    const nowMs = now();
    const nowIso = new Date(nowMs).toISOString();

    return withTransaction(() => {
      // 2. Database-enforced idempotency gate inside BEGIN IMMEDIATE transaction
      const existingIdem = db
        .prepare(
          'SELECT request_fingerprint, transaction_id, status_code, response_json FROM idempotency_records WHERE scope_key = ? AND idempotency_key = ?;'
        )
        .get(scopeKey, cleanIdem);

      if (existingIdem) {
        if (String(existingIdem.request_fingerprint) !== fingerprint) {
          writeRiskEventTx({
            subjectKey: buyerKey,
            transactionId: String(existingIdem.transaction_id),
            ruleCode: 'IDEMPOTENCY_FINGERPRINT_MISMATCH',
            decision: 'BLOCK',
            metadata: { merchantId: cleanMerchantId, amountCents },
            createdAtIso: nowIso,
          });
          return {
            statusCode: 409,
            body: {
              ok: false,
              code: 'IDEMPOTENCY_CONFLICT',
              error: 'Idempotency key was already used with different payment parameters.',
              transaction_id: String(existingIdem.transaction_id),
            },
          };
        }
        const savedBody = JSON.parse(String(existingIdem.response_json));
        return {
          statusCode: Number(existingIdem.status_code),
          body: { ...savedBody, replayed: true },
        };
      }

      const inProgressPayment = db
        .prepare('SELECT transaction_id, status FROM payments WHERE buyer_subject_key = ? AND idempotency_key = ?;')
        .get(buyerKey, cleanIdem);
      if (inProgressPayment && (inProgressPayment.status === 'PENDING' || inProgressPayment.status === 'PROCESSING')) {
        return {
          statusCode: 409,
          body: {
            ok: false,
            code: 'PAYMENT_PROCESSING',
            status: 'PROCESSING',
            transaction_id: String(inProgressPayment.transaction_id),
            message: 'This payment request is already processing. Retry shortly with the same idempotency key.',
          },
        };
      }

      // Ensure buyer wallet exists & load locked merchant record
      const buyerWallet = ensureWalletRowTx(buyerKey, nowMs, { currency: cleanCurrency, ownerType: 'BUYER' });
      const merchant = db.prepare('SELECT * FROM merchants WHERE merchant_id = ?;').get(cleanMerchantId);
      const txId = `txn_${crypto.randomBytes(9).toString('hex')}`;

      // Merchant eligibility check
      if (!merchant || merchant.status !== 'ACTIVE') {
        const declineReason = !merchant ? 'MERCHANT_NOT_FOUND' : 'MERCHANT_SUSPENDED';
        return {
          statusCode: !merchant ? 404 : 403,
          body: {
            ok: false,
            status: 'DECLINED',
            decline_code: '14',
            transaction_id: txId,
            merchant_id: cleanMerchantId,
            message: !merchant
              ? 'The specified merchant account does not exist.'
              : 'This merchant is not currently eligible to accept payments.',
          },
        };
      }

      if (String(merchant.currency) !== cleanCurrency || String(buyerWallet.currency) !== cleanCurrency) {
        return {
          statusCode: 422,
          body: {
            ok: false,
            code: 'CURRENCY_MISMATCH',
            error: `Currency mismatch. Wallet and merchant require ${merchant.currency}.`,
          },
        };
      }

      if (String(merchant.wallet_subject_key) === buyerKey) {
        return {
          statusCode: 422,
          body: {
            ok: false,
            code: 'SELF_PAYMENT_NOT_ALLOWED',
            error: 'A wallet cannot pay its own merchant account.',
          },
        };
      }

      // 3. Payment Method Validation
      if (normalizedMethod === 'EXTERNAL_TOKEN') {
        const validation =
          typeof externalTokenValidator === 'function'
            ? externalTokenValidator({ token: rawToken, currency: cleanCurrency, amountCents })
            : { valid: false, reason: 'INVALID_OR_UNCONFIGURED_PROVIDER_TOKEN' };

        if (!validation?.valid) {
          return finalizeDeclineTx({
            txId,
            idempotencyKey: cleanIdem,
            scopeKey,
            fingerprint,
            buyerKey,
            merchantId: cleanMerchantId,
            paymentMethod: normalizedMethod,
            tokenHash,
            amountCents,
            currency: cleanCurrency,
            responseCode: '14',
            declineReason: validation?.reason || 'INVALID_PAYMENT_TOKEN',
            safeMessage: 'Payment credential is invalid, expired, or external card processing is not enabled in sandbox mode.',
            httpStatus: 422,
            ruleCode: 'EXTERNAL_TOKEN_INVALID',
            riskMeta: { reason: validation?.reason || 'INVALID_PAYMENT_TOKEN' },
            nowIso,
          });
        }
      }

      // 4. Risk, Status, Limit, Velocity & Balance Checks
      if (String(buyerWallet.status) !== 'ACTIVE') {
        return finalizeDeclineTx({
          txId,
          idempotencyKey: cleanIdem,
          scopeKey,
          fingerprint,
          buyerKey,
          merchantId: cleanMerchantId,
          paymentMethod: normalizedMethod,
          tokenHash,
          amountCents,
          currency: cleanCurrency,
          responseCode: '05',
          declineReason: 'ACCOUNT_RESTRICTED',
          safeMessage: 'Your wallet is currently restricted and cannot complete payments.',
          httpStatus: 403,
          ruleCode: 'BUYER_WALLET_RESTRICTED',
          riskMeta: { walletStatus: buyerWallet.status },
          nowIso,
        });
      }

      const effectiveSingleLimit = Math.min(maxSinglePaymentCents, Number(merchant.max_single_payment_cents));
      if (amountCents > effectiveSingleLimit) {
        return finalizeDeclineTx({
          txId,
          idempotencyKey: cleanIdem,
          scopeKey,
          fingerprint,
          buyerKey,
          merchantId: cleanMerchantId,
          paymentMethod: normalizedMethod,
          tokenHash,
          amountCents,
          currency: cleanCurrency,
          responseCode: '05',
          declineReason: 'SINGLE_LIMIT_EXCEEDED',
          safeMessage: `Payment exceeds the maximum single transaction limit of $${formatCentsDecimal(effectiveSingleLimit)}.`,
          httpStatus: 422,
          ruleCode: 'SINGLE_PAYMENT_LIMIT_EXCEEDED',
          riskMeta: { amountCents, limitCents: effectiveSingleLimit },
          nowIso,
        });
      }

      const buyerDailyLimit = Number(buyerWallet.daily_limit_cents) || defaultDailyLimitCents;
      const spentToday = getDailySpentCentsTx(buyerKey, nowMs);
      if (spentToday + amountCents > buyerDailyLimit) {
        return finalizeDeclineTx({
          txId,
          idempotencyKey: cleanIdem,
          scopeKey,
          fingerprint,
          buyerKey,
          merchantId: cleanMerchantId,
          paymentMethod: normalizedMethod,
          tokenHash,
          amountCents,
          currency: cleanCurrency,
          responseCode: '05',
          declineReason: 'DAILY_LIMIT_EXCEEDED',
          safeMessage: 'Payment exceeds your daily spending limit.',
          httpStatus: 422,
          ruleCode: 'DAILY_SPEND_LIMIT_EXCEEDED',
          riskMeta: { spentToday, amountCents, dailyLimitCents: buyerDailyLimit },
          nowIso,
        });
      }

      const oneHourAgoIso = new Date(nowMs - 3_600_000).toISOString();
      const recentCount = Number(
        db
          .prepare('SELECT COUNT(*) AS c FROM payments WHERE buyer_subject_key = ? AND created_at_iso >= ?;')
          .get(buyerKey, oneHourAgoIso)?.c || 0
      );
      if (recentCount >= maxHourlyCount) {
        return finalizeDeclineTx({
          txId,
          idempotencyKey: cleanIdem,
          scopeKey,
          fingerprint,
          buyerKey,
          merchantId: cleanMerchantId,
          paymentMethod: normalizedMethod,
          tokenHash,
          amountCents,
          currency: cleanCurrency,
          responseCode: '05',
          declineReason: 'VELOCITY_LIMIT_EXCEEDED',
          safeMessage: 'Too many payment attempts in the past hour. Please wait and try again.',
          httpStatus: 429,
          ruleCode: 'HOURLY_VELOCITY_LIMIT',
          riskMeta: { recentCount, maxHourlyCount },
          nowIso,
        });
      }

      const fifteenMinAgoIso = new Date(nowMs - 15 * 60_000).toISOString();
      const recentDeclines = Number(
        db
          .prepare("SELECT COUNT(*) AS c FROM payments WHERE buyer_subject_key = ? AND status = 'DECLINED' AND created_at_iso >= ?;")
          .get(buyerKey, fifteenMinAgoIso)?.c || 0
      );
      if (recentDeclines >= maxRecentDeclines) {
        return finalizeDeclineTx({
          txId,
          idempotencyKey: cleanIdem,
          scopeKey,
          fingerprint,
          buyerKey,
          merchantId: cleanMerchantId,
          paymentMethod: normalizedMethod,
          tokenHash,
          amountCents,
          currency: cleanCurrency,
          responseCode: '05',
          declineReason: 'DECLINE_COOLDOWN',
          safeMessage: 'Temporarily paused after multiple declined attempts. Please try again later.',
          httpStatus: 429,
          ruleCode: 'REPEATED_DECLINE_COOLDOWN',
          riskMeta: { recentDeclines, maxRecentDeclines },
          nowIso,
        });
      }

      // Flag (do NOT automatically block) unusually large amounts
      if (amountCents >= unusualAmountFlagCents) {
        writeRiskEventTx({
          subjectKey: buyerKey,
          transactionId: txId,
          ruleCode: 'HIGH_VALUE_PAYMENT_FLAG',
          decision: 'FLAG',
          metadata: { amountCents, thresholdCents: unusualAmountFlagCents },
          createdAtIso: nowIso,
        });
      }

      // Re-check buyer available balance right before double-entry debit
      const buyerPriorBalance = Number(buyerWallet.balance_cents);
      if (buyerPriorBalance < amountCents) {
        return finalizeDeclineTx({
          txId,
          idempotencyKey: cleanIdem,
          scopeKey,
          fingerprint,
          buyerKey,
          merchantId: cleanMerchantId,
          paymentMethod: normalizedMethod,
          tokenHash,
          amountCents,
          currency: cleanCurrency,
          responseCode: '51',
          declineReason: 'INSUFFICIENT_FUNDS',
          safeMessage: 'Insufficient available wallet balance for this payment.',
          httpStatus: 402,
          ruleCode: 'INSUFFICIENT_FUNDS',
          riskMeta: { requiredCents: amountCents },
          nowIso,
        });
      }

      // 5. Atomic Double-Entry Ledger Execution
      const merchantWalletKey = String(merchant.wallet_subject_key);
      const merchantWallet = ensureWalletRowTx(merchantWalletKey, nowMs, {
        currency: cleanCurrency,
        ownerType: 'MERCHANT',
      });
      const merchantPriorBalance = Number(merchantWallet.balance_cents);
      const buyerNextBalance = buyerPriorBalance - amountCents;
      const merchantNextBalance = merchantPriorBalance + amountCents;

      const ledgerTxId = `ltx_${crypto.randomBytes(9).toString('hex')}`;
      const debitEntryId = `ent_db_${crypto.randomBytes(8).toString('hex')}`;
      const creditEntryId = `ent_cr_${crypto.randomBytes(8).toString('hex')}`;
      const receiptId = `rcp_${crypto.randomBytes(8).toString('hex')}`;
      const safeMessage = `Payment approved to ${merchant.display_name} (sandbox wallet ledger).`;

      db.prepare(`
        INSERT INTO payments (
          transaction_id, idempotency_key, buyer_subject_key, merchant_id,
          payment_method, token_hash, amount_cents, currency, status,
          response_code, decline_reason, safe_message, created_at_iso, updated_at_iso
        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'PROCESSING', '', '', ?, ?, ?);
      `).run(txId, cleanIdem, buyerKey, cleanMerchantId, normalizedMethod, tokenHash, amountCents, cleanCurrency, safeMessage, nowIso, nowIso);

      db.prepare(`
        INSERT INTO ledger_transactions (ledger_tx_id, reference_type, reference_id, currency, total_amount_cents, created_at_iso)
        VALUES (?, 'PAYMENT', ?, ?, ?, ?);
      `).run(ledgerTxId, txId, cleanCurrency, amountCents, nowIso);

      db.prepare(`
        INSERT INTO ledger_entries (
          entry_id, ledger_tx_id, account_subject_key, direction, amount_cents, currency, balance_after_cents, created_at_iso
        ) VALUES (?, ?, ?, 'DEBIT', ?, ?, ?, ?);
      `).run(debitEntryId, ledgerTxId, buyerKey, amountCents, cleanCurrency, buyerNextBalance, nowIso);

      // Fault-injection hook used strictly by automated rollback tests (Test 8)
      if (typeof beforeCreditHook === 'function') {
        beforeCreditHook({ txId, ledgerTxId, buyerKey, merchantWalletKey, amountCents });
      }

      db.prepare(`
        INSERT INTO ledger_entries (
          entry_id, ledger_tx_id, account_subject_key, direction, amount_cents, currency, balance_after_cents, created_at_iso
        ) VALUES (?, ?, ?, 'CREDIT', ?, ?, ?, ?);
      `).run(creditEntryId, ledgerTxId, merchantWalletKey, amountCents, cleanCurrency, merchantNextBalance, nowIso);

      // Verify double-entry invariant BEFORE committing
      const checkRow = db
        .prepare(
          `SELECT
             COALESCE(SUM(CASE WHEN direction = 'DEBIT' THEN amount_cents ELSE 0 END), 0) AS debits,
             COALESCE(SUM(CASE WHEN direction = 'CREDIT' THEN amount_cents ELSE 0 END), 0) AS credits
           FROM ledger_entries
           WHERE ledger_tx_id = ?;`
        )
        .get(ledgerTxId);

      const debits = Number(checkRow?.debits || 0);
      const credits = Number(checkRow?.credits || 0);
      if (debits !== credits || debits !== amountCents || buyerNextBalance < 0) {
        throw new Error('Ledger double-entry invariant violation — transaction rolled back.');
      }

      // Update materialized wallet balances atomically
      db.prepare('UPDATE wallet_accounts SET balance_cents = ?, updated_at_ms = ? WHERE subject_key = ?;').run(
        buyerNextBalance,
        nowMs,
        buyerKey
      );
      db.prepare('UPDATE wallet_accounts SET balance_cents = ?, updated_at_ms = ? WHERE subject_key = ?;').run(
        merchantNextBalance,
        nowMs,
        merchantWalletKey
      );

      // 6. Finalize APPROVED status, immutable receipt, idempotency record & audit log
      const receiptSig = signPaymentReceipt({
        receiptId,
        transactionId: txId,
        status: 'APPROVED',
        approvalCode: '00',
        buyerKey,
        merchantId: cleanMerchantId,
        amountCents,
        currency: cleanCurrency,
        issuedAtIso: nowIso,
      });

      db.prepare(`
        INSERT INTO payment_receipts (
          receipt_id, transaction_id, status, approval_code, buyer_subject_key,
          merchant_id, amount_cents, currency, receipt_sig, safe_message, issued_at_iso
        ) VALUES (?, ?, 'APPROVED', '00', ?, ?, ?, ?, ?, ?, ?);
      `).run(receiptId, txId, buyerKey, cleanMerchantId, amountCents, cleanCurrency, receiptSig, safeMessage, nowIso);

      db.prepare(`
        UPDATE payments
        SET status = 'APPROVED', response_code = '00', ledger_tx_id = ?, receipt_id = ?, updated_at_iso = ?
        WHERE transaction_id = ?;
      `).run(ledgerTxId, receiptId, nowIso, txId);

      writeAuditTx({
        actorSubject: buyerKey,
        actorRole: 'buyer',
        action: 'PAYMENT_APPROVED',
        targetType: 'payment',
        targetId: txId,
        outcome: 'APPROVED',
        detail: { merchantId: cleanMerchantId, amountCents, currency: cleanCurrency, ledgerTxId, receiptId },
        createdAtIso: nowIso,
      });

      const responseBody = {
        ok: true,
        status: 'APPROVED',
        approval_code: '00',
        transaction_id: txId,
        receipt_id: receiptId,
        ledger_tx_id: ledgerTxId,
        buyer_id: buyerKey,
        merchant_id: cleanMerchantId,
        amount: Number(formatCentsDecimal(amountCents)),
        amount_cents: amountCents,
        currency: cleanCurrency,
        buyer_balance_after_cents: buyerNextBalance,
        message: safeMessage,
        receipt_signature: receiptSig,
        timestamp: nowIso,
        replayed: false,
        mode: 'SANDBOX_INTERNAL',
      };

      const expiresAtIso = new Date(nowMs + 7 * 86_400_000).toISOString();
      db.prepare(`
        INSERT INTO idempotency_records (
          scope_key, idempotency_key, request_fingerprint, transaction_id, status_code, response_json, created_at_iso, expires_at_iso
        ) VALUES (?, ?, ?, ?, 200, ?, ?, ?);
      `).run(scopeKey, cleanIdem, fingerprint, txId, JSON.stringify(responseBody), nowIso, expiresAtIso);

      return { statusCode: 200, body: responseBody };
    });
  }

  function getPayment(transactionId, { requesterSubject, isAdmin = false } = {}) {
    const cleanTxId = String(transactionId || '').trim();
    const row = db.prepare('SELECT * FROM payments WHERE transaction_id = ?;').get(cleanTxId);
    if (!row) return { statusCode: 404, body: { ok: false, code: 'PAYMENT_NOT_FOUND', error: 'Payment not found.' } };

    if (!isAdmin) {
      const reqKey = resolveSubjectKey(requesterSubject);
      const merchant = db.prepare('SELECT owner_subject_key FROM merchants WHERE merchant_id = ?;').get(row.merchant_id);
      if (row.buyer_subject_key !== reqKey && merchant?.owner_subject_key !== reqKey) {
        return { statusCode: 403, body: { ok: false, code: 'FORBIDDEN', error: 'Not authorized to view this payment.' } };
      }
    }
    return { statusCode: 200, body: { ok: true, payment: formatPaymentRecord(row) } };
  }

  function getPaymentReceipt(transactionId, { requesterSubject, isAdmin = false } = {}) {
    const access = getPayment(transactionId, { requesterSubject, isAdmin });
    if (access.statusCode !== 200) return access;
    const row = db.prepare('SELECT * FROM payment_receipts WHERE transaction_id = ?;').get(String(transactionId).trim());
    if (!row) return { statusCode: 404, body: { ok: false, code: 'RECEIPT_NOT_FOUND', error: 'Receipt not found.' } };
    return { statusCode: 200, body: { ok: true, receipt: formatReceiptPayload(row) } };
  }

  function reversePayment({ transactionId, actorSubject, isAdmin = false, reason = 'Merchant/Admin reversal' }) {
    const cleanTxId = String(transactionId || '').trim();
    const cleanReason = String(reason || 'Reversal').trim().slice(0, 160);
    const nowMs = now();
    const nowIso = new Date(nowMs).toISOString();

    return withTransaction(() => {
      const payment = db.prepare('SELECT * FROM payments WHERE transaction_id = ?;').get(cleanTxId);
      if (!payment) {
        return { statusCode: 404, body: { ok: false, code: 'PAYMENT_NOT_FOUND', error: 'Payment not found.' } };
      }
      const merchant = db.prepare('SELECT * FROM merchants WHERE merchant_id = ?;').get(payment.merchant_id);
      const actorKey = isAdmin ? 'admin' : resolveSubjectKey(actorSubject);
      if (!isAdmin && merchant?.owner_subject_key !== actorKey) {
        return { statusCode: 403, body: { ok: false, code: 'FORBIDDEN', error: 'Only the merchant owner or admin may reverse this payment.' } };
      }
      if (payment.status === 'REVERSED') {
        return { statusCode: 409, body: { ok: false, code: 'ALREADY_REVERSED', error: 'Payment has already been reversed.' } };
      }
      if (payment.status !== 'APPROVED') {
        return { statusCode: 422, body: { ok: false, code: 'NOT_REVERSIBLE', error: 'Only APPROVED payments can be reversed.' } };
      }

      const amountCents = Number(payment.amount_cents);
      const currency = String(payment.currency);
      const buyerKey = String(payment.buyer_subject_key);
      const merchantWalletKey = String(merchant.wallet_subject_key);

      const merchantWallet = ensureWalletRowTx(merchantWalletKey, nowMs, { currency, ownerType: 'MERCHANT' });
      const buyerWallet = ensureWalletRowTx(buyerKey, nowMs, { currency, ownerType: 'BUYER' });

      if (Number(merchantWallet.balance_cents) < amountCents) {
        return { statusCode: 409, body: { ok: false, code: 'MERCHANT_INSUFFICIENT_FUNDS', error: 'Merchant wallet has insufficient funds to reverse this payment.' } };
      }

      const merchantNext = Number(merchantWallet.balance_cents) - amountCents;
      const buyerNext = Number(buyerWallet.balance_cents) + amountCents;
      const revLedgerTxId = `ltx_rev_${crypto.randomBytes(8).toString('hex')}`;
      const revRefId = `rev_${crypto.randomBytes(8).toString('hex')}`;

      db.prepare(`
        INSERT INTO ledger_transactions (ledger_tx_id, reference_type, reference_id, currency, total_amount_cents, created_at_iso)
        VALUES (?, 'REVERSAL', ?, ?, ?, ?);
      `).run(revLedgerTxId, cleanTxId, currency, amountCents, nowIso);

      // Compensating entries: DEBIT merchant, CREDIT buyer (original entries remain untouched)
      db.prepare(`
        INSERT INTO ledger_entries (
          entry_id, ledger_tx_id, account_subject_key, direction, amount_cents, currency, balance_after_cents, created_at_iso
        ) VALUES (?, ?, ?, 'DEBIT', ?, ?, ?, ?);
      `).run(`ent_rdb_${crypto.randomBytes(8).toString('hex')}`, revLedgerTxId, merchantWalletKey, amountCents, currency, merchantNext, nowIso);

      db.prepare(`
        INSERT INTO ledger_entries (
          entry_id, ledger_tx_id, account_subject_key, direction, amount_cents, currency, balance_after_cents, created_at_iso
        ) VALUES (?, ?, ?, 'CREDIT', ?, ?, ?, ?);
      `).run(`ent_rcr_${crypto.randomBytes(8).toString('hex')}`, revLedgerTxId, buyerKey, amountCents, currency, buyerNext, nowIso);

      db.prepare('UPDATE wallet_accounts SET balance_cents = ?, updated_at_ms = ? WHERE subject_key = ?;').run(
        merchantNext,
        nowMs,
        merchantWalletKey
      );
      db.prepare('UPDATE wallet_accounts SET balance_cents = ?, updated_at_ms = ? WHERE subject_key = ?;').run(
        buyerNext,
        nowMs,
        buyerKey
      );
      db.prepare("UPDATE payments SET status = 'REVERSED', reversed_by_tx_id = ?, updated_at_iso = ? WHERE transaction_id = ?;").run(
        revRefId,
        nowIso,
        cleanTxId
      );

      writeAuditTx({
        actorSubject: actorKey,
        actorRole: isAdmin ? 'admin' : 'merchant',
        action: 'PAYMENT_REVERSED',
        targetType: 'payment',
        targetId: cleanTxId,
        outcome: 'REVERSED',
        detail: { reversalLedgerTxId: revLedgerTxId, reason: cleanReason, amountCents },
        createdAtIso: nowIso,
      });

      return {
        statusCode: 200,
        body: {
          ok: true,
          status: 'REVERSED',
          transaction_id: cleanTxId,
          reversal_id: revRefId,
          reversal_ledger_tx_id: revLedgerTxId,
          amount_cents: amountCents,
          amount: Number(formatCentsDecimal(amountCents)),
          currency,
          buyer_balance_after_cents: buyerNext,
          merchant_balance_after_cents: merchantNext,
          reason: cleanReason,
          timestamp: nowIso,
        },
      };
    });
  }

  function verifyLedgerIntegrity() {
    const totals = db
      .prepare(
        `SELECT
           COALESCE(SUM(CASE WHEN direction = 'DEBIT' THEN amount_cents ELSE 0 END), 0) AS total_debits,
           COALESCE(SUM(CASE WHEN direction = 'CREDIT' THEN amount_cents ELSE 0 END), 0) AS total_credits,
           COUNT(*) AS entry_count
         FROM ledger_entries;`
      )
      .get();

    const unbalancedTx = db
      .prepare(
        `SELECT t.ledger_tx_id, t.total_amount_cents,
           COALESCE(SUM(CASE WHEN e.direction = 'DEBIT' THEN e.amount_cents ELSE 0 END), 0) AS debits,
           COALESCE(SUM(CASE WHEN e.direction = 'CREDIT' THEN e.amount_cents ELSE 0 END), 0) AS credits
         FROM ledger_transactions t
         LEFT JOIN ledger_entries e ON e.ledger_tx_id = t.ledger_tx_id
         GROUP BY t.ledger_tx_id
         HAVING debits <> credits OR debits <> t.total_amount_cents;`
      )
      .all();

    const negativeWallets = db
      .prepare('SELECT subject_key, balance_cents FROM wallet_accounts WHERE balance_cents < 0;')
      .all();

    const approvedWithoutLedger = db
      .prepare(
        "SELECT transaction_id FROM payments WHERE status IN ('APPROVED', 'REVERSED') AND (ledger_tx_id IS NULL OR receipt_id IS NULL);"
      )
      .all();

    const totalDebits = Number(totals?.total_debits || 0);
    const totalCredits = Number(totals?.total_credits || 0);
    const ok =
      totalDebits === totalCredits &&
      unbalancedTx.length === 0 &&
      negativeWallets.length === 0 &&
      approvedWithoutLedger.length === 0;

    return {
      ok,
      totalDebitsCents: totalDebits,
      totalCreditsCents: totalCredits,
      entryCount: Number(totals?.entry_count || 0),
      unbalancedTransactions: unbalancedTx.length,
      negativeWallets: negativeWallets.length,
      approvedWithoutLedgerOrReceipt: approvedWithoutLedger.length,
    };
  }

  function seedDefaultSandboxMerchant() {
    const existing = db.prepare('SELECT merchant_id FROM merchants WHERE merchant_id = ?;').get(SANDBOX_DEFAULT_MERCHANT_ID);
    if (!existing) {
      registerMerchant({
        merchantId: SANDBOX_DEFAULT_MERCHANT_ID,
        ownerSubject: 'system_neon_merchant',
        displayName: 'Neon AI Sandbox Store',
        currency: 'USD',
        maxSinglePaymentCents,
        actorSubject: 'system',
        actorRole: 'system',
      });
    }
  }

  seedDefaultSandboxMerchant();

  return {
    registerMerchant,
    getMerchant,
    listMerchants,
    setMerchantStatus,
    setWalletStatus,
    getWalletSummary,
    getWalletLedgerTransactions,
    processPayment,
    getPayment,
    getPaymentReceipt,
    reversePayment,
    verifyLedgerIntegrity,
    recordSecurityEvent,
    resolveSubjectKey,
  };
}
