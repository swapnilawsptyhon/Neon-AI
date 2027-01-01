import {
  getUtcTodayIso,
  isValidIsoDate,
  parseDecimalToCents,
  validatePublicHttpsUrl,
  validateTravelDate,
} from './validation.mjs';

const HOTEL_CITY_CODE_REGEX = /^[A-Z]{3}$/;
const MAX_STAY_NIGHTS = 30;
const MS_PER_DAY = 86_400_000;

export const ALLOWED_HOTEL_SORT_OPTIONS = Object.freeze([
  'lowest_price',
  'highest_rating',
  'best_value',
  'distance',
]);

export function calculateNights(checkIn, checkOut) {
  if (!isValidIsoDate(checkIn) || !isValidIsoDate(checkOut)) return 0;
  const start = Date.parse(`${checkIn}T00:00:00Z`);
  const end = Date.parse(`${checkOut}T00:00:00Z`);
  if (!Number.isFinite(start) || !Number.isFinite(end) || end <= start) return 0;
  return Math.round((end - start) / MS_PER_DAY);
}

export function validateHotelSearchRequest(body, { todayIso = getUtcTodayIso() } = {}) {
  if (!body || typeof body !== 'object' || Array.isArray(body)) {
    return { error: 'Request body must be a JSON object.' };
  }
  const destination = String(body.destination || '').trim();
  const cityCodeRaw = String(body.cityCode || '').trim().toUpperCase();
  const resolvedCityCode = HOTEL_CITY_CODE_REGEX.test(cityCodeRaw)
    ? cityCodeRaw
    : HOTEL_CITY_CODE_REGEX.test(destination.toUpperCase())
      ? destination.toUpperCase()
      : '';

  if (destination.length < 2 || destination.length > 100) {
    return { error: 'Enter a destination city name or 3-letter IATA city code.' };
  }

  const checkIn = String(body.checkIn || '').trim();
  const checkOut = String(body.checkOut || '').trim();
  const checkInError = validateTravelDate(checkIn, todayIso, 'Check-in date');
  if (checkInError) return { error: checkInError };
  const checkOutError = validateTravelDate(checkOut, todayIso, 'Check-out date');
  if (checkOutError) return { error: checkOutError };
  if (checkOut <= checkIn) {
    return { error: 'Check-out date must be after check-in date.' };
  }
  const nights = calculateNights(checkIn, checkOut);
  if (nights < 1 || nights > MAX_STAY_NIGHTS) {
    return { error: `Stay length must be between 1 and ${MAX_STAY_NIGHTS} nights.` };
  }

  const guests = Number(body.guests ?? 1);
  if (!Number.isInteger(guests) || guests < 1 || guests > 9) {
    return { error: 'Guests must be between 1 and 9.' };
  }
  const rooms = Number(body.rooms ?? 1);
  if (!Number.isInteger(rooms) || rooms < 1 || rooms > 6) {
    return { error: 'Rooms must be between 1 and 6.' };
  }

  const currencyRaw = String(body.currency || 'USD').trim().toUpperCase();
  const currency = /^[A-Z]{3}$/.test(currencyRaw) ? currencyRaw : 'USD';

  return {
    value: {
      destination,
      cityCode: resolvedCityCode || null,
      checkIn,
      checkOut,
      nights,
      guests,
      rooms,
      currency,
    },
  };
}

function normalizeAmenities(rawAmenities) {
  if (!Array.isArray(rawAmenities)) return [];
  const seen = new Set();
  const out = [];
  for (const item of rawAmenities) {
    const clean = String(item || '')
      .trim()
      .replaceAll('_', ' ')
      .toLowerCase()
      .replace(/\b\w/g, (c) => c.toUpperCase());
    if (clean && !seen.has(clean) && out.length < 10) {
      seen.add(clean);
      out.push(clean);
    }
  }
  return out;
}

