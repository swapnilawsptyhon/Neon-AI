const IATA_REGEX = /^[A-Z]{3}$/;
const ISO_DATE_REGEX = /^\d{4}-\d{2}-\d{2}$/;
const EMAIL_REGEX = /^[^\s@]+@[^\s@]+\.[^\s@]{2,}$/;
const PHONE_REGEX = /^\+?[0-9()\-\s]{7,20}$/;
const ORDER_ID_REGEX = /^[A-Za-z0-9_-]{3,80}$/;
const OFFER_ID_REGEX = /^[A-Za-z0-9_-]{3,160}$/;
const IDEMPOTENCY_KEY_REGEX = /^[A-Za-z0-9_.:-]{8,128}$/;

export const CABIN_CLASS_MAP = Object.freeze({
  economy: 'economy',
  'premium economy': 'premium_economy',
  premium_economy: 'premium_economy',
  premium: 'premium_economy',
  business: 'business',
  first: 'first',
});

const TRUSTED_CHECKOUT_DOMAINS = Object.freeze([
  'pay.duffel.com',
  'links.duffel.com',
  'checkout.adyen.com',
  'paypal.com',
  'www.paypal.com',
  'sandbox.paypal.com',
  'www.sandbox.paypal.com',
  'united.com',
  'delta.com',
  'aa.com',
  'ana.co.jp',
  'britishairways.com',
  'lufthansa.com',
  'airfrance.us',
  'emirates.com',
]);
const MAX_ADVANCE_BOOKING_DAYS = 365;
const MS_PER_DAY = 86_400_000;

export function getUtcTodayIso(nowMs = Date.now()) {
  return new Date(nowMs).toISOString().slice(0, 10);
}

function addDaysIso(isoDate, days) {
  const ms = Date.parse(`${isoDate}T00:00:00Z`) + days * MS_PER_DAY;
  return new Date(ms).toISOString().slice(0, 10);
}

export function isValidIsoDate(raw) {
  if (typeof raw !== 'string' || !ISO_DATE_REGEX.test(raw)) return false;
  const year = Number.parseInt(raw.slice(0, 4), 10);
  const month = Number.parseInt(raw.slice(5, 7), 10);
  const day = Number.parseInt(raw.slice(8, 10), 10);
  if (year < 1900 || year > 2100 || month < 1 || month > 12) return false;
  const isLeap = (year % 4 === 0 && year % 100 !== 0) || year % 400 === 0;
  const maxDay = [31, isLeap ? 29 : 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31][month - 1];
  return day >= 1 && day <= maxDay;
}

export function validateTrustedCheckoutUrl(rawUrl, allowedDomains = TRUSTED_CHECKOUT_DOMAINS) {
  const validHttps = validatePublicHttpsUrl(rawUrl);
  if (!validHttps) return null;
  let parsed;
  try {
    parsed = new URL(validHttps);
  } catch {
    return null;
  }
  if (parsed.port && parsed.port !== '443') return null;
  const host = parsed.hostname.trim().toLowerCase().replace(/\.+$/, '');
  if (!/^[a-z0-9.-]+$/.test(host)) return null;
  const allowed = allowedDomains.some((rawDomain) => {
    const domain = String(rawDomain || '').trim().toLowerCase().replace(/\.+$/, '');
    return domain && (host === domain || host.endsWith(`.${domain}`));
  });
  return allowed ? parsed.toString() : null;
}

export function validatePublicHttpsUrl(rawUrl) {
  if (typeof rawUrl !== 'string') return null;
  const trimmed = rawUrl.trim();
  if (!trimmed || trimmed.length > 2048) return null;
  let parsed;
  try {
    parsed = new URL(trimmed);
  } catch {
    return null;
  }
  if (parsed.protocol !== 'https:') return null;
  if (parsed.username || parsed.password) return null;
  const host = parsed.hostname.trim().toLowerCase().replace(/^\[|\]$/g, '');
  if (!host || isDisallowedHost(host)) return null;
  return parsed.toString();
}

function isDisallowedHost(host) {
  if (host === 'localhost' || host.endsWith('.localhost') || host.endsWith('.local')) {
    return true;
  }
  if (
    host === '::1' ||
    host === '0:0:0:0:0:0:0:1' ||
    host.startsWith('::ffff:') ||
    host.startsWith('fe80:') ||
    host.startsWith('fc') ||
    host.startsWith('fd')
  ) {
    return true;
  }
  const parts = host.split('.');
  if (parts.length === 4 && parts.every((p) => /^\d+$/.test(p) && Number(p) >= 0 && Number(p) <= 255)) {
    const a = Number(parts[0]);
    const b = Number(parts[1]);
    if (a === 0 || a === 10 || a === 127) return true;
    if (a === 169 && b === 254) return true;
    if (a === 172 && b >= 16 && b <= 31) return true;
    if (a === 192 && b === 168) return true;
  }
  return false;
}

