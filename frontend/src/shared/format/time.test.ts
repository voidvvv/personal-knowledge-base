import { describe, expect, it } from 'vitest'
import dayjs from 'dayjs'
import { DISPLAY_TIME_FORMAT, formatBeijingDate, formatBeijingDateTime, formatBeijingInput, formatDateTime, formatRelativeTime } from './time'

describe('formatDateTime', () => {
  it('formatsIsoToLocalDateTimeWithoutSecondsOrTimezoneSuffix', () => {
    const iso = '2026-12-06T00:10:42.396185Z'
    const rendered = formatDateTime(iso)
    expect(rendered).toMatch(/^\d{4}-\d{2}-\d{2} \d{2}:\d{2}$/)
    expect(rendered).toBe(dayjs(iso).format(DISPLAY_TIME_FORMAT))
  })

  it('showsDashForEmptyOrNullUndefinedAndInvalidInput', () => {
    expect(formatDateTime(null)).toBe('-')
    expect(formatDateTime(undefined)).toBe('-')
    expect(formatDateTime('')).toBe('-')
    expect(formatDateTime('not-a-date')).toBe('-')
  })
})

describe('formatRelativeTime', () => {
  const NOW = dayjs('2026-12-06T12:00:00Z').valueOf()

  it('returnsJustNowWithinOneMinuteAndForFutureValues', () => {
    expect(formatRelativeTime('2026-12-06T11:59:02Z', NOW)).toBe('刚刚')
    expect(formatRelativeTime('2026-12-06T12:01:00Z', NOW)).toBe('刚刚')
  })

  it('returnsMinutesAgoWithinOneHour', () => {
    expect(formatRelativeTime('2026-12-06T11:30:00Z', NOW)).toBe('30分钟前')
  })

  it('returnsHoursAgoWithinOneDay', () => {
    expect(formatRelativeTime('2026-12-06T09:00:00Z', NOW)).toBe('3小时前')
  })

  it('returnsDaysAgoWithinSevenDays', () => {
    expect(formatRelativeTime('2026-12-04T12:00:00Z', NOW)).toBe('2天前')
  })

  it('fallsBackToAbsoluteFormatAfterSevenDays', () => {
    expect(formatRelativeTime('2026-11-01T00:00:00Z', NOW)).toBe(formatDateTime('2026-11-01T00:00:00Z'))
  })

  it('showsDashForEmptyAndInvalidInput', () => {
    expect(formatRelativeTime(null, NOW)).toBe('-')
    expect(formatRelativeTime('bad', NOW)).toBe('-')
  })
})

/** FR-N6/17.6.6：引用时间按北京时间显示（不随机器时区变化），UTC 固定值断言北京时间读数。 */
describe('北京时间格式化（FR-N6）', () => {
  it('formatBeijingDateTime_convertsUtcToBeijingMinute', () => {
    expect(formatBeijingDateTime('2026-11-20T06:30:00Z')).toBe('2026-11-20 14:30')
  })

  it('formatBeijingDate_convertsUtcToBeijingDate', () => {
    expect(formatBeijingDate('2026-11-30T16:00:00Z')).toBe('2026-12-01')
  })

  it('formatBeijingDateTime_nullOrInvalid_returnsNull', () => {
    expect(formatBeijingDateTime(null)).toBeNull()
    expect(formatBeijingDateTime('not-a-date')).toBeNull()
  })
})

/** 17.3：编辑态回填北京时间字面量，保存时按同一时刻读回，不发生时区移动。 */
describe('编辑态北京时间回填（17.3）', () => {
  it('formatBeijingInput_writesOffsetAndPreservesInstant', () => {
    const iso = '2026-11-30T16:00:00Z'
    const text = formatBeijingInput(iso)
    expect(text).toBe('2026-12-01T00:00:00+08:00')
    expect(new Date(text).toISOString()).toBe(new Date(iso).toISOString())
  })

  it('formatBeijingInput_keepsEndOfDayAndMilliseconds', () => {
    const validUntil = formatBeijingInput('2026-12-31T15:59:59Z')
    expect(validUntil).toBe('2026-12-31T23:59:59+08:00')
    expect(new Date(validUntil).toISOString()).toBe('2026-12-31T15:59:59.000Z')

    const withMillis = formatBeijingInput('2026-11-30T16:00:00.472Z')
    expect(withMillis).toBe('2026-12-01T00:00:00.472+08:00')
    expect(new Date(withMillis).toISOString()).toBe('2026-11-30T16:00:00.472Z')
  })

  it('formatBeijingInput_emptyOrInvalid_returnsEmptyOrOriginal', () => {
    expect(formatBeijingInput(null)).toBe('')
    expect(formatBeijingInput(undefined)).toBe('')
    expect(formatBeijingInput('')).toBe('')
    expect(formatBeijingInput('not-a-date')).toBe('not-a-date')
  })
})
