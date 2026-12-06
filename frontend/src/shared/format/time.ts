import dayjs from 'dayjs'

/**
 * 全站时间显示（本地时区）：所有展示给用户的时间一律走这两个函数，
 * 不再直接渲染后端原始 ISO 字符串（如 2026-12-06T00:10:42.396185Z）。
 */

/** 绝对时间格式：YYYY-MM-DD HH:mm（dayjs 按浏览器本地时区渲染）。 */
export const DISPLAY_TIME_FORMAT = 'YYYY-MM-DD HH:mm'

/** 把后端 ISO 字符串格式化为本地时区的 YYYY-MM-DD HH:mm；空值或无法解析的输入返回 '-'。 */
export function formatDateTime(value: string | null | undefined): string {
  if (!value) {
    return '-'
  }
  const parsed = dayjs(value)
  return parsed.isValid() ? parsed.format(DISPLAY_TIME_FORMAT) : '-'
}

const MINUTE_MS = 60_000
const HOUR_MS = 3_600_000
const DAY_MS = 24 * HOUR_MS
/** 7 天内用相对时间，更早退回绝对时间。 */
const RELATIVE_MAX_MS = 7 * DAY_MS

/** 相对时间文案；now 参数供测试注入，缺省取当前时间。 */
export function formatRelativeTime(value: string | null | undefined, now: number = Date.now()): string {
  if (!value) {
    return '-'
  }
  const parsed = dayjs(value)
  if (!parsed.isValid()) {
    return '-'
  }
  const diff = now - parsed.valueOf()
  if (diff < 0) {
    // 未来时间（时钟偏差等）：按刚刚处理
    return '刚刚'
  }
  if (diff < MINUTE_MS) {
    return '刚刚'
  }
  if (diff < HOUR_MS) {
    return `${Math.floor(diff / MINUTE_MS)}分钟前`
  }
  if (diff < DAY_MS) {
    return `${Math.floor(diff / HOUR_MS)}小时前`
  }
  if (diff < RELATIVE_MAX_MS) {
    return `${Math.floor(diff / DAY_MS)}天前`
  }
  return formatDateTime(value)
}
