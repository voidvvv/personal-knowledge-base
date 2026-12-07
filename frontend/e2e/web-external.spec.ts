import { expect, test, type APIRequestContext } from '@playwright/test'
import { apiOk, cleanupByPrefix, cleanupCategory, createCategory, filterByCategory, pickCategory } from './helpers'

/**
 * 12.5.4 #2/FR-C2 网页采集（外部公网样例 example.com）：提交 → 受理提示 → 弹窗关闭 →
 * 列表出现网页来源行 → 处理到 READY。真实公网时延不可控（M1 复验在核心链路里撞过一次
 * 网页采集步的总超时闪失），本批次把这一步从核心链路用例里拆出来单独成用例（docs/04 第二十六章）：
 * 网络抖动只影响本条，不再连坐核心链路；断言口径不变，等待仍按明确 signals 而非加大睡眠。
 * 数据自建自清（前缀 E2E-M5-外网采集）。
 */
test.describe.configure({ mode: 'serial' })

let KB_NAME = ''
const SUFFIX = Date.now()

test.beforeAll(async ({ request }) => {
  await cleanupByPrefix(request, 'E2E-M5-外网采集')
})

/** 等一个“网页”来源文档到达 READY（轮询列表 API）。 */
async function waitForWebDocReady(
  request: APIRequestContext,
  categoryId: string,
  timeoutMs = 120000,
): Promise<string> {
  const deadline = Date.now() + timeoutMs
  while (Date.now() < deadline) {
    const pageData = await apiOk<{ items: Array<Record<string, unknown>> }>(request, 'GET',
      `/documents?categoryId=${categoryId}&limit=10`)
    const web = pageData.items.find((item) => item.sourceType === 'WEB' && item.status === 'READY')
    if (web !== undefined) {
      return String(web.id)
    }
    await new Promise((resolve) => setTimeout(resolve, 1500))
  }
  throw new Error('等待网页采集文档 READY 超时')
}

test('网页采集（外部样例）：提交→受理→列表行→READY（真实公网）', async ({ page, request }) => {
  test.setTimeout(300000)
  KB_NAME = `E2E-M5-外网采集-${SUFFIX}-r${test.info().retry}`
  const kb = await createCategory(request, KB_NAME, '外网采集隔离用例')
  try {
    // 界面提交 example.com
    await page.goto('/documents')
    await page.getByRole('button', { name: '网页采集' }).click()
    const webModal = page.locator('.ant-modal:visible')
    await pickCategory(page, webModal .locator('.ant-select'), KB_NAME)
    await webModal.getByPlaceholder(/请输入网页地址/).fill('https://example.com/')
    await webModal.getByRole('button', { name: /开\s*始\s*采\s*集/ }).click()
    // 受理提示出现（后端同步抓取 example.com 后才受理，60s 上限是等待信号，不是网络睡眠）
    await expect(page.getByText('已加入处理队列')).toBeVisible({ timeout: 60000 })
    // 弹窗关闭：toast 与关闭同帧触发，给关闭动画留显式上限（原写法吃默认 5s，曾在此撞过闪失）
    await expect(webModal).toBeHidden({ timeout: 15000 })
    // 列表行出现 + READY
    await filterByCategory(page, KB_NAME)
    const exampleRow = page.getByRole('row', { name: /Example Domain/ })
    await expect(exampleRow).toBeVisible({ timeout: 60000 })
    const webDocId = await waitForWebDocReady(request, kb.id)
    expect(webDocId).toBeTruthy()
  } finally {
    await cleanupCategory(request, kb.id)
  }
})
