import { READ_LATER_FEED_URL, type PurgeResult, type RetentionStatus } from '@rss-reader/shared';
import { deleteEntryFts, type RssDatabase } from './db.js';

const RETENTION_SETTINGS_KEY = 'retention_settings';
const DEFAULT_RETENTION_DAYS = 90;
const DAY_MS = 86_400_000;

interface StoredRetentionSettings {
  retentionDays?: number;
  lastPurgeAt?: number | null;
}

function readStoredRetention(db: RssDatabase): { retentionDays: number; lastPurgeAt: number | null } {
  const row = db.prepare('SELECT value FROM settings WHERE key = ?').get(RETENTION_SETTINGS_KEY) as
    | { value: string }
    | undefined;
  if (!row?.value) {
    return { retentionDays: DEFAULT_RETENTION_DAYS, lastPurgeAt: null };
  }
  try {
    const parsed = JSON.parse(row.value) as StoredRetentionSettings;
    const rawDays = Number(parsed.retentionDays);
    const retentionDays =
      Number.isFinite(rawDays) && rawDays >= 0 && rawDays <= 3650 ? Math.floor(rawDays) : DEFAULT_RETENTION_DAYS;
    const lastPurgeAt = parsed.lastPurgeAt != null && Number.isFinite(Number(parsed.lastPurgeAt))
      ? Number(parsed.lastPurgeAt)
      : null;
    return { retentionDays, lastPurgeAt };
  } catch {
    return { retentionDays: DEFAULT_RETENTION_DAYS, lastPurgeAt: null };
  }
}

function writeStoredRetention(db: RssDatabase, data: { retentionDays: number; lastPurgeAt: number | null }): void {
  db.prepare(`
    INSERT INTO settings (key, value) VALUES (?, ?)
    ON CONFLICT(key) DO UPDATE SET value = excluded.value
  `).run(RETENTION_SETTINGS_KEY, JSON.stringify(data));
}

export function getRetentionStatus(db: RssDatabase): RetentionStatus {
  const { retentionDays, lastPurgeAt } = readStoredRetention(db);
  const totalEntries = Number((db.prepare('SELECT COUNT(*) AS c FROM entries').get() as { c: number }).c);
  const starredEntries = Number((db.prepare('SELECT COUNT(*) AS c FROM entries WHERE starred = 1').get() as { c: number }).c);

  let expirableEntries = 0;
  if (retentionDays > 0) {
    const cutoff = Date.now() - retentionDays * DAY_MS;
    expirableEntries = Number(
      (db.prepare(
        'SELECT COUNT(*) AS c FROM entries WHERE starred = 0 AND published_at < ? AND feed_id NOT IN (SELECT id FROM feeds WHERE url = ?)'
      ).get(cutoff, READ_LATER_FEED_URL) as { c: number }).c
    );
  }

  return {
    retentionDays,
    lastPurgeAt,
    totalEntries,
    starredEntries,
    expirableEntries
  };
}

export function saveRetentionDays(db: RssDatabase, rawDays: number): RetentionStatus {
  const n = Number(rawDays);
  if (!Number.isFinite(n) || n < 0 || n > 3650) {
    throw new Error('保留天数需在 0 到 3650 之间（0 表示不自动清理）');
  }
  const days = Math.floor(n);
  const current = readStoredRetention(db);
  writeStoredRetention(db, { retentionDays: days, lastPurgeAt: current.lastPurgeAt });
  return getRetentionStatus(db);
}

export function purgeExpiredEntries(db: RssDatabase, overrideDays?: number): PurgeResult {
  const current = readStoredRetention(db);
  const retentionDays =
    overrideDays !== undefined && Number.isFinite(Number(overrideDays))
      ? Math.max(0, Math.min(3650, Math.floor(Number(overrideDays))))
      : current.retentionDays;
  const now = Date.now();

  if (retentionDays <= 0) {
    const remaining = Number((db.prepare('SELECT COUNT(*) AS c FROM entries').get() as { c: number }).c);
    return { deleted: 0, remaining, retentionDays: 0, ranAt: now };
  }

  const cutoff = now - retentionDays * DAY_MS;
  let deleted = 0;

  db.exec('BEGIN');
  try {
    const ids = db.prepare(
      'SELECT id FROM entries WHERE starred = 0 AND published_at < ? AND feed_id NOT IN (SELECT id FROM feeds WHERE url = ?)'
    ).all(cutoff, READ_LATER_FEED_URL) as Array<{
      id: number;
    }>;
    for (const row of ids) {
      deleteEntryFts(db, row.id);
    }
    const res = db.prepare(
      'DELETE FROM entries WHERE starred = 0 AND published_at < ? AND feed_id NOT IN (SELECT id FROM feeds WHERE url = ?)'
    ).run(cutoff, READ_LATER_FEED_URL);
    deleted = Number(res.changes);
    writeStoredRetention(db, { retentionDays: current.retentionDays, lastPurgeAt: now });
    db.exec('COMMIT');
  } catch (err) {
    db.exec('ROLLBACK');
    throw err;
  }

  const remaining = Number((db.prepare('SELECT COUNT(*) AS c FROM entries').get() as { c: number }).c);
  return { deleted, remaining, retentionDays, ranAt: now };
}
