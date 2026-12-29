import fs from 'node:fs';
import path from 'node:path';
import { loadConfig } from './config.js';
import { openDatabase } from './db.js';

function formatStamp(d: Date): string {
  const pad = (n: number) => String(n).padStart(2, '0');
  return `${d.getFullYear()}${pad(d.getMonth() + 1)}${pad(d.getDate())}-${pad(d.getHours())}${pad(d.getMinutes())}${pad(d.getSeconds())}`;
}

export function runBackup(dbPath: string, dataDir: string, keep = 7): string {
  const backupDir = path.join(dataDir, 'backups');
  fs.mkdirSync(backupDir, { recursive: true });
  const target = path.join(backupDir, `rss-${formatStamp(new Date())}.db`);

  const db = openDatabase(dbPath);
  try {
    db.prepare('VACUUM INTO ?').run(target);
  } finally {
    db.close();
  }

  const files = fs.readdirSync(backupDir)
    .filter((f) => f.startsWith('rss-') && f.endsWith('.db'))
    .sort()
    .reverse();
  for (const old of files.slice(keep)) {
    fs.rmSync(path.join(backupDir, old), { force: true });
  }
  return target;
}

const isMain = process.argv[1] && path.resolve(process.argv[1]).endsWith('backup.js');
if (isMain) {
  const config = loadConfig();
  const out = runBackup(config.dbPath, config.dataDir);
  console.log(`[backup] Created online SQLite snapshot: ${out}`);
}
