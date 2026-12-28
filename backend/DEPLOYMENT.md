# Neon-AI Backend Deployment Guide (No Oracle Cloud)

Neon-AI runs **without Oracle Cloud** by splitting responsibilities:

| Feature | Where it runs | Extra server needed? |
| --- | --- | --- |
| Gemini AI Chat, Agent, Research & Error-Check (`<=30s` ceiling) | Directly on Android via **Firebase AI Logic** | **No** |
| Google Sign-In | Directly on Android via **Firebase Auth + Credential Manager** | **No** |
| Direct real flight search & ticket purchase | **Google Flights** & official airline HTTPS checkout | **No** |
| Live football fixtures (public feeds) | Public zero-key APIs | **No** |
| In-app Duffel flight search, **Google Play Billing** (first-party subscriptions — no PayPal/Stripe by default), server-side 20/day quota, 5-AI Council | Zero-dependency Node.js 22+ container (`backend/Dockerfile`) with ACID SQLite (`node:sqlite` WAL) on **Render, Fly.io, or Railway** | Yes (managed HTTPS + persistent disk) |

---

## Option 1 — Render (Recommended, Easiest Managed HTTPS + Disk)

Use the included [`render.yaml`](./render.yaml) Blueprint:
1. Push this repo to GitHub.
2. In Render Dashboard → **New** → **Blueprint** → select the repo (service root: `backend`).
3. Render automatically creates:
   - Docker service using `backend/Dockerfile` with TLS/HTTPS
   - 1 GB persistent disk mounted at `/app/data` (`ORDER_STORE_DIR=/app/data`, `STORAGE_ENGINE=sqlite`)
   - Generated secrets for `AUTH_TOKEN_SECRET`, `ADMIN_API_TOKEN`, and `VAULT_BOOTSTRAP_TOKEN`
4. Fill in your service keys in Render **Environment** (never commit them):
   - `PUBLIC_BASE_URL` = `https://<your-service>.onrender.com`
   - `FIREBASE_PROJECT_ID` = `gen-lang-client-0688905765` (or your own Firebase project ID)
   - `DEFAULT_PAYMENT_PROVIDER` = `paypal` (default)
   - `PAYPAL_ENV` (`sandbox` or `live`), `PAYPAL_CLIENT_ID`, `PAYPAL_CLIENT_SECRET`, `PAYPAL_WEBHOOK_ID`, `PAYPAL_PLAN_PRO`, `PAYPAL_PLAN_ULTRA`
   - Optional Stripe: `STRIPE_SECRET_KEY`, `STRIPE_WEBHOOK_SECRET`, `STRIPE_PRICE_PRO`, `STRIPE_PRICE_ULTRA`
   - `DUFFEL_ACCESS_TOKEN`, `DUFFEL_WEBHOOK_SECRET`
   - Optional: `GEMINI_API_KEY` (for `/v1/ai/intent`, `/v1/ai/chat` & `/v1/ai/council`), `FOOTBALL_DATA_API_KEY`
5. Keep `numInstances: 1` (`INSTANCE_COUNT=1`, `MULTI_INSTANCE=false`) because SQLite WAL storage is single-instance only.

---

## Option 2 — Fly.io (Global Managed HTTPS + Persistent Volume)

Use the included [`fly.toml`](./fly.toml):
```bash
cd backend
fly launch --no-deploy --copy-config
fly volumes create neon_data --size 1 --region sjc
fly secrets set \
  PUBLIC_BASE_URL="https://<your-app>.fly.dev" \
  FIREBASE_PROJECT_ID="gen-lang-client-0688905765" \
  AUTH_TOKEN_SECRET="$(openssl rand -base64 32)" \
  ADMIN_API_TOKEN="$(openssl rand -base64 24)" \
  VAULT_BOOTSTRAP_TOKEN="$(openssl rand -base64 24)" \
  DEFAULT_PAYMENT_PROVIDER="paypal" \
  PAYPAL_ENV="sandbox" \
  PAYPAL_CLIENT_ID="..." \
  PAYPAL_CLIENT_SECRET="..." \
  PAYPAL_WEBHOOK_ID="..." \
  PAYPAL_PLAN_PRO="..." \
  PAYPAL_PLAN_ULTRA="..." \
  DUFFEL_ACCESS_TOKEN="..."
fly deploy
```
Fly.io terminates TLS automatically and mounts `neon_data` at `/app/data`. Keep **1 machine/replica**.

---

## Option 3 — Railway (Docker + Volume)

Use the included [`railway.json`](./railway.json):
1. Create a new Railway project from this GitHub repo with root directory `backend`.
2. Attach a **Volume** mounted at `/app/data`.
3. Set the same environment variables as Option 1 (`NODE_ENV=production`, `ORDER_STORE_DIR=/app/data`, `STORAGE_ENGINE=sqlite`, `TRUST_PROXY=true`, `REQUIRE_CLIENT_AUTH=true`, plus your keys).
4. Generate a public HTTPS domain in Railway Networking and set `PUBLIC_BASE_URL` to it.
5. Keep **1 replica**.

---

## Required Production Environment Variables

