import { expect, test, type Page } from '@playwright/test'

/**
 * 里程碑七手机对话页 e2e（FR-N8 / 02·19.6 / D75）。
 *
 * 本用例只锁布局与交互，不依赖真实后端/模型：分类、会话、SSE 与备忘详情都用
 * Playwright route 在本机 mock（不发外部请求、不读凭据）。390×844 走选库→提问→流式→
 * 备忘引用→/memos/:id；320×640 探底无横向滚动与输入框可见；另用假 visualViewport
 * 验证键盘偏移变量；桌面与宽窄实时切换保持桌面双栏。
 */

const CATEGORY_ID = '3f2504e0-4f89-11d3-9a0c-0305e82c8888'
const SESSION_ID = '3f2504e0-4f89-11d3-9a0c-0305e82c9999'
const MEMO_ID = '3f2504e0-4f89-11d3-9a0c-0305e82c7777'
const CHUNK_ID = '3f2504e0-4f89-11d3-9a0c-0305e82c6666'

const category = {
  id: CATEGORY_ID,
  name: '手机验收库',
  description: 'M7 手机对话页 mock 数据',
  descriptionPresent: true,
  documentCount: 2,
  readyDocumentCount: 2,
  memoCount: 3,
  chunkCount: 6,
  version: 0,
  createdAt: '2026-12-01T00:00:00Z',
  updatedAt: '2026-12-01T00:00:00Z',
}

const session = {
  id: SESSION_ID,
  categoryIds: [CATEGORY_ID],
  title: '',
  createdAt: '2026-12-01T00:00:00Z',
  updatedAt: '2026-12-01T00:00:00Z',
}

const memo = {
  id: MEMO_ID,
  categoryId: CATEGORY_ID,
  categoryName: category.name,
  content: '联系人李工，电话 138xxxx。',
  recordedAt: '2026-12-01T00:00:00Z',
  updatedAt: '2026-12-01T00:00:00Z',
  version: 0,
  kind: 'FACT',
  validFrom: null,
  validUntil: null,
  occurredAt: null,
  supersededBy: null,
  supersededAt: null,
  validity: 'VALID',
  processingStatus: 'READY',
  errorCode: null,
  errorMessage: null,
  chunkCount: 1,
  organizeStatus: 'NONE',
  suggestions: [],
  images: [],
}

/** 引用一条备忘：点「查看备忘」应进 /memos/:id（FR-N8）。 */
const memoCitation = {
  rank: 1,
  chunkId: CHUNK_ID,
  documentId: MEMO_ID,
  documentTitle: '联系人备忘',
  categoryName: '备忘',
  chunkIndex: 0,
  content: '联系人李工，电话 138xxxx。',
  similarity: 0.92,
  documentExists: true,
  sourceType: 'MEMO',
  recordedAt: '2026-12-01T00:00:00Z',
  referenced: true,
}

const SSE_BODY = [
  `event: sources\ndata: ${JSON.stringify({ sources: [memoCitation] })}\n\n`,
  `event: delta\ndata: ${JSON.stringify({ text: '联系人', messageId: '3f2504e0-4f89-11d3-9a0c-0305e82c5555' })}\n\n`,
  `event: delta\ndata: ${JSON.stringify({ text: '是李工。', messageId: '3f2504e0-4f89-11d3-9a0c-0305e82c5555' })}\n\n`,
  `event: done\ndata: ${JSON.stringify({ usage: { promptTokens: 3, completionTokens: 5 } })}\n\n`,
].join('')

function envelope(data: unknown) {
  return JSON.stringify({ success: true, code: 'OK', message: null, details: null, data })
}

/** 全部 /api/v1 请求在本机应答；未列出的路径返回空成功响应，不发真实网络。 */
async function installApiMocks(page: Page): Promise<void> {
  await page.route('**/api/v1/**', async (route) => {
    const request = route.request()
    const path = new URL(request.url()).pathname
    const method = request.method()
    if (method === 'GET' && path === '/api/v1/categories') {
      await route.fulfill({
        status: 200,
        contentType: 'application/json',
        body: envelope({ items: [category], total: 1, page: 1, limit: 100 }),
      })
      return
    }
    if (method === 'POST' && path === '/api/v1/chat/sessions') {
      await route.fulfill({ status: 200, contentType: 'application/json', body: envelope(session) })
      return
    }
    if (method === 'POST' && /^\/api\/v1\/chat\/sessions\/[^/]+\/messages$/.test(path)) {
      await route.fulfill({
        status: 200,
        headers: { 'content-type': 'text/event-stream', 'cache-control': 'no-cache' },
        body: SSE_BODY,
      })
      return
    }
    if (method === 'GET' && path === `/api/v1/memos/${MEMO_ID}`) {
      await route.fulfill({ status: 200, contentType: 'application/json', body: envelope(memo) })
      return
    }
    if (method === 'GET' && path === '/api/v1/memos') {
      await route.fulfill({
        status: 200,
        contentType: 'application/json',
        body: envelope({ items: [], total: 0, page: 1, limit: 100 }),
      })
      return
    }
    await route.fulfill({ status: 200, contentType: 'application/json', body: envelope(null) })
  })
}

