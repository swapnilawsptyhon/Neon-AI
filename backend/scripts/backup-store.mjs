#!/usr/bin/env node
import fs from 'node:fs';
import path from 'node:path';
import { pathToFileURL } from 'node:url';
import { openSqliteDb } from '../src/sqliteDb.mjs';

/**
 * Online backup & restore CLI for Neon-AI's ACID SQLite database (`neon-ai.db`).
 *
 * Usage:
 *   node scripts/backup-store.mjs backup [dataDir] [backupPath]
 *   node scripts/backup-store.mjs verify [dbPath]
 *   node scripts/backup-store.mjs restore [backupPath] [dataDir]
 */
async function main() {
  const [command = 'backup', arg1 = '', arg2 = ''] = process.argv.slice(2);
  if (command === 'backup') {
    const dataDir = path.resolve(arg1 || process.env.ORDER_STORE_DIR || './data');
    const stamp = new Date().toISOString().replace(/[:.]/g, '-');
    const dest = path.resolve(arg2 || path.join(dataDir, 'backups', `neon-ai-${stamp}.db`));
    const handle = openSqliteDb({ persistDir: dataDir });
    try {
      await handle.backupTo(dest);
      console.log(JSON.stringify({ ok: true, action: 'backup', source: handle.dbFilePath, backup: dest }));
    } finally {
      handle.close();
    }
    return;
  }

  if (command === 'verify') {
    const target = path.resolve(arg1 || path.join(process.env.ORDER_STORE_DIR || './data', 'neon-ai.db'));
    if (!fs.existsSync(target)) {
      throw new Error(`Database file not found: ${target}`);
    }
    const handle = openSqliteDb({ persistDir: path.dirname(target), filename: path.basename(target) });
    try {
      const check = handle.integrityCheck();
      if (!check.ok) {
        throw new Error(`Integrity check failed: ${check.detail}`);
      }
      console.log(JSON.stringify({ ok: true, action: 'verify', db: target, detail: check.detail }));
    } finally {
      handle.close();
    }
    return;
  }

  if (command === 'restore') {
    const src = path.resolve(arg1 || '');
    const dataDir = path.resolve(arg2 || process.env.ORDER_STORE_DIR || './data');
    if (!arg1 || !fs.existsSync(src)) {
      throw new Error(`Backup file not found: ${src}`);
    }
    const srcDb = openSqliteDb({ persistDir: path.dirname(src), filename: path.basename(src) });
    try {
      const check = srcDb.integrityCheck();
      if (!check.ok) {
        throw new Error(`Backup failed integrity check: ${check.detail}`);
      }
      const target = path.join(dataDir, 'neon-ai.db');
      const tmpTarget = `${target}.restore.${process.pid}.tmp`;
      await srcDb.backupTo(tmpTarget);
      fs.renameSync(tmpTarget, target);
      console.log(JSON.stringify({ ok: true, action: 'restore', backup: src, target }));
    } finally {
      srcDb.close();
    }
    return;
  }

  throw new Error(`Unknown command "${command}". Use: backup | verify | restore`);
}

if (process.argv[1] && import.meta.url === pathToFileURL(path.resolve(process.argv[1])).href) {
  main().catch((err) => {
    console.error(JSON.stringify({ ok: false, error: err?.message || String(err) }));
    process.exit(1);
  });
}