export function normalizeAmadeusHotelOffer(entry, nights, fallbackCurrency = 'USD') {
  const hotel = entry?.hotel;
  const firstOffer = Array.isArray(entry?.offers) ? entry.offers[0] : null;
  const id = String(hotel?.hotelId || firstOffer?.id || '').trim();
  const name = String(hotel?.name || '').trim();
  if (!id || !name) return null;

  const totalAmountCents = parseDecimalToCents(firstOffer?.price?.total);
  const currencyRaw = String(firstOffer?.price?.currency || fallbackCurrency || '').trim().toUpperCase();
  const currency = /^[A-Z]{3}$/.test(currencyRaw) ? currencyRaw : null;
  const safeNights = Math.max(1, Number(nights) || 1);
  const pricePerNightCents = totalAmountCents
    ? Math.max(1, Math.round(totalAmountCents / safeNights))
    : null;

  const rawRating = Number(hotel?.rating);
  const rating = Number.isFinite(rawRating) && rawRating > 0 && rawRating <= 5 ? rawRating : null;

  const rawDistance = Number(hotel?.hotelDistance?.value);
  const distanceKm = Number.isFinite(rawDistance) && rawDistance >= 0
    ? hotel?.hotelDistance?.unit === 'MILE'
      ? Number((rawDistance * 1.60934).toFixed(2))
      : Number(rawDistance.toFixed(2))
    : null;

  const addressParts = [
    ...(Array.isArray(hotel?.address?.lines) ? hotel.address.lines : []),
    hotel?.address?.cityName,
    hotel?.address?.countryCode,
  ]
    .map((p) => String(p || '').trim())
    .filter(Boolean);
  const location = addressParts.length > 0 ? addressParts.join(', ') : null;

  const roomInfo = String(
    firstOffer?.room?.description?.text || firstOffer?.room?.typeEstimated?.category || ''
  )
    .trim()
    .slice(0, 200) || null;

  const cancellationRaw = firstOffer?.policies?.cancellations?.[0];
  const refundableType = String(firstOffer?.policies?.refundable?.cancellationRefund || '').trim();
  const cancellationInfo = cancellationRaw?.description?.text
    ? String(cancellationRaw.description.text).trim().slice(0, 180)
    : refundableType
      ? refundableType.replaceAll('_', ' ').toLowerCase()
      : null;

  const imageUrlRaw = Array.isArray(hotel?.media) ? hotel.media[0]?.uri : '';
  const imageUrl = typeof imageUrlRaw === 'string' ? validatePublicHttpsUrl(imageUrlRaw) : null;
  const bookingUrlRaw = firstOffer?.self || '';
  const bookingUrl = typeof bookingUrlRaw === 'string' && !bookingUrlRaw.includes('api.amadeus.com')
    ? validatePublicHttpsUrl(bookingUrlRaw)
    : null;

  return {
    id,
    name,
    location,
    cityCode: String(hotel?.cityCode || '').trim().toUpperCase() || null,
    rating,
    pricePerNightCents,
    totalPriceCents: totalAmountCents || null,
    currency,
    nights: safeNights,
    amenities: normalizeAmenities(hotel?.amenities),
    roomInfo,
    cancellationInfo,
    propertyType: String(hotel?.type || '').trim() || null,
    distanceKm,
    imageUrl,
    bookingUrl,
    provider: 'amadeus',
  };
}

/**
 * Authorized hotel provider adapter using Amadeus Self-Service APIs.
 * Credentials remain strictly server-side. When unconfigured, searchHotels()
 * throws a clear 503 NOT_CONFIGURED error rather than returning fabricated data.
 */
