import { expect, test } from '@playwright/test'
import { MESSAGES } from '../src/i18n/zh-CN'

/**
 * 12.5.4 冒烟：四个导航页面都能访问。
 * 导航标签与页面标题都取自 MESSAGES，避免硬编码文案与实际渲染脱节。
 */
test('layout skeleton renders and all four pages are reachable', async ({ page }) => {
  await page.goto('/')
  await expect(page.getByRole('heading', { level: 1, name: MESSAGES.pages.overview })).toBeVisible()
  const targets = new Map([
    [MESSAGES.nav.kb, MESSAGES.pages.kb],
    [MESSAGES.nav.documents, MESSAGES.pages.documents],
    [MESSAGES.nav.chat, MESSAGES.pages.chat],
  ])
  for (const [navLabel, heading] of targets) {
    await page.getByRole('menuitem', { name: navLabel, exact: true }).click()
    await expect(page.getByRole('heading', { level: 1, name: heading })).toBeVisible()
  }
})
