import { validatePublicHttpsUrl, validateTrustedCheckoutUrl } from './validation.mjs';

export function createStripeClient({ config, fetchImpl = globalThis.fetch, timeoutMs = 15_000 }) {
  const isConfigured = Boolean(config.secretKey);

  async function requestForm(method, path, params, idempotencyKey = '') {
    if (!isConfigured) {
      const err = new Error('Stripe secret key is not configured on the server.');
      err.code = 'NOT_CONFIGURED';
      err.statusCode = 503;
      throw err;
    }
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), timeoutMs);
    try {
      const headers = {
        Authorization: `Bearer ${config.secretKey}`,
        Accept: 'application/json',
        ...(idempotencyKey ? { 'Idempotency-Key': idempotencyKey } : {}),
      };
      let body;
      if (params) {
        headers['Content-Type'] = 'application/x-www-form-urlencoded';
        body = params.toString();
      }
      const response = await fetchImpl(`${config.baseUrl}${path}`, {
        method,
        signal: controller.signal,
        headers,
        ...(body ? { body } : {}),
      });
      const text = await response.text();
      let parsed = null;
      try {
        parsed = text ? JSON.parse(text) : null;
      } catch {
        parsed = null;
      }
      if (!response.ok) {
        const msg =
          parsed?.error?.message || `Stripe API request failed (HTTP ${response.status}).`;
        const err = new Error(msg);
        err.statusCode = response.status >= 400 && response.status < 500 ? 400 : 502;
        err.upstreamStatus = response.status;
        throw err;
      }
      return parsed;
    } catch (err) {
      if (err?.name === 'AbortError') {
        const timeoutErr = new Error('Stripe API request timed out.');
        timeoutErr.statusCode = 504;
        throw timeoutErr;
      }
      throw err;
    } finally {
      clearTimeout(timer);
    }
  }

  async function createCheckoutSession({
    orderId,
    offer,
    traveler,
    publicBaseUrl,
    idempotencyKey,
  }) {
    const cleanBase = String(publicBaseUrl || '').trim().replace(/\/+$/, '');
    if (!validatePublicHttpsUrl(cleanBase)) {
      const err = new Error(
        'PUBLIC_BASE_URL must be configured as a public HTTPS URL before creating live Stripe Checkout sessions.'
      );
      err.statusCode = 503;
      throw err;
    }

    const params = new URLSearchParams();
    params.set('mode', 'payment');
    params.set(
      'success_url',
      `${cleanBase}/v1/flights/checkout/return?order_id=${encodeURIComponent(orderId)}&session_id={CHECKOUT_SESSION_ID}`
    );
    params.set(
      'cancel_url',
      `${cleanBase}/v1/flights/checkout/cancel?order_id=${encodeURIComponent(orderId)}`
    );
    params.set('client_reference_id', orderId);
    params.set('customer_email', traveler.email);
    params.set('line_items[0][quantity]', '1');
    params.set('line_items[0][price_data][currency]', offer.currency.toLowerCase());
    params.set('line_items[0][price_data][unit_amount]', String(offer.totalAmountCents));
    params.set(
      'line_items[0][price_data][product_data][name]',
      `${offer.carrierName} ${offer.flightNumber} • ${offer.originCode} → ${offer.destCode}`
    );
    params.set(
      'line_items[0][price_data][product_data][description]',
      `${offer.departureDate}${offer.returnDate ? ` • Return ${offer.returnDate}` : ''} • ${offer.cabinClass}`
    );
    params.set('metadata[order_id]', orderId);
    params.set('metadata[offer_id]', offer.offerId);
    params.set('payment_intent_data[metadata][order_id]', orderId);
    params.set('payment_intent_data[metadata][offer_id]', offer.offerId);

    // Optional explicit list; when omitted, Stripe Checkout automatically offers
    // Cards, Google Pay, Link, and any payment methods enabled in your Stripe Dashboard.
    config.paymentMethodTypes.forEach((methodType, idx) => {
      params.set(`payment_method_types[${idx}]`, methodType);
    });

    const session = await requestForm(
      'POST',
      '/v1/checkout/sessions',
      params,
      idempotencyKey || `checkout_${orderId}`
    );

    const safeCheckoutUrl = validateTrustedCheckoutUrl(session?.url);
    if (!safeCheckoutUrl || typeof session?.id !== 'string' || !session.id.trim()) {
      const err = new Error('Stripe did not return a valid checkout session.');
      err.statusCode = 502;
      throw err;
    }

    return {
      sessionId: String(session.id || '').trim(),
      checkoutUrl: safeCheckoutUrl,
      expiresAtIso: session.expires_at
        ? new Date(Number(session.expires_at) * 1000).toISOString()
        : offer.expiresAtIso || '',
    };
  }

  async function retrieveCheckoutSession(sessionId) {
    return requestForm(
      'GET',
      `/v1/checkout/sessions/${encodeURIComponent(sessionId)}?expand[]=payment_intent.payment_method`,
      null
    );
  }

  async function createSubscriptionCheckoutSession({
    ownerSubject,
    tier,
    priceId,
    publicBaseUrl,
    customerEmail = '',
    idempotencyKey = '',
  }) {
    const cleanBase = String(publicBaseUrl || '').trim().replace(/\/+$/, '');
    if (!validatePublicHttpsUrl(cleanBase)) {
      const err = new Error(
        'PUBLIC_BASE_URL must be configured as a public HTTPS URL before creating Stripe subscription sessions.'
      );
      err.statusCode = 503;
      throw err;
    }
    const cleanTier = String(tier || '').trim().toUpperCase();
    if (cleanTier !== 'PRO' && cleanTier !== 'ULTRA') {
      const err = new Error('Subscription tier must be PRO or ULTRA.');
      err.statusCode = 400;
      throw err;
    }
    const cleanPriceId = String(priceId || '').trim();
    if (!cleanPriceId || !/^price_[A-Za-z0-9_]+$/.test(cleanPriceId)) {
      const err = new Error(`Stripe price ID for ${cleanTier} is not configured on the server.`);
      err.statusCode = 503;
      throw err;
    }
    const params = new URLSearchParams();
    params.set('mode', 'subscription');
    params.set(
      'success_url',
      `${cleanBase}/v1/billing/subscription/return?status=success&session_id={CHECKOUT_SESSION_ID}`
    );
    params.set(
      'cancel_url',
      `${cleanBase}/v1/billing/subscription/return?status=cancel`
    );
    params.set('client_reference_id', ownerSubject);
    if (customerEmail) params.set('customer_email', customerEmail);
    params.set('line_items[0][quantity]', '1');
    params.set('line_items[0][price]', cleanPriceId);
    params.set('metadata[owner_subject]', ownerSubject);
    params.set('metadata[tier]', cleanTier);
    params.set('subscription_data[metadata][owner_subject]', ownerSubject);
    params.set('subscription_data[metadata][tier]', cleanTier);

    const session = await requestForm(
      'POST',
      '/v1/checkout/sessions',
      params,
      idempotencyKey || `sub_${ownerSubject}_${cleanTier}`
    );
    const safeCheckoutUrl = validateTrustedCheckoutUrl(session?.url);
    if (!safeCheckoutUrl || typeof session?.id !== 'string' || !session.id.trim()) {
      const err = new Error('Stripe did not return a valid subscription checkout session.');
      err.statusCode = 502;
      throw err;
    }
    return {
      sessionId: String(session.id).trim(),
      checkoutUrl: safeCheckoutUrl,
      tier: cleanTier,
      expiresAtIso: session.expires_at
        ? new Date(Number(session.expires_at) * 1000).toISOString()
        : '',
    };
  }

  async function retrieveSubscription(subscriptionId) {
    const cleanId = String(subscriptionId || '').trim();
    if (!/^sub_[A-Za-z0-9_]+$/.test(cleanId)) {
      const err = new Error('Invalid Stripe subscription identifier.');
      err.statusCode = 400;
      throw err;
    }
    return requestForm('GET', `/v1/subscriptions/${encodeURIComponent(cleanId)}`, null);
  }

  return {
    isConfigured,
    createCheckoutSession,
    retrieveCheckoutSession,
    createSubscriptionCheckoutSession,
    retrieveSubscription,
  };
}

export function summarizeStripePaymentMethod(sessionObject) {
  const pm = sessionObject?.payment_intent?.payment_method;
  if (pm && typeof pm === 'object') {
    if (pm.type === 'card' && pm.card) {
      const brand = String(pm.card.brand || 'Card').toUpperCase();
      const wallet = pm.card.wallet?.type ? ` (${pm.card.wallet.type.replaceAll('_', ' ')})` : '';
      const last4 = pm.card.last4 ? ` •••• ${pm.card.last4}` : '';
      return `${brand}${last4}${wallet}`;
    }
    if (pm.type) {
      return `Stripe • ${String(pm.type).replaceAll('_', ' ')}`;
    }
  }
  const types = Array.isArray(sessionObject?.payment_method_types)
    ? sessionObject.payment_method_types
    : [];
  if (types.length > 0) {
    return `Stripe Checkout (${types.join(', ')})`;
  }
  return 'Stripe Hosted Checkout';
}