export function createHotelsClient({
  config = {},
  fetchImpl = globalThis.fetch,
  timeoutMs = 15_000,
  now = () => Date.now(),
} = {}) {
  const clientId = String(config.clientId || '').trim();
  const clientSecret = String(config.clientSecret || '').trim();
  const baseUrl = String(config.baseUrl || 'https://test.api.amadeus.com').trim().replace(/\/+$/, '');
  const isConfigured = Boolean(clientId && clientSecret);

  let cachedToken = '';
  let cachedTokenExpiresAtMs = 0;

  async function fetchJson(url, options) {
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), timeoutMs);
    try {
      const response = await fetchImpl(url, { ...options, signal: controller.signal });
      const text = await response.text();
      let parsed = null;
      try {
        parsed = text ? JSON.parse(text) : null;
      } catch {
        parsed = null;
      }
      if (!response.ok) {
        const firstErr = parsed?.errors?.[0];
        const msg = firstErr?.detail || firstErr?.title || `Hotel provider request failed (HTTP ${response.status}).`;
        const err = new Error(msg);
        err.statusCode = response.status >= 400 && response.status < 500 ? 400 : 502;
        throw err;
      }
      return parsed;
    } catch (err) {
      if (err?.name === 'AbortError') {
        const timeoutErr = new Error('Hotel provider request timed out.');
        timeoutErr.statusCode = 504;
        throw timeoutErr;
      }
      throw err;
    } finally {
      clearTimeout(timer);
    }
  }

  async function getAccessToken() {
    if (cachedToken && now() < cachedTokenExpiresAtMs - 30_000) {
      return cachedToken;
    }
    const form = new URLSearchParams({
      grant_type: 'client_credentials',
      client_id: clientId,
      client_secret: clientSecret,
    });
    const tokenPayload = await fetchJson(`${baseUrl}/v1/security/oauth2/token`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
      body: form.toString(),
    });
    const accessToken = String(tokenPayload?.access_token || '').trim();
    const expiresInSec = Math.max(60, Number(tokenPayload?.expires_in || 1700));
    if (!accessToken) {
      const err = new Error('Hotel provider authentication did not return an access token.');
      err.statusCode = 502;
      throw err;
    }
    cachedToken = accessToken;
    cachedTokenExpiresAtMs = now() + expiresInSec * 1000;
    return cachedToken;
  }

  async function searchHotels(searchReq) {
    if (!isConfigured) {
      const err = new Error(
        'Hotel inventory provider is not configured. Add AMADEUS_CLIENT_ID and AMADEUS_CLIENT_SECRET on the backend server to enable live hotel search.'
      );
      err.code = 'NOT_CONFIGURED';
      err.statusCode = 503;
      throw err;
    }
    if (!searchReq.cityCode) {
      const err = new Error(
        'Provide a 3-letter IATA city code (for example, TYO, PAR, NYC, or LON) for live Amadeus hotel search.'
      );
      err.statusCode = 400;
      throw err;
    }

    const token = await getAccessToken();
    const authHeader = { Authorization: `Bearer ${token}`, Accept: 'application/json' };

    const listData = await fetchJson(
      `${baseUrl}/v1/reference-data/locations/hotels/by-city?cityCode=${encodeURIComponent(searchReq.cityCode)}&radius=15&radiusUnit=KM&hotelSource=ALL`,
      { method: 'GET', headers: authHeader }
    );
    const hotelIds = (Array.isArray(listData?.data) ? listData.data : [])
      .map((item) => String(item?.hotelId || '').trim())
      .filter(Boolean)
      .slice(0, 20);

    if (hotelIds.length === 0) {
      return [];
    }

    const query = new URLSearchParams({
      hotelIds: hotelIds.join(','),
      adults: String(searchReq.guests),
      roomQuantity: String(searchReq.rooms),
      checkInDate: searchReq.checkIn,
      checkOutDate: searchReq.checkOut,
      currency: searchReq.currency,
      bestRateOnly: 'true',
    });

    const offersData = await fetchJson(`${baseUrl}/v3/shopping/hotel-offers?${query.toString()}`, {
      method: 'GET',
      headers: authHeader,
    });
    const rawOffers = Array.isArray(offersData?.data) ? offersData.data : [];
    return rawOffers
      .map((entry) => normalizeAmadeusHotelOffer(entry, searchReq.nights, searchReq.currency))
      .filter(Boolean)
      .slice(0, 20);
  }

  return {
    isConfigured,
    provider: 'amadeus',
    searchHotels,
  };
}
