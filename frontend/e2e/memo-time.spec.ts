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
 * 时间数据（任务约定：确实要相对今天的，测试里自己算并写明）：上周/上个月都相对跑测试那天，
 * 按北京时间（UTC+8）现算成绝对日期写库；替身从 <current_time> 按同一套算式换算。测试算日期
 * 与后端取「现在」之间若恰好跨北京时间零点会差一天，概率极低，失败重跑即可。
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
  // 上个月的旧联系人（王五）与现在的联系人（李四）都不出现在引用里
  await expect(panel).not.toContainText('王五')
  await expect(panel).not.toContainText('李四')
  // 横幅：已按时间筛选：上周一 至 本周一次日（北京时间）——终点显示的是换算后的右开边界本身
  await expect(panel.getByTestId('citation-timefilter')).toContainText(
    `已按时间筛选：${beijingDate(dates.lastMonday)} 至 ${beijingDate(dates.thisMonday + DAY_MS)}（北京时间）`,
  )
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
  // 横幅：时间点口径
  await expect(panel.getByTestId('citation-timefilter')).toContainText(
    `已按时间筛选：${beijingDate(dates.lastMonth15)} 当天有效（北京时间）`,
  )
})

test.afterAll(async ({ request }) => {
  // 清理：删库会连备忘文档行一起删（force 级联）
  await cleanupCategory(request, kbId)
})
