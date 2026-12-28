import crypto from 'node:crypto';
import fs from 'node:fs';
import path from 'node:path';

const DEFAULT_MAX_ENTRIES = 100_000;
const DEFAULT_FALLBACK_TTL_SECONDS = 86_400;

function writeFileAtomic(filePath, content) {
  const dir = path.dirname(filePath);
  fs.mkdirSync(dir, { recursive: true });
  const tmpPath = `${filePath}.${process.pid}.${Date.now()}.${crypto.randomBytes(4).toString('hex')}.tmp`;
  fs.writeFileSync(tmpPath, content, { encoding: 'utf8', mode: 0o600 });
  fs.renameSync(tmpPath, filePath);
}

/**
 * Durable, single-instance persistent store for revoked `nt1.*` session JTIs.
 * Implements `has(jti)` so it plugs directly into `verifyUserSessionToken({ revokedJtis })`.
 * Automatically prunes expired JTIs using their token `exp` timestamp so revoked tokens
 * remain rejected across restarts until their natural expiration.
 */
export function createRevocationStore({
  persistDir = '',
  maxEntries = DEFAULT_MAX_ENTRIES,
  now = () => Date.now(),
} = {}) {
  const cleanDir = String(persistDir || '').trim();
  const storeFilePath = cleanDir ? path.join(path.resolve(cleanDir), 'neon-revoked-jtis.json') : '';
  const entries = new Map(); // jti -> expiresAtSec

  function pruneExpired(nowSec = Math.floor(now() / 1000)) {
    let removed = 0;
    for (const [jti, expSec] of entries.entries()) {
      if (!Number.isFinite(expSec) || expSec <= nowSec) {
        entries.delete(jti);
        removed += 1;
      }
    }
    return removed;
  }

  function load() {
    if (!storeFilePath) return;
    try {
      if (!fs.existsSync(storeFilePath)) return;
      const raw = fs.readFileSync(storeFilePath, 'utf8');
      if (!raw.trim()) return;
      const parsed = JSON.parse(raw);
      const mapObj = parsed && typeof parsed.revoked === 'object' ? parsed.revoked : {};
      const nowSec = Math.floor(now() / 1000);
      for (const [jti, exp] of Object.entries(mapObj)) {
        const cleanJti = String(jti || '').trim();
        const expSec = Number(exp);
        if (cleanJti && cleanJti.length <= 128 && Number.isFinite(expSec) && expSec > nowSec) {
          entries.set(cleanJti, Math.trunc(expSec));
        }
      }
    } catch {
      // If file is unreadable/corrupted on boot, keep empty map rather than crashing unrelated reads.
    }
  }

  function persist() {
    if (!storeFilePath) return;
    pruneExpired();
    const obj = Object.create(null);
    for (const [jti, expSec] of entries.entries()) {
      obj[jti] = expSec;
    }
    writeFileAtomic(
      storeFilePath,
      JSON.stringify({ version: 1, updatedAtIso: new Date(now()).toISOString(), revoked: obj })
    );
  }

  load();

  function revoke(jti, expiresAtSec = 0) {
    const cleanJti = String(jti || '').trim();
    if (!cleanJti || cleanJti.length > 128) return false;
    const nowSec = Math.floor(now() / 1000);
    pruneExpired(nowSec);
    const parsedExp = Number(expiresAtSec);
    const safeExp =
      Number.isFinite(parsedExp) && parsedExp > nowSec
        ? Math.trunc(parsedExp)
        : nowSec + DEFAULT_FALLBACK_TTL_SECONDS;
    entries.set(cleanJti, safeExp);
    while (entries.size > maxEntries) {
      const oldest = entries.keys().next().value;
      if (oldest === undefined) break;
      entries.delete(oldest);
    }
    persist();
    return true;
  }

  function has(jti) {
    const cleanJti = String(jti || '').trim();
    if (!cleanJti) return false;
    const expSec = entries.get(cleanJti);
    if (expSec === undefined) return false;
    const nowSec = Math.floor(now() / 1000);
    if (!Number.isFinite(expSec) || expSec <= nowSec) {
      entries.delete(cleanJti);
      return false;
    }
    return true;
  }

  function size() {
    pruneExpired();
    return entries.size;
  }

  function flush() {
    persist();
  }

  return {
    revoke,
    has,
    size,
    flush,
    storeFilePath,
  };
}
