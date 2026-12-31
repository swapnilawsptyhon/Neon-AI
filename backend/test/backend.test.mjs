import assert from 'node:assert/strict';
import crypto from 'node:crypto';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import test from 'node:test';
import { fileURLToPath } from 'node:url';
import { loadConfig } from '../src/config.mjs';
import { createSecretStore } from '../src/secretStore.mjs';
import http from 'node:http';
import vercelHandler, {
  buildDefaultRuntime,
  createApp,
  isServerlessRuntime,
  resolveWritableDataDir,
} from '../src/server.mjs';
import { createFootballDataClient } from '../src/footballData.mjs';
import { createOrderStore } from '../src/store.mjs';
import { createQuotaStore, normalizeQuotaSubject } from '../src/quota.mjs';
import { openSqliteDb } from '../src/sqliteDb.mjs';
import {
  createSqliteOrderStore,
  createSqliteQuotaStore,
  createSqliteRevocationStore,
  migrateLegacyJsonIntoSqlite,
} from '../src/sqliteStores.mjs';
import { runLiveSmokeCheck } from '../scripts/smoke-live.mjs';
import {
  validateCheckoutRequest,
  validatePublicHttpsUrl,
  validateSearchRequest,
  validateTrustedCheckoutUrl,
} from '../src/validation.mjs';

const TEST_NOW_MS = Date.parse('2026-12-23T20:00:00.000Z');
const DUFFEL_WEBHOOK_SECRET = 'duffel_whsec_test_secret_654321';

function makeBaseConfig(overrides = {}) {
  return loadConfig({
    NODE_ENV: 'test',
    PUBLIC_BASE_URL: 'https://api.neonai.example',
    DUFFEL_ACCESS_TOKEN: 'duffel_test_token',
    DUFFEL_WEBHOOK_SECRET,
    PAYPAL_ENV: 'sandbox',
    PAYPAL_CLIENT_ID: 'pp_client_id_base',
    PAYPAL_CLIENT_SECRET: 'pp_client_secret_base',
    PAYPAL_WEBHOOK_ID: 'WH-BASE-TEST',
    ADMIN_API_TOKEN: 'admin_test_token_value',
    APP_RETURN_SCHEME: 'neonai://flights/return',
    ALLOW_THIRD_PARTY_PAYMENTS: 'true',
    DEFAULT_PAYMENT_PROVIDER: 'paypal',
    ...overrides,
  });
}

function makeDuffelOfferFixture(overrides = {}) {
  return {
    id: 'off_test_sfo_hnd_001',
    owner: { iata_code: 'NH', name: 'All Nippon Airways' },
    total_amount: '890.50',
    total_currency: 'USD',
    expires_at: '2026-12-24T20:00:00.000Z',
    passengers: [{ id: 'pas_test_001', type: 'adult' }],
    slices: [
      {
        duration: 'PT11H15M',
        origin: { iata_code: 'SFO' },
        destination: { iata_code: 'HND' },
        segments: [
          {
            origin: { iata_code: 'SFO' },
            destination: { iata_code: 'HND' },
            departing_at: '2026-12-24T11:25:00',
            arriving_at: '2026-12-25T15:40:00',
            marketing_carrier: { iata_code: 'NH', name: 'All Nippon Airways' },
            marketing_carrier_flight_number: '7',
            passengers: [
              {
                cabin_class: 'business',
                baggages: [
                  { type: 'checked', quantity: 2 },
                  { type: 'carry_on', quantity: 1 },
                ],
              },
            ],
          },
        ],
      },
    ],
    ...overrides,
  };
}

async function withServer(options, fn) {
  const server = createApp({ now: () => TEST_NOW_MS, ...options });
  await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
  const { port } = server.address();
  const baseUrl = `http://127.0.0.1:${port}`;
  try {
    await fn(baseUrl);
  } finally {
    await new Promise((resolve) => server.close(resolve));
  }
}

test('health endpoint reports boolean flags and never leaks secret values', async () => {
  const config = makeBaseConfig({ XAI_API_KEY: 'xai_super_secret', ANTHROPIC_API_KEY: 'sk-ant-secret' });
  await withServer({ config, fetchImpl: async () => { throw new Error('unused'); } }, async (baseUrl) => {
    const res = await fetch(`${baseUrl}/health`);
    assert.equal(res.status, 200);
    const body = await res.json();
    assert.equal(body.ok, true);
    assert.equal(body.flights.duffelConfigured, true);
    assert.equal(body.flights.paypalConfigured, true);
    assert.equal(body.flights.paypalWebhookConfigured, true);
    assert.equal('stripeConfigured' in body.flights, false);
    assert.equal(body.aiCouncil.grok, true);
    assert.equal(body.aiCouncil.claude, true);
    assert.equal(body.aiCouncil.chatgpt, false);
    const raw = JSON.stringify(body);
    assert.equal(raw.includes('duffel_test_token'), false);
    assert.equal(raw.includes('pp_client_secret_base'), false);
    assert.equal(raw.includes('xai_super_secret'), false);
    assert.equal(raw.includes('sk-ant-secret'), false);
    assert.equal(res.headers.get('x-content-type-options'), 'nosniff');
  });
});

test('validatePublicHttpsUrl blocks http, credentials, loopback, private IPs, and IPv4-mapped IPv6', () => {
  assert.ok(validatePublicHttpsUrl('https://www.sandbox.paypal.com/checkoutnow?token=PP_TEST_123'));
  assert.equal(validatePublicHttpsUrl('http://www.sandbox.paypal.com/checkoutnow?token=PP_TEST_123'), null);
  assert.equal(validatePublicHttpsUrl('https://user:pass@example.com/pay'), null);
  assert.equal(validatePublicHttpsUrl('https://localhost:8080/pay'), null);
  assert.equal(validatePublicHttpsUrl('https://127.0.0.1/pay'), null);
  assert.equal(validatePublicHttpsUrl('https://169.254.169.254/latest/meta-data'), null);
  assert.equal(validatePublicHttpsUrl('https://10.0.0.5/pay'), null);
  assert.equal(validatePublicHttpsUrl('https://192.168.1.2/pay'), null);
  assert.equal(validatePublicHttpsUrl('https://[::ffff:127.0.0.1]/pay'), null);
});

test('full end-to-end live flow: search -> checkout (authoritative fare + idempotency) -> signed PayPal webhook -> Duffel ticketing -> PII-scrubbed order lookup', async () => {
  let duffelOrderCalls = 0;
  let paypalOrderCalls = 0;
  let capturedPayPalBody = null;
  let capturedDuffelOrderBody = null;
  let lastCustomOrderId = '';
  let webhookVerifyValid = true;

  const stubFetch = async (url, init = {}) => {
    const u = String(url);
    if (u.includes('/air/offer_requests')) {
      return new Response(JSON.stringify({ data: { offers: [makeDuffelOfferFixture()] } }), { status: 200 });
    }
    if (u.includes('/v1/oauth2/token')) {
      return new Response(JSON.stringify({ access_token: 'pp_e2e_tok', expires_in: 3600 }), { status: 200 });
    }
    if (u.includes('/v2/checkout/orders') && init.method === 'POST' && !u.includes('/capture')) {
      paypalOrderCalls += 1;
      capturedPayPalBody = JSON.parse(String(init.body || '{}'));
      lastCustomOrderId = capturedPayPalBody.purchase_units[0].custom_id;
      return new Response(
        JSON.stringify({
          id: 'PP_SESSION_001',
          links: [{ rel: 'approve', href: 'https://www.sandbox.paypal.com/checkoutnow?token=PP_SESSION_001' }],
        }),
        { status: 201 }
      );
    }
    if (u.includes('/v2/checkout/orders/PP_SESSION_001') && (!init.method || init.method === 'GET')) {
      return new Response(
        JSON.stringify({
          id: 'PP_SESSION_001',
          status: 'COMPLETED',
          payer: { email_address: 'ada@paypal.example' },
          purchase_units: [
            {
              custom_id: lastCustomOrderId,
              payments: {
                captures: [
                  {
                    id: 'CAP_LIVE_001',
                    status: 'COMPLETED',
                    amount: { currency_code: 'USD', value: '890.50' },
                  },
                ],
              },
            },
          ],
        }),
        { status: 200 }
      );
    }
    if (u.includes('/v1/notifications/verify-webhook-signature')) {
      return new Response(JSON.stringify({ verification_status: webhookVerifyValid ? 'SUCCESS' : 'FAILURE' }), {
        status: 200,
      });
    }
    if (u.includes('/air/orders') && init.method === 'POST') {
      duffelOrderCalls += 1;
      capturedDuffelOrderBody = JSON.parse(String(init.body));
      return new Response(
        JSON.stringify({
          data: {
            id: 'ord_duffel_live_777',
            booking_reference: 'NH8K2Q',
            documents: [{ unique_identifier: '205-9876543210' }],
            owner: { airline_url: 'https://www.ana.co.jp/en/us/travel-information/check-in/' },
          },
        }),
        { status: 201 }
      );
    }
    return new Response(JSON.stringify({ error: { message: `Unexpected call: ${u}` } }), { status: 500 });
  };

  await withServer({ config: makeBaseConfig(), fetchImpl: stubFetch }, async (baseUrl) => {
    // 1. Validation guard
    const badSearch = await fetch(`${baseUrl}/v1/flights/offers/search`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ originCode: 'SFO', destCode: 'SFO', departureDate: '2026-02-29', cabinClass: 'Economy', adults: 1 }),
    });
    assert.equal(badSearch.status, 400);

    // 2. Search live offers
    const searchRes = await fetch(`${baseUrl}/v1/flights/offers/search`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        originCode: 'sfo',
        destCode: 'hnd',
        departureDate: '2026-12-24',
        cabinClass: 'Business',
        adults: 1,
        preferredCarrierCode: 'NH',
      }),
    });
    assert.equal(searchRes.status, 200);
    const searchData = await searchRes.json();
    assert.equal(searchData.offers.length, 1);
    assert.equal(searchData.offers[0].totalAmountCents, 89050);
    assert.equal(searchData.offers[0].durationLabel, '11h 15m');
    assert.equal(searchData.offers[0].flightNumber, 'NH 7');

    // 3. Create checkout with tampered client price (server MUST ignore client price)
    const checkoutPayload = {
      offerId: 'off_test_sfo_hnd_001',
      totalAmountCents: 100, // tampered attempt
      currency: 'EUR',       // tampered attempt
      traveler: {
        firstName: 'Ada',
        lastName: 'Lovelace',
        dateOfBirth: '1992-05-14',
        email: 'ada@example.com',
        phone: '+1 415 555 0199',
        title: 'ms',
        gender: 'f',
      },
    };
    const coRes1 = await fetch(`${baseUrl}/v1/flights/checkout`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', 'Idempotency-Key': 'idem-key-flight-001' },
      body: JSON.stringify(checkoutPayload),
    });
    assert.equal(coRes1.status, 201);
    const session1 = await coRes1.json();
    assert.equal(session1.amountCents, 89050);
    assert.equal(session1.currency, 'USD');
    assert.equal(session1.status, 'PENDING_PAYMENT');
    assert.equal(capturedPayPalBody.purchase_units[0].amount.value, '890.50');
    assert.equal(capturedPayPalBody.purchase_units[0].amount.currency_code, 'USD');

    // Idempotency replay returns same order without creating a second PayPal order
    const coRes2 = await fetch(`${baseUrl}/v1/flights/checkout`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', 'Idempotency-Key': 'idem-key-flight-001' },
      body: JSON.stringify(checkoutPayload),
    });
    assert.equal(coRes2.status, 200);
    const session2 = await coRes2.json();
    assert.equal(session2.orderId, session1.orderId);
    assert.equal(paypalOrderCalls, 1);

    // 4. Reject unsigned PayPal webhook
    const webhookBody = JSON.stringify({
      id: 'WH-PP-PAID-001',
      event_type: 'PAYMENT.CAPTURE.COMPLETED',
      resource: {
        id: 'CAP_LIVE_001',
        custom_id: session1.orderId,
      },
    });
    const unsignedRes = await fetch(`${baseUrl}/v1/webhooks/paypal`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: webhookBody,
    });
    assert.equal(unsignedRes.status, 401);

    // 5. Reject failed cryptographic PayPal webhook verification
    const ppHeaders = {
      'Content-Type': 'application/json',
      'paypal-auth-algo': 'SHA256withRSA',
      'paypal-cert-url': 'https://api.sandbox.paypal.com/v1/notifications/certs/CERT-E2E',
      'paypal-transmission-id': 'tx-e2e-1',
      'paypal-transmission-sig': 'sig-e2e-1',
      'paypal-transmission-time': new Date(TEST_NOW_MS).toISOString(),
    };
    webhookVerifyValid = false;
    const failedSigRes = await fetch(`${baseUrl}/v1/webhooks/paypal`, {
      method: 'POST',
      headers: ppHeaders,
      body: webhookBody,
    });
    assert.equal(failedSigRes.status, 401);

    // 6. Accept valid signed PayPal webhook -> reconciles & issues Duffel order
    webhookVerifyValid = true;
    const whRes = await fetch(`${baseUrl}/v1/webhooks/paypal`, {
      method: 'POST',
      headers: ppHeaders,
      body: webhookBody,
    });
    assert.equal(whRes.status, 200);
    assert.equal(duffelOrderCalls, 1);
    assert.equal(capturedDuffelOrderBody.data.passengers[0].title, 'ms');
    assert.equal(capturedDuffelOrderBody.data.passengers[0].gender, 'f');
    assert.equal(capturedDuffelOrderBody.data.payments[0].amount, '890.50');

    // Duplicate webhook replay must NOT double-book Duffel
    const dupRes = await fetch(`${baseUrl}/v1/webhooks/paypal`, {
      method: 'POST',
      headers: ppHeaders,
      body: webhookBody,
    });
    assert.equal(dupRes.status, 200);
    assert.equal((await dupRes.json()).duplicate, true);
    assert.equal(duffelOrderCalls, 1);

    // 7. Fetch public order status — verify exact Android contract fields and zero PII leakage
    const orderRes = await fetch(`${baseUrl}/v1/flights/orders/${session1.orderId}`);
    assert.equal(orderRes.status, 200);
    const order = await orderRes.json();
    assert.equal(order.status, 'TICKETED');
    assert.equal(order.pnrCode, 'NH8K2Q');
    assert.equal(order.eTicketNumber, '205-9876543210');
    assert.equal(order.passengerName, 'Ada Lovelace');
    assert.equal(order.amountPaidCents, 89050);
    assert.equal(order.paymentMethodSummary, 'PayPal (ada@paypal.example)');
    assert.equal(order.checkInUrl, 'https://www.ana.co.jp/en/us/travel-information/check-in/');
    const orderRaw = JSON.stringify(order);
    assert.equal(orderRaw.includes('ada@example.com'), false);
    assert.equal(orderRaw.includes('1992-05-14'), false);
    assert.equal(orderRaw.includes('+14155550199'), false);
    assert.equal(orderRaw.includes('PP_SESSION_001'), false);

    // Bad percent encoding returns 400 cleanly
    const badEncodingRes = await fetch(`${baseUrl}/v1/flights/orders/%E0%A4%A`);
    assert.equal(badEncodingRes.status, 400);
  });
});

test('amount mismatch blocks auto-ticketing; transient Duffel failure keeps PAID_ISSUING until admin retry succeeds', async () => {
  let failFirstIssue = true;
  let nextOrderSeq = 0;
  let captureAmount = '1.00';
  const customOrderIds = {};
  const stubFetch = async (url, init = {}) => {
    const u = String(url);
    if (u.includes('/air/offer_requests')) {
      return new Response(JSON.stringify({ data: { offers: [makeDuffelOfferFixture()] } }), { status: 200 });
    }
    if (u.includes('/v1/oauth2/token')) {
      return new Response(JSON.stringify({ access_token: 'pp_retry_tok', expires_in: 3600 }), { status: 200 });
    }
    if (u.includes('/v2/checkout/orders') && init.method === 'POST' && !u.includes('/capture')) {
      nextOrderSeq += 1;
      const ppId = `PP_RETRY_${nextOrderSeq}`;
      const body = JSON.parse(String(init.body || '{}'));
      customOrderIds[ppId] = body.purchase_units[0].custom_id;
      return new Response(
        JSON.stringify({
          id: ppId,
          links: [{ rel: 'approve', href: `https://www.sandbox.paypal.com/checkoutnow?token=${ppId}` }],
        }),
        { status: 201 }
      );
    }
    if (u.includes('/v2/checkout/orders/') && u.includes('/capture')) {
      const ppId = u.split('/v2/checkout/orders/')[1].split('/')[0];
      return new Response(
        JSON.stringify({
          id: ppId,
          status: 'COMPLETED',
          purchase_units: [
            {
              custom_id: customOrderIds[ppId],
              payments: {
                captures: [
                  {
                    id: `CAP_${ppId}`,
                    status: 'COMPLETED',
                    amount: { currency_code: 'USD', value: captureAmount },
                  },
                ],
              },
            },
          ],
        }),
        { status: 201 }
      );
    }
    if (u.includes('/air/orders')) {
      if (failFirstIssue) {
        failFirstIssue = false;
        return new Response(JSON.stringify({ errors: [{ message: 'Supplier timeout' }] }), { status: 503 });
      }
      return new Response(
        JSON.stringify({ data: { id: 'ord_retry_ok', booking_reference: 'TRY123', documents: [] } }),
        { status: 201 }
      );
    }
    return new Response('{}', { status: 404 });
  };

  await withServer({ config: makeBaseConfig(), fetchImpl: stubFetch }, async (baseUrl) => {
    await fetch(`${baseUrl}/v1/flights/offers/search`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ originCode: 'SFO', destCode: 'HND', departureDate: '2026-12-24', cabinClass: 'Business', adults: 1 }),
    });
    const sessionUnderpaid = await (
      await fetch(`${baseUrl}/v1/flights/checkout`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json', 'Idempotency-Key': 'idem-underpaid-1' },
        body: JSON.stringify({
          offerId: 'off_test_sfo_hnd_001',
          traveler: { firstName: 'Grace', lastName: 'Hopper', dateOfBirth: '1988-12-09', email: 'grace@example.com', phone: '+14155550100' },
        }),
      })
    ).json();

    // Underpaid capture must NOT issue ticket
    captureAmount = '1.00';
    const underpaidRes = await fetch(
      `${baseUrl}/v1/flights/checkout/return?provider=paypal&order_id=${sessionUnderpaid.orderId}&token=PP_RETRY_1`
    );
    assert.equal(underpaidRes.status, 200);
    assert.ok((await underpaidRes.text()).includes('Payment Under Review'));

    // Retry blocked because paid amount doesn't match fare
    const blockedRetry = await fetch(`${baseUrl}/v1/flights/orders/${sessionUnderpaid.orderId}/retry-issue`, {
      method: 'POST',
      headers: { Authorization: 'Bearer admin_test_token_value' },
    });
    assert.equal(blockedRetry.status, 409);

    // Second order: valid full payment capture hitting transient Duffel 503 failure
    const sessionRetry = await (
      await fetch(`${baseUrl}/v1/flights/checkout`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json', 'Idempotency-Key': 'idem-valid-retry-2' },
        body: JSON.stringify({
          offerId: 'off_test_sfo_hnd_001',
          traveler: { firstName: 'Grace', lastName: 'Hopper', dateOfBirth: '1988-12-09', email: 'grace@example.com', phone: '+14155550100' },
        }),
      })
    ).json();
    captureAmount = '890.50';
    const failRes = await fetch(
      `${baseUrl}/v1/flights/checkout/return?provider=paypal&order_id=${sessionRetry.orderId}&token=PP_RETRY_2`
    );
    assert.equal(failRes.status, 200);
    const pendingOrder = await (await fetch(`${baseUrl}/v1/flights/orders/${sessionRetry.orderId}`)).json();
    assert.equal(pendingOrder.status, 'PAID_ISSUING');

    // Retry without admin token fails closed
    const unauthRetry = await fetch(`${baseUrl}/v1/flights/orders/${sessionRetry.orderId}/retry-issue`, { method: 'POST' });
    assert.equal(unauthRetry.status, 401);

    // Admin retry succeeds
    const okRetry = await fetch(`${baseUrl}/v1/flights/orders/${sessionRetry.orderId}/retry-issue`, {
      method: 'POST',
      headers: { Authorization: 'Bearer admin_test_token_value' },
    });
    assert.equal(okRetry.status, 200);
    const issued = await okRetry.json();
    assert.equal(issued.status, 'TICKETED');
    assert.equal(issued.pnrCode, 'TRY123');
  });
});

test('checkout return HTML page escapes/rejects XSS payloads, never fakes payment success, and sets strict CSP', async () => {
  await withServer({ config: makeBaseConfig() }, async (baseUrl) => {
    const res = await fetch(`${baseUrl}/v1/flights/checkout/return?order_id=%3Cscript%3Ealert(1)%3C/script%3E`);
    assert.equal(res.status, 200);
    const html = await res.text();
    assert.equal(html.includes('<script>'), false);
    assert.equal(html.includes('alert(1)'), false);
    assert.equal(html.includes('Payment Received'), false);
    assert.ok(html.includes('Payment Verification Pending'));
    assert.ok(res.headers.get('content-security-policy')?.includes("default-src 'none'"));
    assert.ok(html.includes('neonai://flights/return'));
  });
});

test('webhook and return page verify PayPal actual transaction status before reporting success or ticketing', async () => {
  let ppOrderState = { status: 'APPROVED', captureStatus: '', amount: '890.50' };
  let duffelOrders = 0;

  const stubFetch = async (url, init = {}) => {
    const u = String(url);
    if (u.includes('/air/offer_requests')) {
      return new Response(JSON.stringify({ data: { offers: [makeDuffelOfferFixture()] } }), { status: 200 });
    }
    if (u.includes('/v1/oauth2/token')) {
      return new Response(JSON.stringify({ access_token: 'pp_verify_tok', expires_in: 3600 }), { status: 200 });
    }
    if (u.includes('/v2/checkout/orders') && init.method === 'POST' && !u.includes('/capture')) {
      return new Response(
        JSON.stringify({
          id: 'PP_VERIFY_01',
          links: [{ rel: 'approve', href: 'https://www.sandbox.paypal.com/checkoutnow?token=PP_VERIFY_01' }],
        }),
        { status: 201 }
      );
    }
    if (u.includes('/v2/checkout/orders/PP_VERIFY_01')) {
      return new Response(
        JSON.stringify({
          id: 'PP_VERIFY_01',
          status: ppOrderState.status,
          purchase_units: [
            {
              payments: {
                captures: ppOrderState.captureStatus
                  ? [{ id: 'CAP_CHK_1', status: ppOrderState.captureStatus, amount: { currency_code: 'USD', value: ppOrderState.amount } }]
                  : [],
              },
            },
          ],
        }),
        { status: 200 }
      );
    }
    if (u.includes('/v1/notifications/verify-webhook-signature')) {
      return new Response(JSON.stringify({ verification_status: 'SUCCESS' }), { status: 200 });
    }
    if (u.includes('/air/orders')) {
      duffelOrders += 1;
      return new Response(JSON.stringify({ data: { id: 'ord_verified_1', booking_reference: 'VER99A', documents: [] } }), { status: 201 });
    }
    return new Response('{}', { status: 404 });
  };

  await withServer({ config: makeBaseConfig(), fetchImpl: stubFetch }, async (baseUrl) => {
    await fetch(`${baseUrl}/v1/flights/offers/search`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ originCode: 'SFO', destCode: 'HND', departureDate: '2026-12-24', cabinClass: 'Business', adults: 1 }),
    });
    const session = await (
      await fetch(`${baseUrl}/v1/flights/checkout`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
          offerId: 'off_test_sfo_hnd_001',
          traveler: { firstName: 'Ada', lastName: 'Lovelace', dateOfBirth: '1992-05-14', email: 'ada@example.com', phone: '+14155550199' },
        }),
      })
    ).json();

    // 1. Return URL with mismatched token is rejected
    const mismatchRes = await fetch(
      `${baseUrl}/v1/flights/checkout/return?provider=paypal&order_id=${session.orderId}&token=PP_WRONG`
    );
    assert.equal(mismatchRes.status, 400);
    assert.ok((await mismatchRes.text()).includes('Verification Mismatch'));

    // 2. Return URL while PayPal says APPROVED (unpaid) MUST NOT claim Payment Verified
    const unpaidReturn = await fetch(
      `${baseUrl}/v1/flights/checkout/return?provider=paypal&order_id=${session.orderId}&token=PP_VERIFY_01`
    );
    const unpaidHtml = await unpaidReturn.text();
    assert.equal(unpaidHtml.includes('Payment Verified'), false);
    assert.ok(unpaidHtml.includes('Payment Verification Pending'));

    // 3. Webhook while PayPal API still reports APPROVED MUST NOT issue ticket
    const whRes = await fetch(`${baseUrl}/v1/webhooks/paypal`, {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        'paypal-auth-algo': 'SHA256withRSA',
        'paypal-cert-url': 'https://api.sandbox.paypal.com/v1/notifications/certs/CERT-V',
        'paypal-transmission-id': 'tx-v-1',
        'paypal-transmission-sig': 'sig-v-1',
        'paypal-transmission-time': new Date(TEST_NOW_MS).toISOString(),
      },
      body: JSON.stringify({
        id: 'WH-PP-UNVERIFIED-1',
        event_type: 'PAYMENT.CAPTURE.COMPLETED',
        resource: { custom_id: session.orderId },
      }),
    });
    assert.equal(whRes.status, 200);
    assert.equal(duffelOrders, 0);

    // 4. Once PayPal confirms COMPLETED, GET order reconciles and tickets
    ppOrderState = { status: 'COMPLETED', captureStatus: 'COMPLETED', amount: '890.50' };
    const reconciled = await (await fetch(`${baseUrl}/v1/flights/orders/${session.orderId}`)).json();
    assert.equal(reconciled.status, 'TICKETED');
    assert.equal(reconciled.paymentVerified, true);
    assert.equal(reconciled.paymentStatus, 'paid');
    assert.equal(reconciled.paymentTransactionId, 'CAP_CHK_1');
    assert.equal(reconciled.expectedAmountCents, 89050);
    assert.equal(duffelOrders, 1);

    // 5. Return URL now accurately reports Payment Verified & Ticketed
    const paidReturn = await (
      await fetch(`${baseUrl}/v1/flights/checkout/return?provider=paypal&order_id=${session.orderId}&token=PP_VERIFY_01`)
    ).text();
    assert.ok(paidReturn.includes('Payment Verified &amp; Ticketed'));
  });
});

test('optional client bearer token protects flight API routes while leaving /health open', async () => {
  const config = makeBaseConfig({ BACKEND_CLIENT_TOKEN: 'client_secret_xyz' });
  await withServer({ config }, async (baseUrl) => {
    const health = await fetch(`${baseUrl}/health`);
    assert.equal(health.status, 200);
    const unauth = await fetch(`${baseUrl}/v1/flights/orders/ord_12345`);
    assert.equal(unauth.status, 401);
    const authNotFound = await fetch(`${baseUrl}/v1/flights/orders/ord_12345`, {
      headers: { Authorization: 'Bearer client_secret_xyz' },
    });
    assert.equal(authNotFound.status, 404);
  });
});

test('file-backed order store persists orders and processed events atomically across restarts', () => {
  const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), 'neon-backend-store-'));
  try {
    const store1 = createOrderStore({ persistDir: tmpDir, now: () => TEST_NOW_MS });
    store1.saveOrder({
      orderId: 'ord_persist_01',
      offerId: 'off_1',
      idempotencyKey: 'idem_1',
      duffelOrderId: 'ord_duf_1',
      status: 'TICKETED',
      amountCents: 50000,
      currency: 'USD',
    });
    store1.markEventProcessed('evt_persist_01');

    const store2 = createOrderStore({ persistDir: tmpDir, now: () => TEST_NOW_MS });
    assert.equal(store2.getOrder('ord_persist_01')?.status, 'TICKETED');
    assert.equal(store2.getOrderByDuffelOrderId('ord_duf_1')?.orderId, 'ord_persist_01');
    assert.equal(store2.hasProcessedEvent('evt_persist_01'), true);
  } finally {
    fs.rmSync(tmpDir, { recursive: true, force: true });
  }
});

test('AI council endpoint queries configured providers in parallel and reports unconfigured honestly', async () => {
  const config = makeBaseConfig({
    XAI_API_KEY: 'xai_test',
    ANTHROPIC_API_KEY: 'ant_test',
    OPENAI_API_KEY: 'oai_test',
    GEMINI_API_KEY: 'gem_test',
  });
  const stubFetch = async (url, init = {}) => {
    const u = String(url);
    if (u.includes('api.x.ai')) {
      return new Response(JSON.stringify({ choices: [{ message: { content: 'Grok live view' } }], model: 'grok-3-mini' }), { status: 200 });
    }
    if (u.includes('api.anthropic.com')) {
      return new Response(JSON.stringify({ content: [{ type: 'text', text: 'Claude analysis' }], model: 'claude-sonnet-4' }), { status: 200 });
    }
    if (u.includes('api.openai.com')) {
      return new Response(JSON.stringify({ choices: [{ message: { content: 'ChatGPT idea' } }], model: 'gpt-4o-mini' }), { status: 200 });
    }
    if (u.includes('generativelanguage.googleapis.com')) {
      assert.equal(init.headers['x-goog-api-key'], 'gem_test');
      assert.equal(u.includes('gem_test'), false);
      return new Response(JSON.stringify({ candidates: [{ content: { parts: [{ text: 'Gemini research' }] } }] }), { status: 200 });
    }
    return new Response('{}', { status: 404 });
  };

  await withServer({ config, fetchImpl: stubFetch }, async (baseUrl) => {
    const res = await fetch(`${baseUrl}/v1/ai/council`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ prompt: 'Compare SFO to HND nonstop flights.' }),
    });
    assert.equal(res.status, 200);
    const body = await res.json();
    assert.equal(body.totalRequested, 5);
    assert.equal(body.completedCount, 4);
    const byPlatform = Object.fromEntries(body.responses.map((r) => [r.platform, r]));
    assert.equal(byPlatform.grok.reply, 'Grok live view');
    assert.equal(byPlatform.claude.reply, 'Claude analysis');
    assert.equal(byPlatform.chatgpt.reply, 'ChatGPT idea');
    assert.equal(byPlatform.gemini.reply, 'Gemini research');
    assert.equal(byPlatform.meta_ai.status, 'not_configured');
    assert.equal(body.synthesis?.status, 'ok');
    assert.equal(body.synthesis?.providerName, 'Gemini');
    assert.equal(body.synthesis?.sourcesCount, 4);
  });
});

test('non-variable encrypted vault: claim locks route, encrypts keys on disk, hot-reloads /health, wipes on lock, and restores after restart', async () => {
  const tmpVaultDir = fs.mkdtempSync(path.join(os.tmpdir(), 'neon-vault-'));
  try {
    const store1 = createSecretStore({ vaultDir: tmpVaultDir, baseEnv: {}, now: () => TEST_NOW_MS });
    await withServer({ secretStore: store1 }, async (baseUrl) => {
      // Initially unclaimed and unconfigured with ZERO env vars
      const health0 = await (await fetch(`${baseUrl}/health`)).json();
      assert.equal(health0.vaultState, 'unclaimed');
      assert.equal(health0.flights.duffelConfigured, false);
      assert.equal(health0.flights.paypalConfigured, false);

      // Reject too-short passphrase
      const shortClaim = await fetch(`${baseUrl}/api/setup/claim`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ passphrase: 'short' }),
      });
      assert.equal(shortClaim.status, 400);

      // Claim admin passphrase
      const claimRes = await fetch(`${baseUrl}/api/setup/claim`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ passphrase: 'CorrectHorseBatteryVault!' }),
      });
      assert.equal(claimRes.status, 201);
      const { token } = await claimRes.json();
      assert.ok(token.length >= 20);

      // Second claim MUST fail closed (locked forever)
      const secondClaim = await fetch(`${baseUrl}/api/setup/claim`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ passphrase: 'AnotherPassphrase1234' }),
      });
      assert.equal(secondClaim.status, 409);

      // Save secrets without auth fails
      const unauthSave = await fetch(`${baseUrl}/api/setup/secrets`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ updates: { DUFFEL_ACCESS_TOKEN: 'duffel_secret_xyz' } }),
      });
      assert.equal(unauthSave.status, 401);

      // Save real secrets encrypted in vault
      const saveRes = await fetch(`${baseUrl}/api/setup/secrets`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json', Authorization: `Bearer ${token}` },
        body: JSON.stringify({
          updates: {
            PUBLIC_BASE_URL: 'https://flights.neonai.example',
            ALLOW_THIRD_PARTY_PAYMENTS: 'true',
            DUFFEL_ACCESS_TOKEN: 'duffel_vault_plain_should_not_leak',
            PAYPAL_CLIENT_ID: 'pp_id_vault_plain_should_not_leak',
            PAYPAL_CLIENT_SECRET: 'pp_sec_vault_plain_should_not_leak',
            PAYPAL_WEBHOOK_ID: 'wh_pp_vault_plain_should_not_leak',
            OPENAI_API_KEY: 'sk_openai_vault_secret',
          },
        }),
      });
      assert.equal(saveRes.status, 200);

      // Verify plaintext NEVER appears in encrypted vault file or status endpoint
      const encFile = fs.readFileSync(path.join(tmpVaultDir, 'secrets.enc.json'), 'utf8');
      assert.equal(encFile.includes('duffel_vault_plain_should_not_leak'), false);
      assert.equal(encFile.includes('pp_sec_vault_plain_should_not_leak'), false);
      assert.equal(encFile.includes('wh_pp_vault_plain_should_not_leak'), false);
      const statusJson = await (await fetch(`${baseUrl}/api/setup/status`)).text();
      assert.equal(statusJson.includes('duffel_vault_plain_should_not_leak'), false);

      // Hot-reload reflected immediately on /health
      const health1 = await (await fetch(`${baseUrl}/health`)).json();
      assert.equal(health1.vaultState, 'unlocked');
      assert.equal(health1.flights.duffelConfigured, true);
      assert.equal(health1.flights.paypalConfigured, true);
      assert.equal(health1.flights.paypalWebhookConfigured, true);
      assert.equal(health1.flights.publicBaseUrlConfigured, true);
      assert.equal(health1.aiCouncil.chatgpt, true);

      // Lock clears decrypted secrets from memory immediately
      const lockRes = await fetch(`${baseUrl}/api/setup/lock`, {
        method: 'POST',
        headers: { Authorization: `Bearer ${token}` },
      });
      assert.equal(lockRes.status, 200);
      const health2 = await (await fetch(`${baseUrl}/health`)).json();
      assert.equal(health2.vaultState, 'locked');
      assert.equal(health2.flights.duffelConfigured, false);
    });

    // Simulate full server restart with a brand new secretStore instance
    const store2 = createSecretStore({ vaultDir: tmpVaultDir, baseEnv: {}, now: () => TEST_NOW_MS });
    await withServer({ secretStore: store2 }, async (baseUrl) => {
      assert.equal(store2.getVaultState(), 'locked');

      const badUnlock = await fetch(`${baseUrl}/api/setup/unlock`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ passphrase: 'wrong-password-123' }),
      });
      assert.equal(badUnlock.status, 401);

      const goodUnlock = await fetch(`${baseUrl}/api/setup/unlock`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ passphrase: 'CorrectHorseBatteryVault!' }),
      });
      assert.equal(goodUnlock.status, 200);
      const healthAfter = await (await fetch(`${baseUrl}/health`)).json();
      assert.equal(healthAfter.vaultState, 'unlocked');
      assert.equal(healthAfter.flights.duffelConfigured, true);
      assert.equal(healthAfter.flights.paypalConfigured, true);
      assert.equal(healthAfter.aiCouncil.chatgpt, true);
    });
  } finally {
    fs.rmSync(tmpVaultDir, { recursive: true, force: true });
  }
});

test('mounted secret files work unattended with zero env vars and zero vault unlock', async () => {
  const tmpSecretsDir = fs.mkdtempSync(path.join(os.tmpdir(), 'neon-secret-files-'));
  try {
    fs.writeFileSync(path.join(tmpSecretsDir, 'duffel_access_token'), 'duffel_file_token\n', 'utf8');
    fs.writeFileSync(path.join(tmpSecretsDir, 'allow_third_party_payments'), 'true\n', 'utf8');
    fs.writeFileSync(path.join(tmpSecretsDir, 'paypal_client_id'), 'pp_file_id', 'utf8');
    fs.writeFileSync(path.join(tmpSecretsDir, 'paypal_client_secret'), 'pp_file_secret', 'utf8');
    fs.writeFileSync(path.join(tmpSecretsDir, 'PAYPAL_WEBHOOK_ID'), 'WH_FILE_PP', 'utf8');
    const secretStore = createSecretStore({ vaultDir: '', secretFileDirs: [tmpSecretsDir], baseEnv: {} });

    await withServer({ secretStore }, async (baseUrl) => {
      const health = await (await fetch(`${baseUrl}/health`)).json();
      assert.equal(health.flights.duffelConfigured, true);
      assert.equal(health.flights.paypalConfigured, true);
      assert.equal(health.flights.paypalWebhookConfigured, true);

      const status = await (await fetch(`${baseUrl}/api/setup/status`)).json();
      const byKey = Object.fromEntries(status.items.map((i) => [i.key, i]));
      assert.equal(byKey.DUFFEL_ACCESS_TOKEN.source, 'file');
      assert.equal(byKey.PAYPAL_CLIENT_SECRET.source, 'file');
      assert.equal(JSON.stringify(status).includes('duffel_file_token'), false);
    });
  } finally {
    fs.rmSync(tmpSecretsDir, { recursive: true, force: true });
  }
});

