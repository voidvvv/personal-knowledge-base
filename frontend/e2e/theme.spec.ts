import { expect, test } from '@playwright/test'
import { askAndWaitAnswer, cleanupByPrefix, cleanupCategory, createCategory, uploadTxtAndWaitReady } from './helpers'

/**
 * 主题三态 e2e（16.13.9 步骤 3）：切换立即生效不刷新、记住选择、跟随系统实时跟随；
 * 切主题→测试页提问→切页→菜单六项齐全（MCP 管理页并入，交接提醒已由 M4 落地；备忘项随 v3 六项导航）。数据自建自清（前缀 E2E-THEME）。
 */
const PREFIX = 'E2E-THEME'

test.describe('主题三态（M5A）', () => {
  test('切换立即生效且不刷新；选择被记住', async ({ page }) => {
    // 探针：页面刷新/重载会重置探针，断言失败即说明发生了刷新。
    await page.goto('/')
    await page.evaluate(() => {
      ;(globalThis as { __kbThemeProbe?: string }).__kbThemeProbe = 'alive'
    })
    // 无存储值 → 跟随默认明亮（headless Chromium 色彩偏好默认 light）。
    expect(await page.locator('html').getAttribute('data-theme')).toBe('light')

    // 明亮 → 黑暗：立即生效、不刷新、写入存储。
    await page.getByRole('button', { name: /^主题，/ }).click()
    await expect(page.getByRole('menuitem', { name: '黑暗' })).toBeVisible()
    await page.getByRole('menuitem', { name: '黑暗' }).click()
    await expect(page.locator('html')).toHaveAttribute('data-theme', 'dark')
    expect(await page.evaluate(() => (globalThis as { __kbThemeProbe?: string }).__kbThemeProbe)).toBe('alive')
    expect(await page.evaluate(() => (globalThis as { localStorage: { getItem(key: string): string | null } }).localStorage.getItem('kb.theme'))).toBe('dark')

    // 黑暗 → 跟随系统：仍不刷新；headless 默认浅色偏好 → 明亮。
    await page.getByRole('button', { name: /^主题，/ }).click()
    await page.getByRole('menuitem', { name: '跟随系统' }).click()
    await expect(page.locator('html')).toHaveAttribute('data-theme', 'light')
    expect(await page.evaluate(() => (globalThis as { __kbThemeProbe?: string }).__kbThemeProbe)).toBe('alive')

    // 选择被记住：切回黑暗 → 刷新 → 仍为黑暗（防闪烁脚本按存储值先设 data-theme）。
    await page.getByRole('button', { name: /^主题，/ }).click()
    await expect(page.getByRole('menuitem', { name: '黑暗' })).toBeVisible()
    await page.getByRole('menuitem', { name: '黑暗' }).click()
    await page.reload()
    expect(await page.locator('html').getAttribute('data-theme')).toBe('dark')
    expect(await page.evaluate(() => (globalThis as { localStorage: { getItem(key: string): string | null } }).localStorage.getItem('kb.theme'))).toBe('dark')
  })

  test('跟随系统模式：系统切深色实时跟随、切回浅色实时跟随', async ({ page }) => {
    await page.goto('/')
    await page.getByRole('button', { name: /^主题，/ }).click()
    await page.getByRole('menuitem', { name: '跟随系统' }).click()
    expect(await page.locator('html').getAttribute('data-theme')).toBe('light')
    // emulateMedia 触发 matchMedia change，页面必须实时跟随。
    await page.emulateMedia({ colorScheme: 'dark' })
    await expect(page.locator('html')).toHaveAttribute('data-theme', 'dark')
    await page.emulateMedia({ colorScheme: 'light' })
    await expect(page.locator('html')).toHaveAttribute('data-theme', 'light')
  })

  test('切黑暗主题 → 测试页提问 → 切页 → 菜单齐全（真实密钥）', async ({ page, request }) => {
    await cleanupByPrefix(request, PREFIX)
    const kbName = `${PREFIX}-${Date.now()}`
    const cat = await createCategory(request, kbName, '主题回归用知识库')
    try {
      await uploadTxtAndWaitReady(page, request, cat.id, kbName, 'e2e-theme.txt',
        [
          '会议室预订说明。青竹厅最大容量 20 人，配投影仪；云杉厅最大容量 50 人，配白板。',
          '预订流程：OA 系统提交申请，部门主管审批后生效。取消需提前 2 小时。',
        ].join('\n'))

      // 先切黑暗主题，再进测试页提问（16.13 四条之 4 的完整回归路径）。
      await page.goto('/')
      await page.getByRole('button', { name: /^主题，/ }).click()
      await expect(page.getByRole('menuitem', { name: '黑暗' })).toBeVisible()
      await page.getByRole('menuitem', { name: '黑暗' }).click()
      await expect(page.locator('html')).toHaveAttribute('data-theme', 'dark')

      await page.goto('/chat')
      await page.locator('aside .ant-select').click()
      await page.locator('.ant-select-dropdown:visible').getByTitle(kbName).click()
      const answer = await askAndWaitAnswer(page, '会议室预订的房间名和最大容量是什么？')
      await expect(answer.getByTestId('assistant-content')).toContainText(/青竹|云杉/)

      // 黑暗主题下依次切三个菜单：每页正文可见 + 现有 5 个菜单项全部可见。
      for (const nav of [
        { label: '总览', heading: '知识星图' },
        { label: '知识库', heading: '知识库管理' },
        { label: '文档管理', heading: '文档管理' },
      ]) {
        await page.locator('.orbit-nav').getByLabel(nav.label, { exact: true }).click()
        await expect(page.getByRole('heading', { name: nav.heading, exact: true })).toBeVisible({ timeout: 15000 })
        for (const item of ['总览', '知识库', '文档管理', '备忘', '引用问答', 'MCP 管理', '知识 Wiki']) {
          await expect(page.locator('.orbit-nav').getByLabel(item, { exact: true })).toBeVisible({ timeout: 15000 })
        }
      }
      // 回到测试页：黑暗主题下回答气泡仍在，页面可用。
      await page.locator('.orbit-nav').getByLabel('引用问答', { exact: true }).click()
      await expect(page.getByTestId('assistant-bubble').last()).toBeVisible({ timeout: 15000 })
    } finally {
      await cleanupCategory(request, cat.id)
    }
  })
})
