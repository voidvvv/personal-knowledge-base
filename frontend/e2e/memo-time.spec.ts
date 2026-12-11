import { execFileSync } from 'node:child_process'
import { expect, test, type APIRequestContext } from '@playwright/test'
import { apiOk, askAndWaitAnswer, cleanupByPrefix, cleanupCategory, createCategory, pickCategory } from './helpers'
import { assertSafeE2eDbName, runGuardedDbCommand } from './db-guard'
import {
  beijingDate,
  expectedPointDates,
  expectedRangeBanners,
  parsePointBanner,
  parseRangeBanner,
  plannedMemoDates,
} from './memo-time-window'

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
 * 横幅日期由后端链路（后端取「现在」→替身换算→后端换算回边界）产出。测试不再用自己的钟
 * 独立算死一个日期：请求前/后各取一次北京时间，夹住后端真正取到的「现在」，只接受这两个
 * 时刻能产生的目标日（#15 是「上个月 15 号」，#14 是「上个周一至本周一」的 7/8 天两种显示
 * 口径）。跨北京时间午夜、月末、闰年都由日历运算本身覆盖，不用「N 天内算合理」的宽窗口。
 * 日期窗口的边界行为另有 src/test/memo-time-window.test.ts 做可控日期验证，不依赖服务。
 *
 * 记录时间用 docker 手术写库（照 kb-description 的做法）：备忘接口给不出过去的记录时间
 * （记录时间=文档行创建时间），只能直接改 kb_document.created_at。库名必须显式用
 * KB_E2E_DB_NAME 指向专用测试库（缺失/共享库名会在 Docker 前拒绝），容器名用
 * KB_E2E_DB_CONTAINER 可覆盖，默认 kb-dev-v2。
 */
test.describe.configure({ mode: 'serial' })

const RUN = Date.now()
const PREFIX = 'E2E-M5-备忘时间'
const DB_NAME = assertSafeE2eDbName(process.env.KB_E2E_DB_NAME)
const CONTAINER = process.env.KB_E2E_DB_CONTAINER ?? 'kb-dev-v2'

/** 毫秒转世界时 ISO 字符串（写库与断言都用世界时）。 */
function toIso(millis: number): string {
  return new Date(millis).toISOString()
}

/** docker 手术：把备忘文档行的 created_at 写成指定的世界时时刻（先过安全闸门）。 */
function setRecordedAt(documentId: string, iso: string): void {
  runGuardedDbCommand(DB_NAME, () => {
    execFileSync('docker', [
      'exec', CONTAINER, 'psql', '-U', 'kb_dev', '-d', DB_NAME, '-t', '-A', '-c',
      `UPDATE kb_document SET created_at = '${iso}' WHERE id = '${documentId}'`,
    ], { stdio: 'pipe' })
  })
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
  const dates = plannedMemoDates(Date.now())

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
  // 请求前后各取一次北京时间，夹住后端真正取到的“现在”；跨午夜时两侧的范围都算可接受。
  const beforeMs = Date.now()
  const answer = await askAndWaitAnswer(page, '上周记了什么')
  const afterMs = Date.now()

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
  // 横幅：直接断言目标日/边界，而不是“N 天内算合理”。beforeMs/afterMs 夹住后端取“现在”
  // 的时刻，期望集合只含这两个时刻能产生的范围（普通情况 7/8 天两种显示口径，跨周一零点
  // 时前后两周都接受）；格式不符或日期不对都会失败。
  const banner = await panel.getByTestId('citation-timefilter').textContent()
  const actualRange = parseRangeBanner(banner)
  expect(actualRange, `时间范围横幅不匹配预期格式，实际文本：${banner}`).not.toBeNull()
  if (actualRange === null) {
    return
  }
  expect(expectedRangeBanners(beforeMs, afterMs)).toContainEqual(actualRange)
})

test('备忘时间 #15：问「上个月的时候联系人是谁」返回当时有效的那条', async ({ page }) => {
  test.setTimeout(300000)
  const dates = plannedMemoDates(Date.now())

  await page.goto('/chat')
  await pickCategory(page, page.locator('aside .ant-select'), kbName)
  // 请求前后夹住后端取“现在”的时刻；跨月末零点时上个月有两个可能，两个都接受。
  const beforeMs = Date.now()
  const answer = await askAndWaitAnswer(page, '上个月的时候联系人是谁')
  const afterMs = Date.now()

  const panel = answer.getByTestId('citation-panel')
  await expect(panel).toBeVisible()
  const items = panel.locator('.kb-cite-item')
  await expect(items).toHaveCount(1)
  const item = items.first()
  await expect(item.getByTestId('citation-type-memo')).toBeVisible()
  await expect(item).toContainText('王五')
  await expect(panel).not.toContainText('李四')
  await expect(item.locator('[data-testid=citation-time]')).toContainText(`记于 ${beijingDate(dates.lastMonth10)} 09:00`)
  // 横幅：直接断言目标日，不用“45 天内”窗口（该窗口在月末会把合法日期误判掉）。
  // 替身口径「上个月 15 号」；请求前后两个时刻能产生的上个月 15 号组成期望集合，
  // 跨月末零点时两个都接受，格式不符或日期不对都会失败。
  const banner = await panel.getByTestId('citation-timefilter').textContent()
  const actualPoint = parsePointBanner(banner)
  expect(actualPoint, `时间点横幅不匹配预期格式，实际文本：${banner}`).not.toBeNull()
  if (actualPoint === null) {
    return
  }
  expect(expectedPointDates(beforeMs, afterMs)).toContain(actualPoint)
})

test.afterAll(async ({ request }) => {
  // 清理：删库会连备忘文档行一起删（force 级联）
  await cleanupCategory(request, kbId)
})