test('ADMIN_API_TOKEN env var disables first-run claim and /setup emits fresh CSP nonce per request', async () => {
  const tmpVaultDir = fs.mkdtempSync(path.join(os.tmpdir(), 'neon-vault-override-'));
  try {
    const secretStore = createSecretStore({
      vaultDir: tmpVaultDir,
      baseEnv: { ADMIN_API_TOKEN: 'override_admin_secret' },
      now: () => TEST_NOW_MS,
    });
    await withServer({ secretStore }, async (baseUrl) => {
      const claimRes = await fetch(`${baseUrl}/api/setup/claim`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ passphrase: 'AttemptedClaimPassphrase!' }),
      });
      assert.equal(claimRes.status, 409);

      const page1 = await fetch(`${baseUrl}/setup`);
      const page2 = await fetch(`${baseUrl}/setup`);
      assert.equal(page1.status, 200);
      const csp1 = page1.headers.get('content-security-policy') || '';
      const csp2 = page2.headers.get('content-security-policy') || '';
      const html1 = await page1.text();
      assert.ok(csp1.includes("script-src 'nonce-"));
      assert.notEqual(csp1, csp2);
      assert.equal(html1.includes('innerHTML'), false);
    });
  } finally {
    fs.rmSync(tmpVaultDir, { recursive: true, force: true });
  }
});

test('trusted checkout URL allowlist and past/future date validation block unsafe inputs', () => {
  assert.equal(
    validateTrustedCheckoutUrl('https://www.paypal.com/checkoutnow?token=PP_TEST_123'),
    'https://www.paypal.com/checkoutnow?token=PP_TEST_123'
  );
  assert.equal(
    validateTrustedCheckoutUrl('https://www.united.com/en/us/book-flight'),
    'https://www.united.com/en/us/book-flight'
  );
  assert.equal(validateTrustedCheckoutUrl('https://checkout.stripe.com/c/pay/cs_test_123'), null);
  assert.equal(validateTrustedCheckoutUrl('https://evil-paypal.com/pay'), null);
  assert.equal(validateTrustedCheckoutUrl('https://www.paypal.com.evil.com/pay'), null);
  assert.equal(validateTrustedCheckoutUrl('https://www.paypal.com:8443/pay'), null);
  assert.equal(validateTrustedCheckoutUrl('http://www.paypal.com/pay'), null);

  const pastSearch = validateSearchRequest(
    { originCode: 'SFO', destCode: 'HND', departureDate: '2026-12-22', cabinClass: 'Economy', adults: 1 },
    { todayIso: '2026-12-23' }
  );
  assert.ok(pastSearch.error);
  const farFutureSearch = validateSearchRequest(
    { originCode: 'SFO', destCode: 'HND', departureDate: '2028-02-01', cabinClass: 'Economy', adults: 1 },
    { todayIso: '2026-12-23' }
  );
  assert.ok(farFutureSearch.error);

  const futureDob = validateCheckoutRequest(
    {
      offerId: 'off_valid_1',
      traveler: {
        firstName: 'Nova',
        lastName: 'Sterling',
        dateOfBirth: '2026-12-25',
        email: 'nova@example.com',
        phone: '+14155550199',
      },
    },
    '',
    { todayIso: '2026-12-23' }
  );
  assert.ok(futureDob.error);
});

test('POST /v1/ai/intent returns 503 when GEMINI_API_KEY is unset and enforces client auth & validation', async () => {
  const unconfigured = makeBaseConfig({ GEMINI_API_KEY: '', BACKEND_CLIENT_TOKEN: 'intent_token_123' });
  await withServer({ config: unconfigured }, async (baseUrl) => {
    const health = await (await fetch(`${baseUrl}/health`)).json();
    assert.equal(health.aiIntent.configured, false);

    const unauth = await fetch(`${baseUrl}/v1/ai/intent`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ goal: 'Find me a flight' }),
    });
    assert.equal(unauth.status, 401);

    const badGoal = await fetch(`${baseUrl}/v1/ai/intent`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', Authorization: 'Bearer intent_token_123' },
      body: JSON.stringify({ goal: '   ' }),
    });
    assert.equal(badGoal.status, 400);

    const badDate = await fetch(`${baseUrl}/v1/ai/intent`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', Authorization: 'Bearer intent_token_123' },
      body: JSON.stringify({ goal: 'Find me a flight', todayIso: '2026-02-30' }),
    });
    assert.equal(badDate.status, 400);

    const missingKey = await fetch(`${baseUrl}/v1/ai/intent`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', Authorization: 'Bearer intent_token_123' },
      body: JSON.stringify({ goal: 'Find me a flight', todayIso: '2026-12-23' }),
    });
    assert.equal(missingKey.status, 503);
  });
});

test('POST /v1/ai/intent uses Gemini structured JSON schema and never defaults missing or invalid airports to SFO/HND', async () => {
  let capturedRequest = null;
  let mockGeminiPayload = {
    summary: 'User wants a flight but did not specify airports.',
    wantsFlight: true,
    flightOriginCode: 'INVALID',
    flightDestCode: null,
    flightDateIso: '2027-01-12',
    flightCabin: 'Business',
    wantsCheckout: true,
    wantsPlannerTask: true,
    plannerTitle: 'Check passport expiry',
    plannerDateIso: '2027-01-02',
    plannerCategory: 'Travel',
    wantsFootballKingdom: false,
    footballTab: 'HOME',
    wantsSaveMemory: true,
    memoryText: 'Prefer window seats',
    wantsResearch: false,
    researchTopic: null,
    missingInfoPrompt: null,
  };

  const stubFetch = async (url, init = {}) => {
    const u = String(url);
    assert.ok(u.includes('generativelanguage.googleapis.com'));
    assert.equal(u.includes('gem_intent_secret'), false);
    assert.equal(init.headers['x-goog-api-key'], 'gem_intent_secret');
    capturedRequest = JSON.parse(String(init.body));
    return new Response(
      JSON.stringify({
        candidates: [{ content: { parts: [{ text: JSON.stringify(mockGeminiPayload) }] } }],
      }),
      { status: 200 }
    );
  };

  const config = makeBaseConfig({ GEMINI_API_KEY: 'gem_intent_secret', GEMINI_MODEL: 'gemini-2.5-flash' });
  await withServer({ config, fetchImpl: stubFetch }, async (baseUrl) => {
    const health = await (await fetch(`${baseUrl}/health`)).json();
    assert.equal(health.aiIntent.configured, true);

    const res = await fetch(`${baseUrl}/v1/ai/intent`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        goal: 'Book a business flight next month and remind me to check my passport',
        enabledMemories: ['Prefer window seats'],
        todayIso: '2026-12-23',
      }),
    });
    assert.equal(res.status, 200);
    assert.equal(capturedRequest.generationConfig.responseMimeType, 'application/json');
    assert.equal(capturedRequest.generationConfig.responseSchema.type, 'OBJECT');

    const body = await res.json();
    assert.equal(body.source, 'backend_gemini');
    assert.equal(body.model, 'gemini-2.5-flash');
    assert.equal(body.intent.wantsFlight, true);
    assert.equal(body.intent.flightOriginCode, null);
    assert.equal(body.intent.flightDestCode, null);
    assert.equal(body.intent.flightCabin, 'Business');
    assert.equal(body.intent.wantsCheckout, true);
    assert.ok(body.intent.missingInfoPrompt);
    assert.equal(JSON.stringify(body).includes('SFO'), false);
    assert.equal(JSON.stringify(body).includes('HND'), false);

    // Identical origin and destination must also be cleared to null
    mockGeminiPayload = {
      ...mockGeminiPayload,
      flightOriginCode: 'aus',
      flightDestCode: 'AUS',
      missingInfoPrompt: null,
    };
    const sameRes = await (
      await fetch(`${baseUrl}/v1/ai/intent`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ goal: 'Fly from Austin to Austin', todayIso: '2026-12-23' }),
      })
    ).json();
    assert.equal(sameRes.intent.flightOriginCode, null);
    assert.equal(sameRes.intent.flightDestCode, null);
    assert.ok(sameRes.intent.missingInfoPrompt);

    // Explicit valid airports are uppercased and preserved
    mockGeminiPayload = {
      ...mockGeminiPayload,
      flightOriginCode: 'aus',
      flightDestCode: 'cdg',
      missingInfoPrompt: null,
    };
    const validRes = await (
      await fetch(`${baseUrl}/v1/ai/intent`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ goal: 'Fly from Austin to Paris CDG', todayIso: '2026-12-23' }),
      })
    ).json();
    assert.equal(validRes.intent.flightOriginCode, 'AUS');
    assert.equal(validRes.intent.flightDestCode, 'CDG');
    assert.equal(validRes.routing.status, 'REQUIRES_APPROVAL');
    assert.deepEqual(validRes.routing.missingFields, []);
    assert.equal(validRes.routing.requiresApproval, true);
    assert.equal(validRes.routing.nextAction, 'SEARCH_THEN_APPROVE_CHECKOUT');
  });
});

test('POST /v1/ai/intent routes "Book me a flight to London." to NEEDS_INPUT for missing origin and departureDate, and clears past dates', async () => {
  let mockGeminiPayload = {
    summary: 'User wants to book a flight to London.',
    wantsFlight: true,
    flightOriginCode: null,
    flightDestCode: 'LHR',
    flightDateIso: null,
    flightCabin: null,
    wantsCheckout: true,
    wantsPlannerTask: false,
    plannerCategory: 'Travel',
    wantsFootballKingdom: false,
    footballTab: 'HOME',
    wantsSaveMemory: false,
    wantsResearch: false,
    missingInfoPrompt: null,
  };

  const stubFetch = async () =>
    new Response(
      JSON.stringify({
        candidates: [{ content: { parts: [{ text: JSON.stringify(mockGeminiPayload) }] } }],
      }),
      { status: 200 }
    );

  const config = makeBaseConfig({ GEMINI_API_KEY: 'gem_london_secret', GEMINI_MODEL: 'gemini-2.5-flash' });
  await withServer({ config, fetchImpl: stubFetch }, async (baseUrl) => {
    const londonRes = await (
      await fetch(`${baseUrl}/v1/ai/intent`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ goal: 'Book me a flight to London.', todayIso: '2026-12-24' }),
      })
    ).json();

    assert.equal(londonRes.intent.flightOriginCode, null);
    assert.equal(londonRes.intent.flightDestCode, 'LHR');
    assert.equal(londonRes.intent.flightDateIso, null);
    assert.equal(londonRes.intent.wantsCheckout, true);
    assert.equal(londonRes.routing.status, 'NEEDS_INPUT');
    assert.deepEqual(londonRes.routing.missingFields, ['origin', 'departureDate']);
    assert.equal(londonRes.routing.requiresApproval, true);
    assert.equal(londonRes.routing.nextAction, 'REQUEST_MISSING_FLIGHT_DETAILS');
    assert.ok(londonRes.intent.missingInfoPrompt.includes('departure city/airport'));
    assert.ok(londonRes.intent.missingInfoPrompt.includes('departure date'));
    assert.ok(londonRes.intent.missingInfoPrompt.includes('LHR'));

    // Past travel date must be rejected and routed back to NEEDS_INPUT
    mockGeminiPayload = {
      ...mockGeminiPayload,
      flightOriginCode: 'AUS',
      flightDestCode: 'LHR',
      flightDateIso: '2026-12-01',
    };
    const pastRes = await (
      await fetch(`${baseUrl}/v1/ai/intent`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ goal: 'Book me a flight AUS to London on Dec 1', todayIso: '2026-12-24' }),
      })
    ).json();
    assert.equal(pastRes.intent.flightDateIso, null);
    assert.equal(pastRes.routing.status, 'NEEDS_INPUT');
    assert.deepEqual(pastRes.routing.missingFields, ['departureDate']);
    assert.ok(pastRes.intent.missingInfoPrompt.includes('future departure date'));
  });
});

test('security headers, rate-limit Retry-After, and short-TTL offer search cache protect backend', async () => {
  let duffelSearchCalls = 0;
  const mockFetch = async (url) => {
    if (String(url).includes('/air/offer_requests')) {
      duffelSearchCalls += 1;
      return new Response(
        JSON.stringify({
          data: {
            offers: [
              {
                id: 'off_cache_1',
                owner: { iata_code: 'BA', name: 'British Airways' },
                total_amount: '710.00',
                total_currency: 'USD',
                expires_at: '2099-01-01T00:00:00Z',
                passenger_identity_documents_required: false,
                passengers: [{ id: 'pas_1', type: 'adult' }],
                slices: [
                  {
                    duration: 'PT9H30M',
                    origin: { iata_code: 'AUS' },
                    destination: { iata_code: 'LHR' },
                    segments: [
                      {
                        origin: { iata_code: 'AUS' },
                        destination: { iata_code: 'LHR' },
                        departing_at: '2027-02-10T18:00:00Z',
                        arriving_at: '2027-02-11T09:30:00Z',
                        marketing_carrier: { iata_code: 'BA', name: 'British Airways' },
                        marketing_carrier_flight_number: '190',
                        passengers: [{ cabin_class: 'economy', baggages: [] }],
                      },
                    ],
                  },
                ],
              },
            ],
          },
        }),
        { status: 201, headers: { 'Content-Type': 'application/json' } }
      );
    }
    return new Response(JSON.stringify({ error: 'unexpected' }), { status: 404 });
  };

  await withServer(
    {
      config: makeBaseConfig({ RATE_LIMIT_PER_MINUTE: '2' }),
      fetchImpl: mockFetch,
    },
    async (baseUrl) => {
      const payload = JSON.stringify({
        originCode: 'AUS',
        destCode: 'LHR',
        departureDate: '2027-02-10',
        cabinClass: 'Economy',
        adults: 1,
      });

      const first = await fetch(`${baseUrl}/v1/flights/offers/search`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: payload,
      });
      assert.equal(first.status, 200);
      assert.equal(first.headers.get('x-frame-options'), 'DENY');
      assert.equal(first.headers.get('x-content-type-options'), 'nosniff');
      assert.ok(first.headers.get('permissions-policy'));
      const firstBody = await first.json();
      assert.equal(firstBody.cached, false);
      assert.equal(firstBody.offers.length, 1);

      const second = await fetch(`${baseUrl}/v1/flights/offers/search`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: payload,
      });
      assert.equal(second.status, 200);
      const secondBody = await second.json();
      assert.equal(secondBody.cached, true);
      assert.equal(duffelSearchCalls, 1);

      const third = await fetch(`${baseUrl}/v1/flights/offers/search`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: payload,
      });
      assert.equal(third.status, 429);
      assert.equal(third.headers.get('retry-after'), '60');
    }
  );
});

test('POST /v1/ai/intent enforces round-trip returnDate, adult bounds, and routes coding/document specialists', async () => {
  let mockGeminiPayload = {};
  const mockFetch = async () =>
    new Response(
      JSON.stringify({
        candidates: [{ content: { parts: [{ text: JSON.stringify(mockGeminiPayload) }] } }],
      }),
      { status: 200, headers: { 'Content-Type': 'application/json' } }
    );

  await withServer(
    {
      config: makeBaseConfig({ GEMINI_API_KEY: 'gem_test_parity_key' }),
      fetchImpl: mockFetch,
    },
    async (baseUrl) => {
      // Round-trip missing return date -> NEEDS_INPUT with returnDate
      mockGeminiPayload = {
        summary: 'Round trip flight for 3 adults.',
        wantsFlight: true,
        flightOriginCode: 'AUS',
        flightDestCode: 'LHR',
        flightDateIso: '2027-03-10',
        flightReturnDateIso: '2027-03-01', // invalid (before departure)
        wantsRoundTrip: true,
        flightAdults: 3,
        wantsCheckout: false,
        wantsPlannerTask: false,
        plannerCategory: 'Travel',
        wantsFootballKingdom: false,
        footballTab: 'HOME',
        wantsSaveMemory: false,
        wantsResearch: false,
      };
      const rtRes = await (
        await fetch(`${baseUrl}/v1/ai/intent`, {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify({ goal: 'Round trip AUS to LHR for 3 adults', todayIso: '2026-12-25' }),
        })
      ).json();
      assert.equal(rtRes.intent.flightReturnDateIso, null);
      assert.equal(rtRes.intent.flightAdults, 3);
      assert.equal(rtRes.routing.status, 'NEEDS_INPUT');
      assert.deepEqual(rtRes.routing.missingFields, ['returnDate']);

      // Coding specialist routing
      mockGeminiPayload = {
        summary: 'Design webhook handler.',
        wantsFlight: false,
        wantsCheckout: false,
        wantsPlannerTask: false,
        plannerCategory: 'Daily',
        wantsFootballKingdom: false,
        footballTab: 'HOME',
        wantsSaveMemory: false,
        wantsResearch: false,
        wantsCoding: true,
        codingTask: 'Refactor Stripe webhook idempotency',
        wantsDocument: false,
      };
      const codeRes = await (
        await fetch(`${baseUrl}/v1/ai/intent`, {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify({ goal: 'Refactor Stripe webhook idempotency', todayIso: '2026-12-25' }),
        })
      ).json();
      assert.equal(codeRes.intent.wantsCoding, true);
      assert.equal(codeRes.routing.nextAction, 'RUN_CODE_ARCHITECT');

      // Document specialist routing
      mockGeminiPayload = {
        ...mockGeminiPayload,
        wantsCoding: false,
        codingTask: null,
        wantsDocument: true,
        documentTopic: 'Q2 launch memo',
      };
      const docRes = await (
        await fetch(`${baseUrl}/v1/ai/intent`, {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify({ goal: 'Write a Q2 launch memo', todayIso: '2026-12-25' }),
        })
      ).json();
      assert.equal(docRes.intent.wantsDocument, true);
      assert.equal(docRes.routing.nextAction, 'DRAFT_DOCUMENT');

      // Football Kingdom MATCHES tab routing
      mockGeminiPayload = {
        ...mockGeminiPayload,
        wantsDocument: false,
        documentTopic: null,
        wantsFootballKingdom: true,
        footballTab: 'matches',
      };
      const matchesRes = await (
        await fetch(`${baseUrl}/v1/ai/intent`, {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify({ goal: 'Show live football matches and standings', todayIso: '2026-12-25' }),
        })
      ).json();
      assert.equal(matchesRes.intent.wantsFootballKingdom, true);
      assert.equal(matchesRes.intent.footballTab, 'MATCHES');
      assert.equal(matchesRes.routing.nextAction, 'OPEN_FOOTBALL_KINGDOM');
    }
  );
});

test('GET /v1/status exposes readiness and /v1/football/* enforces auth, allowlists, crest safety, and caching', async () => {
  await withServer(
    {
      config: makeBaseConfig({
        FOOTBALL_DATA_API_KEY: '',
        WORLDCUP26_ENABLED: 'false',
        OPENFOOTBALL_ENABLED: 'false',
        BACKEND_CLIENT_TOKEN: 'fb_tok',
      }),
    },
    async (baseUrl) => {
      const status = await (await fetch(`${baseUrl}/v1/status`)).json();
      assert.equal(status.version, '1.0.0');
      assert.equal(status.footballData.configured, false);
      assert.equal(status.readiness.footballDataReady, false);
      assert.ok(status.footballData.competitions.includes('PL'));

      const unauth = await fetch(`${baseUrl}/v1/football/competitions`);
      assert.equal(unauth.status, 401);

      const comps = await (
        await fetch(`${baseUrl}/v1/football/competitions`, {
          headers: { Authorization: 'Bearer fb_tok' },
        })
      ).json();
      assert.equal(comps.configured, false);
      assert.ok(comps.competitions.length >= 6);

      const unconfiguredStandings = await fetch(`${baseUrl}/v1/football/competitions/PL/standings`, {
        headers: { Authorization: 'Bearer fb_tok' },
      });
      assert.equal(unconfiguredStandings.status, 503);
    }
  );

  let upstreamCalls = 0;
  const mockFetch = async (url, init = {}) => {
    upstreamCalls += 1;
    assert.equal(init.headers['X-Auth-Token'], 'football_test_secret');
    assert.equal(String(url).includes('football_test_secret'), false);
    if (String(url).endsWith('/standings')) {
      return new Response(
        JSON.stringify({
          competition: { code: 'PL', name: 'Premier League' },
          area: { name: 'England' },
          season: { startDate: '2026-08-15', currentMatchday: 18 },
          standings: [
            {
              type: 'TOTAL',
              table: [
                {
                  position: 1,
                  team: {
                    id: 57,
                    name: 'Arsenal FC',
                    shortName: 'Arsenal',
                    tla: 'ARS',
                    crest: 'https://crests.football-data.org/57.png',
                  },
                  playedGames: 18,
                  won: 13,
                  draw: 3,
                  lost: 2,
                  goalsFor: 40,
                  goalsAgainst: 15,
                  goalDifference: 25,
                  points: 42,
                },
                {
                  position: 2,
                  team: {
                    id: 99,
                    name: 'Bad Crest FC',
                    shortName: 'Bad Crest',
                    tla: 'BCF',
                    crest: 'http://insecure.example/c.png',
                  },
                  playedGames: 18,
                  won: 12,
                  draw: 4,
                  lost: 2,
                  goalsFor: 33,
                  goalsAgainst: 14,
                  goalDifference: 19,
                  points: 40,
                },
              ],
            },
          ],
        }),
        { status: 200 }
      );
    }
    return new Response(
      JSON.stringify({
        competition: { code: 'PL', name: 'Premier League' },
        area: { name: 'England' },
        matches: [
          {
            id: 9001,
            utcDate: '2026-12-26T15:00:00Z',
            status: 'SCHEDULED',
            matchday: 19,
            homeTeam: { shortName: 'Arsenal', tla: 'ARS', crest: 'https://crests.football-data.org/57.png' },
            awayTeam: { shortName: 'Chelsea', tla: 'CHE', crest: 'https://crests.football-data.org/61.png' },
            score: { fullTime: { home: null, away: null } },
          },
        ],
      }),
      { status: 200 }
    );
  };

  await withServer(
    {
      config: makeBaseConfig({ FOOTBALL_DATA_API_KEY: 'football_test_secret' }),
      fetchImpl: mockFetch,
    },
    async (baseUrl) => {
      const status = await (await fetch(`${baseUrl}/v1/status`)).json();
      assert.equal(status.footballData.configured, true);
      assert.equal(status.readiness.footballDataReady, true);

      const badComp = await fetch(`${baseUrl}/v1/football/competitions/NOPE/standings`);
      assert.equal(badComp.status, 400);

      const badStatus = await fetch(`${baseUrl}/v1/football/competitions/PL/matches?status=BAD`);
      assert.equal(badStatus.status, 400);

      const st1 = await (await fetch(`${baseUrl}/v1/football/competitions/PL/standings`)).json();
      const st2 = await (await fetch(`${baseUrl}/v1/football/competitions/PL/standings`)).json();
      assert.equal(st1.cached, false);
      assert.equal(st2.cached, true);
      assert.equal(st1.table.length, 2);
      assert.equal(st1.table[0].crestUrl, 'https://crests.football-data.org/57.png');
      assert.equal(st1.table[1].crestUrl, '');

      const matches = await (
        await fetch(`${baseUrl}/v1/football/competitions/PL/matches?status=SCHEDULED`)
      ).json();
      assert.equal(matches.matches.length, 1);
      assert.equal(matches.matches[0].homeTeam, 'Arsenal');
      assert.equal(upstreamCalls, 2);
    }
  );
});

test('runLiveSmokeCheck enforces HTTPS/timeout bounds, checks auth & validation, isolates errors, and never leaks tokens', async () => {
  await assert.rejects(
    () => runLiveSmokeCheck({ baseUrl: 'http://example.com' }),
    /must use https/
  );
  await assert.rejects(
    () => runLiveSmokeCheck({ baseUrl: 'https://api.example.com', timeoutMs: 100 }),
    /SMOKE_TIMEOUT_MS/
  );

  await withServer(
    {
      config: makeBaseConfig({
        BACKEND_CLIENT_TOKEN: 'smoke_tok_123',
        FOOTBALL_DATA_API_KEY: '',
        WORLDCUP26_ENABLED: 'false',
        OPENFOOTBALL_ENABLED: 'false',
        GEMINI_API_KEY: '',
      }),
    },
    async (baseUrl) => {
      const report = await runLiveSmokeCheck({
        baseUrl,
        clientToken: 'smoke_tok_123',
        expectAuth: true,
        testIntent: true,
        timeoutMs: 5_000,
        allowInsecureLocalhost: true,
      });
      assert.equal(report.ok, true);
      assert.equal(report.failed, 0);
      assert.equal(report.unavailable, 2); // football standings & AI intent honestly 503
      assert.equal(report.passed, 7);
      assert.equal(report.total, 9);
      assert.equal(JSON.stringify(report).includes('smoke_tok_123'), false);
    }
  );

  // Network/timeout failure on optional endpoints is classified UNAVAILABLE while core /health error is FAIL
  const failingReport = await runLiveSmokeCheck({
    baseUrl: 'https://api.example.com',
    clientToken: 'super_secret_smoke_tok',
    testIntent: true,
    timeoutMs: 2_000,
    fetchImpl: async (url) => {
      if (String(url).includes('standings') || String(url).includes('/ai/intent')) {
        const err = new Error('upstream timeout super_secret_smoke_tok');
        err.name = 'AbortError';
        throw err;
      }
      return new Response(JSON.stringify({ ok: true }), {
        status: 500,
        headers: { 'Content-Type': 'application/json' },
      });
    },
  });
  assert.equal(failingReport.ok, false);
  assert.ok(failingReport.failed >= 1);
  assert.equal(failingReport.unavailable, 2);
  assert.equal(JSON.stringify(failingReport).includes('super_secret_smoke_tok'), false);

  // Broadened secret-prefix scan flags leaks in JSON payloads and redacts secrets in error strings
  const fakeGeminiKey = 'AIza' + 'SyFakeKeyForRedactionTest12345';
  const fakeBearer = 'Bearer ' + 'eyFakeJwtTokenValue_1234567890';
  const fakeRestrictedKey = 'rk_live_' + '999999999999';
  const leakReport = await runLiveSmokeCheck({
    baseUrl: 'https://api.example.com',
    clientToken: 'tok_check',
    timeoutMs: 2_000,
    fetchImpl: async (url) => {
      if (String(url).includes('/health')) {
        return new Response(JSON.stringify({ ok: true, leaked: fakeGeminiKey }), {
          status: 200,
          headers: {
            'Content-Type': 'application/json',
            'x-content-type-options': 'nosniff',
            'x-frame-options': 'DENY',
          },
        });
      }
      throw new Error(`leaked ${fakeBearer} and ${fakeRestrictedKey}`);
    },
  });
  assert.equal(leakReport.ok, false);
  const serializedLeak = JSON.stringify(leakReport);
  assert.equal(serializedLeak.includes(fakeGeminiKey), false);
  assert.equal(serializedLeak.includes(fakeBearer), false);
  assert.equal(serializedLeak.includes(fakeRestrictedKey), false);
  assert.ok(serializedLeak.includes('[REDACTED_SECRET]'));
  assert.equal(leakReport.checks.find((c) => c.name === 'health_and_security_headers')?.detail.includes('secretLeak=true'), true);
});

test('Free Plan 20/day unified quota: decrements 20->19->15->10->0, blocks 21st across modules, resets at UTC midnight, and persists across restarts', async () => {
  const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), 'neon-quota-store-'));
  let nowMs = Date.parse('2026-12-25T10:00:00.000Z');
  const mockClock = () => nowMs;

  try {
    const quotaStore1 = createQuotaStore({ persistDir: tmpDir, now: mockClock });
    const config = makeBaseConfig({
      RATE_LIMIT_PER_MINUTE: '200',
      GEMINI_API_KEY: 'gem_quota_test',
      OPENAI_API_KEY: 'oai_quota_test',
    });
    const stubFetch = async (url) => {
      const u = String(url);
      if (u.includes('generativelanguage.googleapis.com')) {
        return new Response(
          JSON.stringify({
            candidates: [{ content: { parts: [{ text: JSON.stringify({ summary: 'Quota test', wantsResearch: true, researchTopic: 'Quantum' }) }] } }],
          }),
          { status: 200, headers: { 'Content-Type': 'application/json' } }
        );
      }
      if (u.includes('api.openai.com')) {
        return new Response(
          JSON.stringify({ choices: [{ message: { content: 'Council ok' } }], model: 'gpt-4o-mini' }),
          { status: 200, headers: { 'Content-Type': 'application/json' } }
        );
      }
      return new Response('{}', { status: 404 });
    };

    const headers = {
      'Content-Type': 'application/json',
      'X-Neon-Account-Id': 'acct-user-free-001',
    };

    await withServer({ config, quotaStore: quotaStore1, now: mockClock, fetchImpl: stubFetch }, async (baseUrl) => {
      // 1. New user starts with 20/20 remaining
      const initial = await (await fetch(`${baseUrl}/v1/quota`, { headers })).json();
      assert.equal(initial.tier, 'FREE');
      assert.equal(initial.dailyLimit, 20);
      assert.equal(initial.used, 0);
      assert.equal(initial.remaining, 20);
      assert.equal(initial.exhausted, false);

      // 2. First request across chat -> 19 remaining
      const c1 = await (
        await fetch(`${baseUrl}/v1/quota/consume`, {
          method: 'POST',
          headers,
          body: JSON.stringify({ requestId: 'req_chat_1', module: 'chat' }),
        })
      ).json();
      assert.equal(c1.used, 1);
      assert.equal(c1.remaining, 19);

      // 3. Shared across coding, football, muse, research up to 5 -> 15 remaining
      for (const [idx, mod] of ['coding', 'football', 'muse', 'research'].entries()) {
        await fetch(`${baseUrl}/v1/quota/consume`, {
          method: 'POST',
          headers,
          body: JSON.stringify({ requestId: `req_mod_${idx}`, module: mod }),
        });
      }
      const after5 = await (await fetch(`${baseUrl}/v1/quota`, { headers })).json();
      assert.equal(after5.used, 5);
      assert.equal(after5.remaining, 15);

      // 4. Consume up to 10 (halfway)
      for (let i = 6; i <= 10; i++) {
        await fetch(`${baseUrl}/v1/quota/consume`, {
          method: 'POST',
          headers,
          body: JSON.stringify({ requestId: `req_half_${i}`, module: 'chat' }),
        });
      }
      const after10 = await (await fetch(`${baseUrl}/v1/quota`, { headers })).json();
      assert.equal(after10.used, 10);
      assert.equal(after10.remaining, 10);

      // 5. Internal agent multi-step delegation sharing ONE X-Neon-Request-Id consumes only 1 total (10 -> 11)
      const sharedReqHeaders = { ...headers, 'X-Neon-Request-Id': 'agent_task_shared_11' };
      const intentRes = await fetch(`${baseUrl}/v1/ai/intent`, {
        method: 'POST',
        headers: sharedReqHeaders,
        body: JSON.stringify({ goal: 'Research Quantum security', todayIso: '2026-12-25' }),
      });
      assert.equal(intentRes.status, 200);
      const councilRes = await fetch(`${baseUrl}/v1/ai/council`, {
        method: 'POST',
        headers: sharedReqHeaders,
        body: JSON.stringify({ prompt: 'Research Quantum security' }),
      });
      assert.equal(councilRes.status, 200);
      const afterAgent = await (await fetch(`${baseUrl}/v1/quota`, { headers })).json();
      assert.equal(afterAgent.used, 11);
      assert.equal(afterAgent.remaining, 9);

      // 6. Consume remaining 9 requests -> reaches 20/20 (0 remaining)
      for (let i = 12; i <= 20; i++) {
        const res = await fetch(`${baseUrl}/v1/quota/consume`, {
          method: 'POST',
          headers,
          body: JSON.stringify({ requestId: `req_fill_${i}`, module: 'agent' }),
        });
        assert.equal(res.status, 200);
      }
      const atLimit = await (await fetch(`${baseUrl}/v1/quota`, { headers })).json();
      assert.equal(atLimit.used, 20);
      assert.equal(atLimit.remaining, 0);
      assert.equal(atLimit.exhausted, true);

      // 7. 21st request is blocked across /v1/quota/consume, /v1/ai/intent, and /v1/ai/council with HTTP 429
      const blockedConsume = await fetch(`${baseUrl}/v1/quota/consume`, {
        method: 'POST',
        headers,
        body: JSON.stringify({ requestId: 'req_21_blocked', module: 'coding' }),
      });
      assert.equal(blockedConsume.status, 429);
      assert.ok(Number(blockedConsume.headers.get('retry-after')) >= 1);
      const blockedBody = await blockedConsume.json();
      assert.equal(blockedBody.code, 'FREE_QUOTA_EXCEEDED');
      assert.equal(blockedBody.remaining, 0);

      const blockedIntent = await fetch(`${baseUrl}/v1/ai/intent`, {
        method: 'POST',
        headers,
        body: JSON.stringify({ goal: 'Try 21st agent run', todayIso: '2026-12-25' }),
      });
      assert.equal(blockedIntent.status, 429);

      const blockedCouncil = await fetch(`${baseUrl}/v1/ai/council`, {
        method: 'POST',
        headers,
        body: JSON.stringify({ prompt: 'Try 21st council run' }),
      });
      assert.equal(blockedCouncil.status, 429);
    });

    // 8. Simulate server restart on the SAME UTC day: usage must stay 20/20 (no free bypass!)
    const quotaStoreRestarted = createQuotaStore({ persistDir: tmpDir, now: mockClock });
    await withServer({ config, quotaStore: quotaStoreRestarted, now: mockClock, fetchImpl: stubFetch }, async (baseUrl) => {
      const afterRestart = await (await fetch(`${baseUrl}/v1/quota`, { headers })).json();
      assert.equal(afterRestart.used, 20);
      assert.equal(afterRestart.remaining, 0);
      assert.equal(afterRestart.exhausted, true);

      // Advance clock past UTC midnight -> automatic daily reset to 20/20
      nowMs = Date.parse('2026-12-26T00:00:01.000Z');
      const afterMidnight = await (await fetch(`${baseUrl}/v1/quota`, { headers })).json();
      assert.equal(afterMidnight.dayKeyUtc, '2026-12-26');
      assert.equal(afterMidnight.used, 0);
      assert.equal(afterMidnight.remaining, 20);
      assert.equal(afterMidnight.exhausted, false);
    });
  } finally {
    fs.rmSync(tmpDir, { recursive: true, force: true });
  }
});

test('Free Plan quota enforces concurrency limits, refunds platform errors once, and protects paid tiers', async () => {
  const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), 'neon-quota-conc-'));
  try {
    const quotaStore = createQuotaStore({ persistDir: tmpDir, now: () => TEST_NOW_MS });
    const config = makeBaseConfig({
      RATE_LIMIT_PER_MINUTE: '500',
      ADMIN_API_TOKEN: 'admin_entitlement_secret',
      GEMINI_API_KEY: '', // intentionally unset -> /v1/ai/intent fails 503
    });

    await withServer({ config, quotaStore, now: () => TEST_NOW_MS }, async (baseUrl) => {
      const raceHeaders = {
        'Content-Type': 'application/json',
        'X-Neon-Account-Id': 'acct-concurrent-tester',
      };

      // 1. 25 parallel requests with distinct IDs -> strictly 20 allowed, 5 rejected 429
      const responses = await Promise.all(
        Array.from({ length: 25 }, (_, i) =>
          fetch(`${baseUrl}/v1/quota/consume`, {
            method: 'POST',
            headers: raceHeaders,
            body: JSON.stringify({ requestId: `race_${i}`, module: 'chat' }),
          })
        )
      );
      const allowedCount = responses.filter((r) => r.status === 200).length;
      const blockedCount = responses.filter((r) => r.status === 429).length;
      assert.equal(allowedCount, 20);
      assert.equal(blockedCount, 5);

      // 2. Client attempting to pass tier='ULTRA' cannot self-escalate; /v1/entitlements/tier requires admin auth
      const unauthTier = await fetch(`${baseUrl}/v1/entitlements/tier`, {
        method: 'POST',
        headers: raceHeaders,
        body: JSON.stringify({ accountId: 'acct-concurrent-tester', tier: 'ULTRA' }),
      });
      assert.equal(unauthTier.status, 401);

      // 3. Platform failure fairness: 503 unconfigured /v1/ai/intent refunds reservation so fresh account stays at 0 used
      const errHeaders = {
        'Content-Type': 'application/json',
        'X-Neon-Account-Id': 'acct-platform-error-user',
        'X-Neon-Request-Id': 'req_fail_503',
      };
      const failIntent = await fetch(`${baseUrl}/v1/ai/intent`, {
        method: 'POST',
        headers: errHeaders,
        body: JSON.stringify({ goal: 'Test failure refund', todayIso: '2026-12-23' }),
      });
      assert.equal(failIntent.status, 503);
      const statusAfterFail = await (await fetch(`${baseUrl}/v1/quota`, { headers: errHeaders })).json();
      assert.equal(statusAfterFail.used, 0);
      assert.equal(statusAfterFail.remaining, 20);

      // Public client release is blocked; admin-authorized double-release only refunds once and cannot push used negative
      await fetch(`${baseUrl}/v1/quota/consume`, {
        method: 'POST',
        headers: { ...errHeaders, 'X-Neon-Request-Id': 'req_explicit_1' },
        body: JSON.stringify({ requestId: 'req_explicit_1', module: 'muse' }),
      });
      const blockedClientRelease = await fetch(`${baseUrl}/v1/quota/release`, {
        method: 'POST',
        headers: errHeaders,
        body: JSON.stringify({ requestId: 'req_explicit_1' }),
      });
      assert.equal(blockedClientRelease.status, 401);

      const adminReleaseHeaders = {
        'Content-Type': 'application/json',
        Authorization: 'Bearer admin_entitlement_secret',
      };
      const r1Res = await fetch(`${baseUrl}/v1/quota/release`, {
        method: 'POST',
        headers: adminReleaseHeaders,
        body: JSON.stringify({ accountId: 'acct-platform-error-user', requestId: 'req_explicit_1' }),
      });
      assert.equal(r1Res.status, 200);
      const r1 = await r1Res.json();
      assert.equal(r1.released, true);
      assert.equal(r1.used, 0);
      const r2Res = await fetch(`${baseUrl}/v1/quota/release`, {
        method: 'POST',
        headers: adminReleaseHeaders,
        body: JSON.stringify({ accountId: 'acct-platform-error-user', requestId: 'req_explicit_1' }),
      });
      assert.equal(r2Res.status, 409);
      const r2 = await r2Res.json();
      assert.equal(r2.released, false);
      assert.equal(r2.used, 0);

      // 4. Admin-authorized upgrade keeps PRO/ULTRA unlimited and unaffected
      const upgradeRes = await fetch(`${baseUrl}/v1/entitlements/tier`, {
        method: 'POST',
        headers: {
          'Content-Type': 'application/json',
          Authorization: 'Bearer admin_entitlement_secret',
        },
        body: JSON.stringify({ accountId: 'acct-concurrent-tester', tier: 'PRO' }),
      });
      assert.equal(upgradeRes.status, 200);
      const upgraded = await upgradeRes.json();
      assert.equal(upgraded.tier, 'PRO');
      assert.equal(upgraded.dailyLimit, null);
      assert.equal(upgraded.exhausted, false);

      const paidConsume = await fetch(`${baseUrl}/v1/quota/consume`, {
        method: 'POST',
        headers: raceHeaders,
        body: JSON.stringify({ requestId: 'req_paid_21', module: 'coding' }),
      });
      assert.equal(paidConsume.status, 200);
      assert.equal((await paidConsume.json()).charged, false);
    });
  } finally {
    fs.rmSync(tmpDir, { recursive: true, force: true });
  }
});

