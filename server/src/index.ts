import { serve } from '@hono/node-server';
import { loadConfig } from './config.js';
import { openDatabase } from './db.js';
import { seedCustomRsshubInstances } from './rsshub.js';
import { FeedScheduler } from './scheduler.js';
import { createApp } from './app.js';

const config = loadConfig();
const db = openDatabase(config.dbPath);
seedCustomRsshubInstances(db, config.rsshubInstances);
const scheduler = new FeedScheduler(db, config);
const app = createApp(db, config, scheduler);

const server = serve(
  {
    fetch: app.fetch,
    port: config.port
  },
  (info) => {
    console.log(`[rss-reader] Listening on http://127.0.0.1:${info.port} (db: ${config.dbPath})`);
    scheduler.start();
  }
);

function shutdown() {
  console.log('[rss-reader] Shutting down...');
  scheduler.stop();
  server.close(() => {
    db.close();
    process.exit(0);
  });
}

process.on('SIGINT', shutdown);
process.on('SIGTERM', shutdown);
