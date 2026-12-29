# ⚡ NEON-AI

### One AI. Multiple Worlds. Infinite Possibilities.

**An Android (Kotlin + Jetpack Compose + Material 3) multi-agent AI ecosystem paired with a zero-dependency Node.js 22+ HTTPS backend — uniting intelligent chat, multi-step agents, 5-AI Research Council orchestration, coding blueprints, live travel booking, live football telemetry, Muse workspace, and persistent memory.**

---

## 🏗️ Architecture Overview

| Component | Stack & Details |
|---|---|
| **Android App (`app/`)** | Kotlin, Jetpack Compose, Material Design 3, Navigation/Tab state, `ViewModel` + `StateFlow`, WorkManager (`NeonAiWorker`), `minSdk 24`, `targetSdk 36` |
| **On-App Gemini AI** | **Firebase AI Logic** (`Firebase.ai` + App Check) driving **Gemini 4 Neon** (primary) and **Gemini 4 Hydrogen** (auto-failover / backup) with multimodal image support |
| **Backend (`backend/`)** | Zero-dependency **Node.js 22+** HTTPS API (`backend/src/server.mjs`) with AES-256-GCM `/setup` vault, Duffel v2, first-party Neon Pay wallet + Google Play Billing, optional PayPal Checkout, AI proxy/Council, `football-data.org` v4 proxy, and ACID SQLite WAL storage |
| **Persistence & Privacy** | Device-local `NeonPreferencesStore` + `NeonBackgroundStore` (`android:allowBackup="false"`); server-side ACID SQLite WAL database (`neon-ai.db`) and `0o600` encrypted vault in `backend/data/` |

---

## ✨ Implemented Ecosystem Modules

- **Studio Chat (`ChatStudioScreen`)** — Multi-turn Gemini chat with personas, multimodal image attachment, voice input, WorkManager background execution, and 3-stage pipeline telemetry (`Research -> Draft -> Verify`).
- **Neon Agent (`AgentRunnerDelegate`)** — Enforces **`UNDERSTAND → PLAN → SELECT TOOL → EXECUTE → VERIFY → RESPOND`** with permission gates, input clarification (`NEEDS_INPUT`), timeout/retry recovery, `inFlightStepIds` dedupe, and single-request quota attribution (`runId`).
- **5-AI Research Council (`AiCouncilClient`)** — Calls Grok, Claude, ChatGPT, Meta AI, and Gemini in parallel via `/v1/ai/council` (when backend secrets are configured) plus official platform handoffs.
- **Prompt Lab (`PromptLabScreen`)** — Generates structured JSON software/system blueprints with retry/repair and one-tap handoff to Studio Chat.
- **Live Travel & Checkout (`FlightBookingClient` / `FlightBookingScreen`)** — Live Duffel v2 offer search, fare-verified hosted checkout links (PayPal / Duffel when enabled), signed webhook ticketing (`X-Duffel-Signature`), PNR/e-ticket inspection, and official airline check-in URLs.
- **Neon Shop & Neon Pay Wallet (`CardsWalletScreen`, `NeonShopScreen`)** — First-party Neon Pay stored-value wallet (vouchers, admin-confirmed top-up requests, P2P transfers, HMAC-signed receipts) and Google Play Billing verification with zero external payment processor keys required by default.
- **Football Kingdom (`FootballKingdomViewModel`, `FootballKingdomScreen`)** — Live scores, fixtures, results, standings, and match events across 15+ competitions via zero-key **WorldCup26 Football API (`worldcup26.ir`)** + **OpenFootball JSON** secondary & historical archive (`2025-26` / `2024-25`) + optional `football-data.org` v4, with short-TTL caching, source/freshness attribution, and AI Football Coach.
- **Muse Workspace (`MuseViewModel`, `MuseHubScreen`)** — Goals, proactive ideas & heartbeat, creative spaces, storyboards, inbox triage, subscription audits, and user approvals.
- **Neon Memory & Controls (`LocalPreferencesDelegate`, `EngineMonitorScreen`)** — User-controlled enabled/disabled memories, custom personas, planner tasks, and live backend HTTPS connection & readiness checks.

---

## 🎟️ NEON-AI FREE PLAN — 20 DAILY REQUESTS

Neon AI enforces a unified daily allowance on the Free Plan (`20` AI requests/day):

- **Shared Across All AI Modules:** Studio Chat, Neon Agent tasks, 5-AI Research Council, Prompt Lab / Coding, Neon Shop Concierge, Football Kingdom Coach, and Muse AI actions draw from the same daily pool.
- **1 User Task = 1 Request:** Multi-step Neon Agent executions (classification, 5-AI council step, tool steps, and final synthesis) share a single `requestId` (`runId`) so one user task consumes only **1** request total.
- **Automatic Refund on Failures:** Cancellations before execution or upstream/platform failures refund the reserved request once (`releaseRequest`, idempotent).
- **Daily UTC Reset (`00:00 UTC`):** Daily counters reset automatically at midnight UTC while preserving all chat history, memories, personas, and planner tasks.
- **Atomic & Server-Enforced:** Protected client-side with `Mutex` + persistent storage (`NeonPreferencesStore`, preserved across non-quota preference clears) and reconciled against the backend's `/v1/quota/*` endpoints (`HTTP 429` + `Retry-After`) whenever an HTTPS backend is connected.
- **Paid Tiers (`PRO` / `ULTRA`):** Unlimited daily requests without quota gating.

---

## 🔐 Security Highlights

- Zero hardcoded API keys, bearer tokens, or payment secrets in Kotlin sources or APK (`BuildConfig` only receives optional non-secret `FLIGHT_BACKEND_BASE_URL`).
- `android:allowBackup="false"` and encrypted/mode-`0600` atomic storage in `backend/data/`.
- Webhooks (`X-Duffel-Signature`, Pub/Sub RTDN, optional PayPal) require verified signatures/secrets; backend setup (`/setup`) locks passphrase creation after first claim; admin endpoints (`/v1/flights/orders/:orderId/retry-issue`, `/v1/entitlements/tier`) require `ADMIN_API_TOKEN`.
- Live HTTPS smoke script (`backend/scripts/smoke-live.mjs`) enforces HTTPS and redacts tokens/secret prefixes.

---

## 🚀 Building, Running & Testing

### Android App (`./gradlew`)

```bash
# Optional: point to your deployed HTTPS backend (non-secret URL only)
# Pass -PFLIGHT_BACKEND_BASE_URL=https://<your-host>

# Run all JVM & Robolectric unit tests
./gradlew :app:testDebugUnitTest --console=plain

# Build debug APK
./gradlew :app:assembleDebug
```

### Node.js 22+ Backend (`/backend`)

```bash
cd backend

# Run full backend unit & integration test suite (no external API keys required)
npm test

# Start server locally and configure secrets via /setup vault
npm start
# Open http://localhost:8080/setup  (or run: npm run setup)
```

Live external API calls (server-side Gemini AI proxy, Duffel ticketing, optional PayPal Checkout, 5-AI Council, and `football-data.org`) are gated on valid server-side configuration in `/backend` (via `/setup` encrypted vault, mounted secret files, or host environment variables). See [`backend/README.md`](backend/README.md) for deployment and endpoint details.

---

**GitHub Repository:** https://github.com/swapnilawsptyhon/Neon-AI