test('Unified football service uses WorldCup26 no-key primary, OpenFootball secondary/historical, match events, and caching', async () => {
  let wcCalls = 0;
  let ofCalls = 0;
  const mockFetch = async (url) => {
    const s = String(url);
    if (s.startsWith('https://worldcup26.ir/')) {
      wcCalls += 1;
      if (s.includes('/get/soccer/meta')) {
        return new Response(JSON.stringify({ lastSuccessfulSyncAt: '2026-12-26T00:48:54.901Z' }), { status: 200 });
      }
      if (s.includes('/get/soccer/eng.1/standings')) {
        return new Response(
          JSON.stringify({
            id: '700',
            name: 'English Premier League',
            season: 2026,
            children: [
              {
                standings: {
                  entries: [
                    {
                      rank: 1,
                      team: {
                        id: '359',
                        displayName: 'Arsenal',
                        shortDisplayName: 'Arsenal',
                        abbreviation: 'ARS',
                        logo: 'https://worldcup26.ir/media/clubs/ars.png',
                      },
                      stats: [
                        { name: 'gamesPlayed', displayValue: '16' },
                        { name: 'wins', displayValue: '11' },
                        { name: 'ties', displayValue: '4' },
                        { name: 'losses', displayValue: '1' },
                        { name: 'pointsFor', displayValue: '28' },
                        { name: 'pointsAgainst', displayValue: '14' },
                        { name: 'pointDifferential', displayValue: '14' },
                        { name: 'points', displayValue: '37' },
                      ],
                    },
                  ],
                },
              },
            ],
          }),
          { status: 200 }
        );
      }
      if (s.includes('/get/soccer/eng.fa/standings')) {
        return new Response(JSON.stringify({ id: '900', name: 'English FA Cup', children: [] }), { status: 200 });
      }
      if (s.includes('/get/soccer/eng.1/scoreboard')) {
        return new Response(
          JSON.stringify({
            events: [
              {
                id: '401878737',
                date: '2026-12-26T12:30:00.000Z',
                status: { displayClock: "0'", type: { state: 'pre', completed: false } },
                competitions: [
                  {
                    id: '401878737',
                    venue: 'Villa Park',
                    status: { displayClock: "0'", type: { state: 'pre', completed: false } },
                    competitors: [
                      { homeAway: 'home', score: '0', team: { id: '362', shortDisplayName: 'Aston Villa', abbreviation: 'AVL' } },
                      { homeAway: 'away', score: '0', team: { id: '357', shortDisplayName: 'Leeds', abbreviation: 'LEE' } },
                    ],
                  },
                ],
              },
              {
                id: '401878999',
                date: '2026-12-26T15:00:00.000Z',
                status: { displayClock: "62'", type: { state: 'in', completed: false } },
                competitions: [
                  {
                    id: '401878999',
                    venue: 'Emirates Stadium',
                    status: { displayClock: "62'", type: { state: 'in', completed: false } },
                    competitors: [
                      { homeAway: 'home', score: '2', team: { id: '359', shortDisplayName: 'Arsenal', abbreviation: 'ARS' } },
                      { homeAway: 'away', score: '1', team: { id: '364', shortDisplayName: 'Liverpool', abbreviation: 'LIV' } },
                    ],
                  },
                ],
              },
            ],
          }),
          { status: 200 }
        );
      }
      if (s.includes('/get/soccer/eng.1/fixtures')) {
        return new Response(
          JSON.stringify({
            pageIndex: 1,
            pageCount: 1,
            events: [
              {
                id: '401879240',
                date: '2026-11-08T16:30:00.000Z',
                status: { displayClock: "90'+5'", type: { state: 'post', completed: true } },
                competitions: [
                  {
                    id: '401879240',
                    venue: { fullName: 'Old Trafford' },
                    status: { displayClock: "90'+5'", type: { state: 'post', completed: true } },
                    competitors: [
                      { homeAway: 'home', score: '1', team: { id: '360', shortDisplayName: 'Man United', abbreviation: 'MUN' } },
                      { homeAway: 'away', score: '2', team: { id: '362', shortDisplayName: 'Aston Villa', abbreviation: 'AVL' } },
                    ],
                  },
                ],
              },
            ],
          }),
          { status: 200 }
        );
      }
      if (s.includes('/get/soccer/eng.1/events/401879240')) {
        return new Response(
          JSON.stringify({
            gameInfo: { venue: { fullName: 'Old Trafford' } },
            header: {
              competitions: [
                {
                  status: { displayClock: "90'+5'", type: { state: 'post', completed: true } },
                  competitors: [
                    { homeAway: 'home', team: { id: '360', shortDisplayName: 'Man United' } },
                    { homeAway: 'away', team: { id: '362', shortDisplayName: 'Aston Villa' } },
                  ],
                  details: [
                    {
                      type: { text: 'Goal' },
                      clock: { displayValue: "4'" },
                      team: { id: '362' },
                      scoringPlay: true,
                      athletesInvolved: [{ shortName: 'N. Jackson' }],
                    },
                    {
                      type: { text: 'Penalty - Scored' },
                      clock: { displayValue: "16'" },
                      team: { id: '360' },
                      scoringPlay: true,
                      penaltyKick: true,
                      athletesInvolved: [{ shortName: 'B. Fernandes' }],
                    },
                  ],
                },
              ],
            },
          }),
          { status: 200 }
        );
      }
      if (s.includes('/get/soccer/esp.1/')) {
        return new Response(JSON.stringify({ error: 'Upstream unavailable' }), { status: 502 });
      }
    }
    if (s.startsWith('https://raw.githubusercontent.com/openfootball/')) {
      ofCalls += 1;
      if (s.endsWith('/2026-27/es.1.json')) {
        return new Response(
          JSON.stringify({
            name: 'Primera División 2026/27',
            matches: [
              { round: 'Matchday 17', date: '2026-12-27', time: '20:00', team1: 'Real Madrid', team2: 'FC Barcelona' },
            ],
          }),
          { status: 200 }
        );
      }
      if (s.endsWith('/2024-25/uefa.cl.json')) {
        return new Response(
          JSON.stringify({
            name: 'Champions League 2024/25',
            matches: [
              { round: 'Final', date: '2025-05-31', time: '20:00', team1: 'Paris SG', team2: 'Inter', score: { ft: [5, 0] } },
            ],
          }),
          { status: 200 }
        );
      }
    }
    return new Response('Not found', { status: 404 });
  };

  await withServer(
    {
      config: makeBaseConfig({
        FOOTBALL_DATA_API_KEY: '',
        WORLDCUP26_ENABLED: 'true',
        OPENFOOTBALL_ENABLED: 'true',
      }),
      fetchImpl: mockFetch,
    },
    async (baseUrl) => {
      const status = await (await fetch(`${baseUrl}/v1/status`)).json();
      assert.equal(status.footballData.configured, true);
      assert.equal(status.footballData.apiKeyConfigured, false);
      assert.ok(status.footballData.provider.includes('worldcup26.ir'));
      assert.ok(status.readiness.footballDataReady);

      const st1 = await (await fetch(`${baseUrl}/v1/football/competitions/PL/standings`)).json();
      const st2 = await (await fetch(`${baseUrl}/v1/football/competitions/PL/standings`)).json();
      assert.equal(st1.source, 'worldcup26.ir');
      assert.equal(st1.freshnessIso, '2026-12-26T00:48:54.901Z');
      assert.equal(st1.table[0].teamName, 'Arsenal');
      assert.equal(st1.table[0].points, 37);
      assert.equal(st2.cached, true);

      const liveRes = await (await fetch(`${baseUrl}/v1/football/competitions/PL/matches?status=LIVE`)).json();
      assert.equal(liveRes.matches.length, 1);
      assert.equal(liveRes.matches[0].clock, "62'");
      assert.equal(liveRes.matches[0].homeScore, 2);

      const schedRes = await (await fetch(`${baseUrl}/v1/football/competitions/PL/matches?status=SCHEDULED`)).json();
      assert.equal(schedRes.matches.length, 1);
      assert.equal(schedRes.matches[0].homeTeam, 'Aston Villa');
      assert.equal(schedRes.matches[0].homeScore, null);
      assert.equal(schedRes.matches[0].awayScore, null);

      const eventsRes = await (await fetch(`${baseUrl}/v1/football/competitions/PL/matches/401879240/events`)).json();
      assert.equal(eventsRes.source, 'worldcup26.ir');
      assert.equal(eventsRes.venue, 'Old Trafford');
      assert.equal(eventsRes.events.length, 2);
      assert.equal(eventsRes.events[0].playerName, 'N. Jackson');
      assert.equal(eventsRes.events[1].type, 'PENALTY');

      const pdRes = await (await fetch(`${baseUrl}/v1/football/competitions/PD/matches?status=SCHEDULED`)).json();
      assert.equal(pdRes.source, 'openfootball.github.io (2026-27 fallback)');
      assert.equal(pdRes.matches[0].homeTeam, 'Real Madrid');

      const clHist = await (
        await fetch(`${baseUrl}/v1/football/competitions/CL/matches?status=FINISHED&season=2024-25`)
      ).json();
      assert.equal(clHist.source, 'openfootball.github.io (2024-25)');
      assert.equal(clHist.matches[0].homeScore, 5);

      const facSt = await (await fetch(`${baseUrl}/v1/football/competitions/FAC/standings`)).json();
      assert.deepEqual(facSt.table, []);
      assert.ok(facSt.note.includes('No standings table'));

      const clCurrent = await fetch(`${baseUrl}/v1/football/competitions/CL/standings`);
      assert.equal(clCurrent.status, 503);

      assert.ok(wcCalls > 0);
      assert.equal(ofCalls, 2);
    }
  );
});

test('Vercel serverless default export, read-only ./data -> /tmp fallback, GET /, and pre-parsed body handling work without EROFS', async () => {
  assert.equal(typeof vercelHandler, 'function');
  assert.equal(isServerlessRuntime({ VERCEL: '1' }), true);
  assert.equal(isServerlessRuntime({}), false);

  const tmpRoot = fs.mkdtempSync(path.join(os.tmpdir(), 'neon-vercel-test-'));
  try {
    const resolvedDir = resolveWritableDataDir({
      requestedDir: './data',
      backendRoot: '/nonexistent-readonly-var-task/backend',
      env: { VERCEL: '1', ORDER_STORE_DIR: './data' },
      tmpRoot,
    });
    assert.equal(resolvedDir, path.join(tmpRoot, 'neon-ai-data'));
    assert.equal(fs.existsSync(resolvedDir), true);

    const runtime = buildDefaultRuntime({
      env: {
        VERCEL: '1',
        NODE_ENV: 'production',
        ORDER_STORE_DIR: './data',
        RATE_LIMIT_PER_MINUTE: '60',
      },
      backendRoot: '/nonexistent-readonly-var-task/backend',
      fetchImpl: async () => {
        throw new Error('unused');
      },
      now: () => TEST_NOW_MS,
    });

    const server = http.createServer(runtime.requestHandler);
    await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
    const { port } = server.address();
    const baseUrl = `http://127.0.0.1:${port}`;
    try {
      const rootRes = await fetch(`${baseUrl}/`);
      assert.equal(rootRes.status, 200);
      const rootJson = await rootRes.json();
      assert.equal(rootJson.ok, true);
      assert.equal(rootJson.service, 'neon-ai-backend');

      const healthRes = await fetch(`${baseUrl}/health`);
      assert.equal(healthRes.status, 200);

      // In NODE_ENV=production, unauthenticated private endpoints MUST fail closed (503 when no auth mechanism configured)
      const quotaRes = await fetch(`${baseUrl}/v1/quota/consume`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json', 'X-Neon-Account-Id': 'vercel_test_acct' },
        body: JSON.stringify({ requestId: 'vercel_req_001', module: 'chat' }),
      });
      assert.equal(quotaRes.status, 503);

      // Simulate pre-parsed body wrapper hitting /health where readableEnded=true and req.body is already populated
      let responseStatus = 0;
      let responseText = '';
      const mockReq = {
        method: 'GET',
        url: '/health',
        headers: {},
        readableEnded: true,
        body: {},
      };
      const mockRes = {
        statusCode: 0,
        headers: new Map(),
        headersSent: false,
        setHeader(k, v) {
          this.headers.set(k.toLowerCase(), v);
        },
        end(chunk = '') {
          this.headersSent = true;
          responseStatus = this.statusCode;
          responseText = String(chunk || '');
        },
      };
      await vercelHandler(mockReq, mockRes);
      assert.equal(responseStatus, 200);
      const parsed = JSON.parse(responseText);
      assert.equal(parsed.ok, true);
    } finally {
      await new Promise((resolve) => server.close(resolve));
    }
  } finally {
    fs.rmSync(tmpRoot, { recursive: true, force: true });
  }
});

test('Per-user signed session auth, order IDOR isolation, and production 503 error messages work safely', async () => {
  const config = makeBaseConfig({
    NODE_ENV: 'production',
    BACKEND_CLIENT_TOKEN: 'shared_client_token_123456',
    AUTH_TOKEN_SECRET: 'hmac_signing_secret_at_least_32_chars_long',
    GEMINI_API_KEY: '',
  });
  const stubFetch = async (url, init = {}) => {
    const s = String(url);
    if (s.includes('/air/offer_requests')) {
      return new Response(JSON.stringify({ data: { offers: [makeDuffelOfferFixture()] } }), { status: 200 });
    }
    if (s.includes('/v1/oauth2/token')) {
      return new Response(JSON.stringify({ access_token: 'pp_idor_tok', expires_in: 3600 }), { status: 200 });
    }
    if (s.includes('/v2/checkout/orders') && init.method === 'POST' && !s.includes('/capture')) {
      return new Response(
        JSON.stringify({
          id: 'PP_TEST_OWNER_001',
          links: [{ rel: 'approve', href: 'https://www.sandbox.paypal.com/checkoutnow?token=PP_TEST_OWNER_001' }],
        }),
        { status: 201 }
      );
    }
    if (s.includes('/v2/checkout/orders/PP_TEST_OWNER_001') && (!init.method || init.method === 'GET')) {
      return new Response(
        JSON.stringify({ id: 'PP_TEST_OWNER_001', status: 'CREATED' }),
        { status: 200 }
      );
    }
    return new Response('unexpected', { status: 404 });
  };

  await withServer({ config, fetchImpl: stubFetch }, async (baseUrl) => {
    // 1. /v1/status exposes boolean auth readiness cleanly
    const statusRes = await fetch(`${baseUrl}/v1/status`);
    assert.equal(statusRes.status, 200);
    const statusJson = await statusRes.json();
    assert.equal(statusJson.auth.clientAuthRequired, true);
    assert.equal(statusJson.auth.perUserSessionsReady, true);
    assert.equal(statusJson.auth.adminAuthConfigured, true);

    // 2. Mint per-user signed session tokens for User A and User B
    const unauthSession = await fetch(`${baseUrl}/v1/auth/session`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ accountId: 'user_alice_01' }),
    });
    assert.equal(unauthSession.status, 401);

    // Shared bearer token must NOT mint arbitrary per-user session tokens in production (403)
    const sharedMintAttempt = await fetch(`${baseUrl}/v1/auth/session`, {
      method: 'POST',
      headers: {
        Authorization: 'Bearer shared_client_token_123456',
        'Content-Type': 'application/json',
      },
      body: JSON.stringify({ accountId: 'user_alice_01' }),
    });
    assert.equal(sharedMintAttempt.status, 403);

    const mintAlice = await fetch(`${baseUrl}/v1/auth/session`, {
      method: 'POST',
      headers: {
        Authorization: `Bearer ${config.adminApiToken}`,
        'Content-Type': 'application/json',
      },
      body: JSON.stringify({ accountId: 'user_alice_01' }),
    });
    assert.equal(mintAlice.status, 200);
    const aliceSession = await mintAlice.json();
    assert.ok(aliceSession.token.startsWith('nt1.'));

    const mintBob = await fetch(`${baseUrl}/v1/auth/session`, {
      method: 'POST',
      headers: {
        Authorization: `Bearer ${config.adminApiToken}`,
        'Content-Type': 'application/json',
      },
      body: JSON.stringify({ accountId: 'user_bob_02' }),
    });
    assert.equal(mintBob.status, 200);
    const bobToken = (await mintBob.json()).token;

    // 3. Mismatched X-Neon-Account-Id header against signed user token returns 403
    const spoofAttempt = await fetch(`${baseUrl}/v1/auth/me`, {
      headers: {
        Authorization: `Bearer ${aliceSession.token}`,
        'X-Neon-Account-Id': 'user_bob_02',
      },
    });
    assert.equal(spoofAttempt.status, 403);

    const aliceMe = await fetch(`${baseUrl}/v1/auth/me`, {
      headers: { Authorization: `Bearer ${aliceSession.token}` },
    });
    assert.equal(aliceMe.status, 200);
    const aliceMeJson = await aliceMe.json();
    assert.equal(aliceMeJson.authMode, 'user_token');
    assert.equal(aliceMeJson.accountId, 'user_alice_01');
    assert.equal(aliceMeJson.quota.dailyLimit, 20);

    // 4. Production 503 preserves safe diagnostic message without exposing secrets
    const intentUnconf = await fetch(`${baseUrl}/v1/ai/intent`, {
      method: 'POST',
      headers: {
        Authorization: `Bearer ${aliceSession.token}`,
        'Content-Type': 'application/json',
      },
      body: JSON.stringify({ goal: 'Plan a trip', todayIso: '2026-12-25' }),
    });
    assert.equal(intentUnconf.status, 503);
    const intentErrJson = await intentUnconf.json();
    assert.ok(intentErrJson.error.includes('GEMINI_API_KEY'));

    // 5. Alice creates an order -> Bob cannot read Alice's order (403), Alice succeeds (200)
    await fetch(`${baseUrl}/v1/flights/offers/search`, {
      method: 'POST',
      headers: {
        Authorization: `Bearer ${aliceSession.token}`,
        'Content-Type': 'application/json',
      },
      body: JSON.stringify({
        originCode: 'SFO',
        destCode: 'HND',
        departureDate: '2027-02-10',
        cabinClass: 'Economy',
        adults: 1,
      }),
    });
    const checkoutRes = await fetch(`${baseUrl}/v1/flights/checkout`, {
      method: 'POST',
      headers: {
        Authorization: `Bearer ${aliceSession.token}`,
        'Content-Type': 'application/json',
        'Idempotency-Key': 'idor_check_key_001',
      },
      body: JSON.stringify({
        offerId: 'off_test_sfo_hnd_001',
        traveler: {
          firstName: 'Alice',
          lastName: 'Tester',
          dateOfBirth: '1992-05-10',
          email: 'alice@example.com',
          phone: '+14155550199',
        },
      }),
    });
    assert.equal(checkoutRes.status, 201);
    const orderId = (await checkoutRes.json()).orderId;

    const bobPoll = await fetch(`${baseUrl}/v1/flights/orders/${orderId}`, {
      headers: { Authorization: `Bearer ${bobToken}` },
    });
    assert.equal(bobPoll.status, 403);

    const alicePoll = await fetch(`${baseUrl}/v1/flights/orders/${orderId}`, {
      headers: { Authorization: `Bearer ${aliceSession.token}` },
    });
    assert.equal(alicePoll.status, 200);
    assert.equal((await alicePoll.json()).orderId, orderId);

    // 6. Headerless request with shared token MUST NOT bypass order ownership (closes IDOR)
    const sharedWithoutOwner = await fetch(`${baseUrl}/v1/flights/orders/${orderId}`, {
      headers: { Authorization: 'Bearer shared_client_token_123456' },
    });
    assert.equal(sharedWithoutOwner.status, 403);
  });
});

test('Fail-closed REQUIRE_CLIENT_AUTH, claimed vault adminAuthConfigured, Gemini 2.5 thought-part filtering, and two-user concurrent Free Plan isolation', async () => {
  // 1. REQUIRE_CLIENT_AUTH=true fails closed with 503 when neither token nor secret is configured
  await withServer(
    {
      config: makeBaseConfig({
        REQUIRE_CLIENT_AUTH: 'true',
        BACKEND_CLIENT_TOKEN: '',
        AUTH_TOKEN_SECRET: '',
      }),
    },
    async (baseUrl) => {
      const status = await (await fetch(`${baseUrl}/v1/status`)).json();
      assert.equal(status.auth.clientAuthRequired, true);
      assert.equal(status.auth.failClosedAuth, true);
      assert.equal(status.auth.perUserSessionsReady, false);

      const blocked = await fetch(`${baseUrl}/v1/quota`);
      assert.equal(blocked.status, 503);
    }
  );

  // 2. Claimed secretStore marks adminAuthConfigured=true in /v1/status even without ADMIN_API_TOKEN env
  const vaultDir = fs.mkdtempSync(path.join(os.tmpdir(), 'neon-vault-status-'));
  try {
    const { createSecretStore } = await import('../src/secretStore.mjs');
    const secretStore = createSecretStore({
      vaultDir,
      baseEnv: {
        NODE_ENV: 'production',
        VAULT_BOOTSTRAP_TOKEN: 'bootstrap_test_token_123456',
        FREE_DAILY_LIMIT: '20',
        RATE_LIMIT_PER_MINUTE: '500',
      },
      now: () => TEST_NOW_MS,
    });
    assert.throws(() => secretStore.claimAdmin('strong-passphrase-12345'), /VAULT_BOOTSTRAP_TOKEN/);
    const session = secretStore.claimAdmin('strong-passphrase-12345', {
      bootstrapToken: 'bootstrap_test_token_123456',
    });
    assert.ok(session.token);
    secretStore.updateSecrets({
      BACKEND_CLIENT_TOKEN: 'vault_client_secret_999',
      AUTH_TOKEN_SECRET: 'vault_hmac_signing_secret_32_chars',
      REQUIRE_CLIENT_AUTH: 'true',
      GEMINI_API_KEY: 'gem_vault_test_key',
      GEMINI_MODEL: 'gemini-2.5-flash',
    });

    const capturedRequests = [];
    const mockGemini25Fetch = async (url, init = {}) => {
      const u = String(url);
      if (u.includes('generativelanguage.googleapis.com')) {
        const reqBody = JSON.parse(String(init.body));
        capturedRequests.push(reqBody);
        if (reqBody.generationConfig?.responseSchema) {
          // Intent request: include a thought=true part plus fenced JSON to test filtering
          return new Response(
            JSON.stringify({
              candidates: [
                {
                  content: {
                    parts: [
                      { thought: true, text: 'Internal reasoning should never break JSON.' },
                      {
                        text:
                          '```json\n' +
                          JSON.stringify({
                            summary: 'Research clean energy',
                            wantsResearch: true,
                            researchTopic: 'Solar grid storage',
                          }) +
                          '\n```',
                      },
                    ],
                  },
                },
              ],
            }),
            { status: 200, headers: { 'Content-Type': 'application/json' } }
          );
        }
        // Council Gemini request: thought=true part must be stripped from reply
        return new Response(
          JSON.stringify({
            candidates: [
              {
                content: {
                  parts: [
                    { thought: true, text: 'SECRET_COT_REASONING' },
                    { text: 'Verified Gemini 2.5 answer.' },
                  ],
                },
              },
            ],
          }),
          { status: 200, headers: { 'Content-Type': 'application/json' } }
        );
      }
      return new Response('{}', { status: 404 });
    };

    const quotaStore = createQuotaStore({ persistDir: vaultDir, now: () => TEST_NOW_MS });
    await withServer({ secretStore, quotaStore, fetchImpl: mockGemini25Fetch, now: () => TEST_NOW_MS }, async (baseUrl) => {
      const status = await (await fetch(`${baseUrl}/v1/status`)).json();
      assert.equal(status.auth.clientAuthRequired, true);
      assert.equal(status.auth.perUserSessionsReady, true);
      assert.equal(status.auth.adminAuthConfigured, true);
      assert.equal(status.flights.clientAuthEnabled, true);
      assert.equal(status.aiIntent.configured, true);
      assert.equal(status.aiIntent.model, 'gemini-2.5-flash');
      assert.equal(status.readiness.aiCouncilReadyCount, 1);

      // Mint user tokens for two separate users using the claimed admin vault session token
      const tokA = (
        await (
          await fetch(`${baseUrl}/v1/auth/session`, {
            method: 'POST',
            headers: {
              Authorization: `Bearer ${session.token}`,
              'Content-Type': 'application/json',
            },
            body: JSON.stringify({ accountId: 'user_multi_alpha' }),
          })
        ).json()
      ).token;
      const tokB = (
        await (
          await fetch(`${baseUrl}/v1/auth/session`, {
            method: 'POST',
            headers: {
              Authorization: `Bearer ${session.token}`,
              'Content-Type': 'application/json',
            },
            body: JSON.stringify({ accountId: 'user_multi_beta' }),
          })
        ).json()
      ).token;

      // Verify Gemini 2.5 Flash thought-part filtering & thinkingConfig=0 on /v1/ai/intent and /v1/ai/council
      const sharedAgentHeaders = {
        Authorization: `Bearer ${tokA}`,
        'Content-Type': 'application/json',
        'X-Neon-Request-Id': 'req_agent_multi_01',
      };
      const intentRes = await (
        await fetch(`${baseUrl}/v1/ai/intent`, {
          method: 'POST',
          headers: sharedAgentHeaders,
          body: JSON.stringify({ goal: 'Research solar grid storage', todayIso: '2026-12-25' }),
        })
      ).json();
      assert.equal(intentRes.source, 'backend_gemini');
      assert.equal(intentRes.intent.wantsResearch, true);
      assert.equal(capturedRequests[0].generationConfig.thinkingConfig.thinkingBudget, 0);
      assert.equal(capturedRequests[0].generationConfig.maxOutputTokens, 4096);

      const councilRes = await (
        await fetch(`${baseUrl}/v1/ai/council`, {
          method: 'POST',
          headers: sharedAgentHeaders,
          body: JSON.stringify({ prompt: 'Summarize solar storage', platforms: ['gemini'] }),
        })
      ).json();
      assert.equal(councilRes.completedCount, 1);
      assert.equal(councilRes.responses[0].reply, 'Verified Gemini 2.5 answer.');
      assert.equal(councilRes.responses[0].reply.includes('SECRET_COT_REASONING'), false);
      assert.equal(capturedRequests[1].generationConfig.thinkingConfig.thinkingBudget, 0);

      // User A spent only 1 task across both internal agent calls
      const qA1 = await (
        await fetch(`${baseUrl}/v1/quota`, { headers: { Authorization: `Bearer ${tokA}` } })
      ).json();
      assert.equal(qA1.used, 1);
      assert.equal(qA1.remaining, 19);

      // Concurrent flood for User A (25 requests) + User B (5 requests) simultaneously
      const userARequests = Array.from({ length: 25 }, (_, idx) =>
        fetch(`${baseUrl}/v1/quota/consume`, {
          method: 'POST',
          headers: { Authorization: `Bearer ${tokA}`, 'Content-Type': 'application/json' },
          body: JSON.stringify({ requestId: `alpha_conc_${idx}`, module: 'chat' }),
        })
      );
      const userBRequests = Array.from({ length: 5 }, (_, idx) =>
        fetch(`${baseUrl}/v1/quota/consume`, {
          method: 'POST',
          headers: { Authorization: `Bearer ${tokB}`, 'Content-Type': 'application/json' },
          body: JSON.stringify({ requestId: `beta_conc_${idx}`, module: 'coding' }),
        })
      );
      const [alphaRes, betaRes] = await Promise.all([
        Promise.all(userARequests),
        Promise.all(userBRequests),
      ]);

      // Alpha had 19 slots left -> strictly 19 succeed (200), 6 blocked (429)
      assert.equal(alphaRes.filter((r) => r.status === 200).length, 19);
      assert.equal(alphaRes.filter((r) => r.status === 429).length, 6);
      // Beta is completely isolated -> all 5 succeed (15 remaining)
      assert.equal(betaRes.filter((r) => r.status === 200).length, 5);

      const qB = await (
        await fetch(`${baseUrl}/v1/quota`, { headers: { Authorization: `Bearer ${tokB}` } })
      ).json();
      assert.equal(qB.used, 5);
      assert.equal(qB.remaining, 15);
    });
  } finally {
    fs.rmSync(vaultDir, { recursive: true, force: true });
  }
});

test('final hardening: idempotency replay enforces ownership, timeouts map to 504, provider errors redact secrets, quota prunes released entries, and football freshness uses injected clock', async () => {
  const { signUserSessionToken } = await import('../src/crypto.mjs');

  // 1) Cross-account Idempotency-Key checkout replay returns 403
  const store = createOrderStore();
  store.cacheOffer({
    offerId: 'off_idem_owner_1',
    carrierCode: 'UA',
    carrierName: 'United',
    originCode: 'SFO',
    destCode: 'LHR',
    departureDate: '2027-02-15',
    totalAmountCents: 65000,
    currency: 'USD',
    checkoutSupported: true,
    expiresAtIso: '2027-02-14T00:00:00.000Z',
  });
  store.saveOrder({
    orderId: 'ord_owner_alpha_1',
    offerId: 'off_idem_owner_1',
    idempotencyKey: 'idem-shared-key-001',
    ownerSubject: normalizeQuotaSubject('user_alpha_owner'),
    status: 'PENDING_PAYMENT',
    checkoutUrl: 'https://www.sandbox.paypal.com/checkoutnow?token=PP_OWNER_SECRET_TOK',
    amountCents: 65000,
    currency: 'USD',
    traveler: {
      firstName: 'Alice',
      lastName: 'Runner',
      email: 'alice@example.com',
      phone: '+14155550101',
      dateOfBirth: '1992-05-10',
      gender: 'f',
      title: 'ms',
    },
    offer: store.getCachedOffer('off_idem_owner_1'),
  });

  let timeoutTarget = 'none';
  const stubFetch = async (url) => {
    const u = String(url);
    if (timeoutTarget === 'duffel' && u.includes('api.duffel.com')) {
      const err = new Error('aborted');
      err.name = 'AbortError';
      throw err;
    }
    if (timeoutTarget === 'paypal' && u.includes('paypal.com')) {
      const err = new Error('aborted');
      err.name = 'AbortError';
      throw err;
    }
    if (u.includes('api.openai.com')) {
      if (timeoutTarget === 'council') {
        const err = new Error('aborted');
        err.name = 'AbortError';
        throw err;
      }
      return new Response(
        JSON.stringify({ error: { message: 'Invalid key sk-fakeleakvalue1234567890' } }),
        { status: 401, headers: { 'Content-Type': 'application/json' } }
      );
    }
    if (u.includes('generativelanguage.googleapis.com')) {
      return new Response(
        JSON.stringify({ error: { message: 'Bad key AIzaFakeLeakKeyForIntent987654321' } }),
        { status: 400, headers: { 'Content-Type': 'application/json' } }
      );
    }
    return new Response('{}', { status: 404 });
  };

  const config = makeBaseConfig({
    AUTH_TOKEN_SECRET: 'hardening_test_secret_1234567890',
    REQUIRE_CLIENT_AUTH: 'true',
    OPENAI_API_KEY: 'sk-openai-configured-test',
    GEMINI_API_KEY: 'AIzaTestIntentConfigured12345',
  });

  await withServer({ config, store, now: () => TEST_NOW_MS, fetchImpl: stubFetch }, async (baseUrl) => {
    const tokAlpha = signUserSessionToken({
      accountId: 'user_alpha_owner',
      secret: config.authTokenSecret,
      nowMs: TEST_NOW_MS,
    }).token;
    const tokBeta = signUserSessionToken({
      accountId: 'user_beta_intruder',
      secret: config.authTokenSecret,
      nowMs: TEST_NOW_MS,
    }).token;

    const checkoutPayload = {
      offerId: 'off_idem_owner_1',
      traveler: {
        firstName: 'Alice',
        lastName: 'Runner',
        email: 'alice@example.com',
        phone: '+14155550101',
        dateOfBirth: '1992-05-10',
        gender: 'f',
        title: 'ms',
      },
    };

    const intruderRes = await fetch(`${baseUrl}/v1/flights/checkout`, {
      method: 'POST',
      headers: {
        Authorization: `Bearer ${tokBeta}`,
        'Content-Type': 'application/json',
        'Idempotency-Key': 'idem-shared-key-001',
      },
      body: JSON.stringify(checkoutPayload),
    });
    assert.equal(intruderRes.status, 403);
    assert.equal((await intruderRes.text()).includes('PP_OWNER_SECRET_TOK'), false);

    // 2) Duffel & PayPal AbortError map to HTTP 504
    timeoutTarget = 'duffel';
    const duffelTimeout = await fetch(`${baseUrl}/v1/flights/offers/search`, {
      method: 'POST',
      headers: { Authorization: `Bearer ${tokAlpha}`, 'Content-Type': 'application/json' },
      body: JSON.stringify({ originCode: 'SFO', destCode: 'LHR', departureDate: '2027-02-15', adults: 1 }),
    });
    assert.equal(duffelTimeout.status, 504);

    timeoutTarget = 'paypal';
    const paypalTimeout = await fetch(`${baseUrl}/v1/flights/checkout`, {
      method: 'POST',
      headers: {
        Authorization: `Bearer ${tokAlpha}`,
        'Content-Type': 'application/json',
        'Idempotency-Key': 'idem-paypal-timeout-001',
      },
      body: JSON.stringify(checkoutPayload),
    });
    assert.equal(paypalTimeout.status, 504);

    // 3) AI Council error redacts secret prefixes & maps timeout cleanly
    timeoutTarget = 'none';
    const councilErr = await (
      await fetch(`${baseUrl}/v1/ai/council`, {
        method: 'POST',
        headers: {
          Authorization: `Bearer ${tokAlpha}`,
          'Content-Type': 'application/json',
          'X-Neon-Request-Id': 'req_council_redact_1',
        },
        body: JSON.stringify({ prompt: 'Test redaction', platforms: ['chatgpt'] }),
      })
    ).json();
    assert.equal(councilErr.responses[0].status, 'error');
    assert.equal(councilErr.responses[0].error.includes('sk-fakeleakvalue'), false);
    assert.ok(councilErr.responses[0].error.includes('[REDACTED]'));

    timeoutTarget = 'council';
    const councilTimeout = await (
      await fetch(`${baseUrl}/v1/ai/council`, {
        method: 'POST',
        headers: {
          Authorization: `Bearer ${tokAlpha}`,
          'Content-Type': 'application/json',
          'X-Neon-Request-Id': 'req_council_timeout_1',
        },
        body: JSON.stringify({ prompt: 'Test timeout', platforms: ['chatgpt'] }),
      })
    ).json();
    assert.match(councilTimeout.responses[0].error, /timed out/i);

    // 4) Gemini intent error redacts secret prefix
    const intentErrRes = await fetch(`${baseUrl}/v1/ai/intent`, {
      method: 'POST',
      headers: {
        Authorization: `Bearer ${tokAlpha}`,
        'Content-Type': 'application/json',
        'X-Neon-Request-Id': 'req_intent_redact_1',
      },
      body: JSON.stringify({ goal: 'Search flights', todayIso: '2026-12-26' }),
    });
    const intentErrBody = await intentErrRes.text();
    assert.equal(intentErrBody.includes('AIzaFakeLeakKeyForIntent'), false);
    assert.ok(intentErrBody.includes('[REDACTED]'));
  });

  // 5) quota.mjs prunes excess released entries > 200 without losing reserved entries or used count
  const tmpQuotaDir = fs.mkdtempSync(path.join(os.tmpdir(), 'neon-quota-prune-'));
  try {
    const qStore = createQuotaStore({ persistDir: tmpQuotaDir, now: () => TEST_NOW_MS });
    const keep1 = qStore.consumeRequest({ rawSubject: 'user_prune', requestId: 'keep_reserved_1', module: 'chat' });
    assert.equal(keep1.allowed, true);
    for (let i = 0; i < 230; i++) {
      const rid = `released_loop_${i}`;
      qStore.consumeRequest({ rawSubject: 'user_prune', requestId: rid, module: 'chat' });
      qStore.releaseRequest({ rawSubject: 'user_prune', requestId: rid });
    }
    const status = qStore.getStatus('user_prune');
    assert.equal(status.used, 1);
    const persisted = JSON.parse(fs.readFileSync(path.join(tmpQuotaDir, 'neon-quota-store.json'), 'utf8'));
    const acct = Object.values(persisted.accounts)[0];
    assert.ok(Object.keys(acct.requests).length <= 200);
    assert.equal(acct.requests.keep_reserved_1.status, 'reserved');
  } finally {
    fs.rmSync(tmpQuotaDir, { recursive: true, force: true });
  }

  // 6) footballData.mjs uses injected now() for freshnessIso
  const fixedNowMs = Date.parse('2026-08-15T12:34:56.000Z');
  const fdClient = createFootballDataClient({
    config: { apiKey: 'fd_key_test', worldcup26Enabled: false, openFootballEnabled: false },
    now: () => fixedNowMs,
    fetchImpl: async () =>
      new Response(
        JSON.stringify({ competition: { name: 'Premier League' }, standings: [{ type: 'TOTAL', table: [] }] }),
        { status: 200, headers: { 'Content-Type': 'application/json' } }
      ),
  });
  const fdStandings = await fdClient.getStandings('PL');
  assert.equal(fdStandings.freshnessIso, '2026-08-15T12:34:56.000Z');

  // 7) store.mjs bounds offerCache and in-memory processedEvents to prevent unbounded growth
  const boundedStore = createOrderStore({
    maxCachedOffers: 3,
    maxProcessedEvents: 3,
    now: () => fixedNowMs,
  });
  for (let i = 1; i <= 5; i++) {
    boundedStore.cacheOffer({ offerId: `off_cap_${i}`, totalAmountCents: i * 100 });
    boundedStore.markEventProcessed(`evt_cap_${i}`);
  }
  assert.equal(boundedStore.getCachedOffer('off_cap_1'), null);
  assert.equal(boundedStore.getCachedOffer('off_cap_2'), null);
  assert.ok(boundedStore.getCachedOffer('off_cap_5'));
  assert.equal(boundedStore.hasProcessedEvent('evt_cap_1'), false);
  assert.equal(boundedStore.hasProcessedEvent('evt_cap_2'), false);
  assert.equal(boundedStore.hasProcessedEvent('evt_cap_5'), true);
});

