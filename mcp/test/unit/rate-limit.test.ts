import { describe, expect, it } from 'vitest';
import { createRateLimiter } from '../../src/rate-limit';

describe('限流计数（02·16.3，令牌级固定窗口）', () => {
  it('窗口内计数到上限后拒绝', () => {
    const limiter = createRateLimiter(3);
    expect(limiter.check('k1', 0)).toBe(true);
    expect(limiter.check('k1', 1)).toBe(true);
    expect(limiter.check('k1', 2)).toBe(true);
    expect(limiter.check('k1', 3)).toBe(false);
  });

  it('窗口过期后重新计数', () => {
    const limiter = createRateLimiter(1);
    expect(limiter.check('k1', 0)).toBe(true);
    expect(limiter.check('k1', 59_999)).toBe(false);
    expect(limiter.check('k1', 60_000)).toBe(true);
  });

  it('不同令牌哈希各自计数', () => {
    const limiter = createRateLimiter(1);
    expect(limiter.check('a', 0)).toBe(true);
    expect(limiter.check('b', 1)).toBe(true);
    expect(limiter.check('a', 2)).toBe(false);
  });
});
