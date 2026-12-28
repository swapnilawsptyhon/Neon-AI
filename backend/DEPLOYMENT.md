# Neon-AI Backend Deployment Guide (No Oracle Cloud)

Neon-AI runs **without Oracle Cloud** by splitting responsibilities:

| Feature | Where it runs | Extra server needed? |
| --- | --- | --- |
| Gemini AI Chat, Agent, Research & Error-Check (`<=30s` ceiling) | Directly on Android via **Firebase AI Logic** | **No** |
| Google Sign-In | Directly on Android via **Firebase Auth + Credential Manager** | **No** |
| Direct real flight search & ticket purchase | **Google Flights** & official airline HTTPS checkout | **No** |
| Live football fixtures (public feeds) | Public zero-key APIs | **No** |
| In-app Duffel ticketing, Stripe Hosted Checkout & subscriptions, server-side 20/day quota, 5-AI Council | Zero-dependency Node.js 22+ container (`backend/Dockerfile`) on **Render, Fly.io, or Railway** | Yes (managed HTTPS + persistent disk) |

---

## Option 1 — Render (Recommended, Easiest Managed HTTPS + Disk)

Use the included [`render.yaml`](./render.yaml) Blueprint:
1. Push this repo to GitHub.
2. In Render Dashboard → **New** → **Blueprint** → select the repo (service root: `backend`).
3. Render automatically creates:
   - Docker service using `backend/Dockerfile` with TLS/HTTPS
   - 1 GB persistent disk mounted at `/app/data` (`ORDER_STORE_DIR=/app/data`)
   - Generated secrets for `AUTH_TOKEN_SECRET`, `ADMIN_API_TOKEN`, and `VAULT_BOOTSTRAP_TOKEN`
4. Fill in your service keys in Render **Environment** (never commit them):
   - `PUBLIC_BASE_URL` = `https://<your-service>.onrender.com`
   - `FIREBASE_PROJECT_ID` = `gen-lang-client-0688905765` (or your own Firebase project ID)
   - `STRIPE_SECRET_KEY`, `STRIPE_WEBHOOK_SECRET`, `STRIPE_PRICE_PRO`, `STRIPE_PRICE_ULTRA`
   - `DUFFEL_ACCESS_TOKEN`, `DUFFEL_WEBHOOK_SECRET`
   - Optional: `GEMINI_API_KEY` (for `/v1/ai/intent` & `/v1/ai/council`), `FOOTBALL_DATA_API_KEY`
5. Keep `numInstances: 1` so atomic JSON stores stay consistent.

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
  STRIPE_SECRET_KEY="..." \
  STRIPE_WEBHOOK_SECRET="..." \
  STRIPE_PRICE_PRO="..." \
  STRIPE_PRICE_ULTRA="..." \
  DUFFEL_ACCESS_TOKEN="..."
fly deploy
```
Fly.io terminates TLS automatically and mounts `neon_data` at `/app/data`.

---

## Option 3 — Railway (Docker + Volume)

Use the included [`railway.json`](./railway.json):
1. Create a new Railway project from this GitHub repo with root directory `backend`.
2. Attach a **Volume** mounted at `/app/data`.
3. Set the same environment variables as Option 1 (`NODE_ENV=production`, `ORDER_STORE_DIR=/app/data`, `TRUST_PROXY=true`, `REQUIRE_CLIENT_AUTH=true`, plus your keys).
4. Generate a public HTTPS domain in Railway Networking and set `PUBLIC_BASE_URL` to it.
5. Keep **1 replica**.

---

## Required Production Environment Variables

| Variable | Required | Purpose |
| --- | --- | --- |
| `NODE_ENV` | Yes | Must be `production` (enables fail-closed auth & refuses ephemeral `/tmp`). |
| `ORDER_STORE_DIR` | Yes | Persistent writable path (`/app/data`). |
| `PUBLIC_BASE_URL` | Yes | Public `https://` origin for Stripe Checkout return/cancel URLs. |
| `FIREBASE_PROJECT_ID` | Recommended | Enables RS256 verification of Android Firebase Auth ID tokens. |
| `AUTH_TOKEN_SECRET` | Yes (for `nt1.*`) | Random secret, minimum 32 characters. |
| `AUTH_TOKEN_SECRET_PREVIOUS` | Optional | Previous secret accepted during zero-downtime rotation. |
| `ADMIN_API_TOKEN` | Recommended | Protects admin routes (`/retry-issue`, `/v1/entitlements/tier`, `/v1/quota/release`). |
| `VAULT_BOOTSTRAP_TOKEN` | If using `/setup` | Random secret (min 16 chars) for one-time `POST /api/setup/claim`. |
| `TRUST_PROXY` | Yes on PaaS | Set `true` behind Render, Fly.io, or Railway ingress proxies. |
| `STRIPE_SECRET_KEY` / `STRIPE_WEBHOOK_SECRET` | For payments | Stripe API key & webhook signing secret (`whsec_...`). |
| `STRIPE_PRICE_PRO` / `STRIPE_PRICE_ULTRA` | For subscriptions | Server-side recurring Price IDs. |
| `DUFFEL_ACCESS_TOKEN` / `DUFFEL_WEBHOOK_SECRET` | For flights | Live/test Duffel credentials. |
| `GEMINI_API_KEY` | Optional | Only for server-side `/v1/ai/intent` & `/v1/ai/council` (Android AI uses Firebase directly). |

---

## Note on Serverless Hosts (Vercel / Cloud Run)

Because this backend uses single-instance atomic JSON files for orders, webhooks, and daily quotas:
- **Prefer Render, Fly.io, or Railway** (with a persistent disk mounted at `/app/data`).
- Avoid ephemeral-only serverless storage (like Vercel `/tmp` or stateless Cloud Run) for **real paid flight orders or Stripe webhooks** until `store.mjs` and `quota.mjs` are migrated to a transactional database (Cloud Firestore or PostgreSQL).

---

## Stripe Webhook Setup

Configure `https://<your-host>/v1/webhooks/stripe` with events:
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
node --test backend/test/backend.test.mjs
curl -fsS https://<your-host>/v1/status
```
Confirm in `/v1/status`:
- `auth.clientAuthRequired === true`
- `auth.failClosedAuth === true`
- `flights.persistentStoreEnabled === true`
- `freePlan.quotaStoreEnabled === true`
- `auth.firebaseAuthConfigured === true` (or `perUserSessionsReady === true`)
- `auth.adminAuthConfigured === true`

Then paste `https://<your-host>` into Neon-AI → **Controls → Backend** and tap **Test & Connect**.
