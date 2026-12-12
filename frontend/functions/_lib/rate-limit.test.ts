// @vitest-environment node
import { describe, expect, it } from 'vitest'
import { createRateLimiter } from './rate-limit.ts'

describe('固定窗口限速', () => {
  it('达到上限前放行，超限后拒绝并给 Retry-After', () => {
    const now = 1_000
    const limiter = createRateLimiter(2, 60_000, () => now)
    expect(limiter.take('ip').allowed).toBe(true)
    expect(limiter.take('ip').allowed).toBe(true)
    const blocked = limiter.take('ip')
    expect(blocked.allowed).toBe(false)
    expect(blocked.retryAfterSeconds).toBeGreaterThan(0)
  })

  it('窗口结束后恢复，键彼此独立', () => {
    let now = 1_000
    const limiter = createRateLimiter(1, 10_000, () => now)
    expect(limiter.take('a').allowed).toBe(true)
    expect(limiter.take('a').allowed).toBe(false)
    expect(limiter.take('b').allowed).toBe(true)
    now += 10_001
    expect(limiter.take('a').allowed).toBe(true)
  })

  it('reset 清空所有桶', () => {
    const limiter = createRateLimiter(1, 60_000, () => 0)
    expect(limiter.take('x').allowed).toBe(true)
    expect(limiter.take('x').allowed).toBe(false)
    limiter.reset()
    expect(limiter.take('x').allowed).toBe(true)
  })
})