export function validateTravelDate(date, todayIso, label = 'Departure date') {
  if (!isValidIsoDate(date)) return `${label} must be a valid YYYY-MM-DD date.`;
  if (date < todayIso) return `${label} cannot be in the past. Choose ${todayIso} or later.`;
  const maxDateIso = addDaysIso(todayIso, MAX_ADVANCE_BOOKING_DAYS);
  if (date > maxDateIso) {
    return `${label} must be within the next ${MAX_ADVANCE_BOOKING_DAYS} days (on or before ${maxDateIso}).`;
  }
  return null;
}

export function validateSearchRequest(body, { todayIso = getUtcTodayIso() } = {}) {
  if (!body || typeof body !== 'object' || Array.isArray(body)) {
    return { error: 'Request body must be a JSON object.' };
  }
  const originCode = String(body.originCode || '').trim().toUpperCase();
  const destCode = String(body.destCode || '').trim().toUpperCase();
  const departureDate = String(body.departureDate || '').trim();
  const returnDate = String(body.returnDate ?? '').trim();
  const cabinRaw = String(body.cabinClass || 'Economy').trim();
  const cabinKey = cabinRaw.toLowerCase();
  const duffelCabin = Object.hasOwn(CABIN_CLASS_MAP, cabinKey) ? CABIN_CLASS_MAP[cabinKey] : null;
  const adults = Number(body.adults ?? 1);
  const preferredCarrierRaw = body.preferredCarrierCode
    ? String(body.preferredCarrierCode).trim().toUpperCase()
    : '';
  const tripTypeRaw = String(body.tripType || '').trim().toLowerCase();
  if (tripTypeRaw && tripTypeRaw !== 'one_way' && tripTypeRaw !== 'round_trip') {
    return { error: 'tripType must be one_way or round_trip.' };
  }

  if (!IATA_REGEX.test(originCode) || !IATA_REGEX.test(destCode)) {
    return { error: 'Use 3-letter airport IATA codes (for example, SFO and HND).' };
  }
  if (originCode === destCode) {
    return { error: 'Origin and destination airports must be different.' };
  }
  const departureError = validateTravelDate(departureDate, todayIso);
  if (departureError) return { error: departureError };
  if (tripTypeRaw === 'round_trip' && !returnDate) {
    return { error: 'Return date is required for round-trip searches.' };
  }
  if (returnDate) {
    const returnError = validateTravelDate(returnDate, todayIso, 'Return date');
    if (returnError) return { error: returnError };
    if (returnDate < departureDate) return { error: 'Return date cannot be before departure.' };
  }
  if (!duffelCabin) {
    return { error: 'Cabin class must be Economy, Premium Economy, Business, or First.' };
  }
  if (!Number.isInteger(adults) || adults < 1 || adults > 6) {
    return { error: 'Passengers must be between 1 and 6.' };
  }
  if (preferredCarrierRaw && !/^[A-Z0-9]{2}$/.test(preferredCarrierRaw)) {
    return { error: 'preferredCarrierCode must be a 2-character IATA airline code.' };
  }

  return {
    value: {
      originCode,
      destCode,
      departureDate,
      returnDate: returnDate || null,
      tripType: tripTypeRaw || (returnDate ? 'round_trip' : 'one_way'),
      cabinClass: formatCabinDisplay(duffelCabin),
      duffelCabin,
      adults,
      preferredCarrierCode: preferredCarrierRaw || null,
    },
  };
}

export function formatCabinDisplay(duffelCabin) {
  switch (duffelCabin) {
    case 'premium_economy':
      return 'Premium Economy';
    case 'business':
      return 'Business';
    case 'first':
      return 'First';
    default:
      return 'Economy';
  }
}

