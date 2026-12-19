import { expect, test } from '@playwright/test'
import { MESSAGES } from '../src/i18n/zh-CN'

/**
 * 12.5.4 冒烟：四个导航页面都能访问。
 * 导航标签取自 MESSAGES；页面就绪断言按各页实际结构取（测试页为引导提示）。
 */
test('layout skeleton renders and all four pages are reachable', async ({ page }) => {
  await page.goto('/')
  await expect(page.getByRole('heading', { level: 1, name: '知识星图', exact: true })).toBeVisible()
  await page.locator('.orbit-nav').getByLabel(MESSAGES.nav.kb, { exact: true }).click()
  await expect(page.getByRole('heading', { level: 1, name: MESSAGES.pages.kb })).toBeVisible()
  await page.locator('.orbit-nav').getByLabel(MESSAGES.nav.documents, { exact: true }).click()
  await expect(page.getByRole('heading', { level: 1, name: MESSAGES.pages.documents })).toBeVisible()
  
  await page.locator('.orbit-nav').getByLabel(MESSAGES.nav.chat, { exact: true }).click()
  await expect(page.getByTestId('chat-guide')).toBeVisible()
})
