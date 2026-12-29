import dns from 'node:dns/promises';
import net from 'node:net';

function ipv4ToInt(ip: string): number {
  const parts = ip.split('.').map(Number);
  return (((parts[0] << 24) | (parts[1] << 16) | (parts[2] << 8) | parts[3]) >>> 0);
}

function inCidr4(ipInt: number, base: string, prefix: number): boolean {
  const mask = prefix === 0 ? 0 : (~((1 << (32 - prefix)) - 1) >>> 0);
  return (ipInt & mask) === (ipv4ToInt(base) & mask);
}

export function isPrivateIp(rawIp: string): boolean {
  let ip = rawIp.trim().toLowerCase();
  const zoneIdx = ip.indexOf('%');
  if (zoneIdx !== -1) ip = ip.slice(0, zoneIdx);

  const family = net.isIP(ip);
  if (family === 4) {
    const n = ipv4ToInt(ip);
    return (
      inCidr4(n, '0.0.0.0', 8) ||
      inCidr4(n, '10.0.0.0', 8) ||
      inCidr4(n, '100.64.0.0', 10) ||
      inCidr4(n, '127.0.0.0', 8) ||
      inCidr4(n, '169.254.0.0', 16) ||
      inCidr4(n, '172.16.0.0', 12) ||
      inCidr4(n, '192.0.0.0', 24) ||
      inCidr4(n, '192.0.2.0', 24) ||
      inCidr4(n, '192.168.0.0', 16) ||
      inCidr4(n, '198.18.0.0', 15) ||
      inCidr4(n, '198.51.100.0', 24) ||
      inCidr4(n, '203.0.113.0', 24) ||
      inCidr4(n, '224.0.0.0', 4) ||
      inCidr4(n, '240.0.0.0', 4)
    );
  }

  if (family === 6) {
    if (ip === '::' || ip === '::1') return true;
    // IPv4-mapped IPv6 addresses: ::ffff:127.0.0.1 or ::ffff:7f00:1
    if (ip.startsWith('::ffff:')) {
      const rest = ip.slice(7);
      if (net.isIP(rest) === 4) return isPrivateIp(rest);
      const hexParts = rest.split(':');
      if (hexParts.length === 2) {
        const hi = parseInt(hexParts[0], 16);
        const lo = parseInt(hexParts[1], 16);
        if (!Number.isNaN(hi) && !Number.isNaN(lo)) {
          const v4 = `${(hi >> 8) & 0xff}.${hi & 0xff}.${(lo >> 8) & 0xff}.${lo & 0xff}`;
          return isPrivateIp(v4);
        }
      }
      return true;
    }
    const firstHextet = parseInt(ip.split(':')[0] || '0', 16);
    if (Number.isNaN(firstHextet)) return true;
    // fc00::/7 (Unique Local Address)
    if ((firstHextet & 0xfe00) === 0xfc00) return true;
    // fe80::/10 (Link-local)
    if ((firstHextet & 0xffc0) === 0xfe80) return true;
    // ff00::/8 (Multicast)
    if ((firstHextet & 0xff00) === 0xff00) return true;
    return false;
  }

  // Reject invalid IP literals conservatively
  return true;
}

export async function assertSafeUrl(rawUrl: string): Promise<URL> {
  let parsed: URL;
  try {
    parsed = new URL(rawUrl);
  } catch {
    throw new Error('Invalid URL');
  }

  if (parsed.protocol !== 'http:' && parsed.protocol !== 'https:') {
    throw new Error(`Disallowed protocol: ${parsed.protocol}`);
  }
  if (parsed.username || parsed.password) {
    throw new Error('Credentials in URL are not allowed');
  }

  const host = parsed.hostname.replace(/^\[|\]$/g, '').toLowerCase();
  if (!host || host === 'localhost' || host.endsWith('.local') || host.endsWith('.internal')) {
    throw new Error(`Disallowed hostname: ${host}`);
  }

  if (net.isIP(host)) {
    if (isPrivateIp(host)) {
      throw new Error(`Disallowed private IP: ${host}`);
    }
    return parsed;
  }

  const results = await dns.lookup(host, { all: true, verbatim: true });
  if (!results.length) {
    throw new Error(`DNS lookup returned no addresses for ${host}`);
  }
  for (const r of results) {
    if (isPrivateIp(r.address)) {
      throw new Error(`Host ${host} resolved to disallowed IP ${r.address}`);
    }
  }
  return parsed;
}