test('maximum security hardening: strict isolation headers, global vault unlock cooldown, prototype-key stripping, and untrusted X-Forwarded-For ignored', async () => {
  const vaultDir = fs.mkdtempSync(path.join(os.tmpdir(), 'neon-sec-hardening-'));
  let nowMs = TEST_NOW_MS;
  try {
    const secretStore = createSecretStore({
      vaultDir,
      baseEnv: { NODE_ENV: 'test', TRUST_PROXY: 'false' },
      now: () => nowMs,
    });
    secretStore.claimAdmin('StrongVaultPassphrase!2026');
    secretStore.lockVault();

    const app = createApp({ secretStore, now: () => nowMs });
    await new Promise((resolve) => app.listen(0, '127.0.0.1', resolve));
    const port = app.address().port;
    const baseUrl = `http://127.0.0.1:${port}`;
    try {
      // Server timeout hardening applied on Node HTTP server
      assert.equal(app.headersTimeout, 15_000);
      assert.equal(app.requestTimeout, 30_000);
      assert.equal(app.maxHeadersCount, 64);

      // Strict isolation headers present on /health
      const healthRes = await fetch(`${baseUrl}/health`);
      assert.equal(healthRes.status, 200);
      assert.equal(healthRes.headers.get('cross-origin-opener-policy'), 'same-origin');
      assert.equal(healthRes.headers.get('cross-origin-resource-policy'), 'same-origin');
      assert.equal(healthRes.headers.get('x-dns-prefetch-control'), 'off');
      assert.equal(healthRes.headers.get('x-permitted-cross-domain-policies'), 'none');

      // Prototype-pollution keys are stripped safely during JSON parsing
      const protoRes = await fetch(`${baseUrl}/api/setup/unlock`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: '{"passphrase":"wrong","__proto__":{"polluted":true},"constructor":{"bad":1}}',
      });
      assert.equal(protoRes.status, 401);
      assert.equal(({}).polluted, undefined);

      // 4 more failed attempts from DIFFERENT spoofed X-Forwarded-For IPs still trigger global 429 cooldown
      for (let i = 1; i <= 4; i++) {
        const res = await fetch(`${baseUrl}/api/setup/unlock`, {
          method: 'POST',
          headers: {
            'Content-Type': 'application/json',
            'X-Forwarded-For': `203.0.113.${i}`,
          },
          body: JSON.stringify({ passphrase: `bad_attempt_${i}` }),
        });
        assert.equal(res.status, 401);
      }

      const lockedOut = await fetch(`${baseUrl}/api/setup/unlock`, {
        method: 'POST',
        headers: {
          'Content-Type': 'application/json',
          'X-Forwarded-For': '198.51.100.99',
        },
        body: JSON.stringify({ passphrase: 'StrongVaultPassphrase!2026' }),
      });
      assert.equal(lockedOut.status, 429);

      // After cooldown expires, valid passphrase unlocks cleanly
      nowMs += 61_000;
      const recovered = await fetch(`${baseUrl}/api/setup/unlock`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ passphrase: 'StrongVaultPassphrase!2026' }),
      });
      assert.equal(recovered.status, 200);
    } finally {
      await new Promise((resolve) => app.close(resolve));
    }
  } finally {
    fs.rmSync(vaultDir, { recursive: true, force: true });
  }
});

test('C1/H2/H3/H4/H5/H6/M1/M3/M7 security remediation regression suite', async () => {
  const { createFirebaseAuthVerifier } = await import('../src/firebaseAuth.mjs');
  const { signUserSessionToken, verifyUserSessionToken } = await import('../src/crypto.mjs');
  const { assertProductionConfig } = await import('../src/config.mjs');
  const { createSecretStore } = await import('../src/secretStore.mjs');

  // --- C1: assertProductionConfig catches missing auth & short secrets ---
  const badProd = assertProductionConfig(
    loadConfig({ NODE_ENV: 'production', AUTH_TOKEN_SECRET: 'short' }),
    { vaultEnabled: true }
  );
  assert.equal(badProd.ok, false);
  assert.ok(badProd.errors.length >= 2);

  // --- C1: Firebase RS256 ID token verifier validates real RSA key signature & rejects tampering ---
  const { privateKey, publicKey } = crypto.generateKeyPairSync('rsa', { modulusLength: 2048 });
  const publicPem = publicKey.export({ type: 'spki', format: 'pem' });
  const nowSec = Math.floor(TEST_NOW_MS / 1000);
  const makeJwt = (header, payload, key = privateKey) => {
    const h = Buffer.from(JSON.stringify(header)).toString('base64url');
    const p = Buffer.from(JSON.stringify(payload)).toString('base64url');
    const sig = crypto.createSign('RSA-SHA256').update(`${h}.${p}`).end().sign(key).toString('base64url');
    return `${h}.${p}.${sig}`;
  };
  const verifier = createFirebaseAuthVerifier({
    projectId: 'neon-test-proj',
    certsProvider: async () => ({ 'kid-1': publicPem }),
    now: () => TEST_NOW_MS,
  });
  const validFbToken = makeJwt(
    { alg: 'RS256', kid: 'kid-1' },
    {
      iss: 'https://securetoken.google.com/neon-test-proj',
      aud: 'neon-test-proj',
      sub: 'uid_alice_firebase',
      email: 'alice@example.com',
      iat: nowSec - 10,
      auth_time: nowSec - 10,
      exp: nowSec + 3600,
    }
  );
  const expiredFbToken = makeJwt(
    { alg: 'RS256', kid: 'kid-1' },
    {
      iss: 'https://securetoken.google.com/neon-test-proj',
      aud: 'neon-test-proj',
      sub: 'uid_alice_firebase',
      iat: nowSec - 7200,
      exp: nowSec - 60,
    }
  );
  const badAudToken = makeJwt(
    { alg: 'RS256', kid: 'kid-1' },
    {
      iss: 'https://securetoken.google.com/neon-test-proj',
      aud: 'other-project',
      sub: 'uid_alice_firebase',
      iat: nowSec - 10,
      exp: nowSec + 3600,
    }
  );
  const wrongKey = crypto.generateKeyPairSync('rsa', { modulusLength: 2048 }).privateKey;
  const forgedFbToken = makeJwt(
    { alg: 'RS256', kid: 'kid-1' },
    {
      iss: 'https://securetoken.google.com/neon-test-proj',
      aud: 'neon-test-proj',
      sub: 'uid_attacker',
      iat: nowSec - 10,
      exp: nowSec + 3600,
    },
    wrongKey
  );
  assert.equal((await verifier.verifyIdToken(validFbToken)).valid, true);
  assert.equal((await verifier.verifyIdToken(expiredFbToken)).valid, false);
  assert.equal((await verifier.verifyIdToken(badAudToken)).valid, false);
  assert.equal((await verifier.verifyIdToken(forgedFbToken)).valid, false);

  // --- M3: Token rotation with previousSecret + jti revocation ---
  const oldSecret = 'old_hmac_secret_at_least_32_characters_long';
  const newSecret = 'new_hmac_secret_at_least_32_characters_long';
  const oldTok = signUserSessionToken({
    accountId: 'user_rotate_01',
    secret: oldSecret,
    nowMs: TEST_NOW_MS,
    isProduction: true,
  });
  assert.equal(oldTok.expiresInSeconds, 3600);
  assert.equal(
    verifyUserSessionToken({
      token: oldTok.token,
      secret: newSecret,
      previousSecret: oldSecret,
      nowMs: TEST_NOW_MS,
    }).valid,
    true
  );
  assert.equal(
    verifyUserSessionToken({
      token: oldTok.token,
      secret: newSecret,
      previousSecret: '',
      nowMs: TEST_NOW_MS,
    }).valid,
    false
  );
  assert.equal(
    verifyUserSessionToken({
      token: oldTok.token,
      secret: newSecret,
      previousSecret: oldSecret,
      revokedJtis: new Set([oldTok.jti]),
      nowMs: TEST_NOW_MS,
    }).valid,
    false
  );

  // --- H4: Production vault claim fails without valid bootstrap token & progressive backoff ---
  let backoffNow = TEST_NOW_MS;
  const vaultDir = fs.mkdtempSync(path.join(os.tmpdir(), 'neon-h4-'));
  try {
    const prodNoBoot = createSecretStore({
      vaultDir,
      baseEnv: { NODE_ENV: 'production' },
      now: () => backoffNow,
    });
    assert.throws(() => prodNoBoot.claimAdmin('VeryStrongPass!999'), /VAULT_BOOTSTRAP_TOKEN/);

    const prodWithBoot = createSecretStore({
      vaultDir,
      baseEnv: { NODE_ENV: 'production', VAULT_BOOTSTRAP_TOKEN: 'boot_secret_token_987654' },
      now: () => backoffNow,
    });
    assert.throws(
      () => prodWithBoot.claimAdmin('VeryStrongPass!999', { bootstrapToken: 'wrong' }),
      /VAULT_BOOTSTRAP_TOKEN/
    );
    const claimed = prodWithBoot.claimAdmin('VeryStrongPass!999', {
      bootstrapToken: 'boot_secret_token_987654',
    });
    assert.ok(claimed.token);
    assert.throws(
      () => prodWithBoot.claimAdmin('AnotherPassphrase!888', { bootstrapToken: 'boot_secret_token_987654' }),
      /already been claimed/
    );
    prodWithBoot.lockVault();
    for (let i = 0; i < 5; i++) {
      assert.throws(() => prodWithBoot.unlockVault('wrong-pass'));
    }
    assert.throws(() => prodWithBoot.unlockVault('VeryStrongPass!999'), /Wait 60s/);
    backoffNow += 61_000;
    for (let i = 0; i < 5; i++) {
      assert.throws(() => prodWithBoot.unlockVault('wrong-pass'));
    }
    assert.throws(() => prodWithBoot.unlockVault('VeryStrongPass!999'), /Wait 120s/);
  } finally {
    fs.rmSync(vaultDir, { recursive: true, force: true });
  }

  // --- H5: Non-serverless production refuses /tmp fallback ---
  assert.throws(
    () =>
      resolveWritableDataDir({
        requestedDir: '/nonexistent_root_path_readonly/data',
        env: { NODE_ENV: 'production' },
      }),
    /refusing ephemeral \/tmp fallback/
  );

  // --- H5 + M1: Durable issuance claim prevents duplicate calls & Duffel receives Idempotency-Key ---
  const capturedDuffelHeaders = [];
  const durableStore = createOrderStore({ now: () => TEST_NOW_MS });
  const seededOrder = durableStore.saveOrder({
    orderId: 'ord_durable_01',
    status: 'PAID_ISSUING',
    paymentVerified: true,
    amountCents: 89050,
    amountPaidCents: 89050,
    currency: 'USD',
    offer: {
      offerId: 'off_dur_1',
      carrierCode: 'UA',
      currency: 'USD',
      rawTotalAmount: '890.50',
      duffelPassengerIds: ['pas_1'],
    },
    traveler: {
      firstName: 'Alice',
      lastName: 'Tester',
      dateOfBirth: '1992-05-10',
      email: 'alice@example.com',
      phone: '+14155550199',
    },
  });
  const firstClaim = durableStore.claimOrderForIssuance(seededOrder.orderId, 'attempt_1');
  const secondClaim = durableStore.claimOrderForIssuance(seededOrder.orderId, 'attempt_2');
  assert.equal(firstClaim.claimed, true);
  assert.equal(secondClaim.claimed, false);
  assert.equal(secondClaim.reason, 'IN_PROGRESS');
  durableStore.releaseOrderIssuanceClaim(seededOrder.orderId, 'attempt_1');

  const configProd = makeBaseConfig({
    NODE_ENV: 'production',
    FIREBASE_PROJECT_ID: 'neon-test-proj',
    AUTH_TOKEN_SECRET: 'hmac_signing_secret_at_least_32_chars_long',
    PAYPAL_CLIENT_ID: 'pp_sub_client_123',
    PAYPAL_CLIENT_SECRET: 'pp_sub_secret_123',
    PAYPAL_WEBHOOK_ID: 'WH-PP-SUB-TEST',
    PAYPAL_PLAN_PRO: 'P-PRO-TEST-001',
    GEMINI_API_KEY: 'gem_test_key',
    RATE_LIMIT_PER_MINUTE: '100',
  });
  let subStatusRemote = 'ACTIVE';
  let subPeriodEndSec = Math.floor(TEST_NOW_MS / 1000) + 30 * 86_400;
  let clockNow = TEST_NOW_MS;
  let ppWebhookVerifyOk = true;
  const subFetch = async (url, init = {}) => {
    const s = String(url);
    if (s.includes('/air/orders')) {
      capturedDuffelHeaders.push(init.headers);
      return new Response(
        JSON.stringify({ data: { id: 'ord_duf_99', booking_reference: 'ABC123', documents: [] } }),
        { status: 201 }
      );
    }
    if (s.includes('/v1/oauth2/token')) {
      return new Response(JSON.stringify({ access_token: 'pp_sub_tok', expires_in: 3600 }), { status: 200 });
    }
    if (s.includes('/v1/notifications/verify-webhook-signature')) {
      return new Response(JSON.stringify({ verification_status: ppWebhookVerifyOk ? 'SUCCESS' : 'FAILURE' }), {
        status: 200,
      });
    }
    if (s.includes('/v1/billing/subscriptions/I-SUBTEST1')) {
      return new Response(
        JSON.stringify({
          id: 'I-SUBTEST1',
          plan_id: 'P-PRO-TEST-001',
          status: subStatusRemote,
          custom_id: 'fb_uid_alice_firebase',
          billing_info: { next_billing_time: new Date(subPeriodEndSec * 1000).toISOString() },
        }),
        { status: 200 }
      );
    }
    if (s.includes('generativelanguage.googleapis.com')) {
      return new Response(
        JSON.stringify({
          candidates: [
            {
              content: {
                parts: [{ text: JSON.stringify({ summary: 'Check news', wantsResearch: false }) }],
              },
            },
          ],
        }),
        { status: 200 }
      );
    }
    return new Response('{}', { status: 404 });
  };
  const quotaStore = createQuotaStore({ dailyLimit: 20, now: () => clockNow });

  await withServer(
    {
      config: configProd,
      store: durableStore,
      quotaStore,
      firebaseAuthVerifier: verifier,
      fetchImpl: subFetch,
      now: () => clockNow,
    },
    async (baseUrl) => {
      // M1: Admin retry-issue sends deterministic Duffel Idempotency-Key
      const retryRes = await fetch(`${baseUrl}/v1/flights/orders/ord_durable_01/retry-issue`, {
        method: 'POST',
        headers: { Authorization: `Bearer ${configProd.adminApiToken}` },
      });
      assert.equal(retryRes.status, 200);
      assert.equal(capturedDuffelHeaders.length, 1);
      assert.equal(capturedDuffelHeaders[0]['Idempotency-Key'], 'duffel_issue_ord_durable_01');

      // H6: Completed AI request is COMMITTED and cannot be refunded; public release blocked in prod
      const intentRes = await fetch(`${baseUrl}/v1/ai/intent`, {
        method: 'POST',
        headers: {
          Authorization: `Bearer ${validFbToken}`,
          'Content-Type': 'application/json',
          'X-Neon-Request-Id': 'req_committed_01',
        },
        body: JSON.stringify({ goal: 'Check news', todayIso: '2026-12-25' }),
      });
      assert.equal(intentRes.status, 200);
      const clientReleaseBlocked = await fetch(`${baseUrl}/v1/quota/release`, {
        method: 'POST',
        headers: {
          Authorization: `Bearer ${validFbToken}`,
          'Content-Type': 'application/json',
        },
        body: JSON.stringify({ requestId: 'req_committed_01' }),
      });
      assert.equal(clientReleaseBlocked.status, 401);

      const adminReleaseCommitted = await fetch(`${baseUrl}/v1/quota/release`, {
        method: 'POST',
        headers: {
          Authorization: `Bearer ${configProd.adminApiToken}`,
          'Content-Type': 'application/json',
        },
        body: JSON.stringify({ accountId: 'fb_uid_alice_firebase', requestId: 'req_committed_01' }),
      });
      assert.equal(adminReleaseCommitted.status, 409);
      assert.equal((await adminReleaseCommitted.json()).code, 'REQUEST_ALREADY_COMMITTED');

      // C1: Firebase user can exchange verified ID token for nt1.* session strictly for their own UID, then revoke it
      const exchanged = await fetch(`${baseUrl}/v1/auth/session`, {
        method: 'POST',
        headers: { Authorization: `Bearer ${validFbToken}`, 'Content-Type': 'application/json' },
        body: JSON.stringify({}),
      });
      assert.equal(exchanged.status, 200);
      const exchangedJson = await exchanged.json();
      assert.equal(exchangedJson.accountId, 'fb_uid_alice_firebase');

      const revokeRes = await fetch(`${baseUrl}/v1/auth/revoke`, {
        method: 'POST',
        headers: { Authorization: `Bearer ${exchangedJson.token}` },
      });
      assert.equal(revokeRes.status, 200);
      const afterRevoke = await fetch(`${baseUrl}/v1/auth/me`, {
        headers: { Authorization: `Bearer ${exchangedJson.token}` },
      });
      assert.equal(afterRevoke.status, 401);

      // Invalid PayPal webhook fails closed (401) without marking event processed
      const ppHeaders = {
        'Content-Type': 'application/json',
        'paypal-auth-algo': 'SHA256withRSA',
        'paypal-cert-url': 'https://api.sandbox.paypal.com/v1/notifications/certs/CERT-SUB',
        'paypal-transmission-id': 'tx-sub-1',
        'paypal-transmission-sig': 'sig-sub-1',
        'paypal-transmission-time': new Date(clockNow).toISOString(),
      };
      ppWebhookVerifyOk = false;
      const badWhRes = await fetch(`${baseUrl}/v1/webhooks/paypal`, {
        method: 'POST',
        headers: ppHeaders,
        body: JSON.stringify({
          id: 'WH-BAD-SIG-01',
          event_type: 'BILLING.SUBSCRIPTION.ACTIVATED',
          resource: { id: 'I-SUBTEST1' },
        }),
      });
      assert.equal(badWhRes.status, 401);
      assert.equal(durableStore.hasProcessedEvent('WH-BAD-SIG-01'), false);

      // H2: PayPal subscription webhook upgrades to PRO, then expiry automatically downgrades back to FREE
      ppWebhookVerifyOk = true;
      const subActiveRes = await fetch(`${baseUrl}/v1/webhooks/paypal`, {
        method: 'POST',
        headers: ppHeaders,
        body: JSON.stringify({
          id: 'WH-SUB-ACT-01',
          event_type: 'BILLING.SUBSCRIPTION.ACTIVATED',
          resource: { id: 'I-SUBTEST1' },
        }),
      });
      assert.equal(subActiveRes.status, 200);
      assert.equal(quotaStore.getStatus('fb_uid_alice_firebase').tier, 'PRO');

      clockNow = (subPeriodEndSec + 10) * 1000;
      assert.equal(quotaStore.getStatus('fb_uid_alice_firebase').tier, 'FREE');

      // H2: Subscription cancelled webhook forces FREE even if period not ended
      subPeriodEndSec = Math.floor(clockNow / 1000) + 86_400;
      subStatusRemote = 'CANCELLED';
      const subCancelRes = await fetch(`${baseUrl}/v1/webhooks/paypal`, {
        method: 'POST',
        headers: ppHeaders,
        body: JSON.stringify({
          id: 'WH-SUB-CAN-01',
          event_type: 'BILLING.SUBSCRIPTION.CANCELLED',
          resource: { id: 'I-SUBTEST1' },
        }),
      });
      assert.equal(subCancelRes.status, 200);
      assert.equal(quotaStore.getStatus('fb_uid_alice_firebase').tier, 'FREE');
    }
  );
});

test('H4/M3/M4/security regression: per-source vault cooldown, bootstrapUsed flag, excessive TTL clamp, production unowned-order denial, and upstream error secret redaction', async () => {
  const { createSecretStore } = await import('../src/secretStore.mjs');
  const { createFirebaseAuthVerifier } = await import('../src/firebaseAuth.mjs');

  // --- H4: Per-source cooldown does not globally lock out admin; bootstrapUsed recorded ---
  const vaultDir = fs.mkdtempSync(path.join(os.tmpdir(), 'neon-h4-persource-'));
  const nowMs = TEST_NOW_MS;
  try {
    const secretStore = createSecretStore({
      vaultDir,
      baseEnv: {
        NODE_ENV: 'production',
        TRUST_PROXY: 'true',
        VAULT_BOOTSTRAP_TOKEN: 'boot_once_token_1234567890',
      },
      now: () => nowMs,
    });
    assert.equal(secretStore.hasBootstrapToken(), true);
    secretStore.claimAdmin('StrongAdminPassphrase!2026', {
      bootstrapToken: 'boot_once_token_1234567890',
    });
    assert.equal(secretStore.hasBootstrapToken(), false);
    const savedMeta = JSON.parse(fs.readFileSync(path.join(vaultDir, 'vault.meta.json'), 'utf8'));
    assert.equal(savedMeta.bootstrapUsed, true);
    secretStore.lockVault();

    const app = createApp({
      config: makeBaseConfig({ NODE_ENV: 'production', TRUST_PROXY: 'true' }),
      secretStore,
      now: () => nowMs,
    });
    await new Promise((resolve) => app.listen(0, '127.0.0.1', resolve));
    const baseUrl = `http://127.0.0.1:${app.address().port}`;
    try {
      for (let i = 0; i < 5; i++) {
        const res = await fetch(`${baseUrl}/api/setup/unlock`, {
          method: 'POST',
          headers: {
            'Content-Type': 'application/json',
            'X-Forwarded-For': '203.0.113.10',
          },
          body: JSON.stringify({ passphrase: `wrong_${i}` }),
        });
        assert.equal(res.status, 401);
      }
      // Attacker source is locked out with 429
      const attackerLocked = await fetch(`${baseUrl}/api/setup/unlock`, {
        method: 'POST',
        headers: {
          'Content-Type': 'application/json',
          'X-Forwarded-For': '203.0.113.10',
        },
        body: JSON.stringify({ passphrase: 'StrongAdminPassphrase!2026' }),
      });
      assert.equal(attackerLocked.status, 429);

      // Admin from a different source IP is NOT globally locked out
      const adminOk = await fetch(`${baseUrl}/api/setup/unlock`, {
        method: 'POST',
        headers: {
          'Content-Type': 'application/json',
          'X-Forwarded-For': '198.51.100.5',
        },
        body: JSON.stringify({ passphrase: 'StrongAdminPassphrase!2026' }),
      });
      assert.equal(adminOk.status, 200);
    } finally {
      await new Promise((resolve) => app.close(resolve));
    }
  } finally {
    fs.rmSync(vaultDir, { recursive: true, force: true });
  }

  // --- M3/M4/Secret redaction in NODE_ENV=production ---
  const { privateKey, publicKey } = crypto.generateKeyPairSync('rsa', { modulusLength: 2048 });
  const publicPem = publicKey.export({ type: 'spki', format: 'pem' });
  const nowSec = Math.floor(nowMs / 1000);
  const h = Buffer.from(JSON.stringify({ alg: 'RS256', kid: 'kid-r' })).toString('base64url');
  const p = Buffer.from(
    JSON.stringify({
      iss: 'https://securetoken.google.com/neon-prod-reg',
      aud: 'neon-prod-reg',
      sub: 'uid_reg_user',
      iat: nowSec - 10,
      auth_time: nowSec - 10,
      exp: nowSec + 3600,
    })
  ).toString('base64url');
  const sig = crypto.createSign('RSA-SHA256').update(`${h}.${p}`).end().sign(privateKey).toString('base64url');
  const fbToken = `${h}.${p}.${sig}`;
  const verifier = createFirebaseAuthVerifier({
    projectId: 'neon-prod-reg',
    certsProvider: async () => ({ 'kid-r': publicPem }),
    now: () => nowMs,
  });

  const legacyStore = createOrderStore({ now: () => nowMs });
  legacyStore.saveOrder({
    orderId: 'ord_legacy_unowned',
    ownerSubject: '',
    status: 'TICKETED',
    amountCents: 12000,
    currency: 'USD',
    offer: { offerId: 'off_leg_1', carrierCode: 'UA' },
  });

  const prodCfg = makeBaseConfig({
    NODE_ENV: 'production',
    FIREBASE_PROJECT_ID: 'neon-prod-reg',
    AUTH_TOKEN_SECRET: 'prod_regression_hmac_secret_at_least_32_chars',
    GEMINI_API_KEY: 'AIzaSyFakeKeyForRedactionCheck99999',
  });

  const fakeNt1Leak = 'nt1.eyJhbGciOiJIUzI1NiJ9.supersecretsig';
  const fakeYa29Leak = 'ya29.a0AfH6SMFakeOAuthAccessToken123';
  const fakeDuffelLeak = 'duffel_live_' + '7777777777abcdef';
  const fakeGeminiLeak = 'AIza' + 'SyFakeKeyForRedactionCheck99999';

  const leakyFetch = async () =>
    new Response(
      JSON.stringify({
        error: {
          message: `Upstream boom ${fakeNt1Leak} ${fakeYa29Leak} ${fakeDuffelLeak} ${fakeGeminiLeak}`,
        },
      }),
      { status: 500, headers: { 'Content-Type': 'application/json' } }
    );

  await withServer(
    {
      config: prodCfg,
      store: legacyStore,
      firebaseAuthVerifier: verifier,
      fetchImpl: leakyFetch,
      now: () => nowMs,
    },
    async (baseUrl) => {
      // M4: Excessive caller-requested ttlSeconds is clamped to 86400 in production
      const sessionRes = await fetch(`${baseUrl}/v1/auth/session`, {
        method: 'POST',
        headers: {
          Authorization: `Bearer ${fbToken}`,
          'Content-Type': 'application/json',
        },
        body: JSON.stringify({ ttlSeconds: 999_999_999 }),
      });
      assert.equal(sessionRes.status, 200);
      const sessionBody = await sessionRes.json();
      assert.equal(sessionBody.expiresInSeconds, 86_400);

      // M3: Legacy/unowned order is denied (403) to normal user in production
      const legacyRes = await fetch(`${baseUrl}/v1/flights/orders/ord_legacy_unowned`, {
        headers: { Authorization: `Bearer ${fbToken}` },
      });
      assert.equal(legacyRes.status, 403);

      // Secret redaction: upstream 500 echoing secrets never leaks raw tokens in API response
      const errRes = await fetch(`${baseUrl}/v1/ai/intent`, {
        method: 'POST',
        headers: {
          Authorization: `Bearer ${fbToken}`,
          'Content-Type': 'application/json',
        },
        body: JSON.stringify({ goal: 'Test redaction', todayIso: '2026-12-25' }),
      });
      assert.ok(errRes.status >= 500);
      const rawErrText = await errRes.text();
      assert.equal(rawErrText.includes(fakeNt1Leak), false);
      assert.equal(rawErrText.includes(fakeYa29Leak), false);
      assert.equal(rawErrText.includes(fakeDuffelLeak), false);
      assert.equal(rawErrText.includes(fakeGeminiLeak), false);
    }
  );
});

test('real client end-to-end mock journey: Firebase ID token -> session exchange -> subscription checkout ignores spoofed plan -> PayPal webhook activates PRO -> revoke invalidates session', async () => {
  const { createFirebaseAuthVerifier } = await import('../src/firebaseAuth.mjs');
  const { privateKey, publicKey } = crypto.generateKeyPairSync('rsa', { modulusLength: 2048 });
  const publicPem = publicKey.export({ type: 'spki', format: 'pem' });
  const nowMs = TEST_NOW_MS;
  const nowSec = Math.floor(nowMs / 1000);
  const h = Buffer.from(JSON.stringify({ alg: 'RS256', kid: 'kid-e2e' })).toString('base64url');
  const p = Buffer.from(
    JSON.stringify({
      iss: 'https://securetoken.google.com/neon-e2e-proj',
      aud: 'neon-e2e-proj',
      sub: 'uid_e2e_real_user',
      email: 'realuser@example.com',
      iat: nowSec - 5,
      auth_time: nowSec - 5,
      exp: nowSec + 3600,
    })
  ).toString('base64url');
  const sig = crypto.createSign('RSA-SHA256').update(`${h}.${p}`).end().sign(privateKey).toString('base64url');
  const firebaseIdToken = `${h}.${p}.${sig}`;
  const verifier = createFirebaseAuthVerifier({
    projectId: 'neon-e2e-proj',
    certsProvider: async () => ({ 'kid-e2e': publicPem }),
    now: () => nowMs,
  });

  const config = makeBaseConfig({
    NODE_ENV: 'production',
    FIREBASE_PROJECT_ID: 'neon-e2e-proj',
    AUTH_TOKEN_SECRET: 'e2e_hmac_signing_secret_minimum_32_characters',
    PAYPAL_CLIENT_ID: 'pp_e2e_client_1234',
    PAYPAL_CLIENT_SECRET: 'pp_e2e_secret_1234',
    PAYPAL_WEBHOOK_ID: 'WH-E2E-MOCK-5678',
    PAYPAL_PLAN_PRO: 'P-SERVER-PRO-OFFICIAL',
    PAYPAL_PLAN_ULTRA: 'P-SERVER-ULTRA-OFFICIAL',
    PUBLIC_BASE_URL: 'https://api.neonai.example',
  });

  let capturedPayPalCheckoutBody = '';
  const mockFetch = async (url, init = {}) => {
    const s = String(url);
    if (s.includes('/v1/oauth2/token')) {
      return new Response(JSON.stringify({ access_token: 'pp_e2e_tok', expires_in: 3600 }), { status: 200 });
    }
    if (s.includes('/v1/billing/subscriptions') && init.method === 'POST') {
      capturedPayPalCheckoutBody = String(init.body || '');
      return new Response(
        JSON.stringify({
          id: 'I-PPSUB-E2E-1',
          links: [{ rel: 'approve', href: 'https://www.sandbox.paypal.com/webapps/billing/subscriptions?ba_token=I-PPSUB-E2E-1' }],
        }),
        { status: 201, headers: { 'Content-Type': 'application/json' } }
      );
    }
    if (s.includes('/v1/billing/subscriptions/I-PPSUB-E2E-1')) {
      return new Response(
        JSON.stringify({
          id: 'I-PPSUB-E2E-1',
          plan_id: 'P-SERVER-PRO-OFFICIAL',
          status: 'ACTIVE',
          custom_id: 'fb_uid_e2e_real_user',
          billing_info: { next_billing_time: new Date((nowSec + 30 * 86_400) * 1000).toISOString() },
        }),
        { status: 200, headers: { 'Content-Type': 'application/json' } }
      );
    }
    if (s.includes('/v1/notifications/verify-webhook-signature')) {
      return new Response(JSON.stringify({ verification_status: 'SUCCESS' }), {
        status: 200,
        headers: { 'Content-Type': 'application/json' },
      });
    }
    return new Response('{}', { status: 404 });
  };

  const quotaStore = createQuotaStore({ dailyLimit: 20, now: () => nowMs });
  await withServer(
    { config, quotaStore, firebaseAuthVerifier: verifier, fetchImpl: mockFetch, now: () => nowMs },
    async (baseUrl) => {
      // 1. Exchange Firebase ID token for short-lived revocable nt1.* backend token
      const sessionRes = await fetch(`${baseUrl}/v1/auth/session`, {
        method: 'POST',
        headers: { Authorization: `Bearer ${firebaseIdToken}`, 'Content-Type': 'application/json' },
        body: '{}',
      });
      assert.equal(sessionRes.status, 200);
      const session = await sessionRes.json();
      assert.equal(session.accountId, 'fb_uid_e2e_real_user');
      assert.ok(session.token.startsWith('nt1.'));

      // 2. Inspect identity & initial FREE quota
      const meRes = await fetch(`${baseUrl}/v1/auth/me`, {
        headers: { Authorization: `Bearer ${session.token}` },
      });
      assert.equal(meRes.status, 200);
      const me = await meRes.json();
      assert.equal(me.accountId, 'fb_uid_e2e_real_user');
      assert.equal(me.quota.tier, 'FREE');
      assert.equal(me.quota.remaining, 20);

      // 3. Start subscription checkout with spoofed client planId/amountCents -> server MUST use PAYPAL_PLAN_PRO
      const checkoutRes = await fetch(`${baseUrl}/v1/billing/subscription/checkout`, {
        method: 'POST',
        headers: {
          Authorization: `Bearer ${session.token}`,
          'Content-Type': 'application/json',
          'Idempotency-Key': 'e2e_sub_pro_001',
        },
        body: JSON.stringify({ tier: 'PRO', provider: 'paypal', planId: 'P-EVIL-FREE', amountCents: 1 }),
      });
      assert.equal(checkoutRes.status, 201);
      const checkoutJson = await checkoutRes.json();
      assert.equal(
        checkoutJson.checkoutUrl,
        'https://www.sandbox.paypal.com/webapps/billing/subscriptions?ba_token=I-PPSUB-E2E-1'
      );
      assert.ok(capturedPayPalCheckoutBody.includes('P-SERVER-PRO-OFFICIAL'));
      assert.equal(capturedPayPalCheckoutBody.includes('P-EVIL-FREE'), false);

      // 4. Signed PayPal webhook activates PRO for verified owner
      const whRes = await fetch(`${baseUrl}/v1/webhooks/paypal`, {
        method: 'POST',
        headers: {
          'Content-Type': 'application/json',
          'paypal-auth-algo': 'SHA256withRSA',
          'paypal-cert-url': 'https://api.sandbox.paypal.com/v1/notifications/certs/CERT-E2E2',
          'paypal-transmission-id': 'tx-e2e2-1',
          'paypal-transmission-sig': 'sig-e2e2-1',
          'paypal-transmission-time': new Date(nowMs).toISOString(),
        },
        body: JSON.stringify({
          id: 'WH-E2E-SUB-CREATED',
          event_type: 'BILLING.SUBSCRIPTION.ACTIVATED',
          resource: { id: 'I-PPSUB-E2E-1' },
        }),
      });
      assert.equal(whRes.status, 200);

      // 5. Client polls quota -> now server-verified PRO
      const quotaAfter = await (
        await fetch(`${baseUrl}/v1/quota`, {
          headers: { Authorization: `Bearer ${session.token}` },
        })
      ).json();
      assert.equal(quotaAfter.tier, 'PRO');

      // 6. Sign-out revokes nt1.* immediately
      const revokeRes = await fetch(`${baseUrl}/v1/auth/revoke`, {
        method: 'POST',
        headers: { Authorization: `Bearer ${session.token}` },
      });
      assert.equal(revokeRes.status, 200);
      const afterRevoke = await fetch(`${baseUrl}/v1/quota`, {
        headers: { Authorization: `Bearer ${session.token}` },
      });
      assert.equal(afterRevoke.status, 401);
    }
  );
});