export function validateCheckoutRequest(body, idempotencyKeyHeader, { todayIso = getUtcTodayIso() } = {}) {
  if (!body || typeof body !== 'object' || Array.isArray(body)) {
    return { error: 'Request body must be a JSON object.' };
  }
  const offerId = String(body.offerId || '').trim();
  if (!OFFER_ID_REGEX.test(offerId)) {
    return { error: 'Selected flight offer ID is invalid.' };
  }
  const traveler = body.traveler;
  if (!traveler || typeof traveler !== 'object' || Array.isArray(traveler)) {
    return { error: 'Traveler details are required.' };
  }
  const firstName = String(traveler.firstName || '').trim();
  const lastName = String(traveler.lastName || '').trim();
  const dateOfBirth = String(traveler.dateOfBirth || '').trim();
  const email = String(traveler.email || '').trim();
  const phone = String(traveler.phone || '').trim();
  const rawTitle = String(traveler.title || '').trim().toLowerCase();
  const rawGender = String(traveler.gender || '').trim().toLowerCase();
  const allowedTitles = new Set(['mr', 'ms', 'mrs', 'miss', 'dr']);
  const allowedGenders = new Set(['m', 'f']);

  if (firstName.length < 2 || firstName.length > 80 || !/[A-Za-z]/.test(firstName)) {
    return { error: "Enter the traveler's legal first name." };
  }
  if (lastName.length < 2 || lastName.length > 80 || !/[A-Za-z]/.test(lastName)) {
    return { error: "Enter the traveler's legal last name." };
  }
  if (!isValidIsoDate(dateOfBirth)) {
    return { error: 'Enter date of birth in YYYY-MM-DD format.' };
  }
  if (dateOfBirth > todayIso) {
    return { error: 'Date of birth cannot be in the future.' };
  }
  if (!EMAIL_REGEX.test(email) || email.length > 160) {
    return { error: 'Enter a valid email address for the airline e-ticket.' };
  }
  if (!PHONE_REGEX.test(phone)) {
    return { error: 'Enter a valid phone number (include country code if international).' };
  }
  if (rawTitle && !allowedTitles.has(rawTitle)) {
    return { error: 'Traveler title must be one of mr, ms, mrs, miss, or dr.' };
  }
  if (rawGender && !allowedGenders.has(rawGender)) {
    return { error: 'Traveler gender must be m or f.' };
  }

  const reviewedFare = body.reviewedFare;
  if (reviewedFare !== undefined &&
      (!reviewedFare || !Number.isSafeInteger(reviewedFare.amountCents) || reviewedFare.amountCents <= 0 ||
        typeof reviewedFare.currency !== 'string' || !/^[A-Z]{3}$/.test(reviewedFare.currency))) {
    return { error: 'The reviewed fare must include a valid amount and currency.' };
  }

  let idempotencyKey = '';
  if (typeof idempotencyKeyHeader === 'string' && idempotencyKeyHeader.trim()) {
    const trimmed = idempotencyKeyHeader.trim();
    if (!IDEMPOTENCY_KEY_REGEX.test(trimmed)) {
      return { error: 'Invalid Idempotency-Key header format.' };
    }
    idempotencyKey = trimmed;
  }

  const rawProvider = String(body.paymentProvider || body.provider || '').trim().toLowerCase();
  if (rawProvider && rawProvider !== 'paypal') {
    return { error: 'paymentProvider must be paypal.' };
  }

  return {
    value: {
      offerId,
      idempotencyKey,
      reviewedFare,
      ...(rawProvider ? { paymentProvider: rawProvider } : {}),
      traveler: {
        firstName,
        lastName,
        dateOfBirth,
        email,
        phone: normalizePhoneE164(phone),
        ...(rawTitle ? { title: rawTitle } : {}),
        ...(rawGender ? { gender: rawGender } : {}),
      },
    },
  };
}

export function normalizePhoneE164(phone) {
  const digits = phone.replace(/[^\d+]/g, '');
  if (digits.startsWith('+')) return digits;
  if (digits.length === 10) return `+1${digits}`;
  return `+${digits}`;
}

export function isValidOrderId(orderId) {
  return typeof orderId === 'string' && ORDER_ID_REGEX.test(orderId.trim());
}

export function parseDecimalToCents(amountString) {
  const cleaned = String(amountString ?? '').trim();
  if (!/^\d+(\.\d{1,2})?$/.test(cleaned)) return null;
  const [whole, frac = ''] = cleaned.split('.');
  const cents = Number.parseInt(whole, 10) * 100 + Number.parseInt(frac.padEnd(2, '0'), 10);
  if (!Number.isSafeInteger(cents) || cents <= 0) return null;
  return cents;
}

export function escapeHtml(input) {
  return String(input ?? '')
    .replaceAll('&', '&amp;')
    .replaceAll('<', '&lt;')
    .replaceAll('>', '&gt;')
    .replaceAll('"', '&quot;')
    .replaceAll("'", '&#39;');
}
