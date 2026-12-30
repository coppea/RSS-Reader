import crypto from 'node:crypto';
import type { Context, MiddlewareHandler } from 'hono';
import type { AppConfig } from './config.js';

export function safeEqualStr(a: string, b: string): boolean {
  const bufA = Buffer.from(a);
  const bufB = Buffer.from(b);
  if (bufA.length !== bufB.length) return false;
  return crypto.timingSafeEqual(bufA, bufB);
}

export function isAuthenticated(c: Context, config: AppConfig): boolean {
  const authHeader = c.req.header('authorization');
  if (!authHeader || !authHeader.toLowerCase().startsWith('bearer ')) {
    return false;
  }
  const token = authHeader.slice(7).trim();
  if (!token) return false;
  return safeEqualStr(token, config.appToken);
}

export function createAuthMiddleware(config: AppConfig): MiddlewareHandler {
  return async (c, next) => {
    if (!isAuthenticated(c, config)) {
      return c.json({ error: 'Unauthorized' }, 401);
    }
    await next();
  };
}
