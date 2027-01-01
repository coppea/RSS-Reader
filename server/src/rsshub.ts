import type { RssDatabase } from './db.js';

export type RsshubTransport = 'direct' | 'proxy';

export interface RsshubSeedInstance {
  baseUrl: string;
  region: string;
  weight: number;
}

/**
 * 内置实例种子：
 * - rsshub.app：官方实例，最容易触发限流，权重压到 1；
 * - 18 个来自 RSSHub 官方文档公共实例列表（rsshub-docs InstanceList.vue）；
 * - 3 个来自社区实测仍可用的公共实例（rss.injahow.cn / rsshub.top / rss.peachyjoy.top）；
 * - 失效实例无需人工剔除：抓取失败会进入冷却，由健康度自然淘汰。
 */
export const RSSHUB_SEED_INSTANCES: readonly RsshubSeedInstance[] = [
  { baseUrl: 'https://rsshub.app', region: '美国', weight: 1 },
  { baseUrl: 'https://rsshub.rssforever.com', region: '阿联酋', weight: 2 },
  { baseUrl: 'https://hub.slarker.me', region: '美国', weight: 2 },
  { baseUrl: 'https://rsshub.pseudoyu.com', region: '法国', weight: 2 },
  { baseUrl: 'https://rsshub.rss.tips', region: '美国', weight: 2 },
  { baseUrl: 'https://rsshub.ktachibana.party', region: '美国', weight: 2 },
  { baseUrl: 'https://rss.owo.nz', region: '德国', weight: 2 },
  { baseUrl: 'https://rss.wudifeixue.com', region: '加拿大', weight: 2 },
  { baseUrl: 'https://rss.littlebaby.life/rsshub', region: '美国', weight: 2 },
  { baseUrl: 'https://rsshub.henry.wang', region: '英国', weight: 2 },
  { baseUrl: 'https://holoxx.f5.si', region: '日本', weight: 2 },
  { baseUrl: 'https://rsshub.umzzz.com', region: '中国香港', weight: 2 },
  { baseUrl: 'https://rsshub.isrss.com', region: '美国', weight: 2 },
  { baseUrl: 'https://rsshub.email-once.com', region: '中国香港', weight: 2 },
  { baseUrl: 'https://rss.datuan.dev', region: '越南', weight: 2 },
  { baseUrl: 'https://rss.4040940.xyz', region: '德国', weight: 2 },
  { baseUrl: 'https://rsshub.cups.moe', region: '美国', weight: 2 },
  { baseUrl: 'https://rss.spriple.org', region: '中国大陆', weight: 2 },
  { baseUrl: 'https://rsshub-balancer.virworks.moe', region: '多地区', weight: 2 },
  { baseUrl: 'https://rss.injahow.cn', region: '', weight: 2 },
  { baseUrl: 'https://rsshub.top', region: '', weight: 2 },
  { baseUrl: 'https://rss.peachyjoy.top', region: '', weight: 2 }
];

/** 单次抓取最多尝试的实例数 */
export const RSSHUB_MAX_ATTEMPTS = 3;
/** 单个实例的尝试超时 */
export const RSSHUB_ATTEMPT_TIMEOUT_MS = 15_000;
/** 一次 RSSHub 抓取的总时长预算（含所有重试） */
export const RSSHUB_TOTAL_BUDGET_MS = 45_000;

export const RSSHUB_COOLDOWN_BASE_SEC = 300;
export const RSSHUB_COOLDOWN_MAX_SEC = 6 * 3600;

export interface RsshubUrlInfo {
  /** 规范化后的路由，始终以单个 `/` 开头，保留查询串 */
  route: string;
}

/**
 * 解析 `rsshub://<route>` 协议地址。
 * 支持 `rsshub://github/issue/1`、`rsshub:///github/issue/1`、带查询串与 `#fragment`。
 */
