# Neon AI Backend

Zero-dependency **Node.js 22+** HTTPS backend matching the Android `FlightBookingClient` contract for live airline booking (**Duffel API v2** + **Stripe Checkout**) and optional server-side orchestration across all **5 AI platforms** (Grok, Claude, ChatGPT, Meta AI, Gemini).

## Endpoints

| Method & Path | Auth | Purpose |
| --- | --- | --- |
| `GET /health` (`GET /v1/status`, `GET /`) | Public | Health check & boolean config flags (never exposes secrets) |
| `POST /v1/auth/session` | Optional Client Bearer | Issues an HMAC-SHA256 per-user signed Bearer token (`nt1.*`) when `AUTH_TOKEN_SECRET` is configured |
| `GET /v1/auth/me` | Client / User Bearer | Returns authenticated mode, bound `accountId`, and live Free Plan quota snapshot |
| `POST /v1/flights/offers/search` | Optional Bearer | Live Duffel offer search normalized for Neon AI |
| `POST /v1/flights/checkout` | Optional Bearer | Verifies authoritative Duffel fare and creates a Stripe Checkout URL (`Idempotency-Key` supported) |
| `GET /v1/flights/orders/:orderId` | Optional Bearer | Returns order status, PNR, e-ticket, and safe check-in URL (scrubs DOB/email/phone) |
| `POST /v1/flights/orders/:orderId/retry-issue` | `ADMIN_API_TOKEN` | Retries Duffel ticketing for a paid order whose airline request failed transiently |
| `POST /v1/webhooks/stripe` | `Stripe-Signature` HMAC | Verifies payment amount/currency, deduplicates events, and issues the real Duffel ticket |
| `POST /v1/webhooks/duffel` | `X-Duffel-Signature` HMAC | Syncs airline-initiated changes and cancellations |
| `GET /v1/flights/checkout/return` | Public | Dark-themed checkout confirmation page |
| `GET /v1/flights/checkout/cancel` | Public | Dark-themed checkout cancellation page |
| `POST /v1/ai/council` | Optional Bearer | Calls configured Grok, Claude, ChatGPT, Meta AI, and Gemini APIs in parallel |
| `POST /v1/ai/intent` | Optional Bearer | Server-side Gemini structured JSON intent classifier and router |
| `GET /v1/football/competitions` | Optional Bearer | Lists 15 supported competitions, zero-key WorldCup26 + OpenFootball status, and optional `football-data.org` flag |
| `GET /v1/football/competitions/:code/standings` | Optional Bearer | Unified league standings (WorldCup26 zero-key primary or `football-data.org`, 90s cache, zero fabricated tables) |
| `GET /v1/football/competitions/:code/matches` | Optional Bearer | Live scores/fixtures/results (`?status=LIVE\|SCHEDULED\|FINISHED&season=current\|2025-26\|2024-25`), WorldCup26 primary + OpenFootball fallback/archive |
| `GET /v1/football/competitions/:code/matches/:matchId/events` | Optional Bearer | Real match events (goals, penalties, cards, venue) via WorldCup26 with caching and zero invented events |
| `GET /v1/quota` | Optional Bearer + `X-Neon-Account-Id` | Returns authoritative `FREE_DAILY_LIMIT` (default `20/day` UTC) state for the account |
| `POST /v1/quota/consume` | Optional Bearer + `X-Neon-Account-Id` | Atomically reserves 1 Free Plan request (idempotent by `requestId`; HTTP `429` + `Retry-After` when exhausted) |
| `POST /v1/quota/release` | Optional Bearer + `X-Neon-Account-Id` | Idempotently refunds 1 consumed `requestId` on failed/cancelled execution |
| `POST /v1/entitlements/tier` | `ADMIN_API_TOKEN` | Updates an account's membership tier (`FREE`, `PRO`, `ULTRA`) |

> **Shared Request Identity & Fail-Closed Auth:** Passing the same `X-Neon-Account-Id` and `X-Neon-Request-Id` across `/v1/quota/consume`, `/v1/ai/intent`, and `/v1/ai/council` ensures one multi-step user task is charged only **1** Free Plan request (configurable via `FREE_DAILY_LIMIT=20` in `backend/.env.example`). Set `REQUIRE_CLIENT_AUTH=true` in production so private routes fail closed (`HTTP 503`) if neither `BACKEND_CLIENT_TOKEN` nor `AUTH_TOKEN_SECRET` is configured. Idempotent checkout replays verify order ownership (`HTTP 403`), upstream timeouts return `HTTP 504`, and provider error messages redact secret prefixes (`[REDACTED]`).