| Variable | Required | Purpose |
| --- | --- | --- |
| `NODE_ENV` | Yes | Must be `production` (enables fail-closed auth & refuses ephemeral `/tmp`). |
| `ORDER_STORE_DIR` | Yes | Persistent writable path (`/app/data`). |
| `STORAGE_ENGINE` | Optional | Defaults to `sqlite` (zero-dep ACID WAL in `neon-ai.db`). Set `json` only for legacy rollback. |
| `INSTANCE_COUNT` / `MULTI_INSTANCE` | Guard | Must remain `1` / `false` in production; server fails closed if scaled > 1 without a shared DB. |
| `PUBLIC_BASE_URL` | Yes | Public `https://` origin for PayPal/Stripe Checkout return & cancel URLs. |
| `FIREBASE_PROJECT_ID` | Recommended | Enables RS256 verification of Android Firebase Auth ID tokens. |
| `AUTH_TOKEN_SECRET` | Yes (for `nt1.*`) | Random secret, minimum 32 characters. |
| `AUTH_TOKEN_SECRET_PREVIOUS` | Optional | Previous secret accepted during zero-downtime rotation. |
| `ADMIN_API_TOKEN` | Recommended | Protects admin routes (`/retry-issue`, `/v1/entitlements/tier`, `/v1/quota/release`). |
| `VAULT_BOOTSTRAP_TOKEN` | If using `/setup` | Random secret (min 16 chars) for one-time `POST /api/setup/claim`. |
| `TRUST_PROXY` | Yes on PaaS | Set `true` behind Render, Fly.io, or Railway ingress proxies. |
| `DEFAULT_PAYMENT_PROVIDER` | Optional | Defaults to `paypal` (sign in & pay). Set `stripe` to make Stripe default. |
| `PAYPAL_ENV` | For PayPal | `sandbox` or `live`. |
| `PAYPAL_CLIENT_ID` / `PAYPAL_CLIENT_SECRET` | For PayPal | Must both be set together (server fails closed in production if only one is provided). |
| `PAYPAL_WEBHOOK_ID` | Required when `PAYPAL_ENV=live` | Enables cryptographic signature verification via PayPal's verify-webhook-signature API. |
| `PAYPAL_PLAN_PRO` / `PAYPAL_PLAN_ULTRA` | For PayPal subs | Server-side PayPal Billing Plan IDs. |
| `STRIPE_SECRET_KEY` / `STRIPE_WEBHOOK_SECRET` | Optional | Optional Stripe API key & webhook signing secret (`whsec_...`). |
| `STRIPE_PRICE_PRO` / `STRIPE_PRICE_ULTRA` | Optional | Optional server-side Stripe recurring Price IDs. |
| `DUFFEL_ACCESS_TOKEN` / `DUFFEL_WEBHOOK_SECRET` | For flights | Live/test Duffel credentials. |
| `GEMINI_API_KEY` | Optional | Server-side `/v1/ai/chat`, `/v1/ai/intent` & `/v1/ai/council`. |

---

## Single-Node ACID SQLite & Backups (No Postgres Needed)

Neon-AI uses Node 22's built-in `node:sqlite` (`WAL` mode, `BEGIN IMMEDIATE` transactions, `busy_timeout=5000`) for orders, webhook deduplication, 20/day Free Plan quota accounting, subscriptions, and revoked tokens.
- Run **1 instance** attached to a persistent disk (`/app/data`).
- Prefer **Render, Fly.io, or Railway** over ephemeral-only serverless storage (like Vercel `/tmp` or stateless Cloud Run).
- Startup fails closed if `MULTI_INSTANCE=true` or `INSTANCE_COUNT>1`.
- Legacy JSON files in `ORDER_STORE_DIR` are automatically migrated into `neon-ai.db` on first boot.
- Online backup, verify, and restore CLI (included in Docker image under `/app/scripts/backup-store.mjs`):

```bash
npm run backup -- backup /app/data /app/data/backup.db
npm run backup -- verify /app/data/backup.db
npm run backup -- restore /app/data/backup.db /app/data-restored
```

---

## PayPal Webhook Setup (Default Provider)

In the [PayPal Developer Dashboard](https://developer.paypal.com), configure webhook URL:
`https://<your-host>/v1/webhooks/paypal`

Subscribe to events:
- `BILLING.SUBSCRIPTION.ACTIVATED`
- `BILLING.SUBSCRIPTION.RE-ACTIVATED`
- `BILLING.SUBSCRIPTION.CANCELLED`
- `BILLING.SUBSCRIPTION.SUSPENDED`
- `BILLING.SUBSCRIPTION.EXPIRED`
- `PAYMENT.SALE.DENIED`
- `PAYMENT.CAPTURE.COMPLETED`

Copy the generated **Webhook ID** into `PAYPAL_WEBHOOK_ID` (required when `PAYPAL_ENV=live`).

---

## Optional Stripe Webhook Setup

If you enable Stripe as an optional payment method, configure `https://<your-host>/v1/webhooks/stripe` with events:
- `checkout.session.completed`
- `checkout.session.async_payment_succeeded`
- `checkout.session.async_payment_failed`
- `checkout.session.expired`
- `customer.subscription.created`
- `customer.subscription.updated`
- `customer.subscription.deleted`
- `invoice.payment_failed`

If a signed flight webhook arrives before its order finishes persisting, the backend returns **HTTP 503** so Stripe automatically retries.

---

## Verification Checklist

```bash
npm --prefix backend test
curl -fsS https://<your-host>/v1/status
```
Confirm in `/v1/status`:
- `auth.clientAuthRequired === true`
- `auth.failClosedAuth === true`
- `flights.persistentStoreEnabled === true`
- `flights.storageEngine === "sqlite"`
- `flights.storageMode === "sqlite-wal-single-node"`
- `flights.multiInstanceSafe === false`
- `flights.defaultPaymentProvider === "paypal"`
- `flights.paypalConfigured === true` (and `flights.paypalWebhookConfigured === true` for live)
- `freePlan.quotaStoreEnabled === true`
- `auth.firebaseAuthConfigured === true` (or `perUserSessionsReady === true`)
- `auth.adminAuthConfigured === true`

Then paste `https://<your-host>` into Neon-AI → **Controls → Backend** and tap **Test & Connect**.
