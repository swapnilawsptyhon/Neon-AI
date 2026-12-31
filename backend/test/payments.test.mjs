import assert from 'node:assert/strict';
import fs from 'node:fs';
import http from 'node:http';
import os from 'node:os';
import path from 'node:path';
import test from 'node:test';
import { loadConfig } from '../src/config.mjs';
import { signUserSessionToken } from '../src/crypto.mjs';
import { createPaymentService, parseAmountToCents } from '../src/paymentService.mjs';
import { createRequestHandler } from '../src/server.mjs';
import { openSqliteDb } from '../src/sqliteDb.mjs';
import { createSqliteOrderStore, createSqliteQuotaStore, createSqliteWalletStore } from '../src/sqliteStores.mjs';

const NOW_MS = Date.parse('2026-12-30T16:00:00.000Z');
const SECRET = 'pay_test_hmac_secret_32_characters_min';
const ADMIN_TOKEN = 'admin_pay_token_32_characters_long_x';

async function withPaymentServer({ beforeCreditHook = null, policy = {}, externalTokenValidator = null } = {}, fn) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'neon-payments-test-'));
  const sqliteDb = openSqliteDb({ persistDir: dir });
  const store = createSqliteOrderStore(sqliteDb, { now: () => NOW_MS });
  const quotaStore = createSqliteQuotaStore(sqliteDb, { dailyLimit: 20, now: () => NOW_MS });
  const walletStore = createSqliteWalletStore(sqliteDb, {
    signingSecretProvider: () => SECRET,
    now: () => NOW_MS,
  });
  const paymentService = createPaymentService(sqliteDb, {
    signingSecretProvider: () => SECRET,
    now: () => NOW_MS,
    policy,
    beforeCreditHook,
    externalTokenValidator,
  });

  const config = loadConfig({
    NODE_ENV: 'test',
    REQUIRE_CLIENT_AUTH: 'true',
    AUTH_TOKEN_SECRET: SECRET,
    ADMIN_API_TOKEN: ADMIN_TOKEN,
    RATE_LIMIT_PER_MINUTE: '500',
    ORDER_STORE_DIR: dir,
  });

  const handler = createRequestHandler({
    config,
    store,
    quotaStore,
    walletStore,
    paymentService,
    now: () => NOW_MS,
  });

  const server = http.createServer(handler);
  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
  const { port } = server.address();
  const baseUrl = `http://127.0.0.1:${port}`;

  try {
    await fn({ baseUrl, sqliteDb, walletStore, paymentService });
  } finally {
    await new Promise((resolve) => server.close(resolve));
    sqliteDb.close();
    fs.rmSync(dir, { recursive: true, force: true });
  }
}

function makeBuyerToken(accountId) {
  return signUserSessionToken({ accountId, secret: SECRET, nowMs: NOW_MS }).token;
}

test('P0. Monetary parser uses exact integer minor units with zero floating-point drift', () => {
  assert.equal(parseAmountToCents('49.99').amountCents, 4999);
  assert.equal(parseAmountToCents(19.99).amountCents, 1999);
  assert.equal(parseAmountToCents({ amount_cents: 2500 }).amountCents, 2500);
  assert.equal(parseAmountToCents('0').error !== undefined, true);
  assert.equal(parseAmountToCents('-10.00').error !== undefined, true);
  assert.equal(parseAmountToCents('12.345').error !== undefined, true);
  assert.equal(parseAmountToCents({ amount_cents: 12.5 }).error !== undefined, true);
});

