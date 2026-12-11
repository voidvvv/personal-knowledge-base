/**
 * 备忘时间 e2e 的北京时间日历工具（纯函数，不启动服务）。
 *
 * 背景：memo-time 两条用例的期望日期不能再用测试进程的钟独立算死——后端链路取「现在」的时刻
 * 与测试进程可能跨过北京时间零点/月末，差一天。这里把「可接受的自然日」算成请求前后两个时刻
 * 各自的日历结果：请求前 beforeMs、请求后 afterMs 夹住后端真正取到的 now，断言只接受这两个
 * 时刻能产生的目标日（#15 是「上个月 15 号」，#14 是「上个周一至本周一」的两种横幅显示口径）。
 * 跨午夜、月末、闰年都由日期运算本身覆盖，不靠放宽窗口。
 */

export const BEIJING_OFFSET_MS = 8 * 3_600_000
export const DAY_MS = 86_400_000

export interface BeijingDateParts {
  readonly year: number
  readonly month: number
  readonly day: number
}

/** 备忘时间用例写库要用的几个相对日期（北京时间口径）。 */
export interface PlannedMemoDates {
  readonly thisMonday: number
  readonly lastMonday: number
  readonly lastWednesdayNoon: number
  readonly lastMonth10: number
  readonly lastMonth15: number
}

/** 横幅可接受的一段范围（端点都是 YYYY-MM-DD）。 */
export interface BannerRange {
  readonly start: string
  readonly end: string
}

function pad2(value: number): string {
  return String(value).padStart(2, '0')
}

/** 世界时毫秒 → 北京时间年月日。 */
export function beijingParts(millis: number): BeijingDateParts {
  const shifted = new Date(millis + BEIJING_OFFSET_MS)
  return {
    year: shifted.getUTCFullYear(),
    month: shifted.getUTCMonth() + 1,
    day: shifted.getUTCDate(),
  }
}

/** 北京时间 y-m-d 当天 00:00 对应的世界时毫秒。 */
export function beijingMidnightUtc(year: number, month: number, day: number): number {
  return Date.UTC(year, month - 1, day) - BEIJING_OFFSET_MS
}

/** 世界时毫秒 → 北京时间日期字符串 YYYY-MM-DD。 */
export function beijingDate(millis: number): string {
  const { year, month, day } = beijingParts(millis)
  return `${year}-${pad2(month)}-${pad2(day)}`
}

/** 以给定“现在”算备忘用例写库所需的相对日期（北京时间）。 */
export function plannedMemoDates(nowMs: number): PlannedMemoDates {
  const { year, month, day } = beijingParts(nowMs)
  const todayMidnight = beijingMidnightUtc(year, month, day)
  const dayOfWeek = new Date(todayMidnight + BEIJING_OFFSET_MS).getUTCDay()
  const daysSinceMonday = (dayOfWeek + 6) % 7
  const thisMonday = todayMidnight - daysSinceMonday * DAY_MS
  const lastMonday = thisMonday - 7 * DAY_MS
  const lastMonthY = month === 1 ? year - 1 : year
  const lastMonthM = month === 1 ? 12 : month - 1
  return {
    thisMonday,
    lastMonday,
    lastWednesdayNoon: lastMonday + 2 * DAY_MS + 12 * 3_600_000,
    lastMonth10: beijingMidnightUtc(lastMonthY, lastMonthM, 10) + 9 * 3_600_000,
    lastMonth15: beijingMidnightUtc(lastMonthY, lastMonthM, 15),
  }
}

/**
 * 假对话服务对「上周」返回「上个周一 00:00 至本周一 00:00」；后端把范围终点按右开边界
 * 换成本周二 00:00，前端可能显示成本周一或本周二（既有两种实测口径），所以两种都算可接受。
 */
export function lastWeekBannerCandidates(nowMs: number): readonly BannerRange[] {
  const { lastMonday, thisMonday } = plannedMemoDates(nowMs)
  const start = beijingDate(lastMonday)
  return [
    { start, end: beijingDate(thisMonday) },
    { start, end: beijingDate(thisMonday + DAY_MS) },
  ]
}

/** #14：请求前后两个时刻可能产生的时间范围横幅（去重）。 */
export function expectedRangeBanners(beforeMs: number, afterMs: number): BannerRange[] {
  const byKey = new Map<string, BannerRange>()
  for (const range of [...lastWeekBannerCandidates(beforeMs), ...lastWeekBannerCandidates(afterMs)]) {
    byKey.set(`${range.start}|${range.end}`, range)
  }
  return [...byKey.values()]
}

/** #15：请求前后两个时刻可能产生的「上个月 15 号」（跨月时两个都接受，去重）。 */
export function expectedPointDates(beforeMs: number, afterMs: number): string[] {
  return [...new Set([
    beijingDate(plannedMemoDates(beforeMs).lastMonth15),
    beijingDate(plannedMemoDates(afterMs).lastMonth15),
  ])]
}

/** 解析时间范围横幅；格式不符返回 null。 */
export function parseRangeBanner(text: string | null | undefined): BannerRange | null {
  const match = /已按时间筛选：(\d{4}-\d{2}-\d{2}) 至 (\d{4}-\d{2}-\d{2})（北京时间）/.exec(text ?? '')
  return match === null ? null : { start: match[1], end: match[2] }
}

/** 解析时间点横幅；格式不符返回 null。 */
export function parsePointBanner(text: string | null | undefined): string | null {
  const match = /已按时间筛选：(\d{4}-\d{2}-\d{2}) 当天有效（北京时间）/.exec(text ?? '')
  return match === null ? null : match[1]
}
