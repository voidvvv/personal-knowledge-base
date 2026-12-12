/**
 * 进程内固定窗口限速（best effort，按 isolate/进程）。
 *
 * 说明：Workers 的 isolate 分散在各地域，内存计数不是全局精确值；这里用于挡住
 * 单点暴力尝试与异常刷量。生产还应在 Cloudflare 侧配 Rate Limiting 规则作为第一层
 * （见 docs/09 部署方案）。限速键由服务端从 CF-Connecting-IP 读取，客户端无法指定。
 */

export interface RateLimitResult {
  readonly allowed: boolean
  readonly remaining: number
  readonly retryAfterSeconds: number
}

export interface RateLimiter {
  take(key: string): RateLimitResult
  reset(): void
}

interface Bucket {
  count: number
  resetAt: number
}

export function createRateLimiter(
  limit: number,
  windowMs: number,
  now: () => number,
): RateLimiter {
  const buckets = new Map<string, Bucket>()
  let lastSweep = 0

  function sweep(current: number): void {
    if (current - lastSweep < windowMs) return
    lastSweep = current
    for (const [key, bucket] of buckets) {
      if (bucket.resetAt <= current) buckets.delete(key)
    }
  }

  return {
    take(key: string): RateLimitResult {
      const current = now()
      sweep(current)
      const safeKey = key.slice(0, 64)
      const existing = buckets.get(safeKey)
      if (existing === undefined || existing.resetAt <= current) {
        buckets.set(safeKey, { count: 1, resetAt: current + windowMs })
        return { allowed: true, remaining: Math.max(0, limit - 1), retryAfterSeconds: 0 }
      }
      if (existing.count >= limit) {
        return {
          allowed: false,
          remaining: 0,
          retryAfterSeconds: Math.max(1, Math.ceil((existing.resetAt - current) / 1000)),
        }
      }
      existing.count += 1
      return {
        allowed: true,
        remaining: Math.max(0, limit - existing.count),
        retryAfterSeconds: 0,
      }
    },
    reset(): void {
      buckets.clear()
      lastSweep = 0
    },
  }
}
