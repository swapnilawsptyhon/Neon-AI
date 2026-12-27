import { formatCabinDisplay, parseDecimalToCents, validatePublicHttpsUrl } from './validation.mjs';

const TWO_DECIMAL_CURRENCIES = new Set(Intl.supportedValuesOf('currency').filter((currency) =>
  new Intl.NumberFormat('en', { style: 'currency', currency }).resolvedOptions().maximumFractionDigits === 2
));

const CARRIER_CHECK_IN_URLS = Object.freeze({
  UA: 'https://www.united.com/en/us/checkin',
  DL: 'https://www.delta.com/PCCO/checkIn',
  AA: 'https://www.aa.com/reservation/flightCheckInViewAccess.do',
  NH: 'https://www.ana.co.jp/en/us/travel-information/check-in/',
  BA: 'https://www.britishairways.com/travel/olcilandingpage/public/en_us',
  LH: 'https://www.lufthansa.com/us/en/online-check-in',
  AF: 'https://wwws.airfrance.us/check-in',
  EK: 'https://www.emirates.com/us/english/manage-booking/online-check-in/',
});

export function getCarrierCheckInUrl(carrierCode) {
  const code = String(carrierCode || '').trim().toUpperCase();
  return CARRIER_CHECK_IN_URLS[code] || null;
}

export function formatIsoDuration(rawDuration) {
  if (typeof rawDuration !== 'string' || !rawDuration.trim()) return '';
  const match = rawDuration.trim().match(/^P(?:(\d+)D)?(?:T(?:(\d+)H)?(?:(\d+)M)?)?$/i);
  if (!match) return rawDuration.trim();
  const days = Number.parseInt(match[1] || '0', 10);
  const hours = Number.parseInt(match[2] || '0', 10) + days * 24;
  const mins = Number.parseInt(match[3] || '0', 10);
  if (hours > 0 && mins > 0) return `${hours}h ${mins}m`;
  if (hours > 0) return `${hours}h`;
  if (mins > 0) return `${mins}m`;
  return '';
}

function formatTimePart(isoDateTime) {
  if (typeof isoDateTime !== 'string') return '';
  const match = isoDateTime.match(/T(\d{2}:\d{2})/);
  return match ? match[1] : isoDateTime.slice(0, 16);
}

function formatBaggageSummary(offer) {
  const passengers = Array.isArray(offer?.slices?.[0]?.segments?.[0]?.passengers)
    ? offer.slices[0].segments[0].passengers
    : [];
  const baggages = Array.isArray(passengers[0]?.baggages) ? passengers[0].baggages : [];
  if (baggages.length === 0) return 'Check fare rules';
  const parts = baggages
    .filter((b) => b && Number(b.quantity) > 0 && b.type)
    .map((b) => `${b.quantity} ${String(b.type).replaceAll('_', ' ')}`);
  return parts.length > 0 ? parts.join(' • ') : 'Check fare rules';
}

