import assert from 'node:assert/strict';
import http from 'node:http';
import test from 'node:test';
import { loadConfig } from '../src/config.mjs';
import {
  calculateNights,
  createHotelsClient,
  normalizeAmadeusHotelOffer,
  validateHotelSearchRequest,
} from '../src/hotels.mjs';
import { createRequestHandler } from '../src/server.mjs';
import { validateSearchRequest } from '../src/validation.mjs';

function startTestServer(handler) {
  return new Promise((resolve) => {
    const server = http.createServer(handler);
    server.listen(0, '127.0.0.1', () => {
      const addr = server.address();
      resolve({ server, baseUrl: `http://127.0.0.1:${addr.port}` });
    });
  });
}

test('validateSearchRequest supports optional tripType while preserving existing contracts', () => {
  const todayIso = '2027-01-01';
  const oneWay = validateSearchRequest(
    { originCode: 'SFO', destCode: 'HND', departureDate: '2027-02-10', adults: 2, tripType: 'one_way' },
    { todayIso }
  );
  assert.equal(oneWay.error, undefined);
  assert.equal(oneWay.value.tripType, 'one_way');

  const missingReturn = validateSearchRequest(
    { originCode: 'SFO', destCode: 'HND', departureDate: '2027-02-10', adults: 1, tripType: 'round_trip' },
    { todayIso }
  );
  assert.match(missingReturn.error, /Return date is required/i);

  const invalidTripType = validateSearchRequest(
    { originCode: 'SFO', destCode: 'HND', departureDate: '2027-02-10', tripType: 'multi_city_invalid' },
    { todayIso }
  );
  assert.match(invalidTripType.error, /tripType/i);

  const inferredRoundTrip = validateSearchRequest(
    { originCode: 'JFK', destCode: 'LHR', departureDate: '2027-02-10', returnDate: '2027-02-18' },
    { todayIso }
  );
  assert.equal(inferredRoundTrip.error, undefined);
  assert.equal(inferredRoundTrip.value.tripType, 'round_trip');
});

test('validateHotelSearchRequest validates dates, stay length, guests, rooms, and city code', () => {
  const todayIso = '2027-01-01';
  const valid = validateHotelSearchRequest(
    {
      destination: 'Tokyo',
      cityCode: 'TYO',
      checkIn: '2027-02-01',
      checkOut: '2027-02-05',
      guests: 2,
      rooms: 1,
    },
    { todayIso }
  );
  assert.equal(valid.error, undefined);
  assert.equal(valid.value.nights, 4);
  assert.equal(valid.value.cityCode, 'TYO');

  assert.equal(calculateNights('2027-02-01', '2027-02-01'), 0);

  const badCheckout = validateHotelSearchRequest(
    { destination: 'NYC', checkIn: '2027-02-10', checkOut: '2027-02-08', guests: 1, rooms: 1 },
    { todayIso }
  );
  assert.match(badCheckout.error, /after check-in/i);

  const badGuests = validateHotelSearchRequest(
    { destination: 'PAR', checkIn: '2027-02-10', checkOut: '2027-02-12', guests: 12, rooms: 1 },
    { todayIso }
  );
  assert.match(badGuests.error, /Guests/i);
});

test('normalizeAmadeusHotelOffer never fabricates missing fields and blocks unsafe URLs', () => {
  const minimal = normalizeAmadeusHotelOffer(
    {
      hotel: {
        hotelId: 'HTL_01',
        name: 'Sample Grand Hotel',
        cityCode: 'LON',
        media: [{ uri: 'http://insecure.example.com/photo.jpg' }],
      },
      offers: [{ id: 'off_1', self: 'https://api.amadeus.com/v3/secret', price: { total: '400.00', currency: 'USD' } }],
    },
    2
  );
  assert.equal(minimal.id, 'HTL_01');
  assert.equal(minimal.rating, null);
  assert.equal(minimal.location, null);
  assert.equal(minimal.imageUrl, null);
  assert.equal(minimal.bookingUrl, null);
  assert.equal(minimal.pricePerNightCents, 20000);
  assert.equal(minimal.totalPriceCents, 40000);
});

test('POST /v1/hotels/search returns honest 503 when provider is unconfigured and /health reports hotelSearchReady=false', async () => {
  const config = loadConfig({ NODE_ENV: 'development' });
  const handler = createRequestHandler({ config });
  const { server, baseUrl } = await startTestServer(handler);
  try {
    const healthRes = await fetch(`${baseUrl}/health`);
    const health = await healthRes.json();
    assert.equal(health.hotels.configured, false);
    assert.equal(health.readiness.hotelSearchReady, false);

    const searchRes = await fetch(`${baseUrl}/v1/hotels/search`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        destination: 'Paris',
        cityCode: 'PAR',
        checkIn: '2027-06-10',
        checkOut: '2027-06-13',
        guests: 2,
        rooms: 1,
      }),
    });
    assert.equal(searchRes.status, 503);
    const body = await searchRes.json();
    assert.match(body.error, /AMADEUS_CLIENT_ID/);
  } finally {
    await new Promise((r) => server.close(r));
  }
});

test('createHotelsClient authenticates, caches token, searches offers, and normalizes Amadeus response', async () => {
  const calls = [];
  const mockFetch = async (url) => {
    calls.push(String(url));
    if (String(url).includes('/oauth2/token')) {
      return new Response(JSON.stringify({ access_token: 'tok_test_123', expires_in: 1800 }), { status: 200 });
    }
    if (String(url).includes('/by-city')) {
      return new Response(JSON.stringify({ data: [{ hotelId: 'HTL_TYO_1' }] }), { status: 200 });
    }
    if (String(url).includes('/v3/shopping/hotel-offers')) {
      return new Response(
        JSON.stringify({
          data: [
            {
              hotel: {
                hotelId: 'HTL_TYO_1',
                name: 'Shinjuku Sky Hotel',
                cityCode: 'TYO',
                rating: '4',
                address: { lines: ['1-1 Nishi'], cityName: 'Tokyo', countryCode: 'JP' },
                amenities: ['WIFI', 'AIR_CONDITIONING'],
                hotelDistance: { value: 2.5, unit: 'KM' },
                media: [{ uri: 'https://images.example.org/hotel.jpg' }],
              },
              offers: [
                {
                  id: 'ho_1',
                  price: { total: '600.00', currency: 'USD' },
                  room: { description: { text: 'Deluxe Queen Room' } },
                  policies: { refundable: { cancellationRefund: 'REFUNDABLE_UP_TO_DEADLINE' } },
                },
              ],
            },
          ],
        }),
        { status: 200 }
      );
    }
    return new Response('{}', { status: 404 });
  };

  const client = createHotelsClient({
    config: { clientId: 'cid', clientSecret: 'csec', baseUrl: 'https://test.api.amadeus.com' },
    fetchImpl: mockFetch,
  });

  const results = await client.searchHotels({
    destination: 'Tokyo',
    cityCode: 'TYO',
    checkIn: '2027-06-10',
    checkOut: '2027-06-13',
    nights: 3,
    guests: 2,
    rooms: 1,
    currency: 'USD',
  });
  assert.equal(results.length, 1);
  assert.equal(results[0].name, 'Shinjuku Sky Hotel');
  assert.equal(results[0].pricePerNightCents, 20000);
  assert.equal(results[0].totalPriceCents, 60000);
  assert.equal(results[0].rating, 4);
  assert.equal(results[0].distanceKm, 2.5);
  assert.deepEqual(results[0].amenities, ['Wifi', 'Air Conditioning']);
  assert.equal(calls.filter((c) => c.includes('/oauth2/token')).length, 1);
});
