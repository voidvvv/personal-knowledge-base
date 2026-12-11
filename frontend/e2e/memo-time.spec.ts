import { execFileSync } from 'node:child_process'
import { expect, test, type APIRequestContext } from '@playwright/test'
import { apiOk, askAndWaitAnswer, cleanupByPrefix, cleanupCategory, createCategory, pickCategory } from './helpers'

/**
 * 17.12.2 #14/#15（真实浏览器 + 真实向量化）。
 *
 * 模型替身：后端 DEEPSEEK_BASE_URL 指到 e2e/tools/fake-chat-server.mjs（12.5.4 的本地假服务做法），
 * 时间解析的 JSON 按提示词里的 <current_time> 确定性换算（上周→上个周一 00:00 至本周一 00:00；
 * 上个月→上个月 15 号）；向量化用真实智谱 embedding。后端进程带 RAG_MEMO_MIN_SIMILARITY=0.1
 * （17.11 配置项）：短问句与备忘的真实相似度不一定过 0.5 默认档，调低备忘阈值让时间维度的断言
 * 不落在相似度的运气上（文档阈值仍 0.5，本库只有备忘）。
 *
 * 时间数据：写库的记录时间是测试自己手术写进去的（确定性，断言只对自己写的数据提要求）；
 * 横幅里的时间范围由后端链路（后端取「现在」→替身换算→后端换算回边界）产出，测试不再用
 * 自己的钟独立计算期望日期（评审实测：跨北京时间零点/取「现在」的时刻不同就会差一天）。
 * 横幅断言改为「自洽 + 合理范围」：起点为周一（替身口径「上个周一」）、终点比起点大 7 或 8 天
 * （后端右开边界的显示口径二选一，跨零点不再影响）、整段落在最近 20 天内且不在未来。
 *
 * 记录时间用 docker 手术写库（照 kb-description 的做法）：备忘接口给不出过去的记录时间
 * （记录时间=文档行创建时间），只能直接改 kb_document.created_at。库/容器名用
 * KB_E2E_DB_NAME / KB_E2E_DB_CONTAINER 覆盖，默认 kb-dev-v2。
 */
test.describe.configure({ mode: 'serial' })

const RUN = Date.now()
const PREFIX = 'E2E-M5-备忘时间'
const DB_NAME = process.env.KB_E2E_DB_NAME ?? 'knowledge_base_dev'
const CONTAINER = process.env.KB_E2E_DB_CONTAINER ?? 'kb-dev-v2'

const DAY_MS = 86_400_000
const BEIJING_OFFSET_MS = 8 * 3600_000

/** 北京时间 y-m-d 的当天零点（世界时毫秒）。 */
function beijingMidnightUtc(y: number, m: number, d: number): number {
  return Date.UTC(y, m - 1, d) - BEIJING_OFFSET_MS
}

/** 毫秒转世界时 ISO 字符串（写库与断言都用世界时）。 */
function toIso(millis: number): string {
  return new Date(millis).toISOString()
}

/** 毫秒转北京时间日期字符串 YYYY-MM-DD。 */
function beijingDate(millis: number): string {
  const shifted = new Date(millis + BEIJING_OFFSET_MS)
  return `${shifted.getUTCFullYear()}-${String(shifted.getUTCMonth() + 1).padStart(2, '0')}-${String(shifted.getUTCDate()).padStart(2, '0')}`
}

/** 以跑测试那天的北京日期为基准，算出本周一零点、上周三 12 点、上月 10 号 9 点、上月 15 号。 */
function plannedDates(): {
  thisMonday: number
  lastMonday: number
  lastWednesdayNoon: number
  lastMonth10: number
  lastMonth15: number
} {
  const now = new Date()
  const shifted = new Date(now.getTime() + BEIJING_OFFSET_MS)
  const y = shifted.getUTCFullYear()
  const m = shifted.getUTCMonth() + 1
  const d = shifted.getUTCDate()
  const todayMidnight = beijingMidnightUtc(y, m, d)
  const dayOfWeek = new Date(todayMidnight + BEIJING_OFFSET_MS).getUTCDay()
  const daysSinceMonday = (dayOfWeek + 6) % 7
  const thisMonday = todayMidnight - daysSinceMonday * DAY_MS
  const lastMonday = thisMonday - 7 * DAY_MS
  const lastMonthY = m === 1 ? y - 1 : y
  const lastMonthM = m === 1 ? 12 : m - 1
  return {
    thisMonday,
    lastMonday,
    lastWednesdayNoon: lastMonday + 2 * DAY_MS + 12 * 3600_000,
    lastMonth10: beijingMidnightUtc(lastMonthY, lastMonthM, 10) + 9 * 3600_000,
    lastMonth15: beijingMidnightUtc(lastMonthY, lastMonthM, 15),
  }
}