export function normalizeDuffelOffer(rawOffer, fallbackCabin = 'Economy') {
  const offerId = String(rawOffer?.id || '').trim();
  const firstSlice = rawOffer?.slices?.[0];
  const segments = Array.isArray(firstSlice?.segments) ? firstSlice.segments : [];
  const firstSeg = segments[0];
  const lastSeg = segments[segments.length - 1] || firstSeg;
  const totalAmountCents = parseDecimalToCents(rawOffer?.total_amount);
  const currency = String(rawOffer?.total_currency || '').trim().toUpperCase();

  const originCode = String(firstSeg?.origin?.iata_code || firstSlice?.origin?.iata_code || '')
    .trim()
    .toUpperCase();
  const destCode = String(lastSeg?.destination?.iata_code || firstSlice?.destination?.iata_code || '')
    .trim()
    .toUpperCase();

  if (!offerId || originCode.length !== 3 || destCode.length !== 3 || !totalAmountCents || !/^[A-Z]{3}$/.test(currency)) {
    return null;
  }

  const carrierCode = String(
    rawOffer?.owner?.iata_code || firstSeg?.marketing_carrier?.iata_code || 'UA'
  )
    .trim()
    .toUpperCase();
  const carrierName = String(
    rawOffer?.owner?.name || firstSeg?.marketing_carrier?.name || 'Airline'
  ).trim();
  const flightNumRaw = String(firstSeg?.marketing_carrier_flight_number || '').trim();
  const flightNumber = flightNumRaw
    ? `${firstSeg?.marketing_carrier?.iata_code || carrierCode} ${flightNumRaw}`.trim()
    : carrierCode;

  const departingAt = String(firstSeg?.departing_at || '');
  const arrivingAt = String(lastSeg?.arriving_at || '');
  const departureDate = departingAt.length >= 10 ? departingAt.slice(0, 10) : '';
  const stops = Math.max(0, segments.length - 1);
  const cabinClassRaw = String(
    firstSeg?.passengers?.[0]?.cabin_class || ''
  ).trim().toLowerCase();
  const cabinClass = cabinClassRaw ? formatCabinDisplay(cabinClassRaw) : fallbackCabin;
  const duffelPassengerIds = Array.isArray(rawOffer?.passengers)
    ? rawOffer.passengers.map((p) => String(p?.id || '')).filter(Boolean)
    : [];

  const returnSegments = rawOffer.slices?.[1]?.segments;
  const returnDeparture = String(returnSegments?.[0]?.departing_at || '');
  const returnArrival = String(returnSegments?.at(-1)?.arriving_at || '');
  const requiresIdentityDocuments = rawOffer.passenger_identity_documents_required === true;
  const publicOffer = {
    offerId,
    carrierCode,
    carrierName,
    flightNumber,
    originCode,
    destCode,
    departureDate,
    departureTime: formatTimePart(departingAt),
    arrivalTime: formatTimePart(arrivingAt),
    durationLabel: formatIsoDuration(firstSlice?.duration),
    stops,
    cabinClass,
    totalAmountCents,
    currency,
    baggageSummary: formatBaggageSummary(rawOffer),
    expiresAtIso: String(rawOffer?.expires_at || ''),
    returnDate: returnDeparture.slice(0, 10),
    returnDepartureTime: formatTimePart(returnDeparture),
    returnArrivalTime: formatTimePart(returnArrival),
    checkoutSupported: duffelPassengerIds.length === 1 && !requiresIdentityDocuments && TWO_DECIMAL_CURRENCIES.has(currency),
  };

  return {
    ...publicOffer,
    rawTotalAmount: String(rawOffer.total_amount).trim(),
    duffelPassengerIds,
    requiresIdentityDocuments,
    checkInUrl: getCarrierCheckInUrl(carrierCode),
  };
}

export function toPublicOffer(internalOffer) {
  return {
    offerId: internalOffer.offerId,
    carrierCode: internalOffer.carrierCode,
    carrierName: internalOffer.carrierName,
    flightNumber: internalOffer.flightNumber,
    originCode: internalOffer.originCode,
    destCode: internalOffer.destCode,
    departureDate: internalOffer.departureDate,
    departureTime: internalOffer.departureTime,
    arrivalTime: internalOffer.arrivalTime,
    durationLabel: internalOffer.durationLabel,
    stops: internalOffer.stops,
    cabinClass: internalOffer.cabinClass,
    totalAmountCents: internalOffer.totalAmountCents,
    currency: internalOffer.currency,
    baggageSummary: internalOffer.baggageSummary,
    expiresAtIso: internalOffer.expiresAtIso,
    returnDate: internalOffer.returnDate || '',
    returnDepartureTime: internalOffer.returnDepartureTime || '',
    returnArrivalTime: internalOffer.returnArrivalTime || '',
    checkoutSupported: Boolean(internalOffer.checkoutSupported),
  };
}

