// 令牌级内存限流（02·16.3）：按收到的令牌哈希分桶，固定 60 秒窗口，
// MCP_RATE_LIMIT_PER_MIN 默认 60 次/分钟/令牌。内存计数是单实例口径。
export interface RateLimiter {
  check(key: string, nowMs: number): boolean;
}

const WINDOW_MS = 60_000;
const MAX_KEYS = 10_000;

interface Bucket {
  windowStartMs: number;
  count: number;
}

export function createRateLimiter(limitPerMin: number): RateLimiter {
  const buckets = new Map<string, Bucket>();
  return {
    check(key: string, nowMs: number): boolean {
      sweepStale(buckets, nowMs);
      const existing = buckets.get(key);
      if (existing === undefined || nowMs - existing.windowStartMs >= WINDOW_MS) {
        buckets.set(key, { windowStartMs: nowMs, count: 1 });
        return true;
      }
      if (existing.count >= limitPerMin) {
        return false;
      }
      buckets.set(key, { windowStartMs: existing.windowStartMs, count: existing.count + 1 });
      return true;
    },
  };
}

// 兜底清理：键数超阈值时丢弃已过窗口的桶，防止被随机令牌撑爆内存。
function sweepStale(buckets: Map<string, Bucket>, nowMs: number): void {
  if (buckets.size <= MAX_KEYS) {
    return;
  }
  for (const [key, bucket] of buckets) {
    if (nowMs - bucket.windowStartMs >= WINDOW_MS) {
      buckets.delete(key);
    }
  }
}
