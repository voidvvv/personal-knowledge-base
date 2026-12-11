import { describe, expect, it } from 'vitest';
import { ToolError } from '../../src/errors';
import { parseTimeParam, resolveTime } from '../../src/mcp-server';

/** docs/05 §8：MCP 工具入口的时间参数——默认当前，事件口径用 occurred，不与业务有效区间混用。
 * docs/06 §2.9/D52：日期型按 MCP_MEMO_TIMEZONE 换算（默认北京时间），带时刻无时区拒绝。
 * 注意这是 MCP 的“明确参数”入口，和 Java 主应用的自然语言解析是两条路径（见测试报告）。 */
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

  it('请求级 now：显式传入时 asOf 与 now 用同一个时刻', () => {
    const now = new Date('2026-12-10T00:00:00Z');
    const time = resolveTime({}, { now });
    expect(time.now).toBe(now);
    expect(time.asOf).toBe(now);
  });

  it('记录范围：只给日期按北京时间左闭右开换算', () => {
    const time = resolveTime({ timeField: 'recorded', recordedFrom: DAY, recordedUntil: DAY });
    expect(time.rangeFrom?.toISOString()).toBe('2026-12-09T16:00:00.000Z');
    expect(time.rangeUntil?.toISOString()).toBe('2026-12-10T16:00:00.000Z');
  });

  it('日期型按配置时区换算：换成 UTC 后同一日期取 00:00/次日 00:00', () => {
    const time = resolveTime({ recordedFrom: DAY, recordedUntil: DAY }, { timeZone: 'UTC' });
    expect(time.rangeFrom?.toISOString()).toBe('2026-12-10T00:00:00.000Z');
    expect(time.rangeUntil?.toISOString()).toBe('2026-12-11T00:00:00.000Z');
  });

  it('日期型按配置时区换算：纽约（冬令时 UTC-5）与北京时间不同', () => {
    const time = resolveTime({ asOf: DAY }, { timeZone: 'America/New_York' });
    // 时间点取当天 23:59:59（纽约）= 次日 04:59:59 UTC；asOfDayStart 取当天 00:00（纽约）。
    expect(time.asOf.toISOString()).toBe('2026-12-11T04:59:59.000Z');
    expect(time.asOfDayStart.toISOString()).toBe('2026-12-10T05:00:00.000Z');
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

  it('业务有效范围：用 validFrom/validUntil，且不隐式填充记录范围', () => {
    const time = resolveTime({ timeField: 'valid', validFrom: DAY, validUntil: DAY });
    expect(time.validRangeFrom?.toISOString()).toBe('2026-12-09T16:00:00.000Z');
    expect(time.validRangeUntil?.toISOString()).toBe('2026-12-10T16:00:00.000Z');
    expect(time.occurredRangeFrom).toBeNull();
    // 回归（评审批次）：timeField=valid 时，validFrom/validUntil 只能作为业务有效范围，
    // 不能顺带当成记录范围去过滤“早于查询范围录入、但范围内仍有效”的备忘。
    expect(time.rangeFrom).toBeNull();
    expect(time.rangeUntil).toBeNull();
  });

  it('timeField=valid 时记录范围只认显式 recordedFrom/recordedUntil', () => {
    const time = resolveTime({
      timeField: 'valid', validFrom: '2026-12-01', validUntil: '2026-12-31',
      recordedFrom: '2026-11-01', recordedUntil: '2026-11-30',
    });
    expect(time.rangeFrom?.toISOString()).toBe('2026-10-31T16:00:00.000Z');
    expect(time.rangeUntil?.toISOString()).toBe('2026-11-30T16:00:00.000Z');
    expect(time.validRangeFrom?.toISOString()).toBe('2026-11-30T16:00:00.000Z');
    expect(time.validRangeUntil?.toISOString()).toBe('2026-12-31T16:00:00.000Z');
  });

  it('旧客户端（未给 timeField）保持已部署语义：validFrom/validUntil 仍可当记录范围', () => {
    const time = resolveTime({ validFrom: DAY, validUntil: DAY });
    expect(time.rangeFrom?.toISOString()).toBe('2026-12-09T16:00:00.000Z');
    expect(time.rangeUntil?.toISOString()).toBe('2026-12-10T16:00:00.000Z');
    expect(time.validRangeFrom).toBeNull();
    expect(time.validRangeUntil).toBeNull();
  });

  it('事件时间点与范围同时给：事件模式只用 occurred，记录/有效范围不参与（现行行为）', () => {
    // 交接报告 §4 第 5 条：事件分支目前忽略 recorded/valid 范围，是否叠加有效性还没裁决；
    // M5 按兼容优先保留现行行为，不在本批改语义。
    const time = resolveTime({
      timeField: 'event', asOf: DAY, recordedFrom: '2026-11-01',
      validFrom: '2026-12-01', validUntil: '2026-12-31',
    });
    expect(time.occurredRangeFrom?.toISOString()).toBe('2026-12-09T16:00:00.000Z');
    expect(time.occurredRangeUntil?.toISOString()).toBe('2026-12-10T16:00:00.000Z');
    expect(time.rangeFrom).toBeNull();
    expect(time.rangeUntil).toBeNull();
    expect(time.validRangeFrom).toBeNull();
    expect(time.validRangeUntil).toBeNull();
  });
});