export function createDuffelClient({ config, fetchImpl = globalThis.fetch, timeoutMs = 15_000 }) {
  const isConfigured = Boolean(config.accessToken);

  async function requestJson(method, path, body, idempotencyKey = '') {
    if (!isConfigured) {
      const err = new Error('Duffel API token is not configured on the server.');
      err.code = 'NOT_CONFIGURED';
      err.statusCode = 503;
      throw err;
    }
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), timeoutMs);
    try {
      const response = await fetchImpl(`${config.baseUrl}${path}`, {
        method,
        signal: controller.signal,
        headers: {
          Authorization: `Bearer ${config.accessToken}`,
          'Duffel-Version': config.version,
          Accept: 'application/json',
          ...(idempotencyKey ? { 'Idempotency-Key': String(idempotencyKey).slice(0, 128) } : {}),
          ...(body ? { 'Content-Type': 'application/json' } : {}),
        },
        ...(body ? { body: JSON.stringify(body) } : {}),
      });
      const text = await response.text();
      let parsed = null;
      try {
        parsed = text ? JSON.parse(text) : null;
      } catch {
        parsed = null;
      }
      if (!response.ok) {
        const firstErr = parsed?.errors?.[0];
        const msg =
          firstErr?.message ||
          firstErr?.title ||
          `Duffel API request failed (HTTP ${response.status}).`;
        const err = new Error(msg);
        err.statusCode = response.status >= 400 && response.status < 500 ? 400 : 502;
        err.upstreamStatus = response.status;
        throw err;
      }
      return parsed;
    } catch (err) {
      if (err?.name === 'AbortError') {
        const timeoutErr = new Error('Duffel API request timed out.');
        timeoutErr.statusCode = 504;
        throw timeoutErr;
      }
      throw err;
    } finally {
      clearTimeout(timer);
    }
  }

  async function searchOffers(searchReq) {
    const passengers = Array.from({ length: searchReq.adults }, () => ({ type: 'adult' }));
    const data = await requestJson('POST', '/air/offer_requests?return_offers=true&supplier_timeout=10000', {
      data: {
        slices: [
          {
            origin: searchReq.originCode,
            destination: searchReq.destCode,
            departure_date: searchReq.departureDate,
          },
          ...(searchReq.returnDate ? [{
            origin: searchReq.destCode,
            destination: searchReq.originCode,
            departure_date: searchReq.returnDate,
          }] : []),
        ],
        passengers,
        cabin_class: searchReq.duffelCabin,
      },
    });
    if (!Array.isArray(data?.data?.offers)) {
      const err = new Error('Duffel did not return a valid fare search response.');
      err.statusCode = 502;
      throw err;
    }
    const rawOffers = data.data.offers;
    const normalized = rawOffers
      .map((item) => normalizeDuffelOffer(item, searchReq.cabinClass))
      .filter((offer) => offer && (!searchReq.returnDate || offer.returnDate));

    normalized.sort((a, b) => {
      if (searchReq.preferredCarrierCode) {
        const aPref = a.carrierCode === searchReq.preferredCarrierCode ? 0 : 1;
        const bPref = b.carrierCode === searchReq.preferredCarrierCode ? 0 : 1;
        if (aPref !== bPref) return aPref - bPref;
      }
      return a.totalAmountCents - b.totalAmountCents;
    });

    return normalized.slice(0, 20);
  }

  async function getOffer(offerId) {
    const data = await requestJson('GET', `/air/offers/${encodeURIComponent(offerId)}`);
    const normalized = normalizeDuffelOffer(data?.data, 'Economy');
    if (!normalized) {
      const err = new Error('Selected flight offer could not be verified with the airline.');
      err.statusCode = 404;
      throw err;
    }
    return normalized;
  }

  async function createOrder({ offer, traveler, idempotencyKey = '' }) {
    if (!Array.isArray(offer.duffelPassengerIds) || offer.duffelPassengerIds.length === 0) {
      const err = new Error('Offer is missing passenger references required for ticketing.');
      err.statusCode = 400;
      throw err;
    }
    if (offer.duffelPassengerIds.length > 1) {
      const err = new Error(
        'Multi-passenger ticketing requires individual details for each traveler.'
      );
      err.statusCode = 400;
      throw err;
    }

    const passengerId = offer.duffelPassengerIds[0];
    const data = await requestJson(
      'POST',
      '/air/orders',
      {
        data: {
          type: 'instant',
          selected_offers: [offer.offerId],
          payments: [
            {
              type: 'balance',
              currency: offer.currency,
              amount: offer.rawTotalAmount,
            },
          ],
          passengers: [
            {
              id: passengerId,
              title: traveler.title || 'mr',
              gender: traveler.gender || 'm',
              given_name: traveler.firstName,
              family_name: traveler.lastName,
              born_on: traveler.dateOfBirth,
              email: traveler.email,
              phone_number: traveler.phone,
            },
          ],
        },
      },
      idempotencyKey
    );

    const orderData = data?.data || {};
    const bookingReference = String(orderData.booking_reference || '').trim().toUpperCase();
    const duffelOrderId = String(orderData.id || '').trim();
    if (!duffelOrderId || !bookingReference) {
      throw new Error('Duffel did not return an order ID and booking reference.');
    }
    const firstDoc = Array.isArray(orderData.documents) ? orderData.documents[0] : null;
    const eTicketNumber = String(firstDoc?.unique_identifier || '').trim();
    const carrierCheckInRaw =
      orderData.owner?.airline_url ||
      getCarrierCheckInUrl(offer.carrierCode) ||
      '';
    const checkInUrl = validatePublicHttpsUrl(carrierCheckInRaw);

    return {
      duffelOrderId,
      pnrCode: bookingReference,
      eTicketNumber,
      checkInUrl,
    };
  }

  return {
    isConfigured,
    searchOffers,
    getOffer,
    createOrder,
  };
}
