import { expect, test, type Page } from '@playwright/test'
import {
  apiOk,
  askAndWaitAnswer,
  cleanupByPrefix,
  filterByCategory,
  pickCategory,
} from './helpers'

/**
 * 12.5.4 主流程（真实密钥链路）：建知识库 → 上传 txt 等处理完成 → 查看切片与向量 →
 * 测试页提问（流式回答 + 引用 + 跳转切片）→ 刷新回引导态 → 删文档 → force 删知识库。
 * （偶发修复批次）原第 5-6 步网页采集已拆到 web-external.spec.ts：外部公网时延不可控，
 * 隔离成独立用例，网络抖动不再连坐主流程（docs/04 第二十六章）。
 */
test.describe.configure({ mode: 'serial' })

let KB_NAME = ''
const SUFFIX = Date.now()

let categoryId: string

test.beforeAll(async ({ request }) => {
  // 用例开头清理“自己家族”的残留（上次失败中断留下的同前缀数据），不碰库里已有数据
  await cleanupByPrefix(request, 'E2E-M5-核心链路')
})

/** 在知识库管理页用界面新建一个知识库。 */
async function createKbViaUi(page: Page, name: string) {
  await page.getByRole('button', { name: '新建知识库' }).click()
  const modal = page.locator('.ant-modal:visible')
  await modal.getByLabel('名称').fill(name)
  // v2 FR-A1：描述必填，界面建库同步补填（夹具最小适配）
  await modal.getByLabel('描述').fill('M5 核心链路测试描述')
  await modal.getByRole('button', { name: '保 存' }).click()
  await expect(modal).toBeHidden({ timeout: 15000 })
}