describe('时间写法校验（18.3/D52：带时刻没有时区要拒绝）', () => {
  it('带时区（Z 或 ±HH:mm）按原值参与比较', () => {
    expect(parseTimeParam('2026-12-31T23:59:59+08:00', 'point', 'asOf')?.toISOString())
      .toBe('2026-12-31T15:59:59.000Z');
    expect(parseTimeParam('2026-12-31T23:59:59Z', 'point', 'asOf')?.toISOString())
      .toBe('2026-12-31T23:59:59.000Z');
    expect(parseTimeParam('2026-12-31T23:59:59.123Z', 'point', 'asOf')?.toISOString())
      .toBe('2026-12-31T23:59:59.123Z');
  });

  it('带时刻没有时区：拒绝并指明参数名（asOf 与三族范围都测）', () => {
    const cases: [Record<string, string>, string][] = [
      [{ asOf: '2026-12-31T23:59:59' }, 'asOf'],
      [{ timeField: 'recorded', recordedFrom: '2026-12-31T23:59:59' }, 'recordedFrom'],
      [{ timeField: 'recorded', recordedUntil: '2026-12-31T23:59' }, 'recordedUntil'],
      [{ timeField: 'valid', validFrom: '2026-12-31T23:59:59' }, 'validFrom'],
      [{ timeField: 'valid', validUntil: '2026-12-31 23:59:59' }, 'validUntil'],
      [{ timeField: 'event', occurredFrom: '2026-12-31T23:59:59' }, 'occurredFrom'],
      [{ timeField: 'event', occurredUntil: '2026-12-31T23:59:59' }, 'occurredUntil'],
    ];
    for (const [args, name] of cases) {
      let error: unknown;
      try {
        resolveTime(args);
      } catch (caught: unknown) {
        error = caught;
      }
      expect(error, name).toBeInstanceOf(ToolError);
      expect((error as ToolError).errorCode).toBe('INVALID_PARAMS');
      expect((error as Error).message).toContain(name);
      expect((error as Error).message).toContain('时区');
    }
  });

  it('写不出日期或日期不存在：拒绝并指明参数名', () => {
    expect(() => parseTimeParam('2026-13-01', 'from', 'recordedFrom')).toThrow(/recordedFrom/);
    expect(() => parseTimeParam('2026-02-30', 'from', 'recordedFrom')).toThrow(/recordedFrom/);
    expect(() => parseTimeParam('not-a-time', 'point', 'asOf')).toThrow(/asOf/);
  });

  it('只给日期是合法写法（不要求时区）', () => {
    expect(parseTimeParam('2026-12-31', 'from', 'recordedFrom')?.toISOString())
      .toBe('2026-12-30T16:00:00.000Z');
  });

  it('严格拒绝斜杠、空格、宿主 Date.parse 宽松写法、无效日和 24:00/60 秒', () => {
    for (const raw of [
      '2026/12/31', '12/31/2026', 'December 31, 2026',
      '2026-12-31 23:59:59Z', '2026-12-31T23:59:59 GMT+0800',
      '2026-02-30', '2026-04-31', '2026-13-01',
      '2026-12-31T24:00:00Z', '2026-12-31T23:59:60Z', '2026-12-31T23:59:59+08',
    ]) {
      expect(() => parseTimeParam(raw, 'point', 'asOf'), raw).toThrow(/asOf/);
    }
    expect(() => parseTimeParam('2026/12/31', 'from', 'recordedFrom')).toThrow(/不合法/);
    expect(() => parseTimeParam('2026-02-30', 'from', 'recordedFrom')).toThrow(/不合法/);
  });

  it('显式偏移：±HH:mm 与 ±HHmm 按原值换算，毫秒截断保留三位', () => {
    expect(parseTimeParam('2026-12-31T23:59:59+0800', 'point', 'asOf')?.toISOString())
      .toBe('2026-12-31T15:59:59.000Z');
    expect(parseTimeParam('2026-12-31T23:59:59.123456789Z', 'point', 'asOf')?.toISOString())
      .toBe('2026-12-31T23:59:59.123Z');
    expect(parseTimeParam('2026-12-31T23:59:59z', 'point', 'asOf')?.toISOString())
      .toBe('2026-12-31T23:59:59.000Z');
  });
});