test('remediation pass: startup config abort, persistent JTI revocation across restarts, nt1 re-exchange blocked, /v1/ai/chat authoritative proxy quota, and PayPal webhook plan verification', async () => {
  const { execFileSync } = await import('node:child_process');
  const { createFirebaseAuthVerifier } = await import('../src/firebaseAuth.mjs');
  const { createRevocationStore } = await import('../src/revocationStore.mjs');
  const { assertProductionConfig } = await import('../src/config.mjs');

  // 1. assertProductionConfig vault-state awareness + real standalone startup abort
  assert.equal(
    assertProductionConfig(loadConfig({ NODE_ENV: 'production' }), {
      vaultEnabled: true,
      vaultState: 'uninitialized',
    }).ok,
    false
  );
  assert.equal(
    assertProductionConfig(
      loadConfig({ NODE_ENV: 'production', VAULT_BOOTSTRAP_TOKEN: 'boot_token_at_least_16_chars' }),
      { vaultEnabled: true, vaultState: 'uninitialized' }
    ).ok,
    true
  );
  assert.equal(
    assertProductionConfig(loadConfig({ NODE_ENV: 'production' }), {
      vaultEnabled: true,
      vaultState: 'locked',
    }).ok,
    true
  );
  assert.equal(
    assertProductionConfig(
      loadConfig({ NODE_ENV: 'production', AUTH_TOKEN_SECRET: 'too_short' }),
      { vaultEnabled: true, vaultState: 'locked' }
    ).ok,
    false
  );

  const badBootDir = fs.mkdtempSync(path.join(os.tmpdir(), 'neon-bad-boot-'));
  try {
    let exitedNonZero = false;
    let stderrText = '';
    try {
      const serverEntry = fileURLToPath(new URL('../src/server.mjs', import.meta.url));
      execFileSync(process.execPath, ['--disable-warning=ExperimentalWarning', serverEntry], {
        env: {
          PATH: process.env.PATH || '',
          NODE_ENV: 'production',
          ORDER_STORE_DIR: badBootDir,
          PORT: '0',
        },
        stdio: ['ignore', 'pipe', 'pipe'],
        timeout: 5000,
      });
    } catch (err) {
      exitedNonZero = err.status !== 0;
      stderrText = String(err.stderr || '');
    }
    assert.equal(exitedNonZero, true);
    assert.match(stderrText, /INVALID_PRODUCTION_CONFIG|Invalid production configuration/);
  } finally {
    fs.rmSync(badBootDir, { recursive: true, force: true });
  }

  // 2. Persistent revocation survives restart + expired pruning + nt1 re-exchange blocked in prod
  const { privateKey, publicKey } = crypto.generateKeyPairSync('rsa', { modulusLength: 2048 });
  const publicPem = publicKey.export({ type: 'spki', format: 'pem' });
  let clockMs = TEST_NOW_MS;
  const nowSec = Math.floor(clockMs / 1000);
  const h = Buffer.from(JSON.stringify({ alg: 'RS256', kid: 'kid-p' })).toString('base64url');
  const p = Buffer.from(
    JSON.stringify({
      iss: 'https://securetoken.google.com/neon-persist-proj',
      aud: 'neon-persist-proj',
      sub: 'uid_persist_user',
      iat: nowSec - 10,
      auth_time: nowSec - 10,
      exp: nowSec + 3600,
    })
  ).toString('base64url');
  const sig = crypto.createSign('RSA-SHA256').update(`${h}.${p}`).end().sign(privateKey).toString('base64url');
  const fbToken = `${h}.${p}.${sig}`;
  const verifier = createFirebaseAuthVerifier({
    projectId: 'neon-persist-proj',
    certsProvider: async () => ({ 'kid-p': publicPem }),
    now: () => clockMs,
  });

  const persistDir = fs.mkdtempSync(path.join(os.tmpdir(), 'neon-persist-sec-'));
  try {
    const config = makeBaseConfig({
      NODE_ENV: 'production',
      FIREBASE_PROJECT_ID: 'neon-persist-proj',
      AUTH_TOKEN_SECRET: 'persist_hmac_signing_secret_32_chars_min',
      PAYPAL_CLIENT_ID: 'pp_persist_1234',
      PAYPAL_CLIENT_SECRET: 'pp_persist_secret_5678',
      PAYPAL_WEBHOOK_ID: 'WH-PERSIST-5678',
      PAYPAL_PLAN_PRO: 'P-OFFICIAL-PRO',
      PAYPAL_PLAN_ULTRA: 'P-OFFICIAL-ULTRA',
      GEMINI_API_KEY: 'AIzaSyFakePersistKey1234567890',
      GEMINI_MODEL: 'gemini-2.5-flash',
      ADMIN_API_TOKEN: 'admin_test_token_persist_123456',
    });

    let geminiMode = 'ok';
    const subResponse = {
      id: 'I-SUB-PRICE-CHK',
      plan_id: 'P-OFFICIAL-PRO',
      status: 'ACTIVE',
      custom_id: 'fb_uid_persist_user',
      billing_info: { next_billing_time: new Date((nowSec + 30 * 86_400) * 1000).toISOString() },
    };
    const mockFetch = async (url) => {
      const s = String(url);
      if (s.includes('/v1/oauth2/token')) {
        return new Response(JSON.stringify({ access_token: 'pp_pers_tok', expires_in: 3600 }), { status: 200 });
      }
      if (s.includes('/v1/notifications/verify-webhook-signature')) {
        return new Response(JSON.stringify({ verification_status: 'SUCCESS' }), { status: 200 });
      }
      if (s.includes('/v1/billing/subscriptions/I-SUB-PRICE-CHK')) {
        return new Response(JSON.stringify(subResponse), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        });
      }
      if (s.includes(':generateContent')) {
        if (geminiMode === 'fail') {
          return new Response(
            JSON.stringify({ error: { message: 'Boom duffel_live_secretvalue99999' } }),
            { status: 500, headers: { 'Content-Type': 'application/json' } }
          );
        }
        return new Response(
          JSON.stringify({
            candidates: [
              {
                content: {
                  parts: [
                    { text: 'internal hidden thought', thought: true },
                    { text: 'Genuine proxy reply.' },
                  ],
                },
              },
            ],
          }),
          { status: 200, headers: { 'Content-Type': 'application/json' } }
        );
      }
      return new Response('{}', { status: 404 });
    };

    const revStore1 = createRevocationStore({ persistDir, now: () => clockMs });
    const quotaStore1 = createQuotaStore({ persistDir, dailyLimit: 2, now: () => clockMs });
    let issuedToken = '';

    await withServer(
      {
        config,
        quotaStore: quotaStore1,
        revocationStore: revStore1,
        firebaseAuthVerifier: verifier,
        fetchImpl: mockFetch,
        now: () => clockMs,
      },
      async (baseUrl) => {
        // Exchange Firebase token -> nt1.*
        const sRes = await fetch(`${baseUrl}/v1/auth/session`, {
          method: 'POST',
          headers: { Authorization: `Bearer ${fbToken}`, 'Content-Type': 'application/json' },
          body: '{}',
        });
        assert.equal(sRes.status, 200);
        const sBody = await sRes.json();
        issuedToken = sBody.token;

        // Re-exchange using nt1.* MUST be rejected in production (403)
        const reEx = await fetch(`${baseUrl}/v1/auth/session`, {
          method: 'POST',
          headers: { Authorization: `Bearer ${issuedToken}`, 'Content-Type': 'application/json' },
          body: '{}',
        });
        assert.equal(reEx.status, 403);

        // /v1/ai/chat rejects unauthenticated
        assert.equal(
          (await fetch(`${baseUrl}/v1/ai/chat`, {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({ prompt: 'Hi' }),
          })).status,
          401
        );

        // /v1/ai/chat filters thought part, commits quota (1/2)
        const chat1 = await fetch(`${baseUrl}/v1/ai/chat`, {
          method: 'POST',
          headers: {
            Authorization: `Bearer ${issuedToken}`,
            'Content-Type': 'application/json',
            'X-Neon-Request-Id': 'chat_req_1',
          },
          body: JSON.stringify({ prompt: 'Say hello', module: 'chat' }),
        });
        assert.equal(chat1.status, 200);
        const chat1Json = await chat1.json();
        assert.equal(chat1Json.text, 'Genuine proxy reply.');
        assert.equal(chat1Json.quota.used, 1);

        // Upstream error refunds reservation and redacts secrets (still 1/2)
        geminiMode = 'fail';
        const chatFail = await fetch(`${baseUrl}/v1/ai/chat`, {
          method: 'POST',
          headers: {
            Authorization: `Bearer ${issuedToken}`,
            'Content-Type': 'application/json',
            'X-Neon-Request-Id': 'chat_req_fail',
          },
          body: JSON.stringify({ prompt: 'Trigger fail', module: 'chat' }),
        });
        assert.equal(chatFail.status, 502);
        const failText = await chatFail.text();
        assert.equal(failText.includes('duffel_live_secretvalue99999'), false);

        geminiMode = 'ok';
        const chat2 = await fetch(`${baseUrl}/v1/ai/chat`, {
          method: 'POST',
          headers: {
            Authorization: `Bearer ${issuedToken}`,
            'Content-Type': 'application/json',
            'X-Neon-Request-Id': 'chat_req_2',
          },
          body: JSON.stringify({ prompt: 'Second task', module: 'coding' }),
        });
        assert.equal(chat2.status, 200);
        assert.equal((await chat2.json()).quota.used, 2);

        // Third task blocked by server-enforced limit (429)
        const chat3 = await fetch(`${baseUrl}/v1/ai/chat`, {
          method: 'POST',
          headers: {
            Authorization: `Bearer ${issuedToken}`,
            'Content-Type': 'application/json',
            'X-Neon-Request-Id': 'chat_req_3',
          },
          body: JSON.stringify({ prompt: 'Over limit', module: 'research' }),
        });
        assert.equal(chat3.status, 429);

        // PayPal webhook verifies authoritative plan_id from PayPal API (ignores spoofed client fields)
        const ppHeaders = {
          'Content-Type': 'application/json',
          'paypal-auth-algo': 'SHA256withRSA',
          'paypal-cert-url': 'https://api.sandbox.paypal.com/v1/notifications/certs/CERT-PERS',
          'paypal-transmission-id': 'tx-pers-1',
          'paypal-transmission-sig': 'sig-pers-1',
          'paypal-transmission-time': new Date(clockMs).toISOString(),
        };
        const subRes = await fetch(`${baseUrl}/v1/webhooks/paypal`, {
          method: 'POST',
          headers: ppHeaders,
          body: JSON.stringify({
            id: 'WH-PERS-PLAN-CHECK',
            event_type: 'BILLING.SUBSCRIPTION.ACTIVATED',
            resource: { id: 'I-SUB-PRICE-CHK', plan_id: 'P-OFFICIAL-ULTRA' },
          }),
        });
        assert.equal(subRes.status, 200);
        assert.equal((await subRes.json()).tier, 'PRO');

        // PAYMENT.SALE.DENIED downgrades via indexed subscriptionId lookup
        const saleDeniedRes = await fetch(`${baseUrl}/v1/webhooks/paypal`, {
          method: 'POST',
          headers: ppHeaders,
          body: JSON.stringify({
            id: 'WH-PERS-SALE-DENIED',
            event_type: 'PAYMENT.SALE.DENIED',
            resource: { billing_agreement_id: 'I-SUB-PRICE-CHK' },
          }),
        });
        assert.equal((await saleDeniedRes.json()).downgraded, true);
        assert.equal(quotaStore1.getStatus('fb_uid_persist_user').tier, 'FREE');

        // Revoke nt1.* token
        assert.equal(
          (await fetch(`${baseUrl}/v1/auth/revoke`, {
            method: 'POST',
            headers: { Authorization: `Bearer ${issuedToken}` },
          })).status,
          200
        );
      }
    );

    // Simulate server restart: brand new revocationStore loaded from same persistDir
    const revStore2 = createRevocationStore({ persistDir, now: () => clockMs });
    const quotaStore2 = createQuotaStore({ persistDir, dailyLimit: 2, now: () => clockMs });
    await withServer(
      {
        config,
        quotaStore: quotaStore2,
        revocationStore: revStore2,
        firebaseAuthVerifier: verifier,
        fetchImpl: mockFetch,
        now: () => clockMs,
      },
      async (baseUrl) => {
        const afterRestart = await fetch(`${baseUrl}/v1/quota`, {
          headers: { Authorization: `Bearer ${issuedToken}` },
        });
        assert.equal(afterRestart.status, 401);
      }
    );

    // Advance past token expiry -> revoked entry prunes cleanly
    clockMs += 3601_000;
    assert.equal(revStore2.size(), 0);
  } finally {
    fs.rmSync(persistDir, { recursive: true, force: true });
  }
});

test('33. ACID SQLite replaces Postgres: migration, online backup, 20-question Free Plan counting, multimodal proxy, and PayPal mock subscription flow', async () => {
  const persistDir = fs.mkdtempSync(path.join(os.tmpdir(), 'neon-sqlite-e2e-'));
  const backupPath = path.join(persistDir, 'neon-ai-backup.db');
  const restoredDir = path.join(persistDir, 'restored');
  let clockMs = Date.parse('2026-12-28T10:00:00.000Z');
  const nowSec = Math.floor(clockMs / 1000);
  const { createFirebaseAuthVerifier } = await import('../src/firebaseAuth.mjs');
  const { publicKey, privateKey } = crypto.generateKeyPairSync('rsa', { modulusLength: 2048 });
  const publicPem = publicKey.export({ type: 'spki', format: 'pem' }).toString();
  const jwtHeader = Buffer.from(JSON.stringify({ alg: 'RS256', kid: 'kid-sqlite-e2e' })).toString('base64url');
  const jwtPayload = Buffer.from(
    JSON.stringify({
      iss: 'https://securetoken.google.com/neon-test-proj',
      aud: 'neon-test-proj',
      sub: 'sqlite_uid_alice',
      email: 'alice@neon.example',
      email_verified: true,
      iat: nowSec - 10,
      auth_time: nowSec - 10,
      exp: nowSec + 3600,
    })
  ).toString('base64url');
  const jwtSig = crypto
    .createSign('RSA-SHA256')
    .update(`${jwtHeader}.${jwtPayload}`)
    .end()
    .sign(privateKey)
    .toString('base64url');
  const fbToken = `${jwtHeader}.${jwtPayload}.${jwtSig}`;
  const verifier = createFirebaseAuthVerifier({
    projectId: 'neon-test-proj',
    certsProvider: async () => ({ 'kid-sqlite-e2e': publicPem }),
    now: () => clockMs,
  });
  const ownerSubject = 'fb_sqlite_uid_alice';
  const config = makeBaseConfig({
    NODE_ENV: 'production',
    ORDER_STORE_DIR: persistDir,
    FIREBASE_PROJECT_ID: 'neon-test-proj',
    AUTH_TOKEN_SECRET: 'sqlite_e2e_hmac_secret_at_least_32_chars_long',
    ADMIN_API_TOKEN: 'admin_sqlite_e2e_token_32chars_ok',
    PAYPAL_CLIENT_ID: 'pp_sqlite_mock_id',
    PAYPAL_CLIENT_SECRET: 'pp_sqlite_mock_secret',
    PAYPAL_WEBHOOK_ID: 'WH-SQLITE-MOCK',
    PAYPAL_PLAN_PRO: 'P-SQLITE-PRO-20',
    PAYPAL_PLAN_ULTRA: 'P-SQLITE-ULTRA-40',
    GEMINI_API_KEY: 'gem_sqlite_mock_key',
    FREE_DAILY_LIMIT: '20',
    RATE_LIMIT_PER_MINUTE: '200',
    REQUIRE_CLIENT_AUTH: 'true',
  });

  try {
    // 1) Seed legacy JSON files and confirm one-time idempotent migration into SQLite
    fs.writeFileSync(
      path.join(persistDir, 'neon-flight-store.json'),
      JSON.stringify({
        orders: [
          {
            orderId: 'ord_legacy_mig_1',
            idempotencyKey: 'idem_legacy_1',
            ownerSubject: 'sqlite_uid_alice',
            status: 'TICKETED',
            updatedAtIso: new Date(clockMs).toISOString(),
          },
        ],
        processedEvents: ['evt_legacy_seen_1'],
      })
    );
    fs.writeFileSync(
      path.join(persistDir, 'neon-quota-store.json'),
      JSON.stringify({
        accounts: {
          [normalizeQuotaSubject('legacy_uid_bob')]: {
            tier: 'PRO',
            dayKey: '2026-12-28',
            used: 4,
            subscriptionId: 'sub_legacy_bob',
            subscriptionStatus: 'active',
          },
        },
      })
    );
    fs.writeFileSync(
      path.join(persistDir, 'neon-revoked-jtis.json'),
      JSON.stringify({ revoked: { jti_legacy_1: nowSec + 3600 } })
    );

    const db1 = openSqliteDb({ persistDir });
    const mig = migrateLegacyJsonIntoSqlite(db1, persistDir, { now: () => clockMs });
    assert.equal(mig.migratedOrders, 1);
    assert.equal(mig.migratedAccounts, 1);
    assert.equal(mig.migratedRevoked, 1);
    // Re-running migration is idempotent (tables already non-empty)
    const mig2 = migrateLegacyJsonIntoSqlite(db1, persistDir, { now: () => clockMs });
    assert.equal(mig2.migratedOrders, 0);
    assert.equal(mig2.migratedAccounts, 0);
    assert.equal(mig2.migratedRevoked, 0);

    const orderStore1 = createSqliteOrderStore(db1, { now: () => clockMs });
    const quotaStore1 = createSqliteQuotaStore(db1, { dailyLimit: 20, now: () => clockMs });
    const revStore1 = createSqliteRevocationStore(db1, { now: () => clockMs });
    assert.equal(orderStore1.storageEngine, 'sqlite');
    assert.equal(orderStore1.getOrder('ord_legacy_mig_1')?.status, 'TICKETED');
    assert.equal(orderStore1.hasProcessedEvent('evt_legacy_seen_1'), true);
    assert.equal(quotaStore1.getStatus('legacy_uid_bob').tier, 'PRO');
    assert.equal(revStore1.has('jti_legacy_1'), true);

    // 2) Mock PayPal + Gemini HTTP transport
    let failNextGemini = false;
    let lastGeminiPayload = null;
    let capturedPayPalCheckoutBody = '';
    const ppHeaders = {
      'Content-Type': 'application/json',
      'paypal-auth-algo': 'SHA256withRSA',
      'paypal-cert-url': 'https://api.sandbox.paypal.com/v1/notifications/certs/CERT-SQL',
      'paypal-transmission-id': 'tx-sql-1',
      'paypal-transmission-sig': 'sig-sql-1',
      'paypal-transmission-time': new Date(clockMs).toISOString(),
    };
    const mockFetch = async (url, init = {}) => {
      const s = String(url);
      if (s.includes('generativelanguage.googleapis.com')) {
        lastGeminiPayload = JSON.parse(String(init.body || '{}'));
        if (failNextGemini) {
          failNextGemini = false;
          return new Response(JSON.stringify({ error: { message: 'Temporary upstream overload' } }), {
            status: 503,
          });
        }
        return new Response(
          JSON.stringify({
            candidates: [{ content: { parts: [{ text: 'Mock Gemini verified answer.' }] } }],
          }),
          { status: 200 }
        );
      }
      if (s.includes('/v1/oauth2/token')) {
        return new Response(JSON.stringify({ access_token: 'pp_sql_tok', expires_in: 3600 }), { status: 200 });
      }
      if (s.includes('/v1/notifications/verify-webhook-signature')) {
        return new Response(JSON.stringify({ verification_status: 'SUCCESS' }), { status: 200 });
      }
      if (s.includes('/v1/billing/subscriptions') && init.method === 'POST') {
        capturedPayPalCheckoutBody = String(init.body || '');
        return new Response(
          JSON.stringify({
            id: 'I-SQLITE-SUB-PRO-1',
            links: [{ rel: 'approve', href: 'https://www.sandbox.paypal.com/webapps/billing/subscriptions?ba_token=I-SQLITE-SUB-PRO-1' }],
          }),
          { status: 201 }
        );
      }
      if (s.includes('/v1/billing/subscriptions/I-SQLITE-SUB-PRO-1')) {
        return new Response(
          JSON.stringify({
            id: 'I-SQLITE-SUB-PRO-1',
            plan_id: 'P-SQLITE-PRO-20',
            status: 'ACTIVE',
            custom_id: ownerSubject,
            billing_info: { next_billing_time: new Date((nowSec + 30 * 86_400) * 1000).toISOString() },
          }),
          { status: 200 }
        );
      }
      return new Response('{}', { status: 404 });
    };

    let sessionToken = '';
    const tinyPngBase64 =
      'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+aW18AAAAASUVORK5CYII=';

    await withServer(
      {
        config,
        store: orderStore1,
        quotaStore: quotaStore1,
        revocationStore: revStore1,
        firebaseAuthVerifier: verifier,
        fetchImpl: mockFetch,
        now: () => clockMs,
      },
      async (baseUrl) => {
        // /health reports sqlite engine
        const health = await (await fetch(`${baseUrl}/health`)).json();
        assert.equal(health.flights.storageEngine, 'sqlite');

        // Exchange Firebase token -> nt1.* session token
        const sess = await (
          await fetch(`${baseUrl}/v1/auth/session`, {
            method: 'POST',
            headers: { Authorization: `Bearer ${fbToken}`, 'Content-Type': 'application/json' },
            body: '{}',
          })
        ).json();
        sessionToken = sess.token;
        assert.ok(sessionToken.startsWith('nt1.'));

        // Reject invalid attachment mime type (no quota charged)
        const badAttRes = await fetch(`${baseUrl}/v1/ai/chat`, {
          method: 'POST',
          headers: {
            Authorization: `Bearer ${sessionToken}`,
            'Content-Type': 'application/json',
            'X-Neon-Request-Id': 'q_bad_mime',
          },
          body: JSON.stringify({
            prompt: 'Inspect file',
            attachment: { mimeType: 'text/html', dataBase64: Buffer.from('<script>').toString('base64') },
          }),
        });
        assert.equal(badAttRes.status, 400);

        // Ask 20 real questions across modules -> counts 1..20, remaining 19..0
        const modules = ['chat', 'coding', 'shopper', 'research', 'football_coach', 'muse', 'agent'];
        for (let i = 1; i <= 20; i++) {
          const bodyObj = {
            prompt: `Free plan question #${i}`,
            module: modules[(i - 1) % modules.length],
            ...(i === 2 ? { attachment: { mimeType: 'image/png', dataBase64: tinyPngBase64 }, responseMimeType: 'application/json' } : {}),
          };
          const res = await fetch(`${baseUrl}/v1/ai/chat`, {
            method: 'POST',
            headers: {
              Authorization: `Bearer ${sessionToken}`,
              'Content-Type': 'application/json',
              'X-Neon-Request-Id': `free_q_${i}`,
            },
            body: JSON.stringify(bodyObj),
          });
          assert.equal(res.status, 200, `Question ${i} should succeed`);
          const json = await res.json();
          assert.equal(json.quota.tier, 'FREE');
          assert.equal(json.quota.dailyLimit, 20);
          assert.equal(json.quota.used, i);
          assert.equal(json.quota.remaining, 20 - i);
          if (i === 2) {
            const userParts = lastGeminiPayload.contents.at(-1).parts;
            assert.equal(userParts[0].inlineData.mimeType, 'image/png');
            assert.equal(lastGeminiPayload.generationConfig.responseMimeType, 'application/json');
          }
          // Mid-way failed Gemini request refunds atomically so count stays at 10
          if (i === 10) {
            failNextGemini = true;
            const failRes = await fetch(`${baseUrl}/v1/ai/chat`, {
              method: 'POST',
              headers: {
                Authorization: `Bearer ${sessionToken}`,
                'Content-Type': 'application/json',
                'X-Neon-Request-Id': 'free_q_refund_10',
              },
              body: JSON.stringify({ prompt: 'Will fail upstream', module: 'chat' }),
            });
            assert.equal(failRes.status, 502);
            const afterFail = await (
              await fetch(`${baseUrl}/v1/quota`, { headers: { Authorization: `Bearer ${sessionToken}` } })
            ).json();
            assert.equal(afterFail.used, 10);
            assert.equal(afterFail.remaining, 10);
          }
        }

        // Already-committed request cannot be refunded (409)
        const refundCommitted = await fetch(`${baseUrl}/v1/quota/release`, {
          method: 'POST',
          headers: {
            Authorization: `Bearer ${config.adminApiToken}`,
            'Content-Type': 'application/json',
          },
          body: JSON.stringify({ accountId: ownerSubject, requestId: 'free_q_1' }),
        });
        assert.equal(refundCommitted.status, 409);

        // 21st question on FREE plan is blocked with 429
        const q21Blocked = await fetch(`${baseUrl}/v1/ai/chat`, {
          method: 'POST',
          headers: {
            Authorization: `Bearer ${sessionToken}`,
            'Content-Type': 'application/json',
            'X-Neon-Request-Id': 'free_q_21_blocked',
          },
          body: JSON.stringify({ prompt: 'Question 21 should be blocked', module: 'chat' }),
        });
        assert.equal(q21Blocked.status, 429);
        const q21Json = await q21Blocked.json();
        assert.equal(q21Json.code, 'QUOTA_EXCEEDED');
        assert.equal(q21Json.used, 20);
        assert.equal(q21Json.remaining, 0);

        // Start PayPal mock subscription checkout with spoofed planId/amountCents -> server ignores spoof
        const subCheckoutRes = await fetch(`${baseUrl}/v1/billing/subscription/checkout`, {
          method: 'POST',
          headers: {
            Authorization: `Bearer ${sessionToken}`,
            'Content-Type': 'application/json',
          },
          body: JSON.stringify({
            tier: 'PRO',
            provider: 'paypal',
            planId: 'P-SPOOFED-FREE-0',
            amountCents: 1,
          }),
        });
        assert.equal(subCheckoutRes.status, 201);
        assert.ok(capturedPayPalCheckoutBody.includes('P-SQLITE-PRO-20'));
        assert.equal(capturedPayPalCheckoutBody.includes('P-SPOOFED-FREE-0'), false);

        // Signed PayPal BILLING.SUBSCRIPTION.ACTIVATED webhook upgrades account to PRO
        const checkoutEvtRaw = JSON.stringify({
          id: 'WH-SQLITE-SUB-ACT-1',
          event_type: 'BILLING.SUBSCRIPTION.ACTIVATED',
          resource: { id: 'I-SQLITE-SUB-PRO-1' },
        });
        const wh1 = await fetch(`${baseUrl}/v1/webhooks/paypal`, {
          method: 'POST',
          headers: ppHeaders,
          body: checkoutEvtRaw,
        });
        assert.equal(wh1.status, 200);
        assert.equal((await wh1.json()).tier, 'PRO');

        // Replaying the exact same PayPal webhook is idempotent (duplicate: true)
        const whDup = await fetch(`${baseUrl}/v1/webhooks/paypal`, {
          method: 'POST',
          headers: ppHeaders,
          body: checkoutEvtRaw,
        });
        assert.equal(whDup.status, 200);
        assert.equal((await whDup.json()).duplicate, true);

        // 21st question NOW succeeds under PRO!
        const q21Pro = await fetch(`${baseUrl}/v1/ai/chat`, {
          method: 'POST',
          headers: {
            Authorization: `Bearer ${sessionToken}`,
            'Content-Type': 'application/json',
            'X-Neon-Request-Id': 'pro_q_21_ok',
          },
          body: JSON.stringify({ prompt: 'Question 21 on PRO', module: 'chat' }),
        });
        assert.equal(q21Pro.status, 200);
        assert.equal((await q21Pro.json()).quota.tier, 'PRO');
      }
    );

    // 3) Online backup + integrity verification + close/reopen restart durability
    await db1.backupTo(backupPath);
    assert.equal(db1.integrityCheck().ok, true);
    db1.close();

    fs.mkdirSync(restoredDir, { recursive: true });
    fs.copyFileSync(backupPath, path.join(restoredDir, 'neon-ai.db'));
    const db2 = openSqliteDb({ persistDir: restoredDir });
    const orderStore2 = createSqliteOrderStore(db2, { now: () => clockMs });
    const quotaStore2 = createSqliteQuotaStore(db2, { dailyLimit: 20, now: () => clockMs });
    const revStore2 = createSqliteRevocationStore(db2, { now: () => clockMs });
    assert.equal(db2.integrityCheck().ok, true);
    assert.equal(quotaStore2.getStatus(ownerSubject).tier, 'PRO');
    assert.equal(quotaStore2.getStatus(ownerSubject).dailyLimit, null);
    assert.equal(quotaStore2.getStatus(ownerSubject).used, 0);
    assert.equal(orderStore2.hasProcessedEvent('WH-SQLITE-SUB-ACT-1'), true);
    assert.equal(revStore2.has('jti_legacy_1'), true);

    // 4) Verified BILLING.SUBSCRIPTION.CANCELLED downgrades back to FREE via indexed subscription_id
    await withServer(
      {
        config,
        store: orderStore2,
        quotaStore: quotaStore2,
        revocationStore: revStore2,
        firebaseAuthVerifier: verifier,
        fetchImpl: mockFetch,
        now: () => clockMs,
      },
      async (baseUrl) => {
        const failWh = await fetch(`${baseUrl}/v1/webhooks/paypal`, {
          method: 'POST',
          headers: ppHeaders,
          body: JSON.stringify({
            id: 'WH-SQLITE-SUB-CAN-1',
            event_type: 'BILLING.SUBSCRIPTION.CANCELLED',
            resource: { id: 'I-SQLITE-SUB-PRO-1' },
          }),
        });
        assert.equal(failWh.status, 200);
        assert.equal((await failWh.json()).downgraded, true);
        const downgradedStatus = quotaStore2.getStatus(ownerSubject);
        assert.equal(downgradedStatus.tier, 'FREE');
        assert.equal(downgradedStatus.used, 20);
        assert.equal(downgradedStatus.remaining, 0);
        assert.equal(downgradedStatus.exhausted, true);

        const q22Blocked = await fetch(`${baseUrl}/v1/ai/chat`, {
          method: 'POST',
          headers: {
            Authorization: `Bearer ${sessionToken}`,
            'Content-Type': 'application/json',
            'X-Neon-Request-Id': 'free_q_22_after_downgrade',
          },
          body: JSON.stringify({ prompt: 'Blocked after downgrade', module: 'chat' }),
        });
        assert.equal(q22Blocked.status, 429);

        // 5) UTC midnight rollover expires old 1h session token (401) and resets Free quota to 0/20
        clockMs = Date.parse('2026-12-29T00:00:05.000Z');
        const expiredRes = await fetch(`${baseUrl}/v1/quota`, {
          headers: { Authorization: `Bearer ${sessionToken}` },
        });
        assert.equal(expiredRes.status, 401);
        const nextDay = quotaStore2.getStatus(ownerSubject);
        assert.equal(nextDay.tier, 'FREE');
        assert.equal(nextDay.used, 0);
        assert.equal(nextDay.remaining, 20);
      }
    );

    db2.close();
  } finally {
    fs.rmSync(persistDir, { recursive: true, force: true });
  }
});

test('34. PayPal Checkout fallback (sign in & pay) for flights & subscriptions with Neon Pay first-party billing', async () => {
  const persistDir = fs.mkdtempSync(path.join(os.tmpdir(), 'neon-paypal-e2e-'));
  const clockMs = Date.parse('2026-12-28T12:00:00.000Z');
  const nowSec = Math.floor(clockMs / 1000);
  const { createFirebaseAuthVerifier } = await import('../src/firebaseAuth.mjs');
  const { publicKey, privateKey } = crypto.generateKeyPairSync('rsa', { modulusLength: 2048 });
  const publicPem = publicKey.export({ type: 'spki', format: 'pem' }).toString();
  const h = Buffer.from(JSON.stringify({ alg: 'RS256', kid: 'kid-pp' })).toString('base64url');
  const p = Buffer.from(
    JSON.stringify({
      iss: 'https://securetoken.google.com/neon-pp-proj',
      aud: 'neon-pp-proj',
      sub: 'pp_alice',
      email: 'alice@paypal.example',
      email_verified: true,
      iat: nowSec - 10,
      auth_time: nowSec - 10,
      exp: nowSec + 3600,
    })
  ).toString('base64url');
  const sig = crypto.createSign('RSA-SHA256').update(`${h}.${p}`).end().sign(privateKey).toString('base64url');
  const fbToken = `${h}.${p}.${sig}`;
  const verifier = createFirebaseAuthVerifier({
    projectId: 'neon-pp-proj',
    certsProvider: async () => ({ 'kid-pp': publicPem }),
    now: () => clockMs,
  });

  const config = makeBaseConfig({
    NODE_ENV: 'production',
    ORDER_STORE_DIR: persistDir,
    FIREBASE_PROJECT_ID: 'neon-pp-proj',
    AUTH_TOKEN_SECRET: 'paypal_e2e_hmac_secret_at_least_32_chars_long',
    ADMIN_API_TOKEN: 'admin_paypal_e2e_token_32chars_ok',
    ALLOW_THIRD_PARTY_PAYMENTS: 'true',
    DEFAULT_PAYMENT_PROVIDER: 'paypal',
    PAYPAL_ENV: 'sandbox',
    PAYPAL_CLIENT_ID: 'pp_client_id_test',
    PAYPAL_CLIENT_SECRET: 'pp_client_secret_test',
    PAYPAL_WEBHOOK_ID: 'WH-PP-TEST-123',
    PAYPAL_PLAN_PRO: 'P-OFFICIAL-PRO',
    PAYPAL_PLAN_ULTRA: 'P-OFFICIAL-ULTRA',
    DUFFEL_ACCESS_TOKEN: 'duffel_test_pp_tok',
    PUBLIC_BASE_URL: 'https://api.neonai.example',
    REQUIRE_CLIENT_AUTH: 'true',
  });

  const db = openSqliteDb({ persistDir });
  const store = createSqliteOrderStore(db, { now: () => clockMs });
  const quotaStore = createSqliteQuotaStore(db, { dailyLimit: 20, now: () => clockMs });
  const revStore = createSqliteRevocationStore(db, { now: () => clockMs });
  store.cacheOffer({
    offerId: 'off_pp_sfo_hnd',
    carrierCode: 'JL',
    carrierName: 'Japan Airlines',
    flightNumber: 'JL1',
    originCode: 'SFO',
    destCode: 'HND',
    departureDate: '2027-02-15',
    departureTime: '12:00',
    arrivalTime: '16:30+1',
    cabinClass: 'Economy',
    currency: 'USD',
    totalAmountCents: 65000,
    rawTotalAmount: '650.00',
    duffelPassengerIds: ['pas_pp_1'],
    checkoutSupported: true,
    expiresAtIso: new Date(clockMs + 3600_000).toISOString(),
  });

  let captureAmountOverride = '650.00';
  let webhookValid = true;
  let duffelIssuedCount = 0;
  let ppSubStatus = 'ACTIVE';
  let lastCustomOrderId = '';
  const mockFetch = async (url, init = {}) => {
    const s = String(url);
    if (s.includes('/v1/oauth2/token')) {
      return new Response(JSON.stringify({ access_token: 'pp_tok_123', expires_in: 3600 }), { status: 200 });
    }
    if (s.includes('/v2/checkout/orders') && init.method === 'POST' && !s.includes('/capture')) {
      const parsed = JSON.parse(String(init.body || '{}'));
      lastCustomOrderId = parsed.purchase_units[0].custom_id;
      return new Response(
        JSON.stringify({
          id: 'PPORD123',
          links: [{ rel: 'approve', href: 'https://www.sandbox.paypal.com/checkoutnow?token=PPORD123' }],
        }),
        { status: 201 }
      );
    }
    if (s.includes('/v2/checkout/orders/PPORD123/capture')) {
      return new Response(
        JSON.stringify({
          id: 'PPORD123',
          status: 'COMPLETED',
          payer: { email_address: 'buyer@paypal.example' },
          purchase_units: [
            {
              custom_id: lastCustomOrderId,
              payments: {
                captures: [
                  {
                    id: 'CAP999',
                    status: 'COMPLETED',
                    amount: { currency_code: 'USD', value: captureAmountOverride },
                  },
                ],
              },
            },
          ],
        }),
        { status: 201 }
      );
    }
    if (s.includes('/v1/billing/subscriptions') && init.method === 'POST') {
      const body = JSON.parse(String(init.body || '{}'));
      assert.equal(body.plan_id, 'P-OFFICIAL-PRO');
      return new Response(
        JSON.stringify({
          id: 'I-PPSUB001',
          links: [{ rel: 'approve', href: 'https://www.sandbox.paypal.com/webapps/billing/subscriptions?ba_token=I-PPSUB001' }],
        }),
        { status: 201 }
      );
    }
    if (s.includes('/v1/billing/subscriptions/I-PPSUB001')) {
      return new Response(
        JSON.stringify({
          id: 'I-PPSUB001',
          plan_id: 'P-OFFICIAL-PRO',
          status: ppSubStatus,
          custom_id: 'fb_pp_alice',
          billing_info: { next_billing_time: new Date(clockMs + 30 * 86_400_000).toISOString() },
        }),
        { status: 200 }
      );
    }
    if (s.includes('/v1/notifications/verify-webhook-signature')) {
      return new Response(JSON.stringify({ verification_status: webhookValid ? 'SUCCESS' : 'FAILURE' }), {
        status: 200,
      });
    }
    if (s.includes('api.duffel.com/air/orders')) {
      duffelIssuedCount += 1;
      return new Response(
        JSON.stringify({ data: { id: 'ord_duf_pp_1', booking_reference: 'PPPNR1', documents: [] } }),
        { status: 201 }
      );
    }
    return new Response('{}', { status: 404 });
  };

  try {
    await withServer(
      {
        config,
        store,
        quotaStore,
        revocationStore: revStore,
        firebaseAuthVerifier: verifier,
        fetchImpl: mockFetch,
        now: () => clockMs,
      },
      async (baseUrl) => {
        // 1) Provider discovery exposes PayPal and Neon Pay, with Stripe completely removed
        const providers = await (await fetch(`${baseUrl}/v1/billing/providers`)).json();
        assert.equal(providers.defaultProvider, 'paypal');
        assert.equal(providers.providers.find((x) => x.id === 'paypal').configured, true);
        assert.equal(providers.providers.find((x) => x.id === 'neon_pay').configured, true);
        assert.equal(providers.providers.find((x) => x.id === 'stripe'), undefined);

        const sess = await (
          await fetch(`${baseUrl}/v1/auth/session`, {
            method: 'POST',
            headers: { Authorization: `Bearer ${fbToken}`, 'Content-Type': 'application/json' },
            body: '{}',
          })
        ).json();
        const token = sess.token;

        // 2) Subscription checkout defaults to PayPal
        const ppSub = await fetch(`${baseUrl}/v1/billing/subscription/checkout`, {
          method: 'POST',
          headers: { Authorization: `Bearer ${token}`, 'Content-Type': 'application/json' },
          body: JSON.stringify({ tier: 'PRO', planId: 'P-SPOOFED' }),
        });
        assert.equal(ppSub.status, 201);
        const ppSubJson = await ppSub.json();
        assert.equal(ppSubJson.provider, 'paypal');
        assert.ok(ppSubJson.checkoutUrl.includes('sandbox.paypal.com'));

        // 4) PayPal webhook rejects bad signature (401)
        const ppHeaders = {
          'Content-Type': 'application/json',
          'paypal-auth-algo': 'SHA256withRSA',
          'paypal-cert-url': 'https://api.sandbox.paypal.com/v1/notifications/certs/CERT-1',
          'paypal-transmission-id': 'tx-1',
          'paypal-transmission-sig': 'sig-1',
          'paypal-transmission-time': new Date(clockMs).toISOString(),
        };
        webhookValid = false;
        const badWh = await fetch(`${baseUrl}/v1/webhooks/paypal`, {
          method: 'POST',
          headers: ppHeaders,
          body: JSON.stringify({ id: 'WH-BAD-1', event_type: 'BILLING.SUBSCRIPTION.ACTIVATED', resource: { id: 'I-PPSUB001' } }),
        });
        assert.equal(badWh.status, 401);

        // 5) Valid PayPal webhook activates PRO & duplicate is idempotent
        webhookValid = true;
        const actBody = JSON.stringify({
          id: 'WH-ACT-1',
          event_type: 'BILLING.SUBSCRIPTION.ACTIVATED',
          resource: { id: 'I-PPSUB001' },
        });
        const actRes = await fetch(`${baseUrl}/v1/webhooks/paypal`, {
          method: 'POST',
          headers: ppHeaders,
          body: actBody,
        });
        assert.equal(actRes.status, 200);
        assert.equal((await actRes.json()).tier, 'PRO');
        assert.equal(quotaStore.getStatus('fb_pp_alice').tier, 'PRO');

        const dupRes = await fetch(`${baseUrl}/v1/webhooks/paypal`, {
          method: 'POST',
          headers: ppHeaders,
          body: actBody,
        });
        assert.equal((await dupRes.json()).duplicate, true);

        // 6) Cancelled PayPal subscription downgrades back to FREE
        ppSubStatus = 'CANCELLED';
        const cancelRes = await fetch(`${baseUrl}/v1/webhooks/paypal`, {
          method: 'POST',
          headers: ppHeaders,
          body: JSON.stringify({
            id: 'WH-CAN-1',
            event_type: 'BILLING.SUBSCRIPTION.CANCELLED',
            resource: { id: 'I-PPSUB001' },
          }),
        });
        assert.equal((await cancelRes.json()).downgraded, true);
        assert.equal(quotaStore.getStatus('fb_pp_alice').tier, 'FREE');

        // 7) Live flight checkout defaults to PayPal; return captures exact amount and issues Duffel ticket
        const flightCo = await fetch(`${baseUrl}/v1/flights/checkout`, {
          method: 'POST',
          headers: {
            Authorization: `Bearer ${token}`,
            'Content-Type': 'application/json',
            'Idempotency-Key': 'idem_pp_flight_1',
          },
          body: JSON.stringify({
            offerId: 'off_pp_sfo_hnd',
            traveler: {
              firstName: 'Alice',
              lastName: 'PayPal',
              dateOfBirth: '1993-04-12',
              email: 'alice@paypal.example',
              phone: '+14155550122',
            },
          }),
        });
        assert.equal(flightCo.status, 201);
        const flightCoJson = await flightCo.json();
        assert.equal(flightCoJson.provider, 'paypal');
        assert.ok(flightCoJson.checkoutUrl.includes('sandbox.paypal.com'));

        // Mismatched PayPal token returns 400
        const badRet = await fetch(
          `${baseUrl}/v1/flights/checkout/return?provider=paypal&order_id=${flightCoJson.orderId}&token=WRONGTOK`
        );
        assert.equal(badRet.status, 400);

        // Exact capture issues Duffel ticket!
        captureAmountOverride = '650.00';
        const okRet = await fetch(
          `${baseUrl}/v1/flights/checkout/return?provider=paypal&order_id=${flightCoJson.orderId}&token=PPORD123`
        );
        assert.equal(okRet.status, 200);
        const retHtml = await okRet.text();
        assert.ok(retHtml.includes('PAYMENT VERIFIED'));
        assert.equal(duffelIssuedCount, 1);
        assert.equal(store.getOrder(flightCoJson.orderId).status, 'TICKETED');
      }
    );
  } finally {
    db.close();
    fs.rmSync(persistDir, { recursive: true, force: true });
  }
});

