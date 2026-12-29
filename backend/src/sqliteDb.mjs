import fs from 'node:fs';
import path from 'node:path';
import { DatabaseSync, backup as sqliteBackup } from 'node:sqlite';

const SCHEMA_SQL = `
CREATE TABLE IF NOT EXISTS orders (
  order_id TEXT PRIMARY KEY,
  idempotency_key TEXT UNIQUE,
  duffel_order_id TEXT UNIQUE,
  owner_subject TEXT NOT NULL DEFAULT '',
  status TEXT NOT NULL DEFAULT '',
  issuance_attempt_id TEXT NOT NULL DEFAULT '',
  issuing_started_at_iso TEXT NOT NULL DEFAULT '',
  updated_at_iso TEXT NOT NULL DEFAULT '',
  payload_json TEXT NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_orders_owner ON orders(owner_subject);

CREATE TABLE IF NOT EXISTS processed_events (
  event_id TEXT PRIMARY KEY,
  processed_at_ms INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_processed_events_time ON processed_events(processed_at_ms);

CREATE TABLE IF NOT EXISTS quota_accounts (
  subject_key TEXT PRIMARY KEY,
  tier TEXT NOT NULL DEFAULT 'FREE',
  day_key TEXT NOT NULL,
  used INTEGER NOT NULL DEFAULT 0,
  subscription_id TEXT NOT NULL DEFAULT '',
  subscription_status TEXT NOT NULL DEFAULT '',
  current_period_end_iso TEXT NOT NULL DEFAULT '',
  updated_at_ms INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_quota_sub_id ON quota_accounts(subscription_id);

CREATE TABLE IF NOT EXISTS quota_requests (
  subject_key TEXT NOT NULL,
  request_id TEXT NOT NULL,
  day_key TEXT NOT NULL,
  status TEXT NOT NULL,
  module TEXT NOT NULL DEFAULT 'general',
  at_iso TEXT NOT NULL,
  PRIMARY KEY (subject_key, request_id),
  FOREIGN KEY (subject_key) REFERENCES quota_accounts(subject_key) ON DELETE CASCADE
);
CREATE INDEX IF NOT EXISTS idx_quota_requests_day ON quota_requests(subject_key, day_key, status);

CREATE TABLE IF NOT EXISTS revoked_jtis (
  jti TEXT PRIMARY KEY,
  expires_at_sec INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_revoked_jtis_exp ON revoked_jtis(expires_at_sec);

CREATE TABLE IF NOT EXISTS wallet_accounts (
  subject_key TEXT PRIMARY KEY,
  balance_cents INTEGER NOT NULL DEFAULT 0,
  currency TEXT NOT NULL DEFAULT 'USD',
  updated_at_ms INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS wallet_transactions (
  tx_id TEXT PRIMARY KEY,
  idempotency_key TEXT NOT NULL DEFAULT '',
  subject_key TEXT NOT NULL,
  tx_type TEXT NOT NULL,
  amount_cents INTEGER NOT NULL,
  balance_after_cents INTEGER NOT NULL,
  description TEXT NOT NULL,
  receipt_sig TEXT NOT NULL,
  created_at_iso TEXT NOT NULL
);
CREATE UNIQUE INDEX IF NOT EXISTS idx_wallet_tx_idem
  ON wallet_transactions(subject_key, idempotency_key)
  WHERE idempotency_key <> '';
CREATE INDEX IF NOT EXISTS idx_wallet_tx_subject ON wallet_transactions(subject_key, created_at_iso DESC);

CREATE TABLE IF NOT EXISTS wallet_vouchers (
  code_hash TEXT PRIMARY KEY,
  amount_cents INTEGER NOT NULL,
  label TEXT NOT NULL DEFAULT '',
  created_at_iso TEXT NOT NULL,
  redeemed_by TEXT NOT NULL DEFAULT '',
  redeemed_at_iso TEXT NOT NULL DEFAULT ''
);

CREATE TABLE IF NOT EXISTS wallet_funding_requests (
  request_id TEXT PRIMARY KEY,
  subject_key TEXT NOT NULL,
  amount_cents INTEGER NOT NULL,
  reference_code TEXT NOT NULL,
  note TEXT NOT NULL DEFAULT '',
  status TEXT NOT NULL DEFAULT 'PENDING',
  created_at_iso TEXT NOT NULL,
  resolved_at_iso TEXT NOT NULL DEFAULT ''
);
CREATE INDEX IF NOT EXISTS idx_wallet_req_subject ON wallet_funding_requests(subject_key, created_at_iso DESC);
CREATE INDEX IF NOT EXISTS idx_wallet_req_status ON wallet_funding_requests(status, created_at_iso DESC);

CREATE TABLE IF NOT EXISTS wallet_meta (
  key TEXT PRIMARY KEY,
  value TEXT NOT NULL
);
`;

/**
 * Zero-dependency ACID transactional SQL database built on Node 22's `node:sqlite`.
 *
 * Provides PostgreSQL-grade single-node guarantees (WAL durability, foreign keys,
 * unique constraints, indexed lookups, BEGIN IMMEDIATE atomic transactions, and
 * consistent online backups) without running an external Postgres server.
 */
