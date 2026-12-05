import { expect, test, type APIRequestContext, type Page } from '@playwright/test'
import {
  apiOk,
  askAndWaitAnswer,
  pickCategory,
} from './helpers'

/**
 * 12.5.4 主流程（真实密钥链路）：建知识库 → 上传 txt 等处理完成 → 查看切片与向量 →
 * 网页采集 → 测试页提问（流式回答 + 引用 + 跳转切片）→ 刷新回引导态 → 删文档 → force 删知识库。
 */
test.describe.configure({ mode: 'serial' })

let KB_NAME = ''
const SUFFIX = Date.now()

let categoryId: string

/** 等一个“网页”来源文档到达 READY（轮询列表 API，按标题关键字定位）。 */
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

/** 在知识库管理页用界面新建一个知识库。 */
async function createKbViaUi(page: Page, name: string) {
  await page.getByRole('button', { name: '新建知识库' }).click()
  const modal = page.locator('.ant-modal:visible')
  await modal.getByLabel('名称').fill(name)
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
  await docRow.getByRole('button', { name: /查\s*看/ }).click()
  const drawer = page.locator('.ant-drawer:visible')
  await expect(drawer.getByText(/#\d+/).first()).toBeVisible({ timeout: 15000 })
  // 展开第一个切片：章节路径 + 全文 + 向量维度（1024）与前 8 维预览 + 复制完整向量
  await drawer.getByText(/#\d+/).first().click()
  await expect(drawer.getByText(/章节路径/)).toBeVisible()
  await expect(drawer.getByText(/向量维度: 1024/)).toBeVisible({ timeout: 15000 })
  await expect(drawer.getByText(/前 8 维数值预览/)).toBeVisible()
  await expect(drawer.getByRole('button', { name: /复\s*制\s*完\s*整\s*向\s*量/ })).toBeVisible()

  // 5. 网页采集 example.com（真实公网；无 JS 依赖的正文）
  await page.keyboard.press('Escape')
  await page.getByRole('button', { name: '网页采集' }).click()
  const webModal = page.locator('.ant-modal:visible')
  await pickCategory(page, webModal.locator('.ant-select'), KB_NAME)
  await webModal.getByPlaceholder(/请输入网页地址/).fill('https://example.com/')
  await webModal.getByRole('button', { name: /开\s*始\s*采\s*集/ }).click()
  await expect(page.getByText('已加入处理队列')).toBeVisible({ timeout: 60000 })
  await expect(webModal).toBeHidden()

  // 6. 等 example.com 文档 READY（列表多一条“网页”来源记录）
  const exampleRow = page.getByRole('row', { name: /Example Domain/ })
  await expect(exampleRow).toBeVisible({ timeout: 60000 })
  await waitForWebDocReady(request, categoryId)

  // 7. 测试页：选知识库、提问、流式回答带引用
  await page.goto('/chat')
  await pickCategory(page, page.locator('aside .ant-select'), KB_NAME)
  const answer = await askAndWaitAnswer(page, '会议室预订的房间名和最大容量是什么？')
  await expect(page.getByTestId('citation-panel')).toBeVisible()
  await expect(answer.getByText(/\[1\] e2e-manual/)).toBeVisible()
  await answer.getByText(/\[1\] e2e-manual/).click()

  // 8. 引用跳转：展开引用后点击查看切片 → 深链接打开文档抽屉
  await answer.getByText('查看切片').first().click()
  await expect(page).toHaveURL(/\/documents\?documentId=[^&]+&chunkId=/)
  await expect(page.locator('.ant-drawer:visible').getByText('文档详情')).toBeVisible({ timeout: 20000 })

  // 9. 刷新测试页回引导态
  await page.goto('/chat')
  await expect(page.getByTestId('chat-guide')).toBeVisible()
  await expect(page.getByText('选择一个知识库开始测试')).toBeVisible()

  // 10. 删除文档（列表行内“删除”→ 确认框“确认删除”）
  await page.goto('/documents')
  const docRowAgain = page.getByRole('row', { name: /e2e-manual/ })
  await docRowAgain.getByRole('button', { name: /删\s*除/ }).click()
  const confirm1 = page.locator('.ant-modal-confirm:visible')
  await confirm1.getByRole('button', { name: /确\s*认\s*删\s*除/ }).click()
  await expect(docRowAgain).toBeHidden({ timeout: 20000 })

  // 11. force 删除知识库（两级确认：第一级“确认删除”，第二级“确认删除全部内容”）
  await page.goto('/kb')
  const kbRowAgain = page.getByRole('row', { name: new RegExp(KB_NAME) })
  await kbRowAgain.getByRole('button', { name: /删\s*除/ }).first().click()
  const firstConfirm = page.locator('.ant-modal-confirm:visible')
  await firstConfirm.getByRole('button', { name: /确\s*认\s*删\s*除/ }).click()
  const secondConfirm = page.locator('.ant-modal-confirm:visible')
  await secondConfirm.getByRole('button', { name: /确\s*认\s*删\s*除\s*全\s*部\s*内\s*容/ }).click()
  await expect(kbRowAgain).toBeHidden({ timeout: 20000 })

  // 收尾：确认库已从列表消失
  await expect(page.getByText(KB_NAME)).toBeHidden()
})