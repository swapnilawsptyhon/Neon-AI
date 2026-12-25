import assert from 'node:assert/strict';
import crypto from 'node:crypto';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import test from 'node:test';
import { loadConfig } from '../src/config.mjs';
import { createSecretStore } from '../src/secretStore.mjs';
import { createApp } from '../src/server.mjs';
import { createOrderStore } from '../src/store.mjs';
import { runLiveSmokeCheck } from '../scripts/smoke-live.mjs';
import {
  validateCheckoutRequest,
  validatePublicHttpsUrl,
  validateSearchRequest,
  validateTrustedCheckoutUrl,
} from '../src/validation.mjs';

const TEST_NOW_MS = Date.parse('2026-12-23T20:00:00.000Z');
const STRIPE_WEBHOOK_SECRET = 'whsec_test_local_signing_secret_123456';
const DUFFEL_WEBHOOK_SECRET = 'duffel_whsec_test_secret_654321';

function signStripe(rawBody, secret = STRIPE_WEBHOOK_SECRET, timestampSec = Math.floor(TEST_NOW_MS / 1000)) {
  const hmac = crypto
    .createHmac('sha256', secret)
    .update(`${timestampSec}.${rawBody}`)
    .digest('hex');
  return `t=${timestampSec},v1=${hmac}`;
}

function makeBaseConfig(overrides = {}) {
  return loadConfig({
    NODE_ENV: 'test',
    PUBLIC_BASE_URL: 'https://api.neonai.example',
    DUFFEL_ACCESS_TOKEN: 'duffel_test_token',
    DUFFEL_WEBHOOK_SECRET,
    STRIPE_SECRET_KEY: 'sk_test_secret',
    STRIPE_WEBHOOK_SECRET,
    ADMIN_API_TOKEN: 'admin_test_token_value',
    APP_RETURN_SCHEME: 'neonai://flights/return',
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
    assert.equal(body.flights.stripeConfigured, true);
    assert.equal(body.flights.stripeWebhookConfigured, true);
    assert.equal(body.aiCouncil.grok, true);
    assert.equal(body.aiCouncil.claude, true);
    assert.equal(body.aiCouncil.chatgpt, false);
    const raw = JSON.stringify(body);
    assert.equal(raw.includes('duffel_test_token'), false);
    assert.equal(raw.includes('sk_test_secret'), false);
    assert.equal(raw.includes('xai_super_secret'), false);
    assert.equal(raw.includes('sk-ant-secret'), false);
    assert.equal(res.headers.get('x-content-type-options'), 'nosniff');
  });
});

test('validatePublicHttpsUrl blocks http, credentials, loopback, private IPs, and IPv4-mapped IPv6', () => {
  assert.ok(validatePublicHttpsUrl('https://checkout.stripe.com/c/pay/cs_test_123'));
  assert.equal(validatePublicHttpsUrl('http://checkout.stripe.com/c/pay/cs_test_123'), null);
  assert.equal(validatePublicHttpsUrl('https://user:pass@example.com/pay'), null);
  assert.equal(validatePublicHttpsUrl('https://localhost:8080/pay'), null);
  assert.equal(validatePublicHttpsUrl('https://127.0.0.1/pay'), null);
  assert.equal(validatePublicHttpsUrl('https://169.254.169.254/latest/meta-data'), null);
  assert.equal(validatePublicHttpsUrl('https://10.0.0.5/pay'), null);
  assert.equal(validatePublicHttpsUrl('https://192.168.1.2/pay'), null);
  assert.equal(validatePublicHttpsUrl('https://[::ffff:127.0.0.1]/pay'), null);
});