| `GET /setup` | First-run claim / Passphrase | Web UI to configure keys in an AES-256-GCM encrypted vault (no env vars required) |
| `GET /api/setup/status` | Public | Vault state and per-key configured flags/sources (never exposes secrets) |
| `POST /api/setup/claim` | One-time bootstrap | Creates admin passphrase (`scrypt`) and locks permanently afterward |
| `POST /api/setup/unlock` | Admin passphrase | Decrypts saved keys into server memory and returns a short-lived Bearer token |
| `POST /api/setup/secrets` | Setup Bearer / Admin | Encrypts and hot-reloads keys immediately with zero restart |
| `POST /api/setup/lock` | Setup Bearer / Admin | Wipes decrypted secrets from memory and revokes active sessions |

## Non-Variable Secret Setup (No Environment Variables Required)

Choose whichever option fits your deployment:

1. **First-Run Web Setup (`/setup`)** — Start the server with zero environment variables (`npm start`), open `https://<your-host>/setup`, claim your admin passphrase (stored as an `scrypt` hash), and enter your Duffel, Stripe, webhook, and optional AI keys. Keys are saved encrypted (`AES-256-GCM`) in `backend/data/secrets.enc.json` (mode `0600`) and activate immediately without restarting. After a server restart, visit `/setup` to unlock the vault with your passphrase.
2. **Interactive CLI (`npm run setup`)** — Run `cd backend && npm run setup` to create/unlock the same encrypted vault using hidden terminal prompts (keys never enter shell history or env vars).
3. **Mounted Secret Files (Unattended Restarts)** — For Docker Swarm, Cloud Run Secret Volumes, or Kubernetes Secrets, place one value per file inside `backend/secrets/` or `/run/secrets/` named after the key (e.g., `duffel_access_token`, `stripe_secret_key`, `stripe_webhook_secret`, `public_base_url`). Priority order is: **unlocked vault → mounted secret files → environment variables**.

## Quick Start (Local)

```bash
cd backend
npm start
# Open http://localhost:8080/setup (or run: npm run setup)
```

Run tests (no external keys or network required):

```bash
cd backend
npm test
```

Run read-only opt-in smoke checks against a deployed HTTPS backend (never prints tokens or mutates orders):

```bash
NEON_BACKEND_URL=https://<your-host> npm run smoke:live
# Optional bearer token, auth-401 guard, timeout, and Gemini NEEDS_INPUT check:
NEON_BACKEND_URL=https://<your-host> NEON_CLIENT_TOKEN=<token> SMOKE_EXPECT_AUTH=1 SMOKE_TEST_INTENT=1 SMOKE_TIMEOUT_MS=10000 npm run smoke:live
```

## Deploy (No Oracle Cloud — Render / Fly.io / Railway / Docker)

1. For persistent storage (orders, quota, `/setup` vault), deploy `backend/Dockerfile` with a persistent disk mounted at `/app/data` (`ORDER_STORE_DIR=/app/data`) using the included [`render.yaml`](./render.yaml), [`fly.toml`](./fly.toml), or [`railway.json`](./railway.json). See [`DEPLOYMENT.md`](./DEPLOYMENT.md).
2. For **Vercel** Node.js serverless deployments pointing to `backend/src/server.mjs`: `server.mjs` exports a lazy default `(req, res)` handler and automatically falls back to `/tmp/neon-ai-data` when `/var/task` is read-only. Avoid ephemeral `/tmp` for real paid flight orders until migrating to a transactional database (Cloud Firestore / PostgreSQL).
3. Configure environment variables from `backend/.env.example` in your host's Secrets manager (never commit `.env`).
4. Set `PUBLIC_BASE_URL` to your deployed `https://...` URL.
5. Register `POST https://<your-host>/v1/webhooks/stripe` in Stripe Dashboard for:
   - `checkout.session.completed`
   - `checkout.session.async_payment_succeeded`
   - `checkout.session.async_payment_failed`
   - `checkout.session.expired`
6. Set `STRIPE_WEBHOOK_SECRET` to the webhook signing secret (`whsec_...`).
7. Rebuild or connect the Android app with `FLIGHT_BACKEND_BASE_URL=https://<your-host>` (public non-secret URL only).

## Moving From Sandbox to Live Airline Tickets

1. Start with a Duffel **test** token (`duffel_test_...`) and Stripe **test** key (`sk_test_...`).
2. Fund your Duffel balance and enable live ticketing in your Duffel account, then swap to `duffel_live_...` and `sk_live_...`.
3. Enable Cards, Google Pay, and Link inside your Stripe Dashboard — Stripe Checkout automatically renders them with 3D Secure.