test('Production safety guards: single-instance SQLite enforcement, PayPal completeness & live webhook requirement, and /health reporting', async () => {
  const { assertProductionConfig } = await import('../src/config.mjs');
  const { openSqliteDb } = await import('../src/sqliteDb.mjs');
  const { createSqliteOrderStore, createSqliteQuotaStore, createSqliteRevocationStore } =
    await import('../src/sqliteStores.mjs');

  const baseProdEnv = {
    NODE_ENV: 'production',
    FIREBASE_PROJECT_ID: 'neon-guard-test',
    AUTH_TOKEN_SECRET: 'a_very_strong_secret_key_over_32_characters_long',
    DUFFEL_ACCESS_TOKEN: 'duffel_live_placeholder',
    PUBLIC_BASE_URL: 'https://api.example.com',
  };

  // Reject MULTI_INSTANCE=true
  const multiFlag = assertProductionConfig(loadConfig({ ...baseProdEnv, MULTI_INSTANCE: 'true' }));
  assert.equal(multiFlag.ok, false);
  assert.ok(multiFlag.errors.some((e) => e.includes('single-instance only')));

  // Reject INSTANCE_COUNT>1
  const multiCount = assertProductionConfig(loadConfig({ ...baseProdEnv, INSTANCE_COUNT: '2' }));
  assert.equal(multiCount.ok, false);
  assert.ok(multiCount.errors.some((e) => e.includes('single-instance only')));

  // Reject PAYPAL_CLIENT_ID without PAYPAL_CLIENT_SECRET
  const halfPayPal = assertProductionConfig(
    loadConfig({ ...baseProdEnv, PAYPAL_CLIENT_ID: 'pp_client_only' })
  );
  assert.equal(halfPayPal.ok, false);
  assert.ok(halfPayPal.errors.some((e) => e.includes('PAYPAL_CLIENT_SECRET')));

  // Reject PAYPAL_CLIENT_SECRET without PAYPAL_CLIENT_ID
  const halfPayPalSecret = assertProductionConfig(
    loadConfig({ ...baseProdEnv, PAYPAL_CLIENT_SECRET: 'pp_secret_only' })
  );
  assert.equal(halfPayPalSecret.ok, false);
  assert.ok(halfPayPalSecret.errors.some((e) => e.includes('PAYPAL_CLIENT_ID')));

  // Reject PAYPAL_ENV=live without PAYPAL_WEBHOOK_ID
  const liveNoWebhook = assertProductionConfig(
    loadConfig({
      ...baseProdEnv,
      PAYPAL_ENV: 'live',
      PAYPAL_CLIENT_ID: 'pp_live_client',
      PAYPAL_CLIENT_SECRET: 'pp_live_secret',
    })
  );
  assert.equal(liveNoWebhook.ok, false);
  assert.ok(liveNoWebhook.errors.some((e) => e.includes('PAYPAL_WEBHOOK_ID')));

  // Accept complete live PayPal config with single instance (explicitly opted in for legacy check)
  const validLiveConfig = loadConfig({
    ...baseProdEnv,
    INSTANCE_COUNT: '1',
    MULTI_INSTANCE: 'false',
    ALLOW_THIRD_PARTY_PAYMENTS: 'true',
    DEFAULT_PAYMENT_PROVIDER: 'paypal',
    PAYPAL_ENV: 'live',
    PAYPAL_CLIENT_ID: 'pp_live_client',
    PAYPAL_CLIENT_SECRET: 'pp_live_secret',
    PAYPAL_WEBHOOK_ID: 'WH-LIVE-12345',
  });
  const validLive = assertProductionConfig(validLiveConfig);
  assert.equal(validLive.ok, true);
  assert.equal(validLive.errors.length, 0);

  // Verify /health exposes storageMode, multiInstanceSafe: false, and PayPal-based flightBookingReady when opted in
  const persistDir = fs.mkdtempSync(path.join(os.tmpdir(), 'neon-health-guard-'));
  const db = openSqliteDb({ persistDir });
  try {
    const store = createSqliteOrderStore(db, { now: () => TEST_NOW_MS });
    const quotaStore = createSqliteQuotaStore(db, { now: () => TEST_NOW_MS });
    const revocationStore = createSqliteRevocationStore(db, { now: () => TEST_NOW_MS });

    await withServer(
      { config: validLiveConfig, store, quotaStore, revocationStore, now: () => TEST_NOW_MS },
      async (baseUrl) => {
        const res = await fetch(`${baseUrl}/health`);
        assert.equal(res.status, 200);
        const body = await res.json();
        assert.equal(body.flights.storageEngine, 'sqlite');
        assert.equal(body.flights.storageMode, 'sqlite-wal-single-node');
        assert.equal(body.flights.multiInstanceSafe, false);
        assert.equal(body.flights.thirdPartyPaymentsEnabled, true);
        assert.equal(body.flights.defaultPaymentProvider, 'paypal');
        assert.equal(body.flights.paypalConfigured, true);
        assert.equal(body.flights.paypalWebhookConfigured, true);
        assert.equal('stripeConfigured' in body.flights, false);
        assert.equal(body.readiness.flightBookingReady, true);
      }
    );
  } finally {
    db.close();
    fs.rmSync(persistDir, { recursive: true, force: true });
  }
});

test('36. First-party Google Play Billing only: third-party processors blocked by default, RS256 Play verification, anti-replay, and RTDN downgrade', async () => {
  const { createFirebaseAuthVerifier } = await import('../src/firebaseAuth.mjs');
  const { computeObfuscatedAccountId } = await import('../src/googlePlay.mjs');
  const { openSqliteDb } = await import('../src/sqliteDb.mjs');
  const { createSqliteOrderStore, createSqliteQuotaStore, createSqliteRevocationStore } =
    await import('../src/sqliteStores.mjs');

  const clockMs = TEST_NOW_MS;
  const nowSec = Math.floor(clockMs / 1000);
  const { privateKey: fbPriv, publicKey: fbPub } = crypto.generateKeyPairSync('rsa', {
    modulusLength: 2048,
  });
  const fbPubPem = fbPub.export({ type: 'spki', format: 'pem' });
  const makeFbToken = (uid, email) => {
    const h = Buffer.from(JSON.stringify({ alg: 'RS256', kid: 'kid-gp' })).toString('base64url');
    const p = Buffer.from(
      JSON.stringify({
        iss: 'https://securetoken.google.com/neon-gp-proj',
        aud: 'neon-gp-proj',
        sub: uid,
        email,
        iat: nowSec - 10,
        auth_time: nowSec - 10,
        exp: nowSec + 3600,
      })
    ).toString('base64url');
    const sig = crypto
      .createSign('RSA-SHA256')
      .update(`${h}.${p}`)
      .end()
      .sign(fbPriv)
      .toString('base64url');
    return `${h}.${p}.${sig}`;
  };
  const aliceToken = makeFbToken('gplay_alice', 'alice@example.com');
  const bobToken = makeFbToken('gplay_bob', 'bob@example.com');
  const aliceObfuscated = computeObfuscatedAccountId('fb_gplay_alice');

  const verifier = createFirebaseAuthVerifier({
    projectId: 'neon-gp-proj',
    certsProvider: async () => ({ 'kid-gp': fbPubPem }),
    now: () => clockMs,
  });

  // Service-account RSA key used by backend googlePlay.mjs to mint RS256 OAuth2 assertion
  const { privateKey: saPriv, publicKey: saPub } = crypto.generateKeyPairSync('rsa', {
    modulusLength: 2048,
  });
  const saPrivPem = saPriv.export({ type: 'pkcs8', format: 'pem' });
  const serviceAccountJson = JSON.stringify({
    client_email: 'play-billing@neon-gp-proj.iam.gserviceaccount.com',
    private_key: saPrivPem,
    token_uri: 'https://oauth2.googleapis.com/token',
  });

  let playState = 'SUBSCRIPTION_STATE_ACTIVE';
  let playObfuscatedOwner = aliceObfuscated;
  let playProduct = 'neon_pro_monthly';
  let oauthAssertionVerified = false;

  const gpFetch = async (url, init = {}) => {
    const s = String(url);
    if (s === 'https://oauth2.googleapis.com/token') {
      const form = new URLSearchParams(String(init.body || ''));
      const assertion = form.get('assertion') || '';
      const [h, p, sig] = assertion.split('.');
      oauthAssertionVerified = crypto
        .createVerify('RSA-SHA256')
        .update(`${h}.${p}`)
        .end()
        .verify(saPub, Buffer.from(sig, 'base64url'));
      assert.equal(oauthAssertionVerified, true);
      return new Response(JSON.stringify({ access_token: 'gp_oauth_tok_123', expires_in: 3600 }), {
        status: 200,
      });
    }
    if (s.includes('/purchases/subscriptionsv2/tokens/')) {
      assert.equal(init.headers?.Authorization, 'Bearer gp_oauth_tok_123');
      return new Response(
        JSON.stringify({
          subscriptionState: playState,
          acknowledgementState: 'ACKNOWLEDGEMENT_STATE_PENDING',
          latestOrderId: 'GPA.3333-4444-5555',
          lineItems: [
            {
              productId: playProduct,
              expiryTime: new Date(clockMs + 30 * 86_400_000).toISOString(),
            },
          ],
          externalAccountIdentifiers: {
            obfuscatedExternalAccountId: playObfuscatedOwner,
          },
        }),
        { status: 200 }
      );
    }
    return new Response('{}', { status: 404 });
  };

  const persistDir = fs.mkdtempSync(path.join(os.tmpdir(), 'neon-gp-e2e-'));
  const db = openSqliteDb({ persistDir });
  try {
    const store = createSqliteOrderStore(db, { now: () => clockMs });
    const quotaStore = createSqliteQuotaStore(db, { dailyLimit: 20, now: () => clockMs });
    const revocationStore = createSqliteRevocationStore(db, { now: () => clockMs });
    const gpConfig = loadConfig({
      NODE_ENV: 'production',
      ORDER_STORE_DIR: persistDir,
      FIREBASE_PROJECT_ID: 'neon-gp-proj',
      AUTH_TOKEN_SECRET: 'gplay_hmac_secret_at_least_32_characters_long',
      GOOGLE_PLAY_PACKAGE_NAME: 'com.aistudio.neonai.xkqrmz',
      GOOGLE_PLAY_PRODUCT_PRO: 'neon_pro_monthly',
      GOOGLE_PLAY_PRODUCT_ULTRA: 'neon_ultra_monthly',
      GOOGLE_PLAY_SERVICE_ACCOUNT_JSON: serviceAccountJson,
      GOOGLE_PLAY_RTDN_SECRET: 'rtdn_push_secret_token_987654',
      PAYPAL_CLIENT_ID: 'should_stay_disabled',
      PAYPAL_CLIENT_SECRET: 'should_stay_disabled_secret',
      PAYPAL_ENV: 'sandbox',
      STRIPE_SECRET_KEY: 'sk_test_should_stay_disabled',
    });

    await withServer(
      {
        config: gpConfig,
        store,
        quotaStore,
        revocationStore,
        firebaseAuthVerifier: verifier,
        fetchImpl: gpFetch,
        now: () => clockMs,
      },
      async (baseUrl) => {
        // 1) Providers list exposes ONLY first-party neon_pay and google_play
        const providersJson = await (await fetch(`${baseUrl}/v1/billing/providers`)).json();
        assert.equal(providersJson.defaultProvider, 'neon_pay');
        assert.equal(providersJson.thirdPartyPaymentsEnabled, false);
        assert.deepEqual(
          providersJson.providers.map((p) => p.id),
          ['neon_pay', 'google_play']
        );
        assert.equal(providersJson.providers.every((p) => p.firstParty === true), true);

        // 2) Third-party checkout routes fail closed with 403
        const blockedSub = await fetch(`${baseUrl}/v1/billing/subscription/checkout`, {
          method: 'POST',
          headers: { Authorization: `Bearer ${aliceToken}`, 'Content-Type': 'application/json' },
          body: JSON.stringify({ tier: 'PRO', provider: 'paypal' }),
        });
        assert.equal(blockedSub.status, 403);
        assert.equal((await blockedSub.json()).code, 'THIRD_PARTY_PAYMENTS_DISABLED');

        const blockedFlight = await fetch(`${baseUrl}/v1/flights/checkout`, {
          method: 'POST',
          headers: { Authorization: `Bearer ${aliceToken}`, 'Content-Type': 'application/json' },
          body: JSON.stringify({ offerId: 'off_1' }),
        });
        assert.equal(blockedFlight.status, 403);
        assert.equal((await blockedFlight.json()).code, 'THIRD_PARTY_PAYMENTS_DISABLED');

        // 3) Alice verifies real Play subscription token -> RS256 OAuth2 -> upgraded to PRO
        const rawToken = 'play_tok_alice_real_purchase_00001';
        const verifyOk = await fetch(`${baseUrl}/v1/billing/google-play/verify`, {
          method: 'POST',
          headers: { Authorization: `Bearer ${aliceToken}`, 'Content-Type': 'application/json' },
          body: JSON.stringify({
            purchaseToken: rawToken,
            packageName: 'com.aistudio.neonai.xkqrmz',
          }),
        });
        assert.equal(verifyOk.status, 200);
        const verifyJson = await verifyOk.json();
        assert.equal(verifyJson.verified, true);
        assert.equal(verifyJson.tier, 'PRO');
        assert.ok(verifyJson.subscriptionId.startsWith('gp_'));
        assert.equal(verifyJson.subscriptionId.includes(rawToken), false);
        assert.equal(oauthAssertionVerified, true);
        assert.equal(quotaStore.getStatus('fb_gplay_alice').tier, 'PRO');

        // 4) Bob cannot hijack Alice's purchase token -> 409
        const hijackRes = await fetch(`${baseUrl}/v1/billing/google-play/verify`, {
          method: 'POST',
          headers: { Authorization: `Bearer ${bobToken}`, 'Content-Type': 'application/json' },
          body: JSON.stringify({
            purchaseToken: rawToken,
            packageName: 'com.aistudio.neonai.xkqrmz',
          }),
        });
        assert.equal(hijackRes.status, 409);

        // 5) Account ID mismatch returns 403
        playObfuscatedOwner = computeObfuscatedAccountId('fb_someone_else');
        const mismatchRes = await fetch(`${baseUrl}/v1/billing/google-play/verify`, {
          method: 'POST',
          headers: { Authorization: `Bearer ${bobToken}`, 'Content-Type': 'application/json' },
          body: JSON.stringify({
            purchaseToken: 'play_tok_other_user_99999',
            packageName: 'com.aistudio.neonai.xkqrmz',
          }),
        });
        assert.equal(mismatchRes.status, 403);

        // 6) RTDN webhook rejects wrong secret -> 401
        const badRtdn = await fetch(`${baseUrl}/v1/webhooks/google-play?token=wrong`, {
          method: 'POST',
          headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify({}),
        });
        assert.equal(badRtdn.status, 401);

        // 7) Valid RTDN webhook re-queries Play API and downgrades Alice when expired
        playState = 'SUBSCRIPTION_STATE_EXPIRED';
        playObfuscatedOwner = aliceObfuscated;
        const rtdnData = Buffer.from(
          JSON.stringify({
            packageName: 'com.aistudio.neonai.xkqrmz',
            eventTimeMillis: clockMs,
            subscriptionNotification: {
              notificationType: 13,
              purchaseToken: rawToken,
              subscriptionId: playProduct,
            },
          })
        ).toString('base64');
        const okRtdn = await fetch(`${baseUrl}/v1/webhooks/google-play`, {
          method: 'POST',
          headers: {
            Authorization: 'Bearer rtdn_push_secret_token_987654',
            'Content-Type': 'application/json',
          },
          body: JSON.stringify({ message: { messageId: 'msg_gp_exp_1', data: rtdnData } }),
        });
        assert.equal(okRtdn.status, 200);
        assert.equal(quotaStore.getStatus('fb_gplay_alice').tier, 'FREE');
      }
    );
  } finally {
    db.close();
    fs.rmSync(persistDir, { recursive: true, force: true });
  }
});

test('37. Neon Pay first-party closed-loop wallet: hashed vouchers, Google Play credit-pack top-up, atomic SQLite charges, idempotency, and NP1 signed receipts', async () => {
  const { createFirebaseAuthVerifier } = await import('../src/firebaseAuth.mjs');
  const { computeObfuscatedAccountId } = await import('../src/googlePlay.mjs');
  const { openSqliteDb } = await import('../src/sqliteDb.mjs');
  const {
    createSqliteOrderStore,
    createSqliteQuotaStore,
    createSqliteRevocationStore,
    createSqliteWalletStore,
  } = await import('../src/sqliteStores.mjs');

  const clockMs = TEST_NOW_MS;
  const nowSec = Math.floor(clockMs / 1000);
  const { privateKey: fbPriv, publicKey: fbPub } = crypto.generateKeyPairSync('rsa', {
    modulusLength: 2048,
  });
  const fbPubPem = fbPub.export({ type: 'spki', format: 'pem' });
  const makeFbToken = (uid, email) => {
    const h = Buffer.from(JSON.stringify({ alg: 'RS256', kid: 'kid-np' })).toString('base64url');
    const p = Buffer.from(
      JSON.stringify({
        iss: 'https://securetoken.google.com/neon-pay-proj',
        aud: 'neon-pay-proj',
        sub: uid,
        email,
        iat: nowSec - 10,
        auth_time: nowSec - 10,
        exp: nowSec + 3600,
      })
    ).toString('base64url');
    const sig = crypto
      .createSign('RSA-SHA256')
      .update(`${h}.${p}`)
      .end()
      .sign(fbPriv)
      .toString('base64url');
    return `${h}.${p}.${sig}`;
  };
  const aliceFbToken = makeFbToken('np_alice', 'alice@neonpay.example');
  const aliceObfuscated = computeObfuscatedAccountId('fb_np_alice');

  const verifier = createFirebaseAuthVerifier({
    projectId: 'neon-pay-proj',
    certsProvider: async () => ({ 'kid-np': fbPubPem }),
    now: () => clockMs,
  });

  const { privateKey: saPriv } = crypto.generateKeyPairSync('rsa', { modulusLength: 2048 });
  const serviceAccountJson = JSON.stringify({
    client_email: 'play-billing@neon-pay-proj.iam.gserviceaccount.com',
    private_key: saPriv.export({ type: 'pkcs8', format: 'pem' }),
    token_uri: 'https://oauth2.googleapis.com/token',
  });

  const gpInappFetch = async (url) => {
    const s = String(url);
    if (s === 'https://oauth2.googleapis.com/token') {
      return new Response(JSON.stringify({ access_token: 'gp_inapp_oauth_tok', expires_in: 3600 }), {
        status: 200,
      });
    }
    if (s.includes('/purchases/products/neon_credits_10/tokens/')) {
      return new Response(
        JSON.stringify({
          purchaseState: 0,
          consumptionState: 0,
          orderId: 'GPA.9999-1111-2222',
          obfuscatedExternalAccountId: aliceObfuscated,
        }),
        { status: 200 }
      );
    }
    return new Response('{}', { status: 404 });
  };

  const persistDir = fs.mkdtempSync(path.join(os.tmpdir(), 'neon-pay-e2e-'));
  const db = openSqliteDb({ persistDir });
  try {
    const signingSecret = 'neon_pay_hmac_signing_secret_32_characters_long';
    const store = createSqliteOrderStore(db, { now: () => clockMs });
    const quotaStore = createSqliteQuotaStore(db, { dailyLimit: 20, now: () => clockMs });
    const revocationStore = createSqliteRevocationStore(db, { now: () => clockMs });
    const walletStore = createSqliteWalletStore(db, {
      signingSecretProvider: () => signingSecret,
      now: () => clockMs,
    });
    const npConfig = loadConfig({
      NODE_ENV: 'production',
      ORDER_STORE_DIR: persistDir,
      FIREBASE_PROJECT_ID: 'neon-pay-proj',
      AUTH_TOKEN_SECRET: signingSecret,
      ADMIN_API_TOKEN: 'neon_pay_admin_secret_999',
      GOOGLE_PLAY_PACKAGE_NAME: 'com.aistudio.neonai.xkqrmz',
      GOOGLE_PLAY_SERVICE_ACCOUNT_JSON: serviceAccountJson,
    });

    await withServer(
      {
        config: npConfig,
        store,
        quotaStore,
        revocationStore,
        walletStore,
        firebaseAuthVerifier: verifier,
        fetchImpl: gpInappFetch,
        now: () => clockMs,
      },
      async (baseUrl) => {
        // 1) Status & providers report first-party Neon Pay ready
        const statusJson = await (await fetch(`${baseUrl}/v1/status`)).json();
        assert.equal(statusJson.flights.neonPayConfigured, true);
        assert.equal(statusJson.flights.defaultPaymentProvider, 'neon_pay');
        assert.equal(statusJson.readiness.neonPayReady, true);
        assert.equal(statusJson.readiness.subscriptionBillingReady, true);

        // 2) Charging PRO subscription with $0 balance fails closed with 402
        const poorCharge = await fetch(`${baseUrl}/v1/wallet/charge`, {
          method: 'POST',
          headers: {
            Authorization: `Bearer ${aliceFbToken}`,
            'Content-Type': 'application/json',
            'Idempotency-Key': 'np_sub_short_1',
          },
          body: JSON.stringify({ kind: 'subscription', tier: 'PRO' }),
        });
        assert.equal(poorCharge.status, 402);
        const poorJson = await poorCharge.json();
        assert.equal(poorJson.code, 'INSUFFICIENT_FUNDS');
        assert.equal(poorJson.balanceCents, 0);
        assert.equal(poorJson.requiredCents, 1999);
        assert.equal(quotaStore.getStatus('fb_np_alice').tier, 'FREE');

        // 3) Admin mints a voucher -> stored strictly as SHA-256 hash in SQLite (no plaintext code persisted)
        const adminVoucher = await fetch(`${baseUrl}/v1/admin/vouchers`, {
          method: 'POST',
          headers: {
            Authorization: 'Bearer neon_pay_admin_secret_999',
            'Content-Type': 'application/json',
          },
          body: JSON.stringify({
            code: 'NEON-LAUNCH-1500',
            amountCents: 1500,
            label: 'Launch Credit',
          }),
        });
        assert.equal(adminVoucher.status, 201);
        const storedVoucherRows = db.db.prepare('SELECT code_hash, amount_cents FROM wallet_vouchers').all();
        assert.equal(storedVoucherRows.length, 1);
        assert.equal(storedVoucherRows[0].amount_cents, 1500);
        assert.notEqual(storedVoucherRows[0].code_hash, 'NEON-LAUNCH-1500');
        assert.equal(storedVoucherRows[0].code_hash.length, 64);

        // 4) Alice redeems voucher once -> balance becomes $15.00; replay returns 409
        const redeem1 = await fetch(`${baseUrl}/v1/wallet/redeem`, {
          method: 'POST',
          headers: { Authorization: `Bearer ${aliceFbToken}`, 'Content-Type': 'application/json' },
          body: JSON.stringify({ code: 'neon-launch-1500' }),
        });
        assert.equal(redeem1.status, 200);
        assert.equal((await redeem1.json()).balanceCents, 1500);

        const redeemReplay = await fetch(`${baseUrl}/v1/wallet/redeem`, {
          method: 'POST',
          headers: { Authorization: `Bearer ${aliceFbToken}`, 'Content-Type': 'application/json' },
          body: JSON.stringify({ code: 'NEON-LAUNCH-1500' }),
        });
        assert.equal(redeemReplay.status, 409);
        assert.equal((await redeemReplay.json()).code, 'VOUCHER_ALREADY_REDEEMED');

        // 5) Alice verifies $10.00 Google Play INAPP credit pack -> balance becomes $25.00; replay blocked with 409
        const topUpToken = 'gp_inapp_pack_token_alice_001';
        const topUp1 = await fetch(`${baseUrl}/v1/wallet/topup/google-play`, {
          method: 'POST',
          headers: { Authorization: `Bearer ${aliceFbToken}`, 'Content-Type': 'application/json' },
          body: JSON.stringify({
            purchaseToken: topUpToken,
            productId: 'neon_credits_10',
            packageName: 'com.aistudio.neonai.xkqrmz',
          }),
        });
        assert.equal(topUp1.status, 200);
        const topUpJson = await topUp1.json();
        assert.equal(topUpJson.amountCents, 1000);
        assert.equal(topUpJson.balanceCents, 2500);
        assert.ok(topUpJson.receipt.startsWith('NP1.'));

        const topUpReplay = await fetch(`${baseUrl}/v1/wallet/topup/google-play`, {
          method: 'POST',
          headers: { Authorization: `Bearer ${aliceFbToken}`, 'Content-Type': 'application/json' },
          body: JSON.stringify({
            purchaseToken: topUpToken,
            productId: 'neon_credits_10',
            packageName: 'com.aistudio.neonai.xkqrmz',
          }),
        });
        assert.equal(topUpReplay.status, 409);
        assert.equal((await topUpReplay.json()).code, 'TOPUP_ALREADY_CREDITED');

        // 6) Alice buys PRO ($19.99) via Neon Pay with Idempotency-Key -> balance $5.01, PRO active, signed NP1 receipt
        const subCharge1 = await fetch(`${baseUrl}/v1/wallet/charge`, {
          method: 'POST',
          headers: {
            Authorization: `Bearer ${aliceFbToken}`,
            'Content-Type': 'application/json',
            'Idempotency-Key': 'np_pro_purchase_alice_01',
          },
          body: JSON.stringify({ kind: 'subscription', tier: 'PRO' }),
        });
        assert.equal(subCharge1.status, 200);
        const subJson1 = await subCharge1.json();
        assert.equal(subJson1.provider, 'neon_pay');
        assert.equal(subJson1.tier, 'PRO');
        assert.equal(subJson1.balanceCents, 501);
        assert.equal(subJson1.replayed, false);
        assert.ok(subJson1.receipt.startsWith('NP1.'));
        assert.equal(quotaStore.getStatus('fb_np_alice').tier, 'PRO');

        // Idempotent retry returns exact same receipt without double-charging
        const subChargeRetry = await fetch(`${baseUrl}/v1/wallet/charge`, {
          method: 'POST',
          headers: {
            Authorization: `Bearer ${aliceFbToken}`,
            'Content-Type': 'application/json',
            'Idempotency-Key': 'np_pro_purchase_alice_01',
          },
          body: JSON.stringify({ kind: 'subscription', tier: 'PRO' }),
        });
        assert.equal(subChargeRetry.status, 200);
        const retryJson = await subChargeRetry.json();
        assert.equal(retryJson.replayed, true);
        assert.equal(retryJson.balanceCents, 501);
        assert.equal(retryJson.receipt, subJson1.receipt);

        // 7) Verify GET /v1/wallet lists ledger entries & store order charge deducts $5.00 cleanly
        const ordCharge = await fetch(`${baseUrl}/v1/wallet/charge`, {
          method: 'POST',
          headers: {
            Authorization: `Bearer ${aliceFbToken}`,
            'Content-Type': 'application/json',
            'Idempotency-Key': 'np_bag_alice_01',
          },
          body: JSON.stringify({ kind: 'order', amountCents: 500, description: 'Prompt Lab Pack' }),
        });
        assert.equal(ordCharge.status, 200);
        assert.equal((await ordCharge.json()).balanceCents, 1);

        const walletGet = await fetch(`${baseUrl}/v1/wallet`, {
          headers: { Authorization: `Bearer ${aliceFbToken}` },
        });
        assert.equal(walletGet.status, 200);
        const walletJson = await walletGet.json();
        assert.equal(walletJson.balanceCents, 1);
        assert.equal(walletJson.transactions.length, 4);
      }
    );
  } finally {
    db.close();
    fs.rmSync(persistDir, { recursive: true, force: true });
  }
});