export function openSqliteDb({ persistDir = '', filename = 'neon-ai.db' } = {}) {
  const cleanDir = String(persistDir || '').trim();
  let dbFilePath = ':memory:';
  if (cleanDir) {
    const resolvedBase = path.resolve(cleanDir);
    fs.mkdirSync(resolvedBase, { recursive: true });
    const candidate = path.resolve(resolvedBase, filename);
    if (!candidate.startsWith(resolvedBase + path.sep)) {
      throw new Error('Resolved SQLite database path escapes configured directory.');
    }
    dbFilePath = candidate;
  }

  const db = new DatabaseSync(dbFilePath);
  if (dbFilePath !== ':memory:') {
    try {
      fs.chmodSync(dbFilePath, 0o600);
    } catch {
      // Best-effort permission tightening on platforms that support POSIX modes
    }
    db.exec('PRAGMA journal_mode = WAL;');
    db.exec('PRAGMA synchronous = NORMAL;');
  }
  db.exec('PRAGMA busy_timeout = 5000;');
  db.exec('PRAGMA foreign_keys = ON;');
  db.exec(SCHEMA_SQL);

  // Idempotent migration: rebuild pre-existing `orders` table if it still contains legacy `stripe_session_id`.
  const orderCols = db.prepare('PRAGMA table_info(orders);').all();
  if (orderCols.some((c) => c?.name === 'stripe_session_id')) {
    const colNames = new Set(orderCols.map((c) => c?.name));
    const selIdem = colNames.has('idempotency_key') ? 'idempotency_key' : 'NULL';
    const selDuffel = colNames.has('duffel_order_id') ? 'duffel_order_id' : 'NULL';
    const selOwner = colNames.has('owner_subject') ? 'owner_subject' : "''";
    const selStatus = colNames.has('status') ? 'status' : "''";
    const selIssuance = colNames.has('issuance_attempt_id') ? 'issuance_attempt_id' : "''";
    const selIssuingStart = colNames.has('issuing_started_at_iso') ? 'issuing_started_at_iso' : "''";
    const selUpdatedIso = colNames.has('updated_at_iso') ? 'updated_at_iso' : "''";
    db.exec('BEGIN IMMEDIATE;');
    try {
      db.exec(`
        CREATE TABLE orders_migrated (
          order_id TEXT PRIMARY KEY,
          idempotency_key TEXT UNIQUE,
          duffel_order_id TEXT UNIQUE,
          owner_subject TEXT NOT NULL DEFAULT '',
          status TEXT NOT NULL DEFAULT '',
          issuance_attempt_id TEXT NOT NULL DEFAULT '',
          issuing_started_at_iso TEXT NOT NULL DEFAULT '',
          updated_at_iso TEXT NOT NULL DEFAULT '',
          payload_json TEXT NOT NULL
        );
        INSERT INTO orders_migrated (
          order_id, idempotency_key, duffel_order_id, owner_subject, status,
          issuance_attempt_id, issuing_started_at_iso, updated_at_iso, payload_json
        )
        SELECT
          order_id, ${selIdem}, ${selDuffel}, ${selOwner}, ${selStatus},
          ${selIssuance}, ${selIssuingStart}, ${selUpdatedIso}, payload_json
        FROM orders;
        DROP TABLE orders;
        ALTER TABLE orders_migrated RENAME TO orders;
        CREATE INDEX IF NOT EXISTS idx_orders_owner ON orders(owner_subject);
      `);
      db.exec('COMMIT;');
    } catch (err) {
      try {
        db.exec('ROLLBACK;');
      } catch {
        // Ignore rollback errors if connection already reset
      }
      throw err;
    }
  }

  let txDepth = 0;

  function withTransaction(fn) {
    if (txDepth > 0) {
      const spName = `sp_${txDepth}`;
      txDepth += 1;
      db.exec(`SAVEPOINT ${spName};`);
      try {
        const result = fn(db);
        db.exec(`RELEASE SAVEPOINT ${spName};`);
        return result;
      } catch (err) {
        try {
          db.exec(`ROLLBACK TO SAVEPOINT ${spName};`);
          db.exec(`RELEASE SAVEPOINT ${spName};`);
        } catch {
          // Ignore rollback errors if connection already reset
        }
        throw err;
      } finally {
        txDepth -= 1;
      }
    }
    txDepth += 1;
    db.exec('BEGIN IMMEDIATE;');
    try {
      const result = fn(db);
      db.exec('COMMIT;');
      return result;
    } catch (err) {
      try {
        db.exec('ROLLBACK;');
      } catch {
        // Ignore rollback errors if connection already reset
      }
      throw err;
    } finally {
      txDepth -= 1;
    }
  }

  async function backupTo(destinationPath) {
    const dest = path.resolve(String(destinationPath || '').trim());
    if (!dest) throw new Error('Backup destination path is required.');
    fs.mkdirSync(path.dirname(dest), { recursive: true });
    await sqliteBackup(db, dest);
    try {
      fs.chmodSync(dest, 0o600);
    } catch {
      // Best-effort chmod
    }
    return dest;
  }

  function close() {
    try {
      db.close();
    } catch {
      // Already closed
    }
  }

  function integrityCheck() {
    const row = db.prepare('PRAGMA integrity_check;').get();
    const msg = String(row?.integrity_check || row?.['integrity_check'] || '');
    return { ok: msg.toLowerCase() === 'ok', detail: msg };
  }

  return {
    db,
    dbFilePath,
    withTransaction,
    backupTo,
    integrityCheck,
    close,
  };
}
