# Neon-AI Backend Production Deployment Guide (Oracle Cloud VM)

This backend is a zero-dependency Node.js 22+ HTTP service designed to run behind an HTTPS reverse proxy (Caddy, Nginx, or Cloudflare Tunnel) on an Oracle Cloud Compute VM with a persistent volume.

## 1. Required Production Environment Variables

Never commit real secrets to Git. Set them in a `0600` env file (e.g., `/etc/neon-ai/backend.env`) or mounted secret files (`/run/secrets/<KEY>`):

| Variable | Required | Purpose |
| --- | --- | --- |
| `NODE_ENV` | Yes | Must be `production`. Automatically enables fail-closed auth and refuses ephemeral `/tmp` storage. |
| `ORDER_STORE_DIR` | Yes | Writable path on a **persistent disk** (e.g. `/var/lib/neon-ai/data`). Startup fails if not writable. |
| `PUBLIC_BASE_URL` | Yes | Public `https://` origin used in Stripe Checkout return/cancel URLs. |
| `FIREBASE_PROJECT_ID` | Recommended | Enables RS256 verification of Android Firebase Auth ID tokens. |
| `AUTH_TOKEN_SECRET` | Yes (for `nt1.*`) | Random secret, **minimum 32 characters**. |
| `AUTH_TOKEN_SECRET_PREVIOUS` | Optional | Previous secret accepted during zero-downtime key rotation. |
| `ADMIN_API_TOKEN` | Recommended | Protects admin routes (`/v1/flights/orders/:id/retry-issue`, `/v1/entitlements/tier`, `/v1/quota/release`). |
| `VAULT_BOOTSTRAP_TOKEN` | Required if using `/setup` without `ADMIN_API_TOKEN` | Random secret (min 16 chars) required on `POST /api/setup/claim` via `X-Setup-Bootstrap-Token` or `Authorization: Bearer`. |
| `TRUST_PROXY` | If behind proxy | Set `true` **only** when behind a single trusted reverse proxy that appends client IP to `X-Forwarded-For`. |
| `STRIPE_SECRET_KEY` | For payments | Live/test Stripe secret key. |
| `STRIPE_WEBHOOK_SECRET` | For payments | Stripe webhook signing secret (`whsec_...`). |
| `STRIPE_PRICE_PRO` / `STRIPE_PRICE_ULTRA` | For subscriptions | Server-side recurring Price IDs from Stripe Dashboard. |
| `DUFFEL_ACCESS_TOKEN` | For flights | Live/test Duffel token. |
| `DUFFEL_WEBHOOK_SECRET` | Optional | Duffel webhook signing secret. |
| `GEMINI_API_KEY` | For `/v1/ai/intent` & council | Server-side Gemini key. |

## 2. Reverse Proxy & HTTPS

- Bind Node.js to `HOST=127.0.0.1` and `PORT=8080`.
- Terminate TLS 1.2+ at Caddy/Nginx and proxy requests to `http://127.0.0.1:8080`.
- Set `TRUST_PROXY=true` only when the proxy is the sole ingress on port 80/443.
- Do **not** expose port `8080` directly to the public internet.
- Restrict `/setup` and `/api/setup/*` at the reverse proxy to operator IPs or SSH port-forwarding where possible.

## 3. Initial Vault Claim (When Using Encrypted Setup UI)

1. Generate a bootstrap secret: `openssl rand -base64 24`.
2. Export it as `VAULT_BOOTSTRAP_TOKEN` (or mount `/run/secrets/VAULT_BOOTSTRAP_TOKEN`).
3. Call `POST /api/setup/claim` with header `X-Setup-Bootstrap-Token: <token>` and JSON `{"passphrase":"<strong passphrase>"}`.
4. After claiming, remove or rotate `VAULT_BOOTSTRAP_TOKEN`. Subsequent claims are permanently blocked (`409 Conflict`).

## 4. Stripe Webhooks

Configure your Stripe webhook endpoint as `https://<your-domain>/v1/webhooks/stripe` with events:
- `checkout.session.completed`
- `checkout.session.async_payment_succeeded`
- `checkout.session.async_payment_failed`
- `checkout.session.expired`
- `customer.subscription.created`
- `customer.subscription.updated`
- `customer.subscription.deleted`
- `invoice.payment_failed`

If a signed flight checkout webhook arrives before its order record finishes persisting, the backend returns **HTTP 503** so Stripe automatically retries instead of discarding the event.

## 5. Graceful Shutdown & Persistence

The server listens for `SIGTERM` and `SIGINT`, flushes both `neon-flight-store.json` and `neon-quota-store.json` atomically to `ORDER_STORE_DIR`, stops accepting new connections, and waits up to 10 seconds before forcing exit.

### Backup & Recovery
- Schedule daily encrypted snapshots of `ORDER_STORE_DIR` (block volume snapshots or `restic`/`rclone` to Object Storage).
- Never run multiple Node.js instances against the same JSON file directory.

## 6. Multi-Instance Database Migration Plan (Future Phase)

Single-instance atomic JSON files are safe for one Oracle VM process with persistent storage. Before horizontally scaling to multiple instances, migrate `store.mjs` and `quota.mjs` to a managed transactional database (PostgreSQL with row-level locks or Cloud Firestore transactions):
1. Deploy schema tables: `orders`, `webhook_events`, `quota_accounts`, `quota_requests`, `revoked_jtis`, and `subscriptions`.
2. Dual-write behind a feature flag for 48 hours and compare counts/checksums.
3. Flip reads to the database while keeping encrypted JSON backups for rollback.
4. Keep the rollback flag ready to revert reads to the snapshot within 5 minutes if error rates spike.

No paid database service is provisioned automatically. Provisioning requires explicit operator approval.

## 7. Verification Checklist

Run before enabling live traffic:
```bash
node --test backend/test/backend.test.mjs
curl -fsS https://<your-domain>/v1/status
```
Confirm in `/v1/status`:
- `auth.clientAuthRequired === true`
- `auth.failClosedAuth === true`
- `flights.persistentStoreEnabled === true`
- `freePlan.quotaStoreEnabled === true`
- `auth.firebaseAuthConfigured === true` (or `perUserSessionsReady === true`)
- `auth.adminAuthConfigured === true`
