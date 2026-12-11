import { expect, test } from '@playwright/test'
import { apiOk, apiRaw, cleanupByPrefix, cleanupCategory, createCategory } from './helpers'

/**
 * 复审阻塞项 2/1 的浏览器回归（显式覆盖数据库配置，连新建的隔离本地库，不读 Neon）。
 * 里程碑四第三批起，旧桌面表格页的编辑/删除入口已由手机列表接手、编辑与删除统一落在
 * 已验收的 /memos/:id 详情页；本用例迁到详情页继续守两件事：
 * 1) 编辑只改正文，不改类别/有效期/发生时间——保存后原值仍在，过期行不会因误清有效期复活；
 * 2) 从界面删除备忘（确认 + 5 秒撤销窗口）后，详情返回 404。
 */
const PREFIX = 'E2E-REVIEW-备忘生命周期'

interface MemoView {
  id: string
  content: string
  kind: string | null
  validFrom: string | null
  validUntil: string | null
  occurredAt: string | null
}

test('详情页编辑旧备忘保留时效与发生时间；删除后详情返回 404', async ({ page, request }) => {
  const name = `${PREFIX}-${Date.now()}`
  await cleanupByPrefix(request, PREFIX)
  const category = await createCategory(request, name, '复审阻塞项浏览器回归')
  try {
    const created = await apiOk<MemoView>(request, 'POST', '/memos', {
      content: '复审回归原始正文',
      categoryId: category.id,
      kind: 'EVENT',
      validFrom: '2026-01-01',
      validUntil: '2030-12-31',
      occurredAt: '2026-10-10',
    })
    const before = await apiOk<MemoView>(request, 'GET', `/memos/${created.id}`)

    await page.goto(`/memos/${created.id}`)
    await expect(page.getByRole('heading', { name: '备忘详情' })).toBeVisible()
    await page.getByTestId('memo-edit').click()
    await page.getByTestId('memo-detail-content').fill('复审回归编辑后正文')
    await page.getByTestId('memo-save').click()
    await expect(page.getByTestId('memo-edit')).toBeVisible({ timeout: 10000 })

    await expect.poll(async () => {
      const after = await apiOk<MemoView>(request, 'GET', `/memos/${created.id}`)
      return after.content
    }, { timeout: 10000 }).toBe('复审回归编辑后正文')
    const after = await apiOk<MemoView>(request, 'GET', `/memos/${created.id}`)
    expect(after.kind).toBe(before.kind)
    expect(after.validFrom).toBe(before.validFrom)
    expect(after.validUntil).toBe(before.validUntil)
    expect(after.occurredAt).toBe(before.occurredAt)

    await page.getByTestId('memo-delete').click()
    await page.getByRole('button', { name: '永久删除' }).click()
    await expect(page.getByText('已删除，5 秒内可撤销')).toBeVisible()
    await expect.poll(async () => (await apiRaw(request, 'GET', `/memos/${created.id}`)).status, {
      timeout: 15000,
    }).toBe(404)
  } finally {
    await cleanupCategory(request, category.id)
  }
})