export function parseRsshubUrl(raw: string): RsshubUrlInfo | null {
  const trimmed = raw.trim();
  if (!/^rsshub:\/\//i.test(trimmed)) return null;
  let rest = trimmed.slice('rsshub://'.length);

  const hashIdx = rest.indexOf('#');
  if (hashIdx >= 0) rest = rest.slice(0, hashIdx);
  if (!rest) return null;
  if (/[\s\u0000-\u001f\u007f\\]/.test(rest)) return null;

  const route = rest.startsWith('/') ? rest.replace(/^\/+/, '/') : `/${rest}`;
  const pathOnly = route.split('?')[0];
  if (!pathOnly || pathOnly === '/') return null;
  return { route };
}

/** 把 RSSHub 协议地址规范化成唯一可存储形式，例如 `rsshub:///github/issue/1` -> `rsshub://github/issue/1` */
export function normalizeRsshubUrl(raw: string): string | null {
  const info = parseRsshubUrl(raw);
  if (!info) return null;
  return `rsshub://${info.route.replace(/^\/+/, '')}`;
}

/** 把规范化路由拼到某个实例地址上（实例 base 可以带路径前缀，如 `https://rss.littlebaby.life/rsshub`） */
export function buildRsshubInstanceUrl(baseUrl: string, route: string): string {
  const base = baseUrl.trim().replace(/\/+$/, '');
  if (!base) throw new Error('RSSHub 实例地址为空');
  if (!route.startsWith('/') || /[\s\\]/.test(route)) throw new Error('无效的 RSSHub 路由');
  const baseOrigin = new URL(base).origin;
  const target = new URL(`${base}${route}`);
  if (target.origin !== baseOrigin) throw new Error('无效的 RSSHub 路由');
  return target.toString();
}

export function computeRsshubCooldownSec(consecutiveFailures: number): number {
  const n = Math.max(1, Math.floor(consecutiveFailures));
  return Math.min(RSSHUB_COOLDOWN_MAX_SEC, RSSHUB_COOLDOWN_BASE_SEC * Math.pow(2, Math.min(n - 1, 16)));
}

export interface RsshubInstanceCandidate {
  base_url: string;
  region: string;
  weight: number;
  consecutive_failures: number;
  cooldown_until: number;
  last_success_at: number | null;
  last_failure_at: number | null;
  last_error: string | null;
}

function shuffleInPlace<T>(items: T[], rand: () => number): T[] {
  for (let i = items.length - 1; i > 0; i--) {
    const roll = Math.min(Math.max(rand(), 0), 0.999999999);
    const j = Math.floor(roll * (i + 1));
    [items[i], items[j]] = [items[j], items[i]];
  }
  return items;
}

/**
 * 按健康度给出本次抓取要依次尝试的实例：
 * 1. 上次成功的实例（sticky）优先；
 * 2. 未冷却的实例按权重降序、同权重随机打散；
 * 3. 冷却中的实例按冷却结束时间升序垫底（仅当可用实例不足时才会被尝试）。
 * 健康状态按出口路径（直连 / 代理）隔离，避免两种网络的结论互相污染。
 */
export function orderRsshubCandidates(
  db: RssDatabase,
  opts: { now: number; transport: RsshubTransport; stickyBase?: string | null; limit?: number; rand?: () => number }
): RsshubInstanceCandidate[] {
  const limit = Math.max(1, opts.limit ?? RSSHUB_MAX_ATTEMPTS);
  const rand = opts.rand ?? Math.random;

  const rows = db
    .prepare(`
      SELECT i.base_url,
             i.region,
             i.weight,
             COALESCE(h.consecutive_failures, 0) AS consecutive_failures,
             COALESCE(h.cooldown_until, 0) AS cooldown_until,
             h.last_success_at,
             h.last_failure_at,
             h.last_error
      FROM rsshub_instances i
      LEFT JOIN rsshub_instance_health h
        ON h.base_url = i.base_url AND h.transport = ?
      WHERE i.enabled = 1
    `)
    .all(opts.transport) as unknown as RsshubInstanceCandidate[];

  const available: RsshubInstanceCandidate[] = [];
  const cooling: RsshubInstanceCandidate[] = [];
  for (const row of rows) {
    if (Number(row.cooldown_until) <= opts.now) available.push(row);
    else cooling.push(row);
  }

  shuffleInPlace(available, rand);
  available.sort((a, b) => Number(b.weight) - Number(a.weight));

  const sticky = opts.stickyBase?.trim().replace(/\/+$/, '') ?? '';
  if (sticky) {
    const idx = available.findIndex((r) => r.base_url === sticky);
    if (idx > 0) {
      const [hit] = available.splice(idx, 1);
      available.unshift(hit);
    }
  }

  cooling.sort((a, b) => Number(a.cooldown_until) - Number(b.cooldown_until));

  return [...available, ...cooling].slice(0, limit);
}

export function markRsshubInstanceSuccess(
  db: RssDatabase,
  baseUrl: string,
  transport: RsshubTransport,
  now: number
): void {
  db.prepare(`
    INSERT INTO rsshub_instance_health (
      base_url, transport, consecutive_failures, cooldown_until, last_success_at, last_failure_at, last_error
    ) VALUES (?, ?, 0, 0, ?, NULL, NULL)
    ON CONFLICT(base_url, transport) DO UPDATE SET
      consecutive_failures = 0,
      cooldown_until = 0,
      last_success_at = excluded.last_success_at,
      last_error = NULL
  `).run(baseUrl, transport, now);
}

export function markRsshubInstanceFailure(
  db: RssDatabase,
  baseUrl: string,
  transport: RsshubTransport,
  now: number,
  error: string
): void {
  const existing = db
    .prepare('SELECT consecutive_failures FROM rsshub_instance_health WHERE base_url = ? AND transport = ?')
    .get(baseUrl, transport) as { consecutive_failures: number } | undefined;
  const failures = Number(existing?.consecutive_failures ?? 0) + 1;
  const cooldownUntil = now + computeRsshubCooldownSec(failures) * 1000;
  db.prepare(`
    INSERT INTO rsshub_instance_health (
      base_url, transport, consecutive_failures, cooldown_until, last_success_at, last_failure_at, last_error
    ) VALUES (?, ?, ?, ?, NULL, ?, ?)
    ON CONFLICT(base_url, transport) DO UPDATE SET
      consecutive_failures = excluded.consecutive_failures,
      cooldown_until = excluded.cooldown_until,
      last_failure_at = excluded.last_failure_at,
      last_error = excluded.last_error
  `).run(baseUrl, transport, failures, cooldownUntil, now, error.slice(0, 200));
}

/** 追加自定义实例（来自环境变量 RSSHUB_INSTANCES），已存在时保留原有配置与健康状态 */
export function seedCustomRsshubInstances(db: RssDatabase, baseUrls: string[]): number {
  const stmt = db.prepare(`
    INSERT OR IGNORE INTO rsshub_instances (base_url, region, weight, enabled, source)
    VALUES (?, '', 2, 1, 'env')
  `);
  let added = 0;
  for (const raw of baseUrls) {
    const base = raw.trim().replace(/\/+$/, '');
    if (!/^https?:\/\//i.test(base)) continue;
    try {
      new URL(base);
    } catch {
      continue;
    }
    const res = stmt.run(base);
    if (Number(res.changes) > 0) added += 1;
  }
  return added;
}

/** 从完整 URL 取出 host（用于错误摘要，避免把整条实例地址塞进 last_error） */
export function rsshubHostOf(baseUrl: string): string {
  try {
    return new URL(baseUrl).host;
  } catch {
    return baseUrl;
  }
}
