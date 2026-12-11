import { describe, expect, it } from 'vitest'
import {
  beijingDate,
  expectedPointDates,
  expectedRangeBanners,
  parsePointBanner,
  parseRangeBanner,
  plannedMemoDates,
} from '../../e2e/memo-time-window'

/** 测试输入一律写显式北京时间，避免跑测试机器的时区参与。 */
const at = (iso: string): number => Date.parse(iso)

describe('memo-time-window 北京时间日期窗口（可控日期验证，不依赖服务）', () => {
  it('普通日期：上个月 15 号只有一个目标日', () => {
    expect(expectedPointDates(
      at('2026-12-11T12:00:00+08:00'),
      at('2026-12-11T12:00:05+08:00'),
    )).toEqual(['2026-11-15'])
  })

  it('月底不再用 45 天窗口硬判：2026-01-29 的目标日仍是 2025-12-15', () => {
    expect(expectedPointDates(
      at('2026-01-29T12:00:00+08:00'),
      at('2026-01-29T12:00:05+08:00'),
    )).toEqual(['2025-12-15'])
  })

  it('跨北京时间月末零点：请求前后两个目标日都接受，第三个月不接受', () => {
    const expected = expectedPointDates(
      at('2026-01-31T23:59:59+08:00'),
      at('2026-02-01T00:00:01+08:00'),
    )
    expect(expected).toEqual(['2025-12-15', '2026-01-15'])
    expect(expected).not.toContain('2025-11-15')
    expect(expected).not.toContain('2026-02-15')
  })

  it('跨北京时间年末零点：请求前后两个目标日都接受', () => {
    expect(expectedPointDates(
      at('2026-12-31T23:59:59+08:00'),
      at('2027-01-01T00:00:01+08:00'),
    )).toEqual(['2026-11-15', '2026-12-15'])
  })

  it('闰年与跨年：2 月 29 日、3 月 1 日、1 月 1 日都按实际日历算', () => {
    expect(expectedPointDates(
      at('2028-03-01T00:00:01+08:00'),
      at('2028-03-01T00:00:02+08:00'),
    )).toEqual(['2028-02-15'])
    expect(expectedPointDates(
      at('2028-02-29T12:00:00+08:00'),
      at('2028-02-29T12:00:01+08:00'),
    )).toEqual(['2028-01-15'])
    expect(expectedPointDates(
      at('2028-01-01T00:00:01+08:00'),
      at('2028-01-01T00:00:02+08:00'),
    )).toEqual(['2027-12-15'])
  })

  it('时间点横幅解析：目标日命中、错日不命中', () => {
    const expected = expectedPointDates(
      at('2026-12-11T12:00:00+08:00'),
      at('2026-12-11T12:00:05+08:00'),
    )
    const parsed = parsePointBanner('已按时间筛选：2026-11-15 当天有效（北京时间）')
    expect(parsed).toBe('2026-11-15')
    expect(expected).toContain(parsed)
    expect(expected).not.toContain('2026-11-16')
    expect(parsePointBanner('已按时间筛选：2026-11-16 当天有效（北京时间）')).toBe('2026-11-16')
    expect(parsePointBanner('不是时间横幅')).toBeNull()
  })

  it('上周范围横幅：7 天与 8 天两种显示口径都接受，错范围不接受', () => {
    const expected = expectedRangeBanners(
      at('2026-12-11T12:00:00+08:00'),
      at('2026-12-11T12:00:05+08:00'),
    )
    expect(expected).toEqual([
      { start: '2026-11-30', end: '2026-12-07' },
      { start: '2026-11-30', end: '2026-12-08' },
    ])
    expect(parseRangeBanner('已按时间筛选：2026-11-30 至 2026-12-08（北京时间）'))
      .toEqual({ start: '2026-11-30', end: '2026-12-08' })
    expect(expected).not.toContainEqual({ start: '2026-11-23', end: '2026-11-30' })
    expect(parseRangeBanner('不是范围横幅')).toBeNull()
  })

  it('周日→周一零点：请求前后两周的范围都接受', () => {
    const expected = expectedRangeBanners(
      at('2026-12-13T23:59:59+08:00'),
      at('2026-12-14T00:00:01+08:00'),
    )
    expect(expected).toHaveLength(4)
    expect(expected).toContainEqual({ start: '2026-11-30', end: '2026-12-08' })
    expect(expected).toContainEqual({ start: '2026-12-07', end: '2026-12-14' })
    expect(expected).not.toContainEqual({ start: '2026-12-08', end: '2026-12-15' })
  })

  it('闰日所在周的写库日期按实际日历算（2028-02-29 是周二）', () => {
    const dates = plannedMemoDates(at('2028-02-29T12:00:00+08:00'))
    expect(beijingDate(dates.lastWednesdayNoon)).toBe('2028-02-23')
    expect(beijingDate(dates.lastMonth10)).toBe('2028-01-10')
  })
})