test('P1. Test 1 — Successful payment ($100 -> $75 buyer / $25 merchant, balanced ledger, 1 receipt)', async () => {
  await withPaymentServer({}, async ({ baseUrl, walletStore, paymentService }) => {
    walletStore.creditWallet({ rawSubject: 'buyer_1', amountCents: 10_000, description: 'Seed funding' });
    const reg = paymentService.registerMerchant({
      merchantId: 'shop_alpha',
      ownerSubject: 'merchant_owner_1',
      displayName: 'Alpha Gear',
    });
    assert.equal(reg.ok, true);

    const tok = makeBuyerToken('buyer_1');
    const res = await fetch(`${baseUrl}/api/v1/payments`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${tok}`, 'Content-Type': 'application/json' },
      body: JSON.stringify({
        buyer_id: 'buyer_1',
        merchant_id: 'shop_alpha',
        amount: 25.00,
        currency: 'USD',
        payment_method: 'INTERNAL_WALLET',
        idempotency_key: 'idem_test_1_success',
      }),
    });
    assert.equal(res.status, 200);
    const body = await res.json();
    assert.equal(body.status, 'APPROVED');
    assert.equal(body.approval_code, '00');
    assert.equal(body.amount_cents, 2500);
    assert.ok(body.receipt_signature.startsWith('NP2.'));

    assert.equal(paymentService.getWalletSummary('buyer_1').balanceCents, 7500);
    assert.equal(paymentService.getWalletSummary('merchant_wallet:shop_alpha').balanceCents, 2500);

    // Fetch receipt & verify unauthorized third party is blocked
    const receiptRes = await fetch(`${baseUrl}/api/v1/payments/${body.transaction_id}/receipt`, {
      headers: { Authorization: `Bearer ${tok}` },
    });
    assert.equal(receiptRes.status, 200);
    assert.equal((await receiptRes.json()).receipt.receipt_id, body.receipt_id);

    const intruderRes = await fetch(`${baseUrl}/api/v1/payments/${body.transaction_id}/receipt`, {
      headers: { Authorization: `Bearer ${makeBuyerToken('buyer_intruder')}` },
    });
    assert.equal(intruderRes.status, 403);

    const integrity = paymentService.verifyLedgerIntegrity();
    assert.equal(integrity.ok, true);
    assert.equal(integrity.totalDebitsCents, 2500);
    assert.equal(integrity.totalCreditsCents, 2500);
  });
});

test('P2. Test 2 — Insufficient funds ($10 paying $25 -> DECLINED code 51, no balance/ledger change)', async () => {
  await withPaymentServer({}, async ({ baseUrl, walletStore, paymentService }) => {
    walletStore.creditWallet({ rawSubject: 'buyer_low', amountCents: 1000, description: 'Seed $10' });
    const res = await fetch(`${baseUrl}/api/v1/payments`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${makeBuyerToken('buyer_low')}`, 'Content-Type': 'application/json' },
      body: JSON.stringify({
        merchant_id: 'neon_store_sandbox',
        amount: 25.00,
        currency: 'USD',
        idempotency_key: 'idem_test_2_insuff',
      }),
    });
    assert.equal(res.status, 402);
    const body = await res.json();
    assert.equal(body.status, 'DECLINED');
    assert.equal(body.decline_code, '51');
    assert.equal(paymentService.getWalletSummary('buyer_low').balanceCents, 1000);
    assert.equal(paymentService.getWalletSummary('merchant_wallet:neon_store_sandbox').balanceCents, 0);
    assert.equal(paymentService.verifyLedgerIntegrity().entryCount, 0);
  });
});

