import { expect, test } from '@playwright/test'
import { apiOk, apiRaw, cleanupByPrefix, cleanupCategory, createCategory } from './helpers'

/**
 * 里程碑四第三批：手机优先的备忘列表与新建区（P6 / docs/02 19.3.1、19.3.2、19.9）。
 * 主流程在桌面 Chromium 上跑（19.8/19.9 的桌面可用性回归）：
 * 保存 → 列表出现 → 进已验收的 /memos/:id 修改 → 搜索命中 → 删除后撤销。
 * 窄屏用例在同一份页面上量：无横向滚动、新建区首屏、可点目标 44×44。
 * 数据全部自建自清，不碰库里已有数据。
 */
const PREFIX = 'E2E-M4-LIST'
const EDIT_SUFFIX = '（已改）'

interface MemoView {
  id: string
  content: string
}

function uniqueContent(): string {
  return `${PREFIX} ${Date.now()} 供应商 A 换李工`
}

test.describe('备忘列表与新建区（P6 / 19.3）', () => {
  test('保存→列表→详情修改→搜索命中→删除撤销', async ({ page, request }) => {
    test.setTimeout(180_000)
    await cleanupByPrefix(request, PREFIX)
    const name = `${PREFIX}-${Date.now()}`
    const content = uniqueContent()
    const edited = content + EDIT_SUFFIX
    const category = await createCategory(request, name, '里程碑四第三批浏览器回归')
    try {
      await page.goto('/memos')
      await expect(page.getByRole('heading', { name: '备忘', exact: true })).toBeVisible()

      // 新建区首屏可用：写正文、展开可选项、切到自建知识库、填发生日期。
      await page.getByTestId('memo-new-content').fill(content)
      await page.getByTestId('memo-options-toggle').click()
      await page.locator('.kb-memo-category').click()
      await page.locator('.ant-select-dropdown:visible').getByTitle(name).click()
      await page.getByTestId('memo-new-occurred-at').fill('2026-12-01')
      await page.getByTestId('memo-create-save').click()

      // 三种保存反馈的第一种：保存立刻给“已保存，正在入库”。
      await expect(page.getByTestId('memo-save-feedback')).toContainText('已保存，正在入库')
      const row = page.locator('[data-testid^="memo-item-"]').filter({ hasText: content })
      await expect(row).toBeVisible({ timeout: 20000 })
      // 入库完成后刷新为“已入库，可以检索”（真实向量化，最多等 90 秒）。
      await expect(page.getByTestId('memo-save-feedback')).toContainText('已入库，可以检索', { timeout: 90000 })

      // 点整行进已验收的详情页：行内主交互是独立链接，键盘 Enter 也能进。
      expect(await row.getAttribute('role')).toBeNull()
      const rowLink = row.getByRole('link', { name: /打开备忘/ })
      await expect(rowLink).toBeVisible()
      await rowLink.focus()
      await page.keyboard.press('Enter')
      await expect(page).toHaveURL(/\/memos\/[0-9a-f-]+$/)
      await expect(page.getByRole('heading', { name: '备忘详情' })).toBeVisible()
      await expect(page.getByText(content)).toBeVisible()
      const memoId = page.url().split('/').pop() ?? ''
      expect(memoId).not.toBe('')
      await page.getByTestId('memo-edit').click()
      await page.getByTestId('memo-detail-content').fill(edited)
      await page.getByTestId('memo-save').click()
      await expect(page.getByTestId('memo-edit')).toBeVisible({ timeout: 15000 })
      await expect.poll(async () => {
        const memo = await apiOk<MemoView>(request, 'GET', `/memos/${memoId}`)
        return memo.content
      }, { timeout: 15000 }).toBe(edited)

      // 回列表：搜索子串命中；筛选“有效”仍列出。
      await page.getByRole('button', { name: /返回备忘/ }).click()
      await expect(page).toHaveURL(/\/memos$/)
      await page.getByTestId('memo-search').fill(EDIT_SUFFIX)
      const editedRow = page.locator('[data-testid^="memo-item-"]').filter({ hasText: edited })
      await expect(editedRow).toBeVisible({ timeout: 15000 })
      await page.locator('.kb-memo-filter .ant-radio-button-wrapper', { hasText: '有效' }).click()
      await expect(editedRow).toBeVisible()
      // 搜索 300ms 防抖 + 筛选触发的列表重取落定后再打开删除确认，避免弹层被列表重渲染关掉。
      await page.waitForTimeout(800)

      // 删除：确认后先显示撤销条；点撤销什么都不发生。
      await editedRow.locator('[data-testid^="memo-delete-"]').click()
      await expect(page.locator('.ant-popover:visible')).toBeVisible()
      await page.getByRole('button', { name: '永久删除' }).click()
      await expect(page.getByText('已删除，5 秒内可撤销')).toBeVisible()
      await page.getByTestId('memo-undo').click()
      await expect(editedRow).toBeVisible()

      // 再删一次，不撤销：5 秒后发 DELETE，行消失，接口 404。
      await editedRow.locator('[data-testid^="memo-delete-"]').click()
      await expect(page.locator('.ant-popover:visible')).toBeVisible()
      await page.getByRole('button', { name: '永久删除' }).click()
      await expect(editedRow).toHaveCount(0, { timeout: 20000 })
      await expect.poll(async () => (await apiRaw(request, 'GET', `/memos/${memoId}`)).status, {
        timeout: 15000,
      }).toBe(404)
    } finally {
      await cleanupCategory(request, category.id)
    }
  })

  test.describe('390×844 窄屏', () => {
    test.use({ viewport: { width: 390, height: 844 } })

    test('新建区首屏、无横向滚动、可点目标 44×44', async ({ page, request }) => {
      test.setTimeout(120_000)
      await cleanupByPrefix(request, PREFIX)
      const name = `${PREFIX}-窄屏-${Date.now()}`
      const content = uniqueContent()
      const category = await createCategory(request, name, '里程碑四第三批窄屏回归')
      try {
        await apiOk<MemoView>(request, 'POST', '/memos', { content, categoryId: category.id })
        await page.goto('/memos')
        await expect(page.getByRole('heading', { name: '备忘', exact: true })).toBeVisible()
        const row = page.locator('[data-testid^="memo-item-"]').filter({ hasText: content })
        await expect(row).toBeVisible({ timeout: 20000 })

        const noHorizontalScroll = (): Promise<boolean> => page.evaluate(() => {
          const doc = (globalThis as {
            document?: { documentElement: { scrollWidth: number; clientWidth: number } }
          }).document
          if (doc === undefined) {
            return false
          }
          return doc.documentElement.scrollWidth <= doc.documentElement.clientWidth
        })
        expect(await noHorizontalScroll()).toBe(true)

        const box = async (locator: ReturnType<typeof page.locator>) => {
          const measured = await locator.first().boundingBox()
          expect(measured).not.toBeNull()
          return measured
        }
        for (const target of [
          row,
          page.getByTestId('memo-create-save'),
          page.getByRole('button', { name: /拍\s*照/ }),
          page.getByRole('button', { name: /选\s*图/ }),
          page.getByTestId('memo-search'),
          page.locator('.kb-memo-filter .ant-radio-button-wrapper').first(),
          row.locator('[data-testid^="memo-delete-"]'),
        ]) {
          const measured = await box(target)
          expect(measured?.height ?? 0).toBeGreaterThanOrEqual(44)
        }
      } finally {
        await cleanupCategory(request, category.id)
      }
    })
  })
})