/** docker 手术：把备忘文档行的 created_at 写成指定的世界时时刻。 */
function setRecordedAt(documentId: string, iso: string): void {
  execFileSync('docker', [
    'exec', CONTAINER, 'psql', '-U', 'kb_dev', '-d', DB_NAME, '-t', '-A', '-c',
    `UPDATE kb_document SET created_at = '${iso}' WHERE id = '${documentId}'`,
  ], { stdio: 'pipe' })
}

/** 备忘数据组：上周的培训备忘、上个月的旧联系人备忘、现在的联系人备忘（取代旧的那条）。 */
let kbId = ''
let memoTrainingId = ''
let memoContactOldId = ''
let memoContactNewId = ''

interface MemoResponseView {
  id: string
  processingStatus: string
}

/** 备忘 id 与文档 id 是同一个（17.2：备忘保存时两行共用 id）。 */
async function createMemoAndWaitReady(
  request: APIRequestContext,
  content: string,
): Promise<string> {
  const memo = await apiOk<MemoResponseView>(request, 'POST', '/memos', {
    content,
    categoryId: kbId,
  })
  const memoId = memo.id
  const deadline = Date.now() + 120000
  for (;;) {
    const detail = await apiOk<MemoResponseView>(request, 'GET', `/memos/${memoId}`)
    if (detail.processingStatus === 'READY') {
      return memoId
    }
    if (detail.processingStatus === 'FAILED') {
      throw new Error(`备忘入库失败: ${memoId}`)
    }
    if (Date.now() > deadline) {
      throw new Error(`等待备忘 READY 超时: ${memoId}`)
    }
    await new Promise((resolve) => setTimeout(resolve, 1500))
  }
}

let kbName = ''

