import crypto from 'node:crypto';
import type { Context, MiddlewareHandler } from 'hono';
import { getCookie, setCookie, deleteCookie } from 'hono/cookie';
import type { AppConfig } from './config.js';

export const SESSION_COOKIE = 'rss_session';
const SESSION_TTL_MS = 30 * 24 * 60 * 60 * 1000;
const RATE_WINDOW_MS = 15 * 60 * 1000;
const RATE_MAX_FAILURES = 10;

interface RateEntry {
  count: number;
  resetAt: number;
}

const failureMap = new Map<string, RateEntry>();

export function safeEqualStr(a: string, b: string): boolean {
  const bufA = Buffer.from(a);
  const bufB = Buffer.from(b);
  if (bufA.length !== bufB.length) return false;
  return crypto.timingSafeEqual(bufA, bufB);
}

export function createSessionValue(hmacSecret: string, now = Date.now()): string {
  const exp = now + SESSION_TTL_MS;
  const nonce = crypto.randomBytes(12).toString('base64url');
  const payload = `${exp}.${nonce}`;
  const sig = crypto.createHmac('sha256', hmacSecret).update(`session:${payload}`).digest('base64url');
  return `${payload}.${sig}`;
}

export function verifySessionValue(value: string | undefined, hmacSecret: string, now = Date.now()): boolean {
  if (!value) return false;
  const parts = value.split('.');
  if (parts.length !== 3) return false;
  const [expStr, nonce, sig] = parts;
  const exp = Number(expStr);
  if (!Number.isFinite(exp) || exp < now || !nonce || !sig) return false;
  const expected = crypto.createHmac('sha256', hmacSecret).update(`session:${expStr}.${nonce}`).digest('base64url');
  return safeEqualStr(sig, expected);
}

export function isRequestSecure(c: Context): boolean {
  const forwarded = c.req.header('x-forwarded-proto');
  if (forwarded) {
    return forwarded.split(',')[0].trim().toLowerCase() === 'https';
  }
  return c.req.url.startsWith('https://');
}

export function setSessionCookie(c: Context, config: AppConfig): void {
  const val = createSessionValue(config.hmacSecret);
  setCookie(c, SESSION_COOKIE, val, {
    httpOnly: true,
    sameSite: 'Lax',
    path: '/',
    secure: isRequestSecure(c),
    maxAge: Math.floor(SESSION_TTL_MS / 1000)
  });
}

export function clearSessionCookie(c: Context): void {
  deleteCookie(c, SESSION_COOKIE, { path: '/' });
}

export function isAuthenticated(c: Context, config: AppConfig): boolean {
  const authHeader = c.req.header('authorization');
  if (authHeader && authHeader.toLowerCase().startsWith('bearer ')) {
    const token = authHeader.slice(7).trim();
    if (safeEqualStr(token, config.appToken)) return true;
  }
  const cookieVal = getCookie(c, SESSION_COOKIE);
  return verifySessionValue(cookieVal, config.hmacSecret);
}

export function createAuthMiddleware(config: AppConfig): MiddlewareHandler {
  return async (c, next) => {
    if (!isAuthenticated(c, config)) {
      return c.json({ error: 'Unauthorized' }, 401);
    }
    await next();
  };
}

export function getClientIp(c: Context): string {
  const xff = c.req.header('x-forwarded-for');
  if (xff) return xff.split(',')[0].trim();
  return c.req.header('x-real-ip') || 'local';
}

export function checkLoginRateLimit(ip: string, now = Date.now()): boolean {
  const entry = failureMap.get(ip);
  if (!entry || entry.resetAt <= now) {
    return true;
  }
  return entry.count < RATE_MAX_FAILURES;
}

export function recordLoginFailure(ip: string, now = Date.now()): void {
  const entry = failureMap.get(ip);
  if (!entry || entry.resetAt <= now) {
    failureMap.set(ip, { count: 1, resetAt: now + RATE_WINDOW_MS });
  } else {
    entry.count += 1;
  }
}

export function clearLoginFailures(ip: string): void {
  failureMap.delete(ip);
}