test('full end-to-end live flow: search -> checkout (authoritative fare + idempotency) -> signed Stripe webhook -> Duffel ticketing -> PII-scrubbed order lookup', async () => {
  let duffelOrderCalls = 0;
  let stripeSessionCalls = 0;
  let capturedStripeBody = '';
  let capturedDuffelOrderBody = null;

  const stubFetch = async (url, init = {}) => {
    const u = String(url);
    if (u.includes('/air/offer_requests')) {
      return new Response(JSON.stringify({ data: { offers: [makeDuffelOfferFixture()] } }), { status: 200 });
    }
    if (u.includes('/v1/checkout/sessions') && init.method === 'POST') {
      stripeSessionCalls += 1;
      capturedStripeBody = String(init.body || '');
      return new Response(
        JSON.stringify({
          id: 'cs_test_session_001',
          url: 'https://checkout.stripe.com/c/pay/cs_test_session_001',
          expires_at: Math.floor(TEST_NOW_MS / 1000) + 1800,
        }),
        { status: 200 }
      );
    }
    if (u.includes('/v1/checkout/sessions/cs_test_session_001') && init.method === 'GET') {
      return new Response(
        JSON.stringify({
          id: 'cs_test_session_001',
          status: 'complete',
          payment_status: 'paid',
          amount_total: 89050,
          currency: 'usd',
          payment_intent: {
            id: 'pi_test_001',
            status: 'succeeded',
            payment_method: {
              type: 'card',
              card: { brand: 'visa', last4: '4242', wallet: { type: 'google_pay' } },
            },
          },
        }),
        { status: 200 }
      );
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
    assert.ok(capturedStripeBody.includes('unit_amount%5D=89050'));
    assert.ok(capturedStripeBody.includes('currency%5D=usd'));

    // Idempotency replay returns same order without creating a second Stripe session
    const coRes2 = await fetch(`${baseUrl}/v1/flights/checkout`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', 'Idempotency-Key': 'idem-key-flight-001' },
      body: JSON.stringify(checkoutPayload),
    });
    assert.equal(coRes2.status, 200);
    const session2 = await coRes2.json();
    assert.equal(session2.orderId, session1.orderId);
    assert.equal(stripeSessionCalls, 1);

    // 4. Reject unsigned webhook
    const webhookBody = JSON.stringify({
      id: 'evt_stripe_paid_001',
      type: 'checkout.session.completed',
      data: {
        object: {
          id: 'cs_test_session_001',
          payment_status: 'paid',
          amount_total: 89050,
          currency: 'usd',
          metadata: { order_id: session1.orderId, offer_id: 'off_test_sfo_hnd_001' },
        },
      },
    });
    const unsignedRes = await fetch(`${baseUrl}/v1/webhooks/stripe`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: webhookBody,
    });
    assert.equal(unsignedRes.status, 400);

    // 5. Reject expired webhook timestamp
    const staleSig = signStripe(webhookBody, STRIPE_WEBHOOK_SECRET, Math.floor(TEST_NOW_MS / 1000) - 999);
    const staleRes = await fetch(`${baseUrl}/v1/webhooks/stripe`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', 'Stripe-Signature': staleSig },
      body: webhookBody,
    });
    assert.equal(staleRes.status, 400);

    // 6. Accept valid signed Stripe webhook -> issues Duffel order
    const validSig = signStripe(webhookBody);
    const whRes = await fetch(`${baseUrl}/v1/webhooks/stripe`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', 'Stripe-Signature': validSig },
      body: webhookBody,
    });
    assert.equal(whRes.status, 200);
    const whData = await whRes.json();
    assert.equal(whData.status, 'TICKETED');
    assert.equal(duffelOrderCalls, 1);
    assert.equal(capturedDuffelOrderBody.data.passengers[0].title, 'ms');
    assert.equal(capturedDuffelOrderBody.data.passengers[0].gender, 'f');
    assert.equal(capturedDuffelOrderBody.data.payments[0].amount, '890.50');

    // Duplicate webhook replay must NOT double-book Duffel
    const dupRes = await fetch(`${baseUrl}/v1/webhooks/stripe`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', 'Stripe-Signature': validSig },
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
    assert.equal(order.paymentMethodSummary, 'VISA •••• 4242 (google pay)');
    assert.equal(order.checkInUrl, 'https://www.ana.co.jp/en/us/travel-information/check-in/');
    const orderRaw = JSON.stringify(order);
    assert.equal(orderRaw.includes('ada@example.com'), false);
    assert.equal(orderRaw.includes('1992-05-14'), false);
    assert.equal(orderRaw.includes('+14155550199'), false);
    assert.equal(orderRaw.includes('cs_test_session_001'), false);

    // Bad percent encoding returns 400 cleanly
    const badEncodingRes = await fetch(`${baseUrl}/v1/flights/orders/%E0%A4%A`);
    assert.equal(badEncodingRes.status, 400);
  });
});