test('M5 核心链路（真实密钥）：建库→上传→切片向量→采集→对话引用→清理', async ({ page, request }) => {
  test.setTimeout(420000)
  KB_NAME = `E2E-M5-核心链路-${SUFFIX}-r${test.info().retry}`

  // 1. 界面新建知识库
  await page.goto('/kb')
  await createKbViaUi(page, KB_NAME)
  const kbRow = page.getByRole('row', { name: new RegExp(KB_NAME) })
  await expect(kbRow).toBeVisible({ timeout: 15000 })
  // 记录 id（清理与后续步骤用）：从行内“编辑”按钮所在的行取（行内没有 id，改走 API）
  const listed = await apiOk<{ items: Array<{ id: string; name: string }> }>(request, 'GET',
    `/categories?keyword=${encodeURIComponent(KB_NAME)}`)
  const found = listed.items.find((item) => item.name === KB_NAME)
  if (found === undefined) {
    throw new Error('新建的知识库不在列表里')
  }
  categoryId = found.id

  // 2. 界面上传 txt
  const content = [
    '《M5 端到端手册》',
    '',
    '## 入职流程',
    '第一天签署劳动合同并领取门禁卡。',
    '第三天完成入职体检。',
    '',
    '## 会议室预订',
    '使用"青竹"与"云杉"两个房间名预订，最大容量八人。',
  ].join('\n')
  await page.goto('/documents')
  await page.getByRole('button', { name: '上传文档' }).click()
  const uploadModal = page.locator('.ant-modal:visible')
  await pickCategory(page, uploadModal.locator('.ant-select'), KB_NAME)
  await uploadModal.locator('input[type=file]').setInputFiles({
    name: 'e2e-manual.txt',
    mimeType: 'text/plain',
    buffer: Buffer.from(content, 'utf-8'),
  })
  await expect(uploadModal.getByText('e2e-manual.txt')).toBeVisible()
  await uploadModal.getByRole('button', { name: /开\s*始\s*上\s*传/ }).click()
  await expect(uploadModal).toBeHidden({ timeout: 30000 })

  // 3. 等处理完成（列表状态列出现“完成”），并复核 API 状态与切片数
  // 按知识库过滤：行定位与状态断言只看本库数据（隔离同名残留）
  await filterByCategory(page, KB_NAME)
  const docRow = page.getByRole('row', { name: /e2e-manual/ })
  await expect(docRow.getByText('完成', { exact: true })).toBeVisible({ timeout: 120000 })
  const listed2 = await apiOk<{ items: Array<Record<string, unknown>> }>(request, 'GET',
    `/documents?categoryId=${categoryId}&limit=5`)
  const doc = listed2.items.find((item) => item.title === 'e2e-manual')
  if (doc === undefined) {
    throw new Error('上传的文档不在列表里')
  }
  expect(doc.status).toBe('READY')
  expect(Number(doc.chunkCount)).toBeGreaterThan(0)

  // 4. 详情抽屉：切片列表、切片详情（章节路径 + 全文）、向量维度与前 8 维预览、复制完整向量
  //    复核批次：抽屉打开期间不得再出现 antd List 弃用告警（List 迁移 Listy 的回归锁——
  //    该告警正是复核发现的预存在小项，之前没有测试锁，出现 81cb9cd 清理漏网）
  const antdConsoleIssues: string[] = []
  const onConsole = (msg: { type(): string; text(): string }): void => {
    if (msg.type() === 'warning' || msg.type() === 'error') {
      antdConsoleIssues.push(msg.text())
    }
  }
  page.on('console', onConsole)
  await docRow.getByRole('button', { name: /查\s*看/ }).click()
  const drawer = page.locator('.ant-drawer:visible')
  await expect(drawer.getByText(/#\d+/).first()).toBeVisible({ timeout: 15000 })
  // 展开第一个切片：章节路径 + 全文 + 向量维度（1024）与前 8 维预览 + 复制完整向量
  await drawer.getByText(/#\d+/).first().click()
  await expect(drawer.getByText(/章节路径/)).toBeVisible()
  await expect(drawer.getByText(/向量维度: 1024/)).toBeVisible({ timeout: 15000 })
  await expect(drawer.getByText(/前 8 维数值预览/)).toBeVisible()
  await expect(drawer.getByRole('button', { name: /复\s*制\s*完\s*整\s*向\s*量/ })).toBeVisible()
  // 复核批次：抽屉窗口捕获的控制台告警不得含 antd List 弃用告警（含则即时失败并给出原文）
  const listDeprecations = antdConsoleIssues.filter((text) => text.includes('[antd: List]'))
  expect(listDeprecations, `抽屉打开期间出现 antd List 弃用告警：${listDeprecations.join(' | ')}`).toEqual([])
  page.off('console', onConsole)

  // 7. 测试页：选知识库、提问、流式回答带引用
  await page.goto('/chat')
  await pickCategory(page, page.locator('aside .ant-select'), KB_NAME)
  const answer = await askAndWaitAnswer(page, '会议室预订的房间名和最大容量是什么？')
  await expect(page.getByTestId('citation-panel')).toBeVisible()
  // 正文区域断言：回答正文非空且切题（回答了房间名），引用只是补充证据（13.2.1 缺陷 1 回归）
  await expect(answer.getByTestId('assistant-content')).toContainText(/青竹|云杉/)
  // M5B 引用改常驻来源卡片：序号圆点 + 文档名直接可见（无需展开）
  await expect(answer.getByText(/e2e-manual/)).toBeVisible()

  // 8. 引用跳转：点击卡片上的「查看切片」→ 深链接打开文档抽屉
  await answer.getByText('查看切片').first().click()
  await expect(page).toHaveURL(/\/documents\?documentId=[^&]+&chunkId=/)
  await expect(page.locator('.ant-drawer:visible').getByText('文档详情')).toBeVisible({ timeout: 20000 })

  // 9. 刷新测试页回引导态
  await page.goto('/chat')
  await expect(page.getByTestId('chat-guide')).toBeVisible()
  await expect(page.getByText('先选择要查阅的知识库')).toBeVisible()

  // 10. 删除文档（列表行内“删除”→ 确认框）。确认框用内容文本锁定（“确认删除该文档”），
  // 点击落在列表重渲染上时确认框可能不弹（13.2.1 #2）：重试“点击→确认框出现”直到成功。
  // 确认框 OK 按钮文案是“删除”（MESSAGES.documents.deleteAction），上一批次在此等
  // “确认删除”按钮从未匹配，表现为“确认框不弹出”的超时。
  await page.goto('/documents')
  await filterByCategory(page, KB_NAME)
  const docRowAgain = page.getByRole('row', { name: /e2e-manual/ })
  await expect(docRowAgain).toBeVisible({ timeout: 15000 })
  const docConfirm = page.locator('.ant-modal-confirm:visible', { hasText: '确认删除该文档' })
  await expect(async () => {
    if ((await docConfirm.count()) === 0) {
      await docRowAgain.getByRole('button', { name: /删\s*除/ }).click()
    }
    await expect(docConfirm).toBeVisible({ timeout: 2000 })
  }).toPass({ timeout: 60000 })
  await docConfirm.getByRole('button', { name: /删\s*除/ }).first().click()
  await expect(docRowAgain).toBeHidden({ timeout: 20000 })

  // 11. force 删除知识库（两级确认：第一级“确认删除”，非空 409 后第二级“确认删除全部内容”）。
  // 两级确认框分别按标题含库名 / 含“知识库非空”锁定，避免多框在场时点错。
  await page.goto('/kb')
  const kbRowAgain = page.getByRole('row', { name: new RegExp(KB_NAME) })
  await expect(kbRowAgain).toBeVisible({ timeout: 15000 })
  const kbConfirm = page.locator('.ant-modal-confirm:visible', { hasText: KB_NAME })
  await expect(async () => {
    if ((await kbConfirm.count()) === 0) {
      await kbRowAgain.getByRole('button', { name: /删\s*除/ }).first().click()
    }
    await expect(kbConfirm).toBeVisible({ timeout: 2000 })
  }).toPass({ timeout: 60000 })
  await kbConfirm.getByRole('button', { name: /确\s*认\s*删\s*除/ }).first().click()
  const forceConfirm = page.locator('.ant-modal-confirm:visible', { hasText: '知识库非空' })
  await forceConfirm.getByRole('button', { name: /确\s*认\s*删\s*除\s*全\s*部\s*内\s*容/ }).first().click({ timeout: 30000 })
  await expect(kbRowAgain).toBeHidden({ timeout: 20000 })

  // 收尾：库已从列表消失（查列表 API 判定；确认框标题里也含库名，getByText 全页断言会误伤，
  // run 2 曾捕获删除成功后仍有确认框在场的快照），并确认没有残留打开的确认框（有则 Esc 关闭）。
  const rest = await apiOk<{ items: Array<{ id: string; name: string }> }>(request, 'GET', '/categories?limit=100')
  expect(rest.items.some((item) => item.name === KB_NAME)).toBe(false)
  while ((await page.locator('.ant-modal-confirm:visible').count()) > 0) {
    await page.keyboard.press('Escape')
    await page.locator('.ant-modal-confirm:visible').first().waitFor({ state: 'hidden', timeout: 5000 }).catch(() => {})
  }
  await expect(page.locator('.ant-modal-confirm:visible')).toHaveCount(0, { timeout: 5000 })
})