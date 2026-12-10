import { describe, expect, it } from 'vitest';
import { resolveTime } from '../../src/mcp-server';

/** docs/05 §8：MCP 工具入口的时间参数——默认当前，事件口径用 occurred，不与业务有效区间混用。 */
describe('MCP 工具入口时间参数', () => {
  const DAY = '2026-12-10';

  it('不传时间参数时仍按当前、不加任何范围', () => {
    const before = Date.now();
    const time = resolveTime({});
    const after = Date.now();
    expect(time.rangeFrom).toBeNull();
    expect(time.rangeUntil).toBeNull();
    expect(time.validRangeFrom).toBeNull();
    expect(time.occurredRangeFrom).toBeNull();
    expect(time.historyMode).toBe(false);
    expect(time.asOf.getTime()).toBeGreaterThanOrEqual(before);
    expect(time.asOf.getTime()).toBeLessThanOrEqual(after);
  });

  it('记录范围：只给日期按北京时间左闭右开换算', () => {
    const time = resolveTime({ timeField: 'recorded', recordedFrom: DAY, recordedUntil: DAY });
    expect(time.rangeFrom?.toISOString()).toBe('2026-12-09T16:00:00.000Z');
    expect(time.rangeUntil?.toISOString()).toBe('2026-12-10T16:00:00.000Z');
  });

  it('事件时间点：用 occurred 范围，业务有效范围为 null', () => {
    const time = resolveTime({ timeField: 'event', asOf: DAY });
    expect(time.occurredRangeFrom?.toISOString()).toBe('2026-12-09T16:00:00.000Z');
    expect(time.occurredRangeUntil?.toISOString()).toBe('2026-12-10T16:00:00.000Z');
    expect(time.validRangeFrom).toBeNull();
    expect(time.validRangeUntil).toBeNull();
    expect(time.historyMode).toBe(false);
  });

  it('事件时间范围：显式 occurredFrom/occurredUntil', () => {
    const time = resolveTime({ timeField: 'event', occurredFrom: DAY, occurredUntil: '2026-12-12' });
    expect(time.occurredRangeFrom?.toISOString()).toBe('2026-12-09T16:00:00.000Z');
    expect(time.occurredRangeUntil?.toISOString()).toBe('2026-12-12T16:00:00.000Z');
  });

  it('业务有效范围：用 validFrom/validUntil，事件范围保持 null', () => {
    const time = resolveTime({ timeField: 'valid', validFrom: DAY, validUntil: DAY });
    expect(time.validRangeFrom?.toISOString()).toBe('2026-12-09T16:00:00.000Z');
    expect(time.validRangeUntil?.toISOString()).toBe('2026-12-10T16:00:00.000Z');
    expect(time.occurredRangeFrom).toBeNull();
  });
});
