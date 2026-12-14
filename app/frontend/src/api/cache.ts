/**
 * 轻量前端读缓存：LRU 淘汰 + TTL 过期 + 并发 in-flight Promise 去重。
 * 仅用于批次静态读接口（市场洞察、岗位详情、示例问句、模型评测等）；失败的 Promise 绝不写入缓存。
 */

export interface CachedRequestOptions {
  /** 缓存生存时间（毫秒），默认 5 分钟 */
  ttlMs?: number;
  /** 最大缓存条目数（LRU 淘汰），默认 64 */
  maxEntries?: number;
  /** 为 true 时跳过读缓存与进行中去重，强制发起新请求并刷新缓存 */
  force?: boolean;
}

interface CacheEntry {
  value: unknown;
  expiresAt: number;
}

const DEFAULT_TTL_MS = 5 * 60_000;
const DEFAULT_MAX_ENTRIES = 64;

const store = new Map<string, CacheEntry>();
const inflight = new Map<string, Promise<unknown>>();

function pruneExpired(now: number): void {
  for (const [k, entry] of store) {
    if (entry.expiresAt <= now) {
      store.delete(k);
    }
  }
}

function writeEntry(key: string, value: unknown, ttlMs: number, maxEntries: number): void {
  if (ttlMs <= 0) return;
  const now = Date.now();
  store.delete(key);
  store.set(key, { value, expiresAt: now + ttlMs });
  if (store.size > maxEntries) {
    pruneExpired(now);
    while (store.size > maxEntries) {
      const oldest = store.keys().next().value;
      if (oldest === undefined) break;
      store.delete(oldest);
    }
  }
}

/**
 * 规范化查询参数，生成稳定的缓存键（与 http.ts 的 cleanParams 一致：忽略 undefined / null / 空串，按键名排序）。
 */
export function buildCacheKey(namespace: string, params?: object): string {
  if (!params) return namespace;
  const entries = Object.entries(params as Record<string, unknown>)
    .filter(([, v]) => v !== undefined && v !== null && v !== '')
    .sort(([a], [b]) => (a < b ? -1 : a > b ? 1 : 0));
  if (!entries.length) return namespace;
  const serialized = entries
    .map(([k, v]) => `${k}=${typeof v === 'object' ? JSON.stringify(v) : String(v)}`)
    .join('&');
  return `${namespace}?${serialized}`;
}

/**
 * 带 LRU、TTL 与并发去重的请求包装器。
 */
export function cachedRequest<T>(
  key: string,
  fetcher: () => Promise<T>,
  opts?: CachedRequestOptions,
): Promise<T> {
  const ttlMs = opts?.ttlMs ?? DEFAULT_TTL_MS;
  const maxEntries = Math.max(1, opts?.maxEntries ?? DEFAULT_MAX_ENTRIES);
  const force = Boolean(opts?.force);

  if (!force) {
    const cached = store.get(key);
    if (cached) {
      if (cached.expiresAt > Date.now()) {
        store.delete(key);
        store.set(key, cached);
        return Promise.resolve(cached.value as T);
      }
      store.delete(key);
    }
    const existing = inflight.get(key);
    if (existing) {
      return existing as Promise<T>;
    }
  }

  const pending: Promise<T> = Promise.resolve()
    .then(() => fetcher())
    .then(
      (data) => {
        if (inflight.get(key) === pending) {
          inflight.delete(key);
          writeEntry(key, data, ttlMs, maxEntries);
        }
        return data;
      },
      (err) => {
        if (inflight.get(key) === pending) {
          inflight.delete(key);
        }
        throw err;
      },
    );

  inflight.set(key, pending);
  return pending;
}

/**
 * 按前缀失效缓存（同时阻止对应进行中请求写回旧值）；不传前缀则清空全部缓存。
 */
export function invalidateCache(prefix?: string): void {
  if (!prefix) {
    store.clear();
    inflight.clear();
    return;
  }
  for (const key of store.keys()) {
    if (key.startsWith(prefix)) {
      store.delete(key);
    }
  }
  for (const key of inflight.keys()) {
    if (key.startsWith(prefix)) {
      inflight.delete(key);
    }
  }
}
