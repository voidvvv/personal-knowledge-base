import { expect, test } from '@playwright/test'

/**
 * 12.5.4 冒烟：四个导航页面都能访问（布局骨架可见）。
 */
test('layout skeleton renders and all four pages are reachable', async ({ page }) => {
  await page.goto('/')
  await expect(page.getByRole('heading', { level: 1, name: '总览' })).toBeVisible()
  for (const name of ['知识库管理', '文档管理', '知识库测试']) {
    await page.getByText(name, { exact: true }).first().click()
    await expect(page.getByRole('heading', { level: 1 })).toBeVisible()
  }
})