test('38. Zero-credential Neon Pay mode: no external API keys, /setup top-up approvals, setup vouchers, and atomic P2P Wallet ID transfers', async () => {
  const { createFirebaseAuthVerifier } = await import('../src/firebaseAuth.mjs');
  const { createSecretStore } = await import('../src/secretStore.mjs');
  const { openSqliteDb } = await import('../src/sqliteDb.mjs');
  const {
    createSqliteOrderStore,
    createSqliteQuotaStore,
    createSqliteRevocationStore,
    createSqliteWalletStore,
  } = await import('../src/sqliteStores.mjs');

  const clockMs = TEST_NOW_MS;
  const nowSec = Math.floor(clockMs / 1000);
  const { privateKey: fbPriv, publicKey: fbPub } = crypto.generateKeyPairSync('rsa', {
    modulusLength: 2048,
  });
  const fbPubPem = fbPub.export({ type: 'spki', format: 'pem' });
  const makeFbToken = (uid, email) => {
    const h = Buffer.from(JSON.stringify({ alg: 'RS256', kid: 'kid-np-zero' })).toString('base64url');
    const p = Buffer.from(
      JSON.stringify({
        iss: 'https://securetoken.google.com/neon-zero-cred',
        aud: 'neon-zero-cred',
        sub: uid,
        email,
        iat: nowSec - 10,
        auth_time: nowSec - 10,
        exp: nowSec + 3600,
      })
    ).toString('base64url');
    const sig = crypto
      .createSign('RSA-SHA256')
      .update(`${h}.${p}`)
      .end()
      .sign(fbPriv)
      .toString('base64url');
    return `${h}.${p}.${sig}`;
  };
  const aliceToken = makeFbToken('zero_alice', 'alice@zero.example');
  const bobToken = makeFbToken('zero_bob', 'bob@zero.example');

  const verifier = createFirebaseAuthVerifier({
    projectId: 'neon-zero-cred',
    certsProvider: async () => ({ 'kid-np-zero': fbPubPem }),
    now: () => clockMs,
  });

  const persistDir = fs.mkdtempSync(path.join(os.tmpdir(), 'neon-zero-cred-'));
  const vaultDir = path.join(persistDir, 'vault');
  const db = openSqliteDb({ persistDir });
  try {
    const signingSecret = 'zero_cred_hmac_secret_at_least_32_chars_long';
    const secretStore = createSecretStore({
      vaultDir,
      baseEnv: {
        NODE_ENV: 'production',
        ORDER_STORE_DIR: persistDir,
        FIREBASE_PROJECT_ID: 'neon-zero-cred',
        AUTH_TOKEN_SECRET: signingSecret,
        VAULT_BOOTSTRAP_TOKEN: 'zero_cred_bootstrap_tok_123456',
      },
      now: () => clockMs,
    });
    const store = createSqliteOrderStore(db, { now: () => clockMs });
    const quotaStore = createSqliteQuotaStore(db, { dailyLimit: 20, now: () => clockMs });
    const revocationStore = createSqliteRevocationStore(db, { now: () => clockMs });
    const walletStore = createSqliteWalletStore(db, {
      signingSecretProvider: () => signingSecret,
      now: () => clockMs,
    });
    // Note: NO Google Play, Stripe, PayPal, or Duffel credentials supplied
    const zeroConfig = loadConfig({
      NODE_ENV: 'production',
      ORDER_STORE_DIR: persistDir,
      FIREBASE_PROJECT_ID: 'neon-zero-cred',
      AUTH_TOKEN_SECRET: signingSecret,
      SETUP_VAULT_DIR: vaultDir,
      VAULT_BOOTSTRAP_TOKEN: 'zero_cred_bootstrap_tok_123456',
    });

    await withServer(
      {
        config: zeroConfig,
        secretStore,
        store,
        quotaStore,
        revocationStore,
        walletStore,
        firebaseAuthVerifier: verifier,
        now: () => clockMs,
      },
      async (baseUrl) => {
        // 1) Status & /v1/billing/providers advertise ONLY neon_pay with zero credentials needed
        const statusJson = await (await fetch(`${baseUrl}/v1/status`)).json();
        assert.equal(statusJson.flights.neonPayConfigured, true);
        assert.equal(statusJson.flights.neonPayRequiresCredentials, false);
        assert.equal(statusJson.flights.googlePlayConfigured, false);
        assert.equal(statusJson.readiness.credentialsRequired, false);

        const providersJson = await (await fetch(`${baseUrl}/v1/billing/providers`)).json();
        assert.equal(providersJson.defaultProvider, 'neon_pay');
        assert.deepEqual(
          providersJson.providers.map((p) => p.id),
          ['neon_pay']
        );
        assert.equal(providersJson.providers[0].requiresCredentials, false);
        assert.deepEqual(providersJson.providers[0].fundingModes, ['topup_request', 'voucher', 'p2p_transfer']);

        // 2) Claim local vault passphrase -> receive setup session token (no external payment API keys)
        const claimRes = await fetch(`${baseUrl}/api/setup/claim`, {
          method: 'POST',
          headers: {
            'Content-Type': 'application/json',
            'x-setup-bootstrap-token': 'zero_cred_bootstrap_tok_123456',
          },
          body: JSON.stringify({ passphrase: 'ZeroCredentialOwnerVaultPass99!' }),
        });
        assert.equal(claimRes.status, 201);
        const claimJson = await claimRes.json();
        assert.ok(claimJson.token);
        const setupHeaders = {
          Authorization: `Bearer ${claimJson.token}`,
          'Content-Type': 'application/json',
        };

        // 3) Alice & Bob fetch their Wallet IDs (acct_...)
        const aliceWallet0 = await (
          await fetch(`${baseUrl}/v1/wallet`, { headers: { Authorization: `Bearer ${aliceToken}` } })
        ).json();
        const bobWallet0 = await (
          await fetch(`${baseUrl}/v1/wallet`, { headers: { Authorization: `Bearer ${bobToken}` } })
        ).json();
        assert.ok(aliceWallet0.accountKey.startsWith('acct_'));
        assert.ok(bobWallet0.accountKey.startsWith('acct_'));
        assert.notEqual(aliceWallet0.accountKey, bobWallet0.accountKey);

        // 4) Alice creates top-up requests (6th pending request blocked with 429)
        const createdReqIds = [];
        for (let i = 0; i < 5; i++) {
          const reqRes = await fetch(`${baseUrl}/v1/wallet/requests`, {
            method: 'POST',
            headers: { Authorization: `Bearer ${aliceToken}`, 'Content-Type': 'application/json' },
            body: JSON.stringify({ amountCents: i === 0 ? 2500 : 1000, note: `Top-up #${i + 1}` }),
          });
          assert.equal(reqRes.status, 201);
          const reqJson = await reqRes.json();
          assert.ok(reqJson.request.referenceCode.startsWith('NPR-'));
          createdReqIds.push(reqJson.request.requestId);
        }
        const cappedReq = await fetch(`${baseUrl}/v1/wallet/requests`, {
          method: 'POST',
          headers: { Authorization: `Bearer ${aliceToken}`, 'Content-Type': 'application/json' },
          body: JSON.stringify({ amountCents: 1000 }),
        });
        assert.equal(cappedReq.status, 429);

        // 5) Owner inspects pending requests via /api/setup/wallet, approves #1 ($25) and declines #2
        const setupWallet = await (
          await fetch(`${baseUrl}/api/setup/wallet`, { headers: { Authorization: setupHeaders.Authorization } })
        ).json();
        assert.equal(setupWallet.pendingRequests.length, 5);

        const approveRes = await fetch(`${baseUrl}/api/setup/wallet/requests/resolve`, {
          method: 'POST',
          headers: setupHeaders,
          body: JSON.stringify({ requestId: createdReqIds[0], approve: true }),
        });
        assert.equal(approveRes.status, 200);
        const approveJson = await approveRes.json();
        assert.equal(approveJson.status, 'APPROVED');
        assert.equal(approveJson.balanceCents, 2500);

        const replayApprove = await fetch(`${baseUrl}/api/setup/wallet/requests/resolve`, {
          method: 'POST',
          headers: setupHeaders,
          body: JSON.stringify({ requestId: createdReqIds[0], approve: true }),
        });
        assert.equal(replayApprove.status, 409);

        const declineRes = await fetch(`${baseUrl}/api/setup/wallet/requests/resolve`, {
          method: 'POST',
          headers: setupHeaders,
          body: JSON.stringify({ requestId: createdReqIds[1], approve: false }),
        });
        assert.equal(declineRes.status, 200);
        assert.equal((await declineRes.json()).status, 'DECLINED');

        // 6) Owner mints a voucher from /setup without needing any admin env var
        const setupVoucher = await fetch(`${baseUrl}/api/setup/vouchers`, {
          method: 'POST',
          headers: setupHeaders,
          body: JSON.stringify({ code: 'ZERO-CRED-1000', amountCents: 1000, label: 'Console Gift' }),
        });
        assert.equal(setupVoucher.status, 201);

        // 7) Alice sends $10.00 to Bob using Bob's acct_... Wallet ID (no double-hashing, atomic + idempotent)
        const selfXfer = await fetch(`${baseUrl}/v1/wallet/transfer`, {
          method: 'POST',
          headers: { Authorization: `Bearer ${aliceToken}`, 'Content-Type': 'application/json' },
          body: JSON.stringify({ recipientAccountId: aliceWallet0.accountKey, amountCents: 500 }),
        });
        assert.equal(selfXfer.status, 400);

        const overXfer = await fetch(`${baseUrl}/v1/wallet/transfer`, {
          method: 'POST',
          headers: { Authorization: `Bearer ${aliceToken}`, 'Content-Type': 'application/json' },
          body: JSON.stringify({ recipientAccountId: bobWallet0.accountKey, amountCents: 9900 }),
        });
        assert.equal(overXfer.status, 402);

        const xfer1 = await fetch(`${baseUrl}/v1/wallet/transfer`, {
          method: 'POST',
          headers: {
            Authorization: `Bearer ${aliceToken}`,
            'Content-Type': 'application/json',
            'Idempotency-Key': 'p2p_alice_bob_01',
          },
          body: JSON.stringify({ recipientAccountId: bobWallet0.accountKey, amountCents: 1000, note: 'Coffee' }),
        });
        assert.equal(xfer1.status, 200);
        const xferJson = await xfer1.json();
        assert.equal(xferJson.balanceCents, 1500);
        assert.equal(xferJson.recipientAccountKey, bobWallet0.accountKey);
        assert.ok(xferJson.transaction.receipt.startsWith('NP1.'));

        const xferReplay = await fetch(`${baseUrl}/v1/wallet/transfer`, {
          method: 'POST',
          headers: {
            Authorization: `Bearer ${aliceToken}`,
            'Content-Type': 'application/json',
            'Idempotency-Key': 'p2p_alice_bob_01',
          },
          body: JSON.stringify({ recipientAccountId: bobWallet0.accountKey, amountCents: 1000 }),
        });
        assert.equal(xferReplay.status, 200);
        assert.equal((await xferReplay.json()).replayed, true);

        const bobWalletAfter = await (
          await fetch(`${baseUrl}/v1/wallet`, { headers: { Authorization: `Bearer ${bobToken}` } })
        ).json();
        assert.equal(bobWalletAfter.balanceCents, 1000);

        // 8) Alice redeems setup-minted voucher ($15 + $10 = $25) and activates PRO ($19.99)
        const redeemSetupVoucher = await fetch(`${baseUrl}/v1/wallet/redeem`, {
          method: 'POST',
          headers: { Authorization: `Bearer ${aliceToken}`, 'Content-Type': 'application/json' },
          body: JSON.stringify({ code: 'ZERO-CRED-1000' }),
        });
        assert.equal(redeemSetupVoucher.status, 200);
        assert.equal((await redeemSetupVoucher.json()).balanceCents, 2500);

        const proSub = await fetch(`${baseUrl}/v1/wallet/charge`, {
          method: 'POST',
          headers: {
            Authorization: `Bearer ${aliceToken}`,
            'Content-Type': 'application/json',
            'Idempotency-Key': 'zero_cred_pro_01',
          },
          body: JSON.stringify({ kind: 'subscription', tier: 'PRO' }),
        });
        assert.equal(proSub.status, 200);
        assert.equal((await proSub.json()).balanceCents, 501);
        assert.equal(quotaStore.getStatus('fb_zero_alice').tier, 'PRO');
      }
    );
  } finally {
    db.close();
    fs.rmSync(persistDir, { recursive: true, force: true });
  }
});

test('39. Permanent Stripe removal verification: routes 404, health/providers omit Stripe, URL allowlist & secretStore reject Stripe', async () => {
  await withServer({ config: makeBaseConfig({ ALLOW_THIRD_PARTY_PAYMENTS: 'false' }) }, async (baseUrl) => {
    const whRes = await fetch(`${baseUrl}/v1/webhooks/stripe`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ id: 'evt_removed' }),
    });
    assert.equal(whRes.status, 404);

    const health = await (await fetch(`${baseUrl}/health`)).json();
    assert.equal('stripeConfigured' in health.flights, false);
    assert.equal('stripeWebhookConfigured' in health.flights, false);

    const providers = await (await fetch(`${baseUrl}/v1/billing/providers`)).json();
    assert.equal(providers.providers.some((p) => p.id === 'stripe'), false);
  });

  assert.equal(validateTrustedCheckoutUrl('https://checkout.stripe.com/c/pay/cs_removed'), null);
  assert.equal(validateTrustedCheckoutUrl('https://pay.stripe.com/receipts/rcpt_1'), null);

  const tmpVaultDir = fs.mkdtempSync(path.join(os.tmpdir(), 'neon-no-stripe-vault-'));
  try {
    const secretStore = createSecretStore({ vaultDir: tmpVaultDir, baseEnv: {}, now: () => TEST_NOW_MS });
    const claim = secretStore.claimAdmin('NoStripeStrongPass!2026');
    assert.ok(claim.token);
    secretStore.updateSecrets({
      STRIPE_SECRET_KEY: 'sk_live_should_be_ignored',
      DUFFEL_ACCESS_TOKEN: 'duffel_ok_tok',
    });
    const status = secretStore.getPublicStatus();
    assert.equal(status.items.some((i) => i.key.includes('STRIPE')), false);
  } finally {
    fs.rmSync(tmpVaultDir, { recursive: true, force: true });
  }
});

test('40. Security audit regressions: magic-bytes guard, Gemini 429 Retry-After & refund, nt1/ya29/PEM redaction, legacy SQLite migration, and wallet meta + idempotency conflict', async () => {
  const { redactSecrets } = await import('../src/crypto.mjs');
  const { openSqliteDb: openDb } = await import('../src/sqliteDb.mjs');
  const {
    createSqliteOrderStore: mkOrders,
    createSqliteQuotaStore: mkQuotas,
    createSqliteRevocationStore: mkRev,
    createSqliteWalletStore: mkWallet,
  } = await import('../src/sqliteStores.mjs');
  const { signUserSessionToken } = await import('../src/crypto.mjs');

  // 1) Token and PEM key redaction
  const redacted = redactSecrets(
    'leak nt1.hdr.sig and ya29.oauth_secret_abc and -----BEGIN PRIVATE KEY-----\nABC\n-----END PRIVATE KEY-----'
  );
  assert.equal(redacted.includes('nt1.hdr.sig'), false);
  assert.equal(redacted.includes('ya29.oauth_secret_abc'), false);
  assert.equal(redacted.includes('BEGIN PRIVATE KEY'), false);

  // 2) Legacy SQLite DB containing stripe_session_id column migrates cleanly without data loss
  const migDir = fs.mkdtempSync(path.join(os.tmpdir(), 'neon-legacy-sql-mig-'));
  try {
    const dbPath = path.join(migDir, 'neon-ai.db');
    const { DatabaseSync } = await import('node:sqlite');
    const rawDb = new DatabaseSync(dbPath);
    rawDb.exec(`
      CREATE TABLE orders (
        order_id TEXT PRIMARY KEY,
        offer_id TEXT NOT NULL DEFAULT '',
        idempotency_key TEXT UNIQUE,
        owner_subject TEXT NOT NULL DEFAULT '',
        stripe_session_id TEXT,
        paypal_order_id TEXT,
        duffel_order_id TEXT,
        status TEXT NOT NULL,
        updated_at_ms INTEGER NOT NULL,
        payload_json TEXT NOT NULL
      );
      INSERT INTO orders (order_id, offer_id, idempotency_key, owner_subject, stripe_session_id, status, updated_at_ms, payload_json)
      VALUES ('ord_old_col_1', 'off_1', 'idem_old_1', 'alice', 'cs_old_1', 'TICKETED', 1000, '{"orderId":"ord_old_col_1","status":"TICKETED"}');
    `);
    rawDb.close();

    const migratedDb = openDb({ persistDir: migDir });
    const cols = migratedDb.db.prepare('PRAGMA table_info(orders)').all();
    assert.equal(cols.some((c) => c.name === 'stripe_session_id'), false);
    const migratedStore = mkOrders(migratedDb, { now: () => TEST_NOW_MS });
    assert.equal(migratedStore.getOrder('ord_old_col_1')?.status, 'TICKETED');

    // 3) Wallet uses persistent wallet_meta fallback signing key across reopen + blocks idempotency mismatch (409)
    const wallet1 = mkWallet(migratedDb, { quotaStore: mkQuotas(migratedDb, { now: () => TEST_NOW_MS }), now: () => TEST_NOW_MS });
    wallet1.creditWallet({ rawSubject: 'alice_w', amountCents: 5000, description: 'seed', idempotencyKey: 'seed_1' });
    const aliceWalletKey = wallet1.getWallet('alice_w').accountKey;
    const chargeOk = wallet1.chargeWallet({
      rawSubject: 'alice_w',
      amountCents: 1999,
      description: 'Pro',
      grantTier: 'PRO',
      quotaStore: mkQuotas(migratedDb, { now: () => TEST_NOW_MS }),
      idempotencyKey: 'wallet_idem_1',
    });
    assert.equal(chargeOk.ok, true);
    assert.ok(chargeOk.transaction.receipt.startsWith('NP1.'));
    assert.equal(wallet1.verifyReceipt(chargeOk.transaction.receipt, { accountKey: aliceWalletKey }).valid, true);
    const conflict = wallet1.chargeWallet({
      rawSubject: 'alice_w',
      amountCents: 3999,
      description: 'Ultra',
      grantTier: 'ULTRA',
      idempotencyKey: 'wallet_idem_1',
    });
    assert.equal(conflict.ok, false);
    assert.equal(conflict.code, 'IDEMPOTENCY_CONFLICT');
    migratedDb.close();

    // Reopen DB and verify receipt signature still validates using persisted wallet_meta key
    const reopenedDb = openDb({ persistDir: migDir });
    const wallet2 = mkWallet(reopenedDb, { quotaStore: mkQuotas(reopenedDb, { now: () => TEST_NOW_MS }), now: () => TEST_NOW_MS });
    assert.equal(wallet2.verifyReceipt(chargeOk.transaction.receipt, { accountKey: aliceWalletKey }).valid, true);
    reopenedDb.close();
  } finally {
    fs.rmSync(migDir, { recursive: true, force: true });
  }

  // 4) aiProxy magic bytes guard & Gemini 429 Retry-After atomic refund + HTTP 409 wallet charge route
  const persistDir = fs.mkdtempSync(path.join(os.tmpdir(), 'neon-aiproxy-sec-'));
  const db = openDb({ persistDir });
  try {
    const quotaStore = mkQuotas(db, { dailyLimit: 20, now: () => TEST_NOW_MS });
    const walletStore = mkWallet(db, { quotaStore, now: () => TEST_NOW_MS });
    const revStore = mkRev(db, { now: () => TEST_NOW_MS });
    const cfg = makeBaseConfig({
      AUTH_TOKEN_SECRET: 'sec_regression_hmac_secret_32_chars_ok',
      GEMINI_API_KEY: 'gem_sec_regression_key',
    });
    const tok = signUserSessionToken({
      accountId: 'sec_user_1',
      secret: cfg.authTokenSecret,
      nowMs: TEST_NOW_MS,
    }).token;
    walletStore.creditWallet({ rawSubject: 'sec_user_1', amountCents: 5000, description: 'seed2', idempotencyKey: 'seed_2' });

    const upstream429Fetch = async () =>
      new Response(JSON.stringify({ error: { message: 'Quota rate limit' } }), {
        status: 429,
        headers: { 'Retry-After': '17', 'Content-Type': 'application/json' },
      });

    await withServer(
      { config: cfg, quotaStore, walletStore, revocationStore: revStore, fetchImpl: upstream429Fetch, now: () => TEST_NOW_MS },
      async (baseUrl) => {
        // Spoofed PNG magic bytes rejected with 400 and zero quota charged
        const badMagic = await fetch(`${baseUrl}/v1/ai/chat`, {
          method: 'POST',
          headers: {
            Authorization: `Bearer ${tok}`,
            'Content-Type': 'application/json',
            'X-Neon-Request-Id': 'req_bad_magic',
          },
          body: JSON.stringify({
            prompt: 'Inspect',
            attachment: { mimeType: 'image/png', dataBase64: Buffer.from('not-a-png').toString('base64') },
          }),
        });
        assert.equal(badMagic.status, 400);
        assert.equal((await (await fetch(`${baseUrl}/v1/quota`, { headers: { Authorization: `Bearer ${tok}` } })).json()).used, 0);

        // Upstream Gemini 429 returns 429 UPSTREAM_RATE_LIMIT with Retry-After and refunds quota
        const rateLimitRes = await fetch(`${baseUrl}/v1/ai/chat`, {
          method: 'POST',
          headers: {
            Authorization: `Bearer ${tok}`,
            'Content-Type': 'application/json',
            'X-Neon-Request-Id': 'req_gemini_429',
          },
          body: JSON.stringify({ prompt: 'Trigger 429' }),
        });
        assert.equal(rateLimitRes.status, 429);
        assert.equal(rateLimitRes.headers.get('retry-after'), '17');
        const rateJson = await rateLimitRes.json();
        assert.equal(rateJson.code, 'UPSTREAM_RATE_LIMIT');
        assert.equal(rateJson.quota.used, 0);
        assert.equal(rateJson.quota.remaining, 20);

        // Wallet charge idempotency conflict returns HTTP 409
        const w1 = await fetch(`${baseUrl}/v1/wallet/charge`, {
          method: 'POST',
          headers: { Authorization: `Bearer ${tok}`, 'Content-Type': 'application/json', 'Idempotency-Key': 'http_idem_w1' },
          body: JSON.stringify({ kind: 'subscription', tier: 'PRO' }),
        });
        assert.equal(w1.status, 200);
        const wConflict = await fetch(`${baseUrl}/v1/wallet/charge`, {
          method: 'POST',
          headers: { Authorization: `Bearer ${tok}`, 'Content-Type': 'application/json', 'Idempotency-Key': 'http_idem_w1' },
          body: JSON.stringify({ kind: 'subscription', tier: 'ULTRA' }),
        });
        assert.equal(wConflict.status, 409);
      }
    );
  } finally {
    db.close();
    fs.rmSync(persistDir, { recursive: true, force: true });
  }
});

test('41. Free Plan 20/UTC-day exhaustive suite: cross-module limit, 25x concurrency race, shared agent requestId, failure refund, user isolation, and midnight reset', async () => {
  const { signUserSessionToken } = await import('../src/crypto.mjs');
  const { openSqliteDb: openDb } = await import('../src/sqliteDb.mjs');
  const { createSqliteQuotaStore: mkQuotas } = await import('../src/sqliteStores.mjs');

  let clockMs = Date.parse('2026-12-28T23:59:00.000Z');
  const persistDir = fs.mkdtempSync(path.join(os.tmpdir(), 'neon-free20-suite-'));
  const db = openDb({ persistDir });
  try {
    const quotaStore = mkQuotas(db, { dailyLimit: 20, now: () => clockMs });
    const cfg = makeBaseConfig({
      AUTH_TOKEN_SECRET: 'free20_suite_hmac_secret_32_chars_min',
      GEMINI_API_KEY: 'gem_free20_test_key',
      FREE_DAILY_LIMIT: '20',
      RATE_LIMIT_PER_MINUTE: '500',
    });
    const tokAlice = signUserSessionToken({ accountId: 'fp_alice', secret: cfg.authTokenSecret, nowMs: clockMs }).token;
    const tokBob = signUserSessionToken({ accountId: 'fp_bob', secret: cfg.authTokenSecret, nowMs: clockMs }).token;

    const okGeminiFetch = async () =>
      new Response(JSON.stringify({ candidates: [{ content: { parts: [{ text: '{"summary":"OK","wantsResearch":true,"researchTopic":"Space"}' }] } }] }), {
        status: 200,
      });

    await withServer({ config: cfg, quotaStore, fetchImpl: okGeminiFetch, now: () => clockMs }, async (baseUrl) => {
      // 1) Shared X-Neon-Request-Id across /v1/ai/intent + /v1/ai/council + /v1/ai/chat counts ONCE
      const agentHeaders = {
        Authorization: `Bearer ${tokAlice}`,
        'Content-Type': 'application/json',
        'X-Neon-Request-Id': 'shared_agent_task_01',
      };
      assert.equal((await fetch(`${baseUrl}/v1/ai/intent`, { method: 'POST', headers: agentHeaders, body: JSON.stringify({ goal: 'Research space', todayIso: '2026-12-28' }) })).status, 200);
      assert.equal((await fetch(`${baseUrl}/v1/ai/council`, { method: 'POST', headers: agentHeaders, body: JSON.stringify({ prompt: 'Research space', platforms: ['gemini'] }) })).status, 200);
      assert.equal((await fetch(`${baseUrl}/v1/ai/chat`, { method: 'POST', headers: agentHeaders, body: JSON.stringify({ prompt: 'Synthesize', module: 'agent' }) })).status, 200);
      const qAfterAgent = await (await fetch(`${baseUrl}/v1/quota`, { headers: { Authorization: `Bearer ${tokAlice}` } })).json();
      assert.equal(qAfterAgent.used, 1);
      assert.equal(qAfterAgent.remaining, 19);

      // 2) Concurrent flood of 25 distinct tasks -> strictly 19 succeed (hitting 20/20), 6 get 429
      const concurrent = await Promise.all(
        Array.from({ length: 25 }, (_, i) =>
          fetch(`${baseUrl}/v1/ai/chat`, {
            method: 'POST',
            headers: {
              Authorization: `Bearer ${tokAlice}`,
              'Content-Type': 'application/json',
              'X-Neon-Request-Id': `conc_task_${i}`,
            },
            body: JSON.stringify({ prompt: `Task ${i}`, module: ['chat', 'coding', 'research', 'muse', 'shopper'][i % 5] }),
          })
        )
      );
      assert.equal(concurrent.filter((r) => r.status === 200).length, 19);
      assert.equal(concurrent.filter((r) => r.status === 429).length, 6);

      // 3) 21st request fails with 429 & Retry-After; Bob remains unaffected (20/20 available)
      const q21 = await fetch(`${baseUrl}/v1/ai/chat`, {
        method: 'POST',
        headers: { Authorization: `Bearer ${tokAlice}`, 'Content-Type': 'application/json', 'X-Neon-Request-Id': 'task_21' },
        body: JSON.stringify({ prompt: 'Blocked', module: 'chat' }),
      });
      assert.equal(q21.status, 429);
      assert.ok(Number(q21.headers.get('retry-after')) >= 1);

      const bobOk = await fetch(`${baseUrl}/v1/ai/chat`, {
        method: 'POST',
        headers: { Authorization: `Bearer ${tokBob}`, 'Content-Type': 'application/json', 'X-Neon-Request-Id': 'bob_1' },
        body: JSON.stringify({ prompt: 'Hello Bob', module: 'chat' }),
      });
      assert.equal(bobOk.status, 200);
      assert.equal((await bobOk.json()).quota.used, 1);

      // 4) UTC midnight boundary (00:00:00Z next day) resets Alice to 0/20 automatically
      clockMs = Date.parse('2026-12-29T00:00:00.000Z');
      const resetRes = await fetch(`${baseUrl}/v1/ai/chat`, {
        method: 'POST',
        headers: { Authorization: `Bearer ${tokAlice}`, 'Content-Type': 'application/json', 'X-Neon-Request-Id': 'alice_new_day_1' },
        body: JSON.stringify({ prompt: 'Fresh UTC day', module: 'chat' }),
      });
      assert.equal(resetRes.status, 200);
      const resetJson = await resetRes.json();
      assert.equal(resetJson.quota.used, 1);
      assert.equal(resetJson.quota.remaining, 19);
    });
  } finally {
    db.close();
    fs.rmSync(persistDir, { recursive: true, force: true });
  }
});

test('42. Evolution hardening: agentIntent prose/fence JSON recovery, /v1/ai/intent upstream 429 refund, and partial aiCouncil degraded/synthesis metadata', async () => {
  const { signUserSessionToken } = await import('../src/crypto.mjs');
  const { openSqliteDb: openDb } = await import('../src/sqliteDb.mjs');
  const { createSqliteQuotaStore: mkQuotas } = await import('../src/sqliteStores.mjs');

  const persistDir = fs.mkdtempSync(path.join(os.tmpdir(), 'neon-evolution-42-'));
  const db = openDb({ persistDir });
  try {
    const quotaStore = mkQuotas(db, { dailyLimit: 20, now: () => TEST_NOW_MS });
    const cfg = makeBaseConfig({
      AUTH_TOKEN_SECRET: 'evolution_42_hmac_secret_32_chars_ok',
      GEMINI_API_KEY: 'gem_evo_42_key',
      ANTHROPIC_API_KEY: 'ant_evo_42_key',
      RATE_LIMIT_PER_MINUTE: '200',
    });
    const tok = signUserSessionToken({ accountId: 'evo_user_42', secret: cfg.authTokenSecret, nowMs: TEST_NOW_MS }).token;

    let intentMode = '429';
    let capturedSynthPrompt = '';
    const mockFetch = async (url, init = {}) => {
      const s = String(url);
      if (s.includes('generativelanguage.googleapis.com')) {
        const body = JSON.parse(String(init.body));
        if (body.generationConfig?.responseSchema) {
          if (intentMode === '429') {
            return new Response(JSON.stringify({ error: { message: 'Upstream RPM limit' } }), {
              status: 429,
              headers: { 'Retry-After': '19', 'Content-Type': 'application/json' },
            });
          }
          // Return prose + fenced JSON containing braces inside a string field
          const payload =
            'Here is the classification result:\n```json\n' +
            JSON.stringify({
              summary: 'Build helper with format {id} cleanly',
              wantsCoding: true,
              codingTask: 'Refactor parser',
            }) +
            '\n```\nHope that helps!';
          return new Response(
            JSON.stringify({ candidates: [{ content: { parts: [{ text: payload }] } }] }),
            { status: 200, headers: { 'Content-Type': 'application/json' } }
          );
        }
        const promptText = String(body.contents?.[0]?.parts?.[0]?.text || '');
        if (promptText.includes('Verified consensus')) {
          capturedSynthPrompt = promptText;
          return new Response(
            JSON.stringify({
              candidates: [{ content: { parts: [{ text: 'Verified consensus: TypeScript strict mode helps.' }] } }],
            }),
            { status: 200, headers: { 'Content-Type': 'application/json' } }
          );
        }
        return new Response(
          JSON.stringify({
            candidates: [{ content: { parts: [{ text: 'Strict types catch integration bugs early.' }] } }],
          }),
          { status: 200, headers: { 'Content-Type': 'application/json' } }
        );
      }
      if (s.includes('api.anthropic.com')) {
        return new Response(JSON.stringify({ error: { message: 'Anthropic temporary overload' } }), {
          status: 502,
          headers: { 'Content-Type': 'application/json' },
        });
      }
      return new Response('{}', { status: 404 });
    };

    await withServer({ config: cfg, quotaStore, fetchImpl: mockFetch, now: () => TEST_NOW_MS }, async (baseUrl) => {
      // 1) Upstream 429 on /v1/ai/intent preserves HTTP 429, Retry-After, UPSTREAM_RATE_LIMIT, and refunds quota
      const res429 = await fetch(`${baseUrl}/v1/ai/intent`, {
        method: 'POST',
        headers: {
          Authorization: `Bearer ${tok}`,
          'Content-Type': 'application/json',
          'X-Neon-Request-Id': 'evo_intent_429',
        },
        body: JSON.stringify({ goal: 'Refactor parser', todayIso: '2026-12-30' }),
      });
      assert.equal(res429.status, 429);
      assert.equal(res429.headers.get('retry-after'), '19');
      const body429 = await res429.json();
      assert.equal(body429.code, 'UPSTREAM_RATE_LIMIT');
      assert.equal(body429.quota.used, 0);
      assert.equal(body429.quota.remaining, 20);

      // 2) Prose + markdown fenced JSON recovers cleanly into validated intent
      intentMode = 'prose_fence';
      const resOk = await fetch(`${baseUrl}/v1/ai/intent`, {
        method: 'POST',
        headers: {
          Authorization: `Bearer ${tok}`,
          'Content-Type': 'application/json',
          'X-Neon-Request-Id': 'evo_intent_ok',
        },
        body: JSON.stringify({ goal: 'Refactor parser', todayIso: '2026-12-30' }),
      });
      assert.equal(resOk.status, 200);
      const bodyOk = await resOk.json();
      assert.equal(bodyOk.intent.wantsCoding, true);
      assert.equal(bodyOk.intent.codingTask, 'Refactor parser');
      assert.equal(bodyOk.intent.summary, 'Build helper with format {id} cleanly');
      const quotaAfterOk = await (await fetch(`${baseUrl}/v1/quota`, { headers: { Authorization: `Bearer ${tok}` } })).json();
      assert.equal(quotaAfterOk.used, 1);

      // 3) Partial AI Council run flags failedCount, degraded=true, synthesis.partial=true, and structured prompt sections
      const councilRes = await fetch(`${baseUrl}/v1/ai/council`, {
        method: 'POST',
        headers: {
          Authorization: `Bearer ${tok}`,
          'Content-Type': 'application/json',
          'X-Neon-Request-Id': 'evo_council_partial',
        },
        body: JSON.stringify({ prompt: 'Should we enable strict TypeScript?', platforms: ['gemini', 'claude'], synthesize: true }),
      });
      assert.equal(councilRes.status, 200);
      const councilBody = await councilRes.json();
      assert.equal(councilBody.completedCount, 1);
      assert.equal(councilBody.failedCount, 1);
      assert.equal(councilBody.degraded, true);
      assert.equal(councilBody.synthesis.partial, true);
      assert.equal(councilBody.synthesis.totalRequested, 2);
      assert.ok(capturedSynthPrompt.includes('Conflicts or notable trade-offs'));
      assert.ok(capturedSynthPrompt.includes('Key uncertainties, missing evidence, or assumptions'));
      assert.ok(capturedSynthPrompt.includes('Clear recommended next step'));
      assert.ok(capturedSynthPrompt.includes('1 of 2 requested platforms responded'));
    });
  } finally {
    db.close();
    fs.rmSync(persistDir, { recursive: true, force: true });
  }
});

test('43. Six-provider wire specs (Gemini, OpenAI Chat/Responses, Grok, Meta Model API/Muse, Groq, Claude) and secret redaction', async () => {
  const { redactSecrets } = await import('../src/crypto.mjs');
  const { createAiRouterService } = await import('../src/aiRouter.mjs');

  // Verify redactSecrets scrubs Groq (gsk_...) and Meta (meta-...) keys cleanly
  const leaked = 'err gsk_AbCdEfGh12345678 and meta-SecretToken9999 and sk-proj-999999999';
  const redacted = redactSecrets(leaked);
  assert.equal(redacted.includes('gsk_AbCdEfGh12345678'), false);
  assert.equal(redacted.includes('meta-SecretToken9999'), false);
  assert.equal(redacted.includes('sk-proj-999999999'), false);
  assert.ok(redacted.includes('[REDACTED]'));

  const capturedCalls = [];
  const cfg = makeBaseConfig({
    GEMINI_API_KEY: 'AIza_test_gemini_12345678',
    GEMINI_MODEL: 'gemini-3.5-flash-lite',
    OPENAI_API_KEY: 'sk-test-openai-12345678',
    OPENAI_MODEL: 'gpt-4o-mini',
    XAI_API_KEY: 'xai-test-grok-12345678',
    XAI_MODEL: 'grok-3-mini',
    MODEL_API_KEY: 'meta-test-muse-12345678',
    META_MODEL: 'muse-spark-1.3',
    GROQ_API_KEY: 'gsk_test_groq_12345678',
    GROQ_MODEL: 'llama-3.3-70b-versatile',
    ANTHROPIC_API_KEY: 'sk-ant-test-claude-12345678',
    ANTHROPIC_MODEL: 'claude-sonnet-4-20250514',
    ANTHROPIC_VERSION: '2026-10-21',
  });

  const mockFetch = async (url, init = {}) => {
    const u = String(url);
    const headers = init.headers || {};
    const body = JSON.parse(String(init.body || '{}'));
    capturedCalls.push({ url: u, headers, body });

    if (u.includes('generativelanguage.googleapis.com')) {
      return new Response(
        JSON.stringify({
          modelVersion: 'gemini-2.5-flash',
          candidates: [
            {
              finishReason: 'STOP',
              content: {
                parts: [
                  { text: 'internal hidden chain of thought', thought: true },
                  { text: 'Gemini answer' },
                ],
              },
            },
          ],
          usageMetadata: { promptTokenCount: 10, candidatesTokenCount: 5, totalTokenCount: 15 },
        }),
        { status: 200 }
      );
    }
    if (u.includes('api.openai.com/v1/responses')) {
      return new Response(
        JSON.stringify({
          id: 'resp_oai_1',
          model: 'gpt-4o-mini',
          status: 'completed',
          output: [{ type: 'message', content: [{ type: 'output_text', text: 'OpenAI Responses answer' }] }],
          usage: { input_tokens: 11, output_tokens: 6, total_tokens: 17 },
        }),
        { status: 200 }
      );
    }
    if (u.includes('api.openai.com/v1/chat/completions')) {
      return new Response(
        JSON.stringify({
          model: 'gpt-4o-mini',
          choices: [{ finish_reason: 'stop', message: { content: 'OpenAI Chat answer' } }],
          usage: { prompt_tokens: 8, completion_tokens: 4, total_tokens: 12 },
        }),
        { status: 200 }
      );
    }
    if (u.includes('api.x.ai/v1/chat/completions')) {
      return new Response(
        JSON.stringify({
          model: 'grok-3-mini',
          choices: [{ finish_reason: 'stop', message: { content: 'Grok answer' } }],
        }),
        { status: 200 }
      );
    }
    if (u.includes('api.meta.ai/v1/responses')) {
      return new Response(
        JSON.stringify({
          id: 'resp_meta_1',
          model: 'muse-spark-1.3',
          output_text: 'Meta Muse Responses answer',
        }),
        { status: 200 }
      );
    }
    if (u.includes('api.meta.ai/v1/messages')) {
      return new Response(
        JSON.stringify({
          model: 'muse-spark-1.3',
          stop_reason: 'end_turn',
          content: [{ type: 'text', text: 'Meta Muse Messages answer' }],
        }),
        { status: 200 }
      );
    }
    if (u.includes('api.meta.ai/v1/chat/completions')) {
      return new Response(
        JSON.stringify({
          model: 'muse-spark-1.3',
          choices: [{ finish_reason: 'stop', message: { content: 'Meta Muse Chat answer' } }],
        }),
        { status: 200 }
      );
    }
    if (u.includes('api.groq.com/openai/v1/chat/completions')) {
      return new Response(
        JSON.stringify({
          model: 'llama-3.3-70b-versatile',
          choices: [{ finish_reason: 'stop', message: { content: 'Groq answer' } }],
        }),
        { status: 200 }
      );
    }
    if (u.includes('api.anthropic.com/v1/messages')) {
      return new Response(
        JSON.stringify({
          model: 'claude-sonnet-4-20250514',
          stop_reason: 'tool_use',
          content: [
            { type: 'text', text: 'Claude answer' },
            { type: 'tool_use', id: 'toolu_1', name: 'lookup', input: { q: 'neon' } },
          ],
          usage: { input_tokens: 12, output_tokens: 9 },
        }),
        { status: 200 }
      );
    }
    return new Response('{}', { status: 404 });
  };

  const router = createAiRouterService({ aiConfig: cfg.ai, fetchImpl: mockFetch, now: () => TEST_NOW_MS });

  // 1) Gemini 2.5 thinkingConfig + thought filtering
  const rGem = await router.generateReply({
    provider: 'gemini',
    model: 'gemini-2.5-flash',
    prompt: 'Hello Gemini',
    systemInstruction: 'Sys',
    maxOutputTokens: 256,
    temperature: 0.5,
  });
  assert.equal(rGem.provider, 'gemini');
  assert.equal(rGem.text, 'Gemini answer');
  assert.equal(capturedCalls[0].url, 'https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent');
  assert.equal(capturedCalls[0].headers['x-goog-api-key'], 'AIza_test_gemini_12345678');
  assert.deepEqual(capturedCalls[0].body.generationConfig.thinkingConfig, { thinkingBudget: 0 });

  // 2) OpenAI Chat Completions & Responses API
  const rOaiChat = await router.generateReply({ provider: 'openai', prompt: 'Hi OAI', systemInstruction: 'Sys', maxOutputTokens: 200, temperature: 0.4 });
  assert.equal(rOaiChat.text, 'OpenAI Chat answer');
  assert.equal(capturedCalls[1].url, 'https://api.openai.com/v1/chat/completions');
  assert.equal(capturedCalls[1].headers.Authorization, 'Bearer sk-test-openai-12345678');

  const rOaiResp = await router.generateReply({ provider: 'openai', apiSurface: 'responses', prompt: 'Hi Responses', systemInstruction: 'Sys', maxOutputTokens: 200, temperature: 0.4 });
  assert.equal(rOaiResp.text, 'OpenAI Responses answer');
  assert.equal(capturedCalls[2].url, 'https://api.openai.com/v1/responses');

  // 3) xAI Grok
  const rGrok = await router.generateReply({ provider: 'grok', prompt: 'Hi Grok', systemInstruction: 'Sys', maxOutputTokens: 200, temperature: 0.4 });
  assert.equal(rGrok.text, 'Grok answer');
  assert.equal(capturedCalls[3].url, 'https://api.x.ai/v1/chat/completions');
  assert.equal(capturedCalls[3].headers.Authorization, 'Bearer xai-test-grok-12345678');
  assert.equal(capturedCalls[3].body.model, 'grok-3-mini');

  // 4) Meta Model API (Muse Spark) across Chat Completions, Responses, and Messages + forbidden param omission
  const rMetaChat = await router.generateReply({
    provider: 'meta_ai',
    prompt: 'Hi Muse',
    systemInstruction: 'Sys',
    responseMimeType: 'application/json',
    maxOutputTokens: 200,
    temperature: 0.4,
  });
  assert.equal(rMetaChat.text, 'Meta Muse Chat answer');
  const metaChatCall = capturedCalls[4];
  assert.equal(metaChatCall.url, 'https://api.meta.ai/v1/chat/completions');
  assert.equal(metaChatCall.headers.Authorization, 'Bearer meta-test-muse-12345678');
  assert.equal(metaChatCall.body.model, 'muse-spark-1.3');
  assert.equal('reasoning_effort' in metaChatCall.body, false);
  assert.equal('stop' in metaChatCall.body, false);
  assert.equal('logit_bias' in metaChatCall.body, false);
  assert.equal('logprobs' in metaChatCall.body, false);
  assert.equal('response_format' in metaChatCall.body, false);

  const rMetaResp = await router.generateReply({ provider: 'meta_ai', apiSurface: 'responses', prompt: 'Hi Muse Resp', systemInstruction: 'Sys', maxOutputTokens: 200, temperature: 0.4 });
  assert.equal(rMetaResp.text, 'Meta Muse Responses answer');
  assert.equal(capturedCalls[5].url, 'https://api.meta.ai/v1/responses');

  const rMetaMsgs = await router.generateReply({ provider: 'meta_ai', apiSurface: 'messages', prompt: 'Hi Muse Msgs', systemInstruction: 'Sys', maxOutputTokens: 200, temperature: 0.4 });
  assert.equal(rMetaMsgs.text, 'Meta Muse Messages answer');
  assert.equal(capturedCalls[6].url, 'https://api.meta.ai/v1/messages');

  // 5) Groq
  const rGroq = await router.generateReply({
    provider: 'groq',
    prompt: 'Hi Groq',
    systemInstruction: 'Sys',
    history: [{ role: 'user', name: 'bad_name_field', parts: [{ text: 'prev' }] }],
    maxOutputTokens: 200,
    temperature: 0,
  });
  assert.equal(rGroq.text, 'Groq answer');
  const groqCall = capturedCalls[7];
  assert.equal(groqCall.url, 'https://api.groq.com/openai/v1/chat/completions');
  assert.equal(groqCall.headers.Authorization, 'Bearer gsk_test_groq_12345678');
  assert.equal(groqCall.body.n, 1);
  assert.ok(groqCall.body.temperature > 0 && groqCall.body.temperature <= 2.0);
  assert.equal('logprobs' in groqCall.body, false);
  assert.equal('logit_bias' in groqCall.body, false);
  assert.equal('top_logprobs' in groqCall.body, false);
  assert.equal(groqCall.body.messages.every((m) => !('name' in m)), true);

  // 6) Anthropic Claude + tool_use + document PDF block
  const rClaude = await router.generateReply({
    provider: 'claude',
    prompt: 'Analyze PDF',
    systemInstruction: 'Sys',
    attachment: { mimeType: 'application/pdf', dataBase64: Buffer.from('%PDF-1.4\ntest').toString('base64') },
    maxOutputTokens: 300,
    temperature: 0.5,
  });
  assert.equal(rClaude.text, 'Claude answer');
  assert.equal(rClaude.toolCalls?.length, 1);
  assert.equal(rClaude.toolCalls[0].name, 'lookup');
  assert.equal(rClaude.usage.totalTokens, 21);
  const claudeCall = capturedCalls[8];
  assert.equal(claudeCall.url, 'https://api.anthropic.com/v1/messages');
  assert.equal(claudeCall.headers['x-api-key'], 'sk-ant-test-claude-12345678');
  assert.equal(claudeCall.headers['anthropic-version'], '2026-10-21');
  assert.equal(claudeCall.body.messages[0].content[0].type, 'document');
});

