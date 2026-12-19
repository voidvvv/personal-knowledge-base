import { expect, test, type Page } from '@playwright/test'
import {
  apiOk,
  askAndWaitAnswer,
  cleanupByPrefix,
  cleanupCategory,
  createCategory,
  pickCategory,
  uploadTxtAndWaitReady,
} from './helpers'

/**
 * 复核缺陷修复的端到端锁（recheck-m5.md 第三节）：生成中点「停止」后界面必须复位——
 * 输入框恢复可用、发送按钮恢复，已生成的部分回答保留且不标失败，停止后可再次提问。
 * 此前全量 16 条端到端无一覆盖停止按钮，缺陷因此漏网（recheck-m5.md 第八节）。
 */
test.describe.configure({ mode: 'serial' })

const SUFFIX = Date.now()
let KB_NAME = ''
let categoryId: string | null = null

test.beforeAll(async ({ request }) => {
  await cleanupByPrefix(request, 'E2E-KB-停止链路')
})

/** 建知识库（v2 FR-A1 描述必填）。 */
async function createKbViaUi(page: Page, name: string) {
  await page.goto('/kb')
  await page.getByRole('button', { name: '新建知识库' }).click()
  const modal = page.locator('.ant-modal:visible')
  await modal.getByLabel('名称').fill(name)
  await modal.getByLabel('描述').fill('M5 停止链路测试描述')
  await modal.getByRole('button', { name: '保 存' }).click()
  await expect(modal).toBeHidden({ timeout: 15000 })
}

test('M5 停止链路（真实密钥）：生成中点停止→界面复位→部分回答保留→可再提问', async ({ page, request }) => {
  test.setTimeout(420000)
  KB_NAME = `E2E-KB-停止链路-${SUFFIX}-r${test.info().retry}`
  const docContent = [
    '《M5 停止链路手册》',
    '',
    '## 会议室预订',
    '使用"青竹"与"云杉"两个房间名预订，最大容量八人。',
    '',
    '## 入职流程',
    '第一天签署劳动合同并领取门禁卡。',
    '第三天完成入职体检。',
    '',
    '## 报销流程',
    '每月 10 日前提交发票，超过一个月的发票不予报销。',
    '需要主管审批后交财务，财务在每月 25 日统一处理。',
  ].join('\n')

  // 1. 建库 + 上传 + 等处理完成（行为同 core-flow 第 1-3 步，走 helpers 轮询）
  await createKbViaUi(page, KB_NAME)
  const listed = await apiOk<{ items: Array<{ id: string; name: string }> }>(
    request, 'GET', `/categories?keyword=${encodeURIComponent(KB_NAME)}`)
  const found = listed.items.find((item) => item.name === KB_NAME)
  if (found === undefined) {
    throw new Error('新建的知识库不在列表里')
  }
  categoryId = found.id

  await uploadTxtAndWaitReady(
    page, request, categoryId, KB_NAME, 'e2e-stop-manual.txt', docContent, 120000)

  // 2. 测试页：选库提问
  await page.goto('/chat')
  await pickCategory(page, page.locator('aside .ant-select'), KB_NAME)
  const input = page.getByTestId('chat-input').getByRole('textbox')
  await input.fill('请详细列出手册里提到的所有事项，并逐条展开说明，每条至少写两句话。')
  await input.press('Enter')

  // 3. 等回答开始流出（停止按钮在场 + 正文已有非空内容），立即点停止
  const last = page.getByTestId('assistant-bubble').last()
  await expect(page.getByTestId('stop-button')).toBeVisible({ timeout: 30000 })
  await expect(last.getByTestId('assistant-content')).toContainText(/\S/, { timeout: 30000 })
  await page.getByTestId('stop-button').click()

  // 4. 界面复位断言（缺陷的表现就是这三点不发生）：输入框恢复可用、发送按钮恢复、
  //    部分回答保留且不标失败（无错误提示、无「生成中…」残留）
  await expect(input).toBeEnabled({ timeout: 15000 })
  await expect(page.getByTestId('send-button')).toBeVisible({ timeout: 15000 })
  await expect(last.getByTestId('error-alert')).toHaveCount(0)
  await expect(last.getByText('生成中…')).toHaveCount(0)
  await expect(last.getByTestId('assistant-content')).toContainText(/\S/)

  // 5. 停止后再次提问：新回答正常流式完成（askAndWaitAnswer 含强 done 信号）
  await askAndWaitAnswer(page, '会议室预订需要用哪两个房间名？', 90000)
  const bubbles = page.getByTestId('assistant-bubble')
  await expect(bubbles).toHaveCount(2)
  // 第一个气泡：停止保留的部分回答，仍非空、无错误标记
  await expect(bubbles.nth(0).getByTestId('assistant-content')).toContainText(/\S/)
  await expect(bubbles.nth(0).getByTestId('error-alert')).toHaveCount(0)
  // 第二个气泡：新回答切题
  await expect(bubbles.nth(1).getByTestId('assistant-content')).toContainText(/青竹|云杉/)

  // 6. 清理（API force 删库；删除 UI 已由 core-flow 覆盖，这里只求干净）
  if (categoryId !== null) {
    await cleanupCategory(request, categoryId)
  }
  const rest = await apiOk<{ items: Array<{ id: string; name: string }> }>(request, 'GET', '/categories?limit=100')
  expect(rest.items.some((item) => item.name === KB_NAME)).toBe(false)
})

