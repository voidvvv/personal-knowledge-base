import { expect, test } from '@playwright/test'
import { apiOk, cleanupByPrefix, cleanupCategory, createCategory, pickCategory } from './helpers'

/**
 * 复审阻塞项 2/1 的浏览器回归（显式覆盖数据库配置，连新建的隔离本地库，不读 Neon）：
 * 1) 编辑只改正文，不改类别/有效期/发生时间——保存后原值仍在，过期行不会因误清有效期复活；
 * 2) 从界面清除正文后，API 读回正文为空且 purgedAt 非空。
 */
const PREFIX = 'E2E-REVIEW-备忘生命周期'

interface MemoView {
  id: string
  content: string
  kind: string | null
  validFrom: string | null
  validUntil: string | null
  occurredAt: string | null
  purgedAt: string | null
}

test('编辑旧备忘保留时效与发生时间；清除正文后读回为空', async ({ page, request }) => {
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

    await page.goto('/memos')
    await pickCategory(page, page.locator('.ant-select').first(), name)
    const row = page.locator('tr', { hasText: '复审回归原始正文' })
    await expect(row).toBeVisible()
    await row.getByRole('button', { name: /编\s*辑/ }).click()

    const drawer = page.locator('.ant-drawer:visible')
    await drawer.getByTestId('memo-edit-content').fill('复审回归编辑后正文')
    await drawer.getByRole('button', { name: /保\s*存/ }).click()
    await expect(page.locator('.ant-drawer-open')).toHaveCount(0, { timeout: 10000 })

    const after = await apiOk<MemoView>(request, 'GET', `/memos/${created.id}`)
    expect(after.content).toBe('复审回归编辑后正文')
    expect(after.kind).toBe(before.kind)
    expect(after.validFrom).toBe(before.validFrom)
    expect(after.validUntil).toBe(before.validUntil)
    expect(after.occurredAt).toBe(before.occurredAt)

    const editedRow = page.locator('tr', { hasText: '复审回归编辑后正文' })
    await editedRow.getByRole('button', { name: /清除正文/ }).click()
    await page.locator('.ant-popconfirm:visible').getByRole('button', { name: /确\s*定/ }).click()

    await expect.poll(async () => (await apiOk<MemoView>(request, 'GET', `/memos/${created.id}`))
      .purgedAt).not.toBeNull()
    const purged = await apiOk<MemoView>(request, 'GET', `/memos/${created.id}`)
    expect(purged.content).toBe('')
    expect(purged.purgedAt).not.toBeNull()
  } finally {
    await cleanupCategory(request, category.id)
  }
})