test('amount mismatch blocks auto-ticketing; transient Duffel failure keeps PAID_ISSUING until admin retry succeeds', async () => {
  let failFirstIssue = true;
  const stubFetch = async (url, init = {}) => {
    const u = String(url);
    if (u.includes('/air/offer_requests')) {
      return new Response(JSON.stringify({ data: { offers: [makeDuffelOfferFixture()] } }), { status: 200 });
    }
    if (u.includes('/v1/checkout/sessions') && init.method === 'POST') {
      return new Response(
        JSON.stringify({ id: 'cs_retry_01', url: 'https://checkout.stripe.com/c/pay/cs_retry_01' }),
        { status: 200 }
      );
    }
    if (u.includes('/v1/checkout/sessions/cs_retry_01')) {
      return new Response(
        JSON.stringify({
          id: 'cs_retry_01',
          status: 'complete',
          payment_status: 'paid',
          amount_total: 89050,
          currency: 'usd',
          payment_intent: { id: 'pi_retry_01', status: 'succeeded' },
          payment_method_types: ['card'],
        }),
        { status: 200 }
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
    const session = await (
      await fetch(`${baseUrl}/v1/flights/checkout`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
          offerId: 'off_test_sfo_hnd_001',
          traveler: { firstName: 'Grace', lastName: 'Hopper', dateOfBirth: '1988-12-09', email: 'grace@example.com', phone: '+14155550100' },
        }),
      })
    ).json();

    // Underpaid webhook must NOT issue ticket
    const underpaidBody = JSON.stringify({
      id: 'evt_underpaid',
      type: 'checkout.session.completed',
      data: { object: { id: 'cs_retry_01', payment_status: 'paid', amount_total: 100, currency: 'usd', metadata: { order_id: session.orderId } } },
    });
    const underpaidRes = await fetch(`${baseUrl}/v1/webhooks/stripe`, {
      method: 'POST',
      headers: { 'Stripe-Signature': signStripe(underpaidBody) },
      body: underpaidBody,
    });
    assert.equal((await underpaidRes.json()).flagged, true);

    // Retry blocked because paid amount doesn't match fare
    const blockedRetry = await fetch(`${baseUrl}/v1/flights/orders/${session.orderId}/retry-issue`, {
      method: 'POST',
      headers: { Authorization: 'Bearer admin_test_token_value' },
    });
    assert.equal(blockedRetry.status, 409);

    // Now simulate valid payment webhook hitting transient Duffel failure
    const paidBody = JSON.stringify({
      id: 'evt_full_paid',
      type: 'checkout.session.completed',
      data: { object: { id: 'cs_retry_01', payment_status: 'paid', amount_total: 89050, currency: 'usd', metadata: { order_id: session.orderId } } },
    });
    const failRes = await fetch(`${baseUrl}/v1/webhooks/stripe`, {
      method: 'POST',
      headers: { 'Stripe-Signature': signStripe(paidBody) },
      body: paidBody,
    });
    assert.equal((await failRes.json()).status, 'PAID_ISSUING');

    // Retry without admin token fails closed
    const unauthRetry = await fetch(`${baseUrl}/v1/flights/orders/${session.orderId}/retry-issue`, { method: 'POST' });
    assert.equal(unauthRetry.status, 401);

    // Admin retry succeeds
    const okRetry = await fetch(`${baseUrl}/v1/flights/orders/${session.orderId}/retry-issue`, {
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

test('webhook and return page verify Stripe actual transaction status before reporting success or ticketing', async () => {
  let providerPaymentState = { status: 'open', payment_status: 'unpaid', amount_total: 89050, currency: 'usd', payment_intent: { id: 'pi_chk_1', status: 'processing' } };
  let duffelOrders = 0;

  const stubFetch = async (url, init = {}) => {
    const u = String(url);
    if (u.includes('/air/offer_requests')) {
      return new Response(JSON.stringify({ data: { offers: [makeDuffelOfferFixture()] } }), { status: 200 });
    }
    if (u.includes('/v1/checkout/sessions') && init.method === 'POST') {
      return new Response(
        JSON.stringify({ id: 'cs_verify_01', url: 'https://checkout.stripe.com/c/pay/cs_verify_01' }),
        { status: 200 }
      );
    }
    if (u.includes('/v1/checkout/sessions/cs_verify_01') && init.method === 'GET') {
      return new Response(JSON.stringify({ id: 'cs_verify_01', ...providerPaymentState }), { status: 200 });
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

    // 1. Return URL with mismatched session_id is rejected
    const mismatchRes = await fetch(`${baseUrl}/v1/flights/checkout/return?order_id=${session.orderId}&session_id=cs_wrong`);
    assert.equal(mismatchRes.status, 400);
    assert.ok((await mismatchRes.text()).includes('Verification Mismatch'));

    // 2. Return URL while Stripe says unpaid MUST NOT claim Payment Received
    const unpaidReturn = await fetch(`${baseUrl}/v1/flights/checkout/return?order_id=${session.orderId}&session_id=cs_verify_01`);
    const unpaidHtml = await unpaidReturn.text();
    assert.equal(unpaidHtml.includes('Payment Verified'), false);
    assert.ok(unpaidHtml.includes('Payment Verification Pending'));

    // 3. Webhook claiming paid while Stripe API says unpaid MUST NOT issue ticket
    const whBody = JSON.stringify({
      id: 'evt_unverified_paid',
      type: 'checkout.session.completed',
      data: { object: { id: 'cs_verify_01', payment_status: 'paid', amount_total: 89050, currency: 'usd', metadata: { order_id: session.orderId } } },
    });
    const whRes = await fetch(`${baseUrl}/v1/webhooks/stripe`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', 'Stripe-Signature': signStripe(whBody) },
      body: whBody,
    });
    const whData = await whRes.json();
    assert.equal(whData.status, 'PENDING_PAYMENT');
    assert.equal(whData.verified, false);
    assert.equal(duffelOrders, 0);

    // 4. Once Stripe actually confirms paid + succeeded, GET order reconciles and tickets
    providerPaymentState = {
      status: 'complete',
      payment_status: 'paid',
      amount_total: 89050,
      currency: 'usd',
      payment_intent: { id: 'pi_chk_1', status: 'succeeded' },
    };
    const reconciled = await (await fetch(`${baseUrl}/v1/flights/orders/${session.orderId}`)).json();
    assert.equal(reconciled.status, 'TICKETED');
    assert.equal(reconciled.paymentVerified, true);
    assert.equal(reconciled.paymentStatus, 'paid');
    assert.equal(reconciled.paymentTransactionId, 'pi_chk_1');
    assert.equal(reconciled.expectedAmountCents, 89050);
    assert.equal(duffelOrders, 1);

    // 5. Return URL now accurately reports Payment Verified & Ticketed
    const paidReturn = await (await fetch(`${baseUrl}/v1/flights/checkout/return?order_id=${session.orderId}&session_id=cs_verify_01`)).text();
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
      stripeSessionId: 'cs_1',
      status: 'TICKETED',
      amountCents: 50000,
      currency: 'USD',
    });
    store1.markEventProcessed('evt_persist_01');

    const store2 = createOrderStore({ persistDir: tmpDir, now: () => TEST_NOW_MS });
    assert.equal(store2.getOrder('ord_persist_01')?.status, 'TICKETED');
    assert.equal(store2.getOrderByStripeSessionId('cs_1')?.orderId, 'ord_persist_01');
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
      assert.equal(health0.flights.stripeConfigured, false);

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
            DUFFEL_ACCESS_TOKEN: 'duffel_vault_plain_should_not_leak',
            STRIPE_SECRET_KEY: 'sk_vault_plain_should_not_leak',
            STRIPE_WEBHOOK_SECRET: 'whsec_vault_plain_should_not_leak',
            OPENAI_API_KEY: 'sk_openai_vault_secret',
          },
        }),
      });
      assert.equal(saveRes.status, 200);

      // Verify plaintext NEVER appears in encrypted vault file or status endpoint
      const encFile = fs.readFileSync(path.join(tmpVaultDir, 'secrets.enc.json'), 'utf8');
      assert.equal(encFile.includes('duffel_vault_plain_should_not_leak'), false);
      assert.equal(encFile.includes('sk_vault_plain_should_not_leak'), false);
      assert.equal(encFile.includes('whsec_vault_plain_should_not_leak'), false);
      const statusJson = await (await fetch(`${baseUrl}/api/setup/status`)).text();
      assert.equal(statusJson.includes('duffel_vault_plain_should_not_leak'), false);

      // Hot-reload reflected immediately on /health
      const health1 = await (await fetch(`${baseUrl}/health`)).json();
      assert.equal(health1.vaultState, 'unlocked');
      assert.equal(health1.flights.duffelConfigured, true);
      assert.equal(health1.flights.stripeConfigured, true);
      assert.equal(health1.flights.stripeWebhookConfigured, true);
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
      assert.equal(healthAfter.flights.stripeConfigured, true);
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
    fs.writeFileSync(path.join(tmpSecretsDir, 'stripe_secret_key'), 'sk_file_key', 'utf8');
    fs.writeFileSync(path.join(tmpSecretsDir, 'STRIPE_WEBHOOK_SECRET'), 'whsec_file_secret', 'utf8');
    const secretStore = createSecretStore({ vaultDir: '', secretFileDirs: [tmpSecretsDir], baseEnv: {} });

    await withServer({ secretStore }, async (baseUrl) => {
      const health = await (await fetch(`${baseUrl}/health`)).json();
      assert.equal(health.flights.duffelConfigured, true);
      assert.equal(health.flights.stripeConfigured, true);
      assert.equal(health.flights.stripeWebhookConfigured, true);

      const status = await (await fetch(`${baseUrl}/api/setup/status`)).json();
      const byKey = Object.fromEntries(status.items.map((i) => [i.key, i]));
      assert.equal(byKey.DUFFEL_ACCESS_TOKEN.source, 'file');
      assert.equal(byKey.STRIPE_SECRET_KEY.source, 'file');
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
    validateTrustedCheckoutUrl('https://checkout.stripe.com/c/pay/cs_test_123'),
    'https://checkout.stripe.com/c/pay/cs_test_123'
  );
  assert.equal(
    validateTrustedCheckoutUrl('https://www.united.com/en/us/book-flight'),
    'https://www.united.com/en/us/book-flight'
  );
  assert.equal(validateTrustedCheckoutUrl('https://evil-stripe.com/pay'), null);
  assert.equal(validateTrustedCheckoutUrl('https://checkout.stripe.com.evil.com/pay'), null);
  assert.equal(validateTrustedCheckoutUrl('https://checkout.stripe.com:8443/pay'), null);
  assert.equal(validateTrustedCheckoutUrl('http://checkout.stripe.com/pay'), null);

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
    { config: makeBaseConfig({ FOOTBALL_DATA_API_KEY: '', BACKEND_CLIENT_TOKEN: 'fb_tok' }) },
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
      assert.equal(report.passed, 6);
      assert.equal(report.total, 8);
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