/** 页面无横向滚动（documentElement.scrollWidth ≤ clientWidth）。 */
async function expectNoHorizontalScroll(page: Page): Promise<void> {
  const noHorizontal = await page.evaluate(() => {
    const doc = (globalThis as {
      document?: { documentElement: { scrollWidth: number; clientWidth: number } }
    }).document
    if (doc === undefined) {
      return false
    }
    return doc.documentElement.scrollWidth <= doc.documentElement.clientWidth
  })
  expect(noHorizontal).toBe(true)
}

async function expectInputVisibleAboveViewportBottom(page: Page, maxBottom: number): Promise<void> {
  const input = page.getByTestId('chat-input')
  await expect(input).toBeVisible()
  const box = await input.boundingBox()
  if (box === null) {
    throw new Error('输入条没有布局盒')
  }
  expect(box.height).toBeGreaterThan(0)
  expect(Math.round(box.y + box.height)).toBeLessThanOrEqual(Math.round(maxBottom))
}

test.describe('手机对话页（FR-N8 / 02·19.6）', () => {
  test.use({ viewport: { width: 390, height: 844 } })

  test('390：底部选库→提问流式→引用备忘进 /memos/:id，无横向滚动、输入框贴底', async ({ page }) => {
    await installApiMocks(page)
    await page.goto('/chat')

    // 窄屏形态：外壳侧边栏与对话左栏都不在，顶部有选库触发按钮。
    await expect(page.locator('aside.ant-layout-sider')).toHaveCount(0)
    await expect(page.locator('aside.kb-chat-side')).toHaveCount(0)
    const trigger = page.getByTestId('chat-category-trigger')
    await expect(trigger).toBeVisible()
    await expect(trigger).toContainText('选择知识库 · 已选 0 个')
    await expectNoHorizontalScroll(page)

    // 底部面板：多选清单 → 选「手机验收库」→ 完成收起。
    await trigger.click()
    const drawer = page.locator('.ant-drawer-open')
    await expect(drawer).toBeVisible()
    await expect(drawer.getByRole('dialog', { name: '选择知识库' })).toBeVisible()
    await drawer.getByRole('checkbox', { name: /手机验收库/ }).click()
    await expect(trigger).toContainText('已选 1 个')
    await drawer.getByTestId('mobile-category-done').click()
    await expect(page.locator('.ant-drawer-open')).toHaveCount(0)

    // 固定输入条贴底可见（390×844 下不超出视口；键盘偏移见下一个用例）。
    await expectInputVisibleAboveViewportBottom(page, 844)
    const inputPosition = await page.evaluate(() => {
      const g = globalThis as {
        document?: { querySelector(sel: string): { className: string } | null }
        getComputedStyle?: (el: { className: string }) => { position: string }
      }
      const el = g.document?.querySelector('.kb-chat-input-zone')
      if (el === null || el === undefined || g.getComputedStyle === undefined) {
        return ''
      }
      return g.getComputedStyle(el).position
    })
    expect(inputPosition).toBe('fixed')

    // 提问 → 已发送的用户消息 → 流式回答（mock SSE）→ 引用卡。
    const input = page.getByRole('textbox', { name: '向知识库提问' })
    await input.fill('联系人是谁？')
    await input.press('Enter')
    await expect(page.getByText('联系人是谁？')).toBeVisible()
    const answer = page.getByTestId('assistant-bubble').last()
    await expect(answer.getByTestId('assistant-content')).toContainText('李工', { timeout: 15000 })
    await expect(answer.getByText('生成中…')).toHaveCount(0)
    await expect(answer.getByTestId('citation-type-memo')).toBeVisible()
    await expect(answer.getByTestId('citation-time')).toContainText('记于')
    await expectNoHorizontalScroll(page)

    // 引用里的备忘 → /memos/:id；详情页渲染同一条备忘。
    await answer.getByTestId('citation-memo-link').click()
    await expect(page).toHaveURL(new RegExp(`/memos/${MEMO_ID}$`))
    await expect(page.getByTestId('memo-edit')).toBeVisible({ timeout: 15000 })
    await expectNoHorizontalScroll(page)
  })

  test.describe('320 视口', () => {
    test.use({ viewport: { width: 320, height: 640 } })

    test('320：面板与输入不横向溢出、输入框可见、触控目标 44px', async ({ page }) => {
      await installApiMocks(page)
      await page.goto('/chat')
      await expectNoHorizontalScroll(page)

      const trigger = page.getByTestId('chat-category-trigger')
      await expect(trigger).toBeVisible()
      // 44×44 触控目标（19.7 第 6 条）。
      const triggerBox = await trigger.boundingBox()
      expect(triggerBox !== null && triggerBox.width >= 44 && triggerBox.height >= 44).toBe(true)

      await trigger.click()
      const drawer = page.locator('.ant-drawer-open')
      await expect(drawer).toBeVisible()
      await expectNoHorizontalScroll(page)
      const closeButton = drawer.locator('.ant-drawer-close')
      const closeBox = await closeButton.boundingBox()
      expect(closeBox !== null && closeBox.width >= 44 && closeBox.height >= 44).toBe(true)
      const doneBox = await drawer.getByTestId('mobile-category-done').boundingBox()
      expect(doneBox !== null && doneBox.height >= 44).toBe(true)
      await drawer.getByTestId('mobile-category-done').click()
      await expect(page.locator('.ant-drawer-open')).toHaveCount(0)

      await expectInputVisibleAboveViewportBottom(page, 640)
      await expectNoHorizontalScroll(page)
    })
  })

  test('visualViewport 键盘偏移抬起固定输入条（不用 window.resize）', async ({ page }) => {
    await page.addInitScript(() => {
      const listeners = new Set<() => void>()
      const fake = {
        height: 844,
        offsetTop: 0,
        addEventListener: (type: string, listener: () => void) => {
          if (type === 'resize' || type === 'scroll') {
            listeners.add(listener)
          }
        },
        removeEventListener: (_type: string, listener: () => void) => {
          listeners.delete(listener)
        },
      }
      Object.defineProperty(globalThis, 'visualViewport', {
        configurable: true,
        get: () => fake,
      })
      ;(globalThis as unknown as { __kbSetKeyboard?: (height: number) => void }).__kbSetKeyboard = (height: number) => {
        fake.height = height
        for (const listener of [...listeners]) {
          listener()
        }
      }
    })
    await installApiMocks(page)
    await page.goto('/chat')
    const inset = (): Promise<string> => page.evaluate(() => {
      const g = globalThis as {
        document?: { querySelector(sel: string): { style: { getPropertyValue(name: string): string } } | null }
      }
      const el = g.document?.querySelector('.kb-chat-layout')
      return el?.style.getPropertyValue('--kb-keyboard-inset') ?? ''
    })
    await expect.poll(inset).toBe('0px')
    await page.evaluate(() => {
      ;(globalThis as unknown as { __kbSetKeyboard?: (height: number) => void }).__kbSetKeyboard?.(464)
    })
    await expect.poll(inset).toBe('380px')
    // 输入条抬到键盘上沿（844 - 380 = 464，留 8px 间隙）。
    await expectInputVisibleAboveViewportBottom(page, 464)
  })

  test('桌面 1280 保持左栏与卡片内输入，窄宽实时切换两个方向都正确', async ({ page }) => {
    await installApiMocks(page)
    await page.setViewportSize({ width: 1280, height: 800 })
    await page.goto('/chat')
    await expect(page.locator('aside.kb-chat-side')).toHaveCount(1)
    await expect(page.getByTestId('chat-category-trigger')).toHaveCount(0)
    await expect(page.locator('aside.kb-chat-side .ant-select').first()).toBeVisible()

    await page.setViewportSize({ width: 390, height: 844 })
    await expect(page.getByTestId('chat-category-trigger')).toBeVisible({ timeout: 15000 })
    await expect(page.locator('aside.kb-chat-side')).toHaveCount(0)
    await expectNoHorizontalScroll(page)

    await page.setViewportSize({ width: 1280, height: 800 })
    await expect(page.locator('aside.kb-chat-side')).toHaveCount(1, { timeout: 15000 })
    await expect(page.getByTestId('chat-category-trigger')).toHaveCount(0)
  })

  /** 桌面既有形态照旧可用：aside 多选 → 卡片内输入 → 流式 → 引用（不随 M7 改桌面结构）。 */
  test('桌面 1280 选库提问流式照旧', async ({ page }) => {
    await installApiMocks(page)
    await page.setViewportSize({ width: 1280, height: 800 })
    await page.goto('/chat')
    await page.locator('aside.kb-chat-side .ant-select').first().click()
    await page.locator('.ant-select-dropdown:visible').getByTitle('手机验收库').click()
    const input = page.getByRole('textbox', { name: '向知识库提问' })
    await input.fill('联系人是谁？')
    await input.press('Enter')
    const answer = page.getByTestId('assistant-bubble').last()
    await expect(answer.getByTestId('assistant-content')).toContainText('李工', { timeout: 15000 })
    await expect(answer.getByTestId('citation-memo-link')).toBeVisible()
  })
})