test('P3. Test 3 & Test 4 — Duplicate idempotency replay & mismatched fingerprint rejection', async () => {
  await withPaymentServer({}, async ({ baseUrl, walletStore, paymentService }) => {
    walletStore.creditWallet({ rawSubject: 'buyer_idem', amountCents: 10_000, description: 'Seed' });
    const tok = makeBuyerToken('buyer_idem');

    const first = await (
      await fetch(`${baseUrl}/api/v1/payments`, {
        method: 'POST',
        headers: { Authorization: `Bearer ${tok}`, 'Content-Type': 'application/json' },
        body: JSON.stringify({
          merchant_id: 'neon_store_sandbox',
          amount: 25.00,
          currency: 'USD',
          idempotency_key: 'idem_test_3_replay',
        }),
      })
    ).json();

    // Test 3: Exact replay returns same transaction_id & receipt without charging again
    const second = await (
      await fetch(`${baseUrl}/api/v1/payments`, {
        method: 'POST',
        headers: { Authorization: `Bearer ${tok}`, 'Content-Type': 'application/json' },
        body: JSON.stringify({
          merchant_id: 'neon_store_sandbox',
          amount: 25.00,
          currency: 'USD',
          idempotency_key: 'idem_test_3_replay',
        }),
      })
    ).json();

    assert.equal(second.replayed, true);
    assert.equal(second.transaction_id, first.transaction_id);
    assert.equal(second.receipt_id, first.receipt_id);
    assert.equal(paymentService.getWalletSummary('buyer_idem').balanceCents, 7500);
    assert.equal(paymentService.verifyLedgerIntegrity().entryCount, 2);

    // Test 4: Reused key with different amount ($40) -> 409 IDEMPOTENCY_CONFLICT
    const conflictRes = await fetch(`${baseUrl}/api/v1/payments`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${tok}`, 'Content-Type': 'application/json' },
      body: JSON.stringify({
        merchant_id: 'neon_store_sandbox',
        amount: 40.00,
        currency: 'USD',
        idempotency_key: 'idem_test_3_replay',
      }),
    });
    assert.equal(conflictRes.status, 409);
    assert.equal((await conflictRes.json()).code, 'IDEMPOTENCY_CONFLICT');
    assert.equal(paymentService.getWalletSummary('buyer_idem').balanceCents, 7500);
  });
});

test('P4. Test 5 — Concurrent payments (two simultaneous $70 charges from $100 -> at most 1 approved)', async () => {
  await withPaymentServer({}, async ({ baseUrl, walletStore, paymentService }) => {
    walletStore.creditWallet({ rawSubject: 'buyer_race', amountCents: 10_000, description: 'Seed' });
    const tok = makeBuyerToken('buyer_race');

    const [r1, r2] = await Promise.all([
      fetch(`${baseUrl}/api/v1/payments`, {
        method: 'POST',
        headers: { Authorization: `Bearer ${tok}`, 'Content-Type': 'application/json' },
        body: JSON.stringify({
          merchant_id: 'neon_store_sandbox',
          amount: 70.00,
          currency: 'USD',
          idempotency_key: 'idem_race_one_aaaa',
        }),
      }),
      fetch(`${baseUrl}/api/v1/payments`, {
        method: 'POST',
        headers: { Authorization: `Bearer ${tok}`, 'Content-Type': 'application/json' },
        body: JSON.stringify({
          merchant_id: 'neon_store_sandbox',
          amount: 70.00,
          currency: 'USD',
          idempotency_key: 'idem_race_two_bbbb',
        }),
      }),
    ]);

    const statuses = [r1.status, r2.status].sort();
    assert.deepEqual(statuses, [200, 402]);
    assert.equal(paymentService.getWalletSummary('buyer_race').balanceCents, 3000);
    assert.equal(paymentService.getWalletSummary('merchant_wallet:neon_store_sandbox').balanceCents, 7000);
    assert.equal(paymentService.verifyLedgerIntegrity().ok, true);
  });
});

test('P5. Test 6 & Test 7 — Invalid external token, raw PAN rejection, and transaction limit checks', async () => {
  await withPaymentServer(
    {
      policy: { maxSinglePaymentCents: 50_000 }, // $500 max
      externalTokenValidator: ({ token }) =>
        token === 'tok_sandbox_ok' ? { valid: true } : { valid: false, reason: 'EXPIRED_TOKEN' },
    },
    async ({ baseUrl, walletStore, paymentService }) => {
      walletStore.creditWallet({ rawSubject: 'buyer_lim', amountCents: 100_000, description: 'Seed $1000' });
      const tok = makeBuyerToken('buyer_lim');

      // Raw PAN strictly rejected
      const panRes = await fetch(`${baseUrl}/api/v1/payments`, {
        method: 'POST',
        headers: { Authorization: `Bearer ${tok}`, 'Content-Type': 'application/json' },
        body: JSON.stringify({
          merchant_id: 'neon_store_sandbox',
          amount: 10.00,
          currency: 'USD',
          payment_method_token: '4111 1111 1111 1111',
          idempotency_key: 'idem_test_pan_1234',
        }),
      });
      assert.equal(panRes.status, 400);
      assert.equal((await panRes.json()).code, 'RAW_CARD_DATA_FORBIDDEN');

      // Test 6: Invalid/expired token declined with code 14
      const badTokRes = await fetch(`${baseUrl}/api/v1/payments`, {
        method: 'POST',
        headers: { Authorization: `Bearer ${tok}`, 'Content-Type': 'application/json' },
        body: JSON.stringify({
          merchant_id: 'neon_store_sandbox',
          amount: 10.00,
          currency: 'USD',
          payment_method: 'EXTERNAL_TOKEN',
          payment_method_token: 'tok_expired_123',
          idempotency_key: 'idem_test_6_badtok',
        }),
      });
      assert.equal(badTokRes.status, 422);
      assert.equal((await badTokRes.json()).decline_code, '14');

      // Test 7: Exceeds $500 configured single-payment limit
      const limRes = await fetch(`${baseUrl}/api/v1/payments`, {
        method: 'POST',
        headers: { Authorization: `Bearer ${tok}`, 'Content-Type': 'application/json' },
        body: JSON.stringify({
          merchant_id: 'neon_store_sandbox',
          amount: 600.00,
          currency: 'USD',
          idempotency_key: 'idem_test_7_limit',
        }),
      });
      assert.equal(limRes.status, 422);
      assert.equal((await limRes.json()).decline_code, '05');
      assert.equal(paymentService.getWalletSummary('buyer_lim').balanceCents, 100_000);
      assert.equal(paymentService.verifyLedgerIntegrity().entryCount, 0);
    }
  );
});

test('P6. Test 8 — Simulated DB failure between debit & credit triggers full atomic rollback', async () => {
  let shouldFail = true;
  await withPaymentServer(
    {
      beforeCreditHook: () => {
        if (shouldFail) throw new Error('SIMULATED_CRASH_BETWEEN_DEBIT_AND_CREDIT');
      },
    },
    async ({ baseUrl, walletStore, paymentService }) => {
      walletStore.creditWallet({ rawSubject: 'buyer_rb', amountCents: 10_000, description: 'Seed' });
      const tok = makeBuyerToken('buyer_rb');

      const failedRes = await fetch(`${baseUrl}/api/v1/payments`, {
        method: 'POST',
        headers: { Authorization: `Bearer ${tok}`, 'Content-Type': 'application/json' },
        body: JSON.stringify({
          merchant_id: 'neon_store_sandbox',
          amount: 30.00,
          currency: 'USD',
          idempotency_key: 'idem_test_8_rollback',
        }),
      });
      assert.equal(failedRes.status, 500);
      assert.equal(paymentService.getWalletSummary('buyer_rb').balanceCents, 10_000);
      assert.equal(paymentService.verifyLedgerIntegrity().entryCount, 0);
      assert.equal(paymentService.verifyLedgerIntegrity().ok, true);

      // Retry with the same key after recovery succeeds cleanly once
      shouldFail = false;
      const okRes = await fetch(`${baseUrl}/api/v1/payments`, {
        method: 'POST',
        headers: { Authorization: `Bearer ${tok}`, 'Content-Type': 'application/json' },
        body: JSON.stringify({
          merchant_id: 'neon_store_sandbox',
          amount: 30.00,
          currency: 'USD',
          idempotency_key: 'idem_test_8_rollback',
        }),
      });
      assert.equal(okRes.status, 200);
      assert.equal(paymentService.getWalletSummary('buyer_rb').balanceCents, 7000);
      assert.equal(paymentService.verifyLedgerIntegrity().entryCount, 2);
    }
  );
});

test('P7. Test 9, 10, 11 — Lost-response recovery, unauthorized wallet denial, immutable triggers & reversal integrity', async () => {
  await withPaymentServer({}, async ({ baseUrl, sqliteDb, walletStore, paymentService }) => {
    walletStore.creditWallet({ rawSubject: 'buyer_a', amountCents: 10_000, description: 'Seed A' });
    const tokA = makeBuyerToken('buyer_a');
    const tokB = makeBuyerToken('buyer_b');

    // Test 10: Buyer B attempts to pay using Buyer A's buyer_id -> 403 + risk/audit event logged
    const unauth = await fetch(`${baseUrl}/api/v1/payments`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${tokB}`, 'Content-Type': 'application/json' },
      body: JSON.stringify({
        buyer_id: 'buyer_a',
        merchant_id: 'neon_store_sandbox',
        amount: 20.00,
        currency: 'USD',
        idempotency_key: 'idem_test_10_unauth',
      }),
    });
    assert.equal(unauth.status, 403);
    assert.equal(paymentService.getWalletSummary('buyer_a').balanceCents, 10_000);
    const riskCount = sqliteDb.db.prepare('SELECT COUNT(*) AS c FROM risk_events;').get().c;
    assert.ok(riskCount >= 1);

    // Test 9: Commit payment then simulate lost response by retrying with same key
    const p1 = await (
      await fetch(`${baseUrl}/api/v1/payments`, {
        method: 'POST',
        headers: { Authorization: `Bearer ${tokA}`, 'Content-Type': 'application/json' },
        body: JSON.stringify({
          merchant_id: 'neon_store_sandbox',
          amount: 49.99,
          currency: 'USD',
          idempotency_key: 'idem_test_9_lost_resp',
        }),
      })
    ).json();
    const p2 = await (
      await fetch(`${baseUrl}/api/v1/payments`, {
        method: 'POST',
        headers: { Authorization: `Bearer ${tokA}`, 'Content-Type': 'application/json' },
        body: JSON.stringify({
          merchant_id: 'neon_store_sandbox',
          amount: 49.99,
          currency: 'USD',
          idempotency_key: 'idem_test_9_lost_resp',
        }),
      })
    ).json();
    assert.equal(p2.replayed, true);
    assert.equal(p2.receipt_id, p1.receipt_id);
    assert.equal(paymentService.getWalletSummary('buyer_a').balanceCents, 5001);

    // Ledger immutability trigger rejects direct UPDATE/DELETE
    assert.throws(() => {
      sqliteDb.db.prepare('UPDATE ledger_entries SET amount_cents = 1;').run();
    });
    assert.throws(() => {
      sqliteDb.db.prepare('DELETE FROM ledger_entries;').run();
    });

    // Authorized admin reversal creates compensating entries & restores exact balance
    const revRes = await fetch(`${baseUrl}/api/v1/payments/${p1.transaction_id}/reverse`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${ADMIN_TOKEN}`, 'Content-Type': 'application/json' },
      body: JSON.stringify({ reason: 'Customer return' }),
    });
    assert.equal(revRes.status, 200);
    assert.equal(paymentService.getWalletSummary('buyer_a').balanceCents, 10_000);
    assert.equal(paymentService.getWalletSummary('merchant_wallet:neon_store_sandbox').balanceCents, 0);

    // Test 11: Admin ledger integrity audit confirms balanced debits == credits
    const auditRes = await fetch(`${baseUrl}/api/v1/admin/ledger/integrity`, {
      headers: { Authorization: `Bearer ${ADMIN_TOKEN}` },
    });
    assert.equal(auditRes.status, 200);
    const audit = await auditRes.json();
    assert.equal(audit.ok, true);
    assert.equal(audit.totalDebitsCents, 9998); // 4999 payment + 4999 reversal
    assert.equal(audit.totalCreditsCents, 9998);
    assert.equal(audit.entryCount, 4);
    assert.equal(audit.negativeWallets, 0);

    // Frozen wallet blocks new payments
    await fetch(`${baseUrl}/api/v1/admin/wallets/policy`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${ADMIN_TOKEN}`, 'Content-Type': 'application/json' },
      body: JSON.stringify({ account_id: 'buyer_a', status: 'FROZEN' }),
    });
    const frozenRes = await fetch(`${baseUrl}/api/v1/payments`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${tokA}`, 'Content-Type': 'application/json' },
      body: JSON.stringify({
        merchant_id: 'neon_store_sandbox',
        amount: 5.00,
        currency: 'USD',
        idempotency_key: 'idem_test_frozen_1',
      }),
    });
    assert.equal(frozenRes.status, 403);
    assert.equal((await frozenRes.json()).decline_code, '05');

    // External webhook fails closed in sandbox mode
    const whRes = await fetch(`${baseUrl}/api/v1/payments/provider-webhooks`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: '{}',
    });
    assert.equal(whRes.status, 503);
  });
});