describe('自然日边界（与 Java LocalDate.atStartOfDay 一致）', () => {
  it('Australia/Sydney 两个 DST 日：日界按切换后的 offset，而不是固定当天 offset', () => {
    // 2026-04-05 秋季回拨：00:00 仍是 +11，次日 00:00 已是 +10（这天 25 小时）。
    expect(parseTimeParam('2026-04-05', 'from', 'recordedFrom', 'Australia/Sydney')?.toISOString())
      .toBe('2026-04-04T13:00:00.000Z');
    expect(parseTimeParam('2026-04-05', 'until', 'recordedUntil', 'Australia/Sydney')?.toISOString())
      .toBe('2026-04-05T14:00:00.000Z');
    // 2026-10-04 春季前拨：00:00 仍是 +10，次日 00:00 已是 +11（这天 23 小时）。
    expect(parseTimeParam('2026-10-04', 'from', 'recordedFrom', 'Australia/Sydney')?.toISOString())
      .toBe('2026-10-03T14:00:00.000Z');
    expect(parseTimeParam('2026-10-04', 'until', 'recordedUntil', 'Australia/Sydney')?.toISOString())
      .toBe('2026-10-04T13:00:00.000Z');
    expect(parseTimeParam('2026-10-04', 'point', 'asOf', 'Australia/Sydney')?.toISOString())
      .toBe('2026-10-04T12:59:59.000Z');
  });

  it('30 分钟偏移（Asia/Kolkata）：日界落在整点前半小时', () => {
    expect(parseTimeParam('2026-12-10', 'from', 'recordedFrom', 'Asia/Kolkata')?.toISOString())
      .toBe('2026-12-09T18:30:00.000Z');
    expect(parseTimeParam('2026-12-10', 'until', 'recordedUntil', 'Asia/Kolkata')?.toISOString())
      .toBe('2026-12-10T18:30:00.000Z');
  });

  it('跨午夜跳变（America/Santiago 2026-09-06）：00:00 不存在时落到 01:00', () => {
    expect(parseTimeParam('2026-09-06', 'from', 'recordedFrom', 'America/Santiago')?.toISOString())
      .toBe('2026-09-06T04:00:00.000Z');
    expect(parseTimeParam('2026-09-06', 'until', 'recordedUntil', 'America/Santiago')?.toISOString())
      .toBe('2026-09-07T03:00:00.000Z');
    expect(parseTimeParam('2026-09-06', 'point', 'asOf', 'America/Santiago')?.toISOString())
      .toBe('2026-09-07T02:59:59.000Z');
  });

  it('跨午夜跳变（America/Santiago 2026-04-05，独立审查给的 Java 对照日）', () => {
    expect(parseTimeParam('2026-04-05', 'from', 'recordedFrom', 'America/Santiago')?.toISOString())
      .toBe('2026-04-05T04:00:00.000Z');
  });

  it('30 分钟 DST（Australia/Lord_Howe）：两个切换日的日界各带 30 分钟偏移', () => {
    expect(parseTimeParam('2026-04-05', 'from', 'recordedFrom', 'Australia/Lord_Howe')?.toISOString())
      .toBe('2026-04-04T13:00:00.000Z');
    expect(parseTimeParam('2026-04-05', 'until', 'recordedUntil', 'Australia/Lord_Howe')?.toISOString())
      .toBe('2026-04-05T13:30:00.000Z');
    expect(parseTimeParam('2026-10-04', 'from', 'recordedFrom', 'Australia/Lord_Howe')?.toISOString())
      .toBe('2026-10-03T13:30:00.000Z');
    expect(parseTimeParam('2026-10-04', 'until', 'recordedUntil', 'Australia/Lord_Howe')?.toISOString())
      .toBe('2026-10-04T13:00:00.000Z');
  });

  it('45 分钟偏移的 DST（Pacific/Chatham 2026-09-27）', () => {
    expect(parseTimeParam('2026-09-27', 'from', 'recordedFrom', 'Pacific/Chatham')?.toISOString())
      .toBe('2026-09-26T11:15:00.000Z');
    expect(parseTimeParam('2026-09-27', 'until', 'recordedUntil', 'Pacific/Chatham')?.toISOString())
      .toBe('2026-09-27T10:15:00.000Z');
  });

  it('跨午夜跳变（America/Havana 2026-03-08）与 resolveTime 的 asOf/asOfDayStart 分轴', () => {
    expect(parseTimeParam('2026-03-08', 'from', 'recordedFrom', 'America/Havana')?.toISOString())
      .toBe('2026-03-08T05:00:00.000Z');
    expect(parseTimeParam('2026-03-08', 'until', 'recordedUntil', 'America/Havana')?.toISOString())
      .toBe('2026-03-09T04:00:00.000Z');
    const time = resolveTime({ asOf: '2026-10-04' }, { timeZone: 'Australia/Sydney' });
    expect(time.asOfDayStart.toISOString()).toBe('2026-10-03T14:00:00.000Z');
    expect(time.asOf.toISOString()).toBe('2026-10-04T12:59:59.000Z');
  });
});