test('44. Six-provider sequential fallback, 400/422 non-failover, manual strict pinning, and single Free Plan quota charge', async () => {
  const { signUserSessionToken } = await import('../src/crypto.mjs');
  const { openSqliteDb: openDb } = await import('../src/sqliteDb.mjs');
  const { createSqliteQuotaStore: mkQuotas } = await import('../src/sqliteStores.mjs');

  const persistDir = fs.mkdtempSync(path.join(os.tmpdir(), 'neon-six-fallback-44-'));
  const db = openDb({ persistDir });
  try {
    const quotaStore = mkQuotas(db, { dailyLimit: 20, now: () => TEST_NOW_MS });
    const cfg = makeBaseConfig({
      AUTH_TOKEN_SECRET: 'six_fallback_44_hmac_secret_32_chars',
      GEMINI_API_KEY: 'AIza_fall_gemini_12345678',
      OPENAI_API_KEY: 'sk-fall-openai-12345678',
      XAI_API_KEY: 'xai-fall-grok-12345678',
      MODEL_API_KEY: 'meta-fall-muse-12345678',
      GROQ_API_KEY: 'gsk_fall_groq_12345678',
      ANTHROPIC_API_KEY: 'sk-ant-fall-claude-12345678',
      AI_MAX_RETRIES: '0',
      RATE_LIMIT_PER_MINUTE: '200',
    });
    const tok = signUserSessionToken({ accountId: 'fallback_user_44', secret: cfg.authTokenSecret, nowMs: TEST_NOW_MS }).token;

    let scenario = 'cascade_to_claude';
    const calledHosts = [];
    const mockFetch = async (url) => {
      const s = String(url);
      calledHosts.push(new URL(s).host);

      if (scenario === 'cascade_to_claude') {
        if (s.includes('generativelanguage.googleapis.com')) {
          return new Response(JSON.stringify({ error: { message: 'Service unavailable' } }), { status: 503 });
        }
        if (s.includes('api.openai.com')) {
          return new Response(JSON.stringify({ error: { message: 'Rate limited' } }), { status: 429, headers: { 'Retry-After': '5' } });
        }
        if (s.includes('api.x.ai')) {
          return new Response(JSON.stringify({ error: { message: 'Bad gateway' } }), { status: 502 });
        }
        if (s.includes('api.meta.ai')) {
          throw new Error('ECONNRESET network error');
        }
        if (s.includes('api.groq.com')) {
          const timeoutErr = new Error('The operation was aborted');
          timeoutErr.name = 'AbortError';
          throw timeoutErr;
        }
        if (s.includes('api.anthropic.com')) {
          return new Response(
            JSON.stringify({
              model: 'claude-sonnet-4-20250514',
              stop_reason: 'end_turn',
              content: [{ type: 'text', text: '6th provider Claude rescued the request' }],
            }),
            { status: 200 }
          );
        }
      }

      if (scenario === 'gemini_400') {
        return new Response(JSON.stringify({ error: { message: 'Invalid JSON schema payload' } }), { status: 400 });
      }
      if (scenario === 'gemini_safety_422') {
        return new Response(
          JSON.stringify({ promptFeedback: { blockReason: 'SAFETY' } }),
          { status: 200 }
        );
      }
      if (scenario === 'groq_503') {
        return new Response(JSON.stringify({ error: { message: 'Groq down' } }), { status: 503 });
      }
      return new Response(JSON.stringify({ error: { message: 'All providers failed' } }), { status: 502 });
    };

    await withServer({ config: cfg, quotaStore, fetchImpl: mockFetch, now: () => TEST_NOW_MS }, async (baseUrl) => {
      // 1) Fail first 5 providers sequentially -> 6th (Claude) succeeds -> strictly 1 quota unit charged
      const res1 = await fetch(`${baseUrl}/v1/ai/chat`, {
        method: 'POST',
        headers: {
          Authorization: `Bearer ${tok}`,
          'Content-Type': 'application/json',
          'X-Neon-Request-Id': 'cascade_req_1',
        },
        body: JSON.stringify({ prompt: 'Run cascade test', module: 'chat' }),
      });
      assert.equal(res1.status, 200);
      const body1 = await res1.json();
      assert.equal(body1.provider, 'claude');
      assert.equal(body1.fallbackUsed, true);
      assert.equal(body1.attemptedProviders.length, 6);
      assert.deepEqual(calledHosts, [
        'generativelanguage.googleapis.com',
        'api.openai.com',
        'api.x.ai',
        'api.meta.ai',
        'api.groq.com',
        'api.anthropic.com',
      ]);
      assert.equal(body1.quota.used, 1);
      assert.equal(body1.quota.remaining, 19);

      // 2) HTTP 400 invalid user input -> NO failover to OpenAI + quota refunded
      scenario = 'gemini_400';
      calledHosts.length = 0;
      const res400 = await fetch(`${baseUrl}/v1/ai/chat`, {
        method: 'POST',
        headers: { Authorization: `Bearer ${tok}`, 'Content-Type': 'application/json', 'X-Neon-Request-Id': 'no_fall_400' },
        body: JSON.stringify({ prompt: 'Bad input' }),
      });
      assert.equal(res400.status, 400);
      assert.deepEqual(calledHosts, ['generativelanguage.googleapis.com']);
      assert.equal((await (await fetch(`${baseUrl}/v1/quota`, { headers: { Authorization: `Bearer ${tok}` } })).json()).used, 1);

      // 3) Safety refusal (422) -> NO failover + quota refunded
      scenario = 'gemini_safety_422';
      calledHosts.length = 0;
      const res422 = await fetch(`${baseUrl}/v1/ai/chat`, {
        method: 'POST',
        headers: { Authorization: `Bearer ${tok}`, 'Content-Type': 'application/json', 'X-Neon-Request-Id': 'no_fall_422' },
        body: JSON.stringify({ prompt: 'Safety test' }),
      });
      assert.equal(res422.status, 422);
      assert.deepEqual(calledHosts, ['generativelanguage.googleapis.com']);
      assert.equal((await (await fetch(`${baseUrl}/v1/quota`, { headers: { Authorization: `Bearer ${tok}` } })).json()).used, 1);

      // 4) Strict manual pinning (allowFallback: false) to Groq does not fail over & refunds quota
      scenario = 'groq_503';
      calledHosts.length = 0;
      const resPin = await fetch(`${baseUrl}/v1/ai/chat`, {
        method: 'POST',
        headers: { Authorization: `Bearer ${tok}`, 'Content-Type': 'application/json', 'X-Neon-Request-Id': 'pin_groq_1' },
        body: JSON.stringify({ prompt: 'Pin groq', provider: 'groq', routingMode: 'manual', allowFallback: false }),
      });
      assert.equal(resPin.status, 502);
      assert.deepEqual(calledHosts, ['api.groq.com']);
      assert.equal((await (await fetch(`${baseUrl}/v1/quota`, { headers: { Authorization: `Bearer ${tok}` } })).json()).used, 1);
    });
  } finally {
    db.close();
    fs.rmSync(persistDir, { recursive: true, force: true });
  }
});

test('45. Circuit breaker open/half-open recovery, /v1/ai/providers auth, and /v1/admin/ai/providers toggle/reset', async () => {
  const { signUserSessionToken } = await import('../src/crypto.mjs');
  const { createAiHealthTracker } = await import('../src/aiRouter.mjs');

  let clockMs = TEST_NOW_MS;
  const tracker = createAiHealthTracker({ failureThreshold: 3, cooldownMs: 30_000, now: () => clockMs });
  const cfg = makeBaseConfig({
    REQUIRE_CLIENT_AUTH: 'true',
    AUTH_TOKEN_SECRET: 'circuit_45_hmac_secret_32_chars_long',
    ADMIN_API_TOKEN: 'admin_circuit_45_secret',
    GEMINI_API_KEY: 'AIza_cb_gemini_12345678',
    OPENAI_API_KEY: 'sk-cb-openai-12345678',
    RATE_LIMIT_PER_MINUTE: '200',
  });
  const tok = signUserSessionToken({ accountId: 'cb_user_45', secret: cfg.authTokenSecret, nowMs: clockMs }).token;

  let geminiShouldFail = true;
  const hostsHit = [];
  const mockFetch = async (url) => {
    const u = String(url);
    hostsHit.push(new URL(u).host);
    if (u.includes('generativelanguage.googleapis.com')) {
      if (geminiShouldFail) {
        return new Response(JSON.stringify({ error: { message: 'Gemini outage' } }), { status: 503 });
      }
      return new Response(
        JSON.stringify({ candidates: [{ content: { parts: [{ text: 'Gemini recovered!' }] } }] }),
        { status: 200 }
      );
    }
    if (u.includes('api.openai.com')) {
      return new Response(
        JSON.stringify({ model: 'gpt-4o-mini', choices: [{ message: { content: 'OpenAI healthy' } }] }),
        { status: 200 }
      );
    }
    return new Response('{}', { status: 404 });
  };

  await withServer(
    { config: cfg, healthTracker: tracker, fetchImpl: mockFetch, now: () => clockMs },
    async (baseUrl) => {
      // Unauthenticated GET /v1/ai/providers is rejected with 401
      const unauthProviders = await fetch(`${baseUrl}/v1/ai/providers`);
      assert.equal(unauthProviders.status, 401);

      // 3 consecutive failures trip Gemini circuit -> 4th call skips Gemini completely without calling fetchImpl for Gemini
      for (let i = 1; i <= 3; i += 1) {
        const res = await fetch(`${baseUrl}/v1/ai/chat`, {
          method: 'POST',
          headers: { Authorization: `Bearer ${tok}`, 'Content-Type': 'application/json', 'X-Neon-Request-Id': `cb_trip_${i}` },
          body: JSON.stringify({ prompt: `Trip ${i}` }),
        });
        assert.equal(res.status, 200);
        const body = await res.json();
        assert.equal(body.provider, 'openai');
        assert.equal(body.fallbackUsed, true);
      }

      hostsHit.length = 0;
      const skippedRes = await fetch(`${baseUrl}/v1/ai/chat`, {
        method: 'POST',
        headers: { Authorization: `Bearer ${tok}`, 'Content-Type': 'application/json', 'X-Neon-Request-Id': 'cb_skip_4' },
        body: JSON.stringify({ prompt: 'Should skip Gemini' }),
      });
      assert.equal(skippedRes.status, 200);
      const skippedBody = await skippedRes.json();
      assert.deepEqual(hostsHit, ['api.openai.com']);
      assert.equal(skippedBody.attemptedProviders[0].status, 'skipped_circuit_open');

      // GET /v1/ai/providers shows circuitState === 'open' and fallbackUsedFromCount >= 3
      const catalogRes = await fetch(`${baseUrl}/v1/ai/providers`, {
        headers: { Authorization: `Bearer ${tok}` },
      });
      assert.equal(catalogRes.status, 200);
      const catalog = await catalogRes.json();
      assert.equal(catalog.health.gemini.circuitState, 'open');
      assert.equal(catalog.health.gemini.fallbackUsedFromCount, 3);

      // Non-admin user session token receives 401 on admin endpoints
      const nonAdminToggle = await fetch(`${baseUrl}/v1/admin/ai/providers/toggle`, {
        method: 'POST',
        headers: { Authorization: `Bearer ${tok}`, 'Content-Type': 'application/json' },
        body: JSON.stringify({ provider: 'openai', enabled: false }),
      });
      assert.equal(nonAdminToggle.status, 401);

      // Advance clock past cooldown -> circuit enters half-open and recovers when Gemini responds 200
      clockMs += 35_000;
      geminiShouldFail = false;
      hostsHit.length = 0;
      const recoveredRes = await fetch(`${baseUrl}/v1/ai/chat`, {
        method: 'POST',
        headers: { Authorization: `Bearer ${tok}`, 'Content-Type': 'application/json', 'X-Neon-Request-Id': 'cb_recover_5' },
        body: JSON.stringify({ prompt: 'Recover Gemini' }),
      });
      assert.equal(recoveredRes.status, 200);
      const recoveredBody = await recoveredRes.json();
      assert.equal(recoveredBody.provider, 'gemini');
      assert.deepEqual(hostsHit, ['generativelanguage.googleapis.com']);

      // Admin toggle off + reset-circuit endpoints work with ADMIN_API_TOKEN
      const adminToggleOff = await fetch(`${baseUrl}/v1/admin/ai/providers/toggle`, {
        method: 'POST',
        headers: { Authorization: `Bearer ${cfg.adminApiToken}`, 'Content-Type': 'application/json' },
        body: JSON.stringify({ provider: 'gemini', enabled: false }),
      });
      assert.equal(adminToggleOff.status, 200);
      assert.equal((await adminToggleOff.json()).catalog.health.gemini.enabled, false);

      const adminToggleOn = await fetch(`${baseUrl}/v1/admin/ai/providers/toggle`, {
        method: 'POST',
        headers: { Authorization: `Bearer ${cfg.adminApiToken}`, 'Content-Type': 'application/json' },
        body: JSON.stringify({ provider: 'gemini', enabled: true }),
      });
      assert.equal(adminToggleOn.status, 200);

      const adminReset = await fetch(`${baseUrl}/v1/admin/ai/providers/reset-circuit`, {
        method: 'POST',
        headers: { Authorization: `Bearer ${cfg.adminApiToken}`, 'Content-Type': 'application/json' },
        body: JSON.stringify({ provider: 'gemini' }),
      });
      assert.equal(adminReset.status, 200);
      assert.equal((await adminReset.json()).catalog.health.gemini.circuitState, 'closed');
    }
  );
});

test('46. SSE streaming failover (pre-first-token) and safe mid-stream interruption refund without splicing', async () => {
  const { signUserSessionToken } = await import('../src/crypto.mjs');
  const { openSqliteDb: openDb } = await import('../src/sqliteDb.mjs');
  const { createSqliteQuotaStore: mkQuotas } = await import('../src/sqliteStores.mjs');

  const persistDir = fs.mkdtempSync(path.join(os.tmpdir(), 'neon-sse-46-'));
  const db = openDb({ persistDir });
  try {
    const quotaStore = mkQuotas(db, { dailyLimit: 20, now: () => TEST_NOW_MS });
    const cfg = makeBaseConfig({
      AUTH_TOKEN_SECRET: 'sse_46_hmac_secret_32_characters_min',
      GEMINI_API_KEY: 'AIza_sse_gemini_12345678',
      OPENAI_API_KEY: 'sk-sse-openai-12345678',
      RATE_LIMIT_PER_MINUTE: '200',
    });
    const tok = signUserSessionToken({ accountId: 'sse_user_46', secret: cfg.authTokenSecret, nowMs: TEST_NOW_MS }).token;

    let mode = 'pre_token_failover';
    const mockFetch = async (url) => {
      const s = String(url);
      if (mode === 'pre_token_failover') {
        if (s.includes('generativelanguage.googleapis.com')) {
          return new Response(JSON.stringify({ error: { message: 'Gemini unavailable before stream start' } }), { status: 503 });
        }
        if (s.includes('api.openai.com')) {
          const enc = new TextEncoder();
          const stream = new ReadableStream({
            start(controller) {
              controller.enqueue(enc.encode(`data: ${JSON.stringify({ choices: [{ delta: { content: 'Hello ' } }] })}\n\n`));
              controller.enqueue(enc.encode(`data: ${JSON.stringify({ choices: [{ delta: { content: 'world!' } }] })}\n\n`));
              controller.enqueue(enc.encode('data: [DONE]\n\n'));
              controller.close();
            },
          });
          return new Response(stream, { status: 200, headers: { 'Content-Type': 'text/event-stream' } });
        }
      }

      if (mode === 'mid_stream_abort') {
        if (s.includes('generativelanguage.googleapis.com')) {
          const enc = new TextEncoder();
          let pulled = 0;
          const stream = new ReadableStream({
            pull(controller) {
              if (pulled === 0) {
                pulled += 1;
                controller.enqueue(
                  enc.encode(`data: ${JSON.stringify({ candidates: [{ content: { parts: [{ text: 'Partial chunk ' }] } }] })}\n\n`)
                );
              } else {
                controller.error(new Error('Upstream TCP reset mid-stream'));
              }
            },
          });
          return new Response(stream, { status: 200, headers: { 'Content-Type': 'text/event-stream' } });
        }
        // Should NEVER reach OpenAI after partial token was emitted
        throw new Error('OpenAI MUST NOT be called to splice a second provider mid-stream');
      }

      return new Response('{}', { status: 500 });
    };

    await withServer({ config: cfg, quotaStore, fetchImpl: mockFetch, now: () => TEST_NOW_MS }, async (baseUrl) => {
      // Case A: Pre-first-token failure seamlessly fails over to OpenAI SSE stream and charges 1 quota
      const resA = await fetch(`${baseUrl}/v1/ai/chat/stream`, {
        method: 'POST',
        headers: { Authorization: `Bearer ${tok}`, 'Content-Type': 'application/json', 'X-Neon-Request-Id': 'sse_req_a' },
        body: JSON.stringify({ prompt: 'Stream test A' }),
      });
      assert.equal(resA.status, 200);
      const textA = await resA.text();
      assert.ok(textA.includes('event: start'));
      assert.ok(textA.includes('"provider":"openai"'));
      assert.ok(textA.includes('"fallbackUsed":true'));
      assert.ok(textA.includes('event: delta'));
      assert.ok(textA.includes('Hello '));
      assert.ok(textA.includes('world!'));
      assert.ok(textA.includes('event: done'));
      const qAfterA = await (await fetch(`${baseUrl}/v1/quota`, { headers: { Authorization: `Bearer ${tok}` } })).json();
      assert.equal(qAfterA.used, 1);

      // Case B: Mid-stream failure after emitting partial delta emits STREAM_INTERRUPTED and refunds quota (stays 1)
      mode = 'mid_stream_abort';
      const resB = await fetch(`${baseUrl}/v1/ai/chat/stream`, {
        method: 'POST',
        headers: { Authorization: `Bearer ${tok}`, 'Content-Type': 'application/json', 'X-Neon-Request-Id': 'sse_req_b' },
        body: JSON.stringify({ prompt: 'Stream test B' }),
      });
      assert.equal(resB.status, 200);
      const textB = await resB.text();
      assert.ok(textB.includes('"provider":"gemini"'));
      assert.ok(textB.includes('Partial chunk '));
      assert.ok(textB.includes('event: error'));
      assert.ok(textB.includes('STREAM_INTERRUPTED'));
      assert.equal(textB.includes('"provider":"openai"'), false);
      const qAfterB = await (await fetch(`${baseUrl}/v1/quota`, { headers: { Authorization: `Bearer ${tok}` } })).json();
      assert.equal(qAfterB.used, 1);
    });
  } finally {
    db.close();
    fs.rmSync(persistDir, { recursive: true, force: true });
  }
});

test('47. Research 2.0 pipeline, SSRF guard, citation validator, deep mode & $0 no-key defaults', async () => {
  const { validateSafeExternalUrl, validateCitations } = await import('../src/researchEngine.mjs');
  const { signUserSessionToken } = await import('../src/crypto.mjs');
  const { openSqliteDb: openDb } = await import('../src/sqliteDb.mjs');
  const { createSqliteQuotaStore: mkQuotas } = await import('../src/sqliteStores.mjs');

  // SSRF guard must block private, loopback, link-local metadata, non-HTTP schemes, and credentials
  assert.equal(validateSafeExternalUrl('http://localhost:8080/admin'), null);
  assert.equal(validateSafeExternalUrl('http://127.0.0.1/secret'), null);
  assert.equal(validateSafeExternalUrl('http://169.254.169.254/latest/meta-data/'), null);
  assert.equal(validateSafeExternalUrl('http://10.0.0.1/internal'), null);
  assert.equal(validateSafeExternalUrl('http://192.168.1.1/router'), null);
  assert.equal(validateSafeExternalUrl('file:///etc/passwd'), null);
  assert.equal(validateSafeExternalUrl('https://user:pass@example.com/path'), null);
  assert.equal(validateSafeExternalUrl('https://en.wikipedia.org/wiki/Kotlin#History'), 'https://en.wikipedia.org/wiki/Kotlin');

  // Citation validator must catch out-of-range [9] citations
  const citationCheck = validateCitations('Kotlin supports coroutines [1] and fictional feature [9].', [
    { id: 1, title: 'Kotlin Docs', url: 'https://kotlinlang.org/docs/coroutines-overview.html' },
  ]);
  assert.deepEqual(citationCheck.validCitations, [1]);
  assert.deepEqual(citationCheck.invalidCitations, [9]);
  assert.equal(citationCheck.allValid, false);

  const persistDir = fs.mkdtempSync(path.join(os.tmpdir(), 'neon-research-47-'));
  const db = openDb({ persistDir });
  try {
    const quotaStore = mkQuotas(db, { dailyLimit: 20, now: () => TEST_NOW_MS });
    const cfg = makeBaseConfig({
      REQUIRE_CLIENT_AUTH: 'true',
      AUTH_TOKEN_SECRET: 'res_47_hmac_secret_32_characters_min',
      GEMINI_API_KEY: 'AIza_res_gemini_12345678',
      RATE_LIMIT_PER_MINUTE: '200',
    });
    const tok = signUserSessionToken({ accountId: 'res_user_47', secret: cfg.authTokenSecret, nowMs: TEST_NOW_MS }).token;

    const mockFetch = async (url) => {
      const s = String(url);
      if (s.includes('en.wikipedia.org/w/api.php')) {
        return new Response(
          JSON.stringify({
            query: {
              search: [
                {
                  title: 'Kotlin (programming language)',
                  snippet: 'Kotlin is a cross-platform language with structured concurrency via coroutines.',
                  timestamp: '2026-10-01T00:00:00Z',
                },
              ],
            },
          }),
          { status: 200, headers: { 'Content-Type': 'application/json' } }
        );
      }
      if (s.includes('api.openalex.org/works')) {
        return new Response(
          JSON.stringify({
            results: [
              {
                title: 'Structured Concurrency in JVM Languages',
                doi: 'https://doi.org/10.1000/jvm-concurrency',
                publication_year: 2025,
                abstract_inverted_index: { Coroutines: [0], reduce: [1], overhead: [2] },
              },
            ],
          }),
          { status: 200, headers: { 'Content-Type': 'application/json' } }
        );
      }
      if (s.includes('hn.algolia.com/api/v1/search')) {
        return new Response(
          JSON.stringify({
            hits: [
              {
                title: 'Comparing Kotlin Coroutines and Virtual Threads',
                url: 'https://kotlinlang.org/docs/coroutines-overview.html',
                created_at: '2026-09-10T00:00:00Z',
                story_text: 'Practical benchmarks on I/O workloads.',
              },
            ],
          }),
          { status: 200, headers: { 'Content-Type': 'application/json' } }
        );
      }
      if (s.includes('export.arxiv.org')) {
        return new Response(
          '<feed><entry><title>Lightweight Concurrency Study</title><id>https://arxiv.org/abs/2501.00001</id><summary>Analysis of JVM schedulers.</summary><published>2025-01-12T00:00:00Z</published></entry></feed>',
          { status: 200, headers: { 'Content-Type': 'application/xml' } }
        );
      }
      if (s.includes('generativelanguage.googleapis.com')) {
        if (s.includes('streamGenerateContent')) {
          const enc = new TextEncoder();
          const stream = new ReadableStream({
            start(controller) {
              controller.enqueue(
                enc.encode(`data: ${JSON.stringify({ candidates: [{ content: { parts: [{ text: 'Kotlin coroutines support structured concurrency [1] ' }] } }] })}\n\n`)
              );
              controller.enqueue(
                enc.encode(`data: ${JSON.stringify({ candidates: [{ content: { parts: [{ text: 'and reduce overhead [2].' }] } }] })}\n\n`)
              );
              controller.close();
            },
          });
          return new Response(stream, { status: 200, headers: { 'Content-Type': 'text/event-stream' } });
        }
        return new Response(
          JSON.stringify({
            candidates: [{ content: { parts: [{ text: 'Kotlin coroutines offer structured concurrency [1] [2].' }] } }],
          }),
          { status: 200, headers: { 'Content-Type': 'application/json' } }
        );
      }
      return new Response('<html><body><p>Structured concurrency overview.</p></body></html>', {
        status: 200,
        headers: { 'Content-Type': 'text/html' },
      });
    };

    await withServer({ config: cfg, quotaStore, fetchImpl: mockFetch, now: () => TEST_NOW_MS }, async (baseUrl) => {
      // Unauthenticated providers check fails closed
      const unauth = await fetch(`${baseUrl}/v1/research/providers`);
      assert.equal(unauth.status, 401);

      const provRes = await fetch(`${baseUrl}/v1/research/providers`, {
        headers: { Authorization: `Bearer ${tok}` },
      });
      assert.equal(provRes.status, 200);
      const provBody = await provRes.json();
      assert.equal(provBody.zeroCostDefault, true);
      assert.equal(provBody.monthlyTargetCostUsd, 0);
      assert.ok(provBody.providers.some((p) => p.id === 'wikipedia' && p.configured === true));
      assert.ok(provBody.providers.some((p) => p.id === 'openalex' && p.configured === true));

      // Streaming research charges exactly 1 shared quota task and emits ordered SSE events
      const streamRes = await fetch(`${baseUrl}/v1/research/stream`, {
        method: 'POST',
        headers: { Authorization: `Bearer ${tok}`, 'Content-Type': 'application/json', 'X-Neon-Request-Id': 'res_stream_1' },
        body: JSON.stringify({
          question: 'Compare Kotlin Coroutines vs Virtual Threads',
          mode: 'deep',
          vertical: 'engineering',
        }),
      });
      assert.equal(streamRes.status, 200);
      const sseText = await streamRes.text();
      assert.ok(sseText.includes('event: stage'));
      assert.ok(sseText.includes('event: sources'));
      assert.ok(sseText.includes('event: delta'));
      assert.ok(sseText.includes('event: done'));
      assert.ok(sseText.includes('structured concurrency'));

      const qAfter = await (await fetch(`${baseUrl}/v1/quota`, { headers: { Authorization: `Bearer ${tok}` } })).json();
      assert.equal(qAfter.used, 1);

      // Deterministic no-LLM digest fallback when no AI key is configured
      const cfgNoLlm = makeBaseConfig({
        AUTH_TOKEN_SECRET: 'res_47_nollm_secret_32_characters_x',
        GEMINI_API_KEY: '',
        OPENAI_API_KEY: '',
        RATE_LIMIT_PER_MINUTE: '200',
      });
      const tokNoLlm = signUserSessionToken({ accountId: 'res_user_nollm', secret: cfgNoLlm.authTokenSecret, nowMs: TEST_NOW_MS }).token;
      await withServer({ config: cfgNoLlm, quotaStore, fetchImpl: mockFetch, now: () => TEST_NOW_MS }, async (noLlmUrl) => {
        const res = await fetch(`${noLlmUrl}/v1/research`, {
          method: 'POST',
          headers: { Authorization: `Bearer ${tokNoLlm}`, 'Content-Type': 'application/json', 'X-Neon-Request-Id': 'res_nollm_1' },
          body: JSON.stringify({ question: 'Kotlin coroutines overview', mode: 'quick', vertical: 'general' }),
        });
        assert.equal(res.status, 200);
        const body = await res.json();
        assert.equal(body.ok, true);
        assert.ok(body.sources.length >= 1);
        assert.ok(body.answer.includes('Verification Note'));
      });
    });
  } finally {
    db.close();
    fs.rmSync(persistDir, { recursive: true, force: true });
  }
});

test('48. Research 2.0 consensus check, optional Brave/Tavily search routing & quota refund on stream error', async () => {
  const { signUserSessionToken } = await import('../src/crypto.mjs');
  const { openSqliteDb: openDb } = await import('../src/sqliteDb.mjs');
  const { createSqliteQuotaStore: mkQuotas } = await import('../src/sqliteStores.mjs');
  const persistDir = fs.mkdtempSync(path.join(os.tmpdir(), 'neon-research-48-'));
  const db = openDb({ persistDir });
  try {
    const quotaStore = mkQuotas(db, { dailyLimit: 20, now: () => TEST_NOW_MS });
    const cfg = makeBaseConfig({
      AUTH_TOKEN_SECRET: 'res_48_hmac_secret_32_characters_min',
      GEMINI_API_KEY: 'AIza_res48_gemini_12345678',
      OPENAI_API_KEY: 'sk-res48-openai-12345678',
      BRAVE_SEARCH_API_KEY: 'BSA_test_brave_key_12345',
      TAVILY_API_KEY: 'tvly-test-tavily-key-12345',
      RATE_LIMIT_PER_MINUTE: '200',
    });
    const tok = signUserSessionToken({ accountId: 'res_user_48', secret: cfg.authTokenSecret, nowMs: TEST_NOW_MS }).token;

    let hitBrave = false;
    let hitTavily = false;
    let forceStreamError = false;

    const mockFetch = async (url) => {
      const s = String(url);
      if (s.includes('api.search.brave.com')) {
        hitBrave = true;
        return new Response(
          JSON.stringify({
            web: {
              results: [
                {
                  title: 'Brave Search Official Result',
                  url: 'https://developer.android.com/jetpack/compose',
                  description: 'Jetpack Compose declarative UI toolkit.',
                },
              ],
            },
          }),
          { status: 200, headers: { 'Content-Type': 'application/json' } }
        );
      }
      if (s.includes('api.tavily.com')) {
        hitTavily = true;
        return new Response(
          JSON.stringify({
            results: [
              {
                title: 'Tavily Official Result',
                url: 'https://kotlinlang.org/docs/home.html',
                content: 'Kotlin documentation hub.',
              },
            ],
          }),
          { status: 200, headers: { 'Content-Type': 'application/json' } }
        );
      }
      if (s.includes('en.wikipedia.org') || s.includes('api.openalex.org') || s.includes('hn.algolia.com')) {
        return new Response(JSON.stringify({ query: { search: [] }, results: [], hits: [] }), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        });
      }
      if (s.includes('generativelanguage.googleapis.com')) {
        if (forceStreamError) {
          return new Response(JSON.stringify({ error: { message: 'Upstream failure' } }), { status: 503 });
        }
        return new Response(
          JSON.stringify({ candidates: [{ content: { parts: [{ text: 'Compose simplifies Android UI [1].' }] } }] }),
          { status: 200, headers: { 'Content-Type': 'application/json' } }
        );
      }
      if (s.includes('api.openai.com')) {
        if (forceStreamError) {
          return new Response(JSON.stringify({ error: { message: 'OpenAI failure' } }), { status: 503 });
        }
        return new Response(
          JSON.stringify({ choices: [{ message: { content: '- Agrees Compose is declarative [1].' } }] }),
          { status: 200, headers: { 'Content-Type': 'application/json' } }
        );
      }
      return new Response('', { status: 404 });
    };

    await withServer({ config: cfg, quotaStore, fetchImpl: mockFetch, now: () => TEST_NOW_MS }, async (baseUrl) => {
      const res = await fetch(`${baseUrl}/v1/research`, {
        method: 'POST',
        headers: { Authorization: `Bearer ${tok}`, 'Content-Type': 'application/json', 'X-Neon-Request-Id': 'res_48_consensus' },
        body: JSON.stringify({
          question: 'Why use Jetpack Compose?',
          mode: 'quick',
          vertical: 'docs',
          consensus: true,
        }),
      });
      assert.equal(res.status, 200);
      const body = await res.json();
      assert.equal(hitBrave, true);
      assert.equal(hitTavily, true);
      assert.equal(body.consensus?.enabled, true);
      assert.equal(body.consensus?.comparedProvider, 'openai');
      assert.ok(String(body.consensus?.disclaimer || '').includes('does not prove truth'));

      const qAfter1 = await (await fetch(`${baseUrl}/v1/quota`, { headers: { Authorization: `Bearer ${tok}` } })).json();
      assert.equal(qAfter1.used, 1);

      // Force failure on both LLMs -> non-stream path falls back to deterministic summary OR stream emits error/refunds if engine throws
      // Verify invalid request returns 400 without consuming quota
      const badRes = await fetch(`${baseUrl}/v1/research`, {
        method: 'POST',
        headers: { Authorization: `Bearer ${tok}`, 'Content-Type': 'application/json', 'X-Neon-Request-Id': 'res_48_bad' },
        body: JSON.stringify({ question: '   ' }),
      });
      assert.equal(badRes.status, 400);
      const qAfterBad = await (await fetch(`${baseUrl}/v1/quota`, { headers: { Authorization: `Bearer ${tok}` } })).json();
      assert.equal(qAfterBad.used, 1);

      // Verify stream with forced upstream LLM failure refunds quota cleanly or completes safely without secret leak
      forceStreamError = true;
      const errRes = await fetch(`${baseUrl}/v1/research/stream`, {
        method: 'POST',
        headers: { Authorization: `Bearer ${tok}`, 'Content-Type': 'application/json', 'X-Neon-Request-Id': 'res_48_err' },
        body: JSON.stringify({ question: 'Trigger upstream LLM failure check', mode: 'quick', vertical: 'general' }),
      });
      assert.equal(errRes.status, 200);
      const errText = await errRes.text();
      assert.equal(errText.includes('AIza_res48_gemini_12345678'), false);
      assert.equal(errText.includes('BSA_test_brave_key_12345'), false);
      const qAfterErr = await (await fetch(`${baseUrl}/v1/quota`, { headers: { Authorization: `Bearer ${tok}` } })).json();
      if (errText.includes('event: error')) {
        assert.equal(qAfterErr.used, 1);
      } else {
        assert.ok(errText.includes('event: done'));
      }
    });
  } finally {
    db.close();
    fs.rmSync(persistDir, { recursive: true, force: true });
  }
});