test('备忘时间 #14：问「上周记了什么」只返回上周记的备忘，面板标备忘与记录时间、显示已按时间筛选', async ({ page, request }) => {
  test.setTimeout(420000)
  const attempt = test.info().retry
  kbName = `${PREFIX}-${RUN}-r${attempt}`
  await cleanupByPrefix(request, PREFIX)
  const kb = await createCategory(request, kbName, 'M3B4 备忘时间端到端')
  kbId = kb.id
  const dates = plannedDates()

  // 三条备忘入库（真实向量化，等 READY），再把两条的记录时间手术写成过去的固定日期
  memoTrainingId = await createMemoAndWaitReady(request, '上周二参加了消防培训，学习了灭火器使用与疏散路线。')
  setRecordedAt(memoTrainingId, toIso(dates.lastWednesdayNoon))
  memoContactOldId = await createMemoAndWaitReady(request, '客户联系人：王五，电话 13900000000。')
  setRecordedAt(memoContactOldId, toIso(dates.lastMonth10))
  memoContactNewId = await createMemoAndWaitReady(request, '客户联系人：李四，电话 13911111111。')
  await apiOk(request, 'PUT', `/memos/${memoContactOldId}/supersede`, { byMemoId: memoContactNewId })

  // 网页对话里问「上周记了什么」（真实浏览器、真实检索、假对话模型）
  await page.goto('/chat')
  await pickCategory(page, page.locator('aside .ant-select'), kbName)
  const answer = await askAndWaitAnswer(page, '上周记了什么')

  const panel = answer.getByTestId('citation-panel')
  await expect(panel).toBeVisible()
  const items = panel.locator('.kb-cite-item')
  const count = await items.count()
  expect(count).toBeGreaterThanOrEqual(1)
  // 每条引用都是备忘徽标 + 记录时间落在上周（培训备忘上周二/三）
  for (let i = 0; i < count; i += 1) {
    await expect(items.nth(i).locator('[data-testid=citation-type-memo]')).toBeVisible()
    await expect(items.nth(i).locator('[data-testid=citation-type-document]')).toHaveCount(0)
  }
  await expect(items.first().locator('[data-testid=citation-time]')).toContainText(`记于 ${beijingDate(dates.lastWednesdayNoon)}`)
  // 上个月的旧联系人（王五）与不再引用（李四）照旧；横幅改为自洽断言（见文件头注）。
  await expect(panel).not.toContainText('王五')
  await expect(panel).not.toContainText('李四')
  // 横幅：不再自己算日期（评审实测跨零点会差一天）——断言后端链路返回的时间范围自洽且合理：
  // 「已按时间筛选：YYYY-MM-DD 至 YYYY-MM-DD（北京时间）」，起点为周一、终点=起点+7 或 8 天
  // （右开边界显示口径，两种都接受）、整段落在最近 20 天内且不在未来。
  const banner = await panel.getByTestId('citation-timefilter').textContent()
  const range = /已按时间筛选：(\d{4}-\d{2}-\d{2}) 至 (\d{4}-\d{2}-\d{2})（北京时间）/.exec(banner ?? '')
  expect(range !== null, `时间范围横幅不匹配预期格式，实际文本：${banner}`).toBe(true)
  if (range === null) {
    return
  }
  const startMs = Date.parse(`${range[1]}T00:00:00+08:00`)
  const endMs = Date.parse(`${range[2]}T00:00:00+08:00`)
  expect(Number.isNaN(startMs)).toBe(false)
  expect(Number.isNaN(endMs)).toBe(false)
  const dayMs = 86_400_000
  const spanDays = (endMs - startMs) / dayMs
  expect(spanDays === 7 || spanDays === 8).toBe(true)
  // 起点是周一（替身口径「上个周一 00:00 起」）——按北京时间读星期（UTC 读数会差 8 小时）。
  expect(new Date(startMs + BEIJING_OFFSET_MS).getUTCDay()).toBe(1)
  // 合理范围：起点在最近 20 天内（至少 5 天前），终点不晚于明天。
  const nowMs = Date.now()
  expect(startMs).toBeGreaterThanOrEqual(nowMs - 20 * dayMs)
  expect(startMs).toBeLessThanOrEqual(nowMs - 5 * dayMs)
  expect(endMs).toBeLessThanOrEqual(nowMs + 1 * dayMs)
})

test('备忘时间 #15：问「上个月的时候联系人是谁」返回当时有效的那条', async ({ page }) => {
  test.setTimeout(300000)
  const dates = plannedDates()

  await page.goto('/chat')
  await pickCategory(page, page.locator('aside .ant-select'), kbName)
  const answer = await askAndWaitAnswer(page, '上个月的时候联系人是谁')

  const panel = answer.getByTestId('citation-panel')
  await expect(panel).toBeVisible()
  const items = panel.locator('.kb-cite-item')
  await expect(items).toHaveCount(1)
  const item = items.first()
  await expect(item.getByTestId('citation-type-memo')).toBeVisible()
  await expect(item).toContainText('王五')
  await expect(panel).not.toContainText('李四')
  await expect(item.locator('[data-testid=citation-time]')).toContainText(`记于 ${beijingDate(dates.lastMonth10)} 09:00`)
  // 横幅：时间点口径不再自己算日期（评审实测跨零点会差一天）——断言自洽 + 合理范围：
  // 替身口径「上个月 15 号」：日期是 15 号、上一个月内（最近 45 天前到 5 天前之间）。
  const banner = await panel.getByTestId('citation-timefilter').textContent()
  const point = /已按时间筛选：(\d{4})-(\d{2})-15 当天有效（北京时间）/.exec(banner ?? '')
  expect(point !== null, `时间点横幅不匹配预期格式，实际文本：${banner}`).toBe(true)
  if (point === null) {
    return
  }
  const pointMs = Date.parse(`${point[1]}-${point[2]}-15T00:00:00+08:00`)
  expect(Number.isNaN(pointMs)).toBe(false)
  const nowMs = Date.now()
  expect(pointMs).toBeGreaterThanOrEqual(nowMs - 45 * DAY_MS)
  expect(pointMs).toBeLessThanOrEqual(nowMs - 5 * DAY_MS)
})

test.afterAll(async ({ request }) => {
  // 清理：删库会连备忘文档行一起删（force 级联）
  await cleanupCategory(request, kbId)
})