test('建会话响应挂起时停止并重发，迟到的会话只删除，不接收消息', async ({ page, request }) => {
  const category = await createCategory(request, 'E2E-KB-停止链路-延迟-' + SUFFIX, '延迟响应测试')
  let releaseOld!: () => void
  let releaseNew!: () => void
  const oldGate = new Promise<void>(resolve => { releaseOld = resolve })
  const newGate = new Promise<void>(resolve => { releaseNew = resolve })
  let oldId = ''
  const messages: Array<{ sessionId: string; question: string }> = []
  try {
    await page.route('**/api/v1/chat/sessions', async route => {
      if (oldId || route.request().method() !== 'POST') return route.continue()
      const response = await route.fetch()
      oldId = (await response.json()).data.id
      await oldGate
      await route.fulfill({ response })
    })
    await page.route('**/api/v1/chat/sessions/*/messages', async route => {
      messages.push(route.request().postDataJSON())
      await newGate
      await route.continue()
    })
    await page.goto('/chat')
    await pickCategory(page, page.locator('aside .ant-select'), category.name)
    const input = page.getByTestId('chat-input').getByRole('textbox')
    await input.fill('旧问题')
    await input.press('Enter')
    await expect.poll(() => oldId).not.toBe('')
    await page.getByTestId('stop-button').click()
    await expect(input).toBeEnabled({ timeout: 15000 })
    await expect(page.getByTestId('send-button')).toBeVisible()
    await input.fill('新问题')
    await input.press('Enter')
    await expect.poll(() => messages.length).toBe(1)
    const current = messages[0].sessionId
    expect(current).not.toBe(oldId)
    const deleted = page.waitForResponse(response =>
      response.request().method() === 'DELETE' && response.url().endsWith('/chat/sessions/' + oldId))
    releaseOld()
    expect((await deleted).ok()).toBe(true)
    await expect(input).toBeDisabled()
    await expect(page.getByTestId('stop-button')).toBeVisible()
    releaseNew()
    await expect(input).toBeEnabled()
    await expect(page.getByTestId('assistant-bubble').last().getByTestId('assistant-content')).toContainText(/\S/)
    await input.fill('继续提问')
    await input.press('Enter')
    await expect.poll(() => messages.length).toBe(2)
    await expect(input).toBeEnabled()
    expect(messages).toEqual([
      { sessionId: current, question: '新问题' },
      { sessionId: current, question: '继续提问' },
    ])
  } finally {
    releaseOld()
    releaseNew()
    await cleanupCategory(request, category.id)
  }
})
