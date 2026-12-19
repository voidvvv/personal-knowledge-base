import { expect, test } from '@playwright/test'

/**
 * 窄屏外壳 e2e（D73/19.4/FR-K14）：手机视口（390×844）下桌面导航换成抽屉。
 * 汉堡开抽屉 → 七项可见 → 点「备忘」抽屉收起并到 /memos；外壳在该视口无横向滚动条；
 * 顶栏单行、高度与桌面一致（不被折行撑高）；320 视口探底（最长页名 MCP 管理）。
 * 断言方式照 sidebar-menu/theme 的既有口径（menuitem 角色可见性）；
 * 视口按任务说明在本用例内设置（test.use），不改全局配置。只动外壳，不依赖后端数据。
 */
test.describe('窄屏外壳（D73/FR-K14）', () => {
  test.use({ viewport: { width: 390, height: 844 } })

  test('手机视口：汉堡开抽屉、七项可见、点备忘到 /memos、无横向滚动条', async ({ page }) => {
    await page.goto('/')
    // 窄屏形态：没有桌面导航（桌面形态的 .orbit-nav [aria-label="工作区导航"] 不存在）。
    await expect(page.locator('.orbit-nav [aria-label="工作区导航"]')).toHaveCount(0)

    // 外壳在该视口不出现横向滚动条（进页面时先断言一次）。
    // e2e tsconfig 无 DOM lib（12.5.4 口径）：经 globalThis 结构化取 documentElement。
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

    // 顶栏左端汉堡按钮开抽屉。
    const hamburger = page.getByRole('button', { name: '打开导航' })
    await expect(hamburger).toBeVisible()
    await hamburger.click()
    const drawerMenu = page.locator('.ant-drawer-open .kb-side-nav')
    await expect(drawerMenu).toBeVisible()
    for (const item of ['总览', '知识库', '文档管理', '备忘', '引用问答', 'MCP 管理', '知识 Wiki']) {
      await expect(drawerMenu.getByRole('menuitem', { name: item, exact: true })).toBeVisible()
    }

    // 抽屉开着时外壳也不横向滚动（抽屉是覆盖层，不应撑宽页面）。
    expect(await noHorizontalScroll()).toBe(true)

    // 点「备忘」到 /memos：抽屉收起、路由切过去，顶栏单行不撑高（FR-K14 顶栏属于外壳）。
    await drawerMenu.getByRole('menuitem', { name: '备忘', exact: true }).click()
    await expect(page).toHaveURL(/\/memos$/)
    await expect(page.locator('.ant-drawer-open')).toHaveCount(0)
    await expect(page.getByRole('heading', { name: '备忘', exact: true })).toBeVisible({ timeout: 15000 })
    expect(await noHorizontalScroll()).toBe(true)

    // 顶栏高度与桌面一致（没有被折行撑高）+ 标题单行：同一页面先量窄屏再量桌面。
    const topbarHeight = (): Promise<number> => page.evaluate(() => {
      const el = (globalThis as {
        document?: { querySelector(sel: string): { getBoundingClientRect(): { height: number } } | null }
      }).document?.querySelector('.kb-topbar')
      return el === null || el === undefined ? -1 : el.getBoundingClientRect().height
    })
    const narrowHeight = await topbarHeight()
    const titleBox = await page.evaluate(() => {
      const el = (globalThis as {
        document?: { querySelector(sel: string): { getBoundingClientRect(): { height: number }; textContent: string | null } | null }
      }).document?.querySelector('.kb-topbar .kb-topbar-title')
      if (el === null || el === undefined) {
        return null
      }
      return { height: el.getBoundingClientRect().height, text: el.textContent ?? '' }
    })
    expect(titleBox !== null && titleBox.text === '备忘').toBe(true)
    expect(titleBox !== null && titleBox.height > 0 && titleBox.height < 30).toBe(true)
    await page.setViewportSize({ width: 1280, height: 800 })
    const desktopHeight = await topbarHeight()
    await page.setViewportSize({ width: 390, height: 844 })
    expect(narrowHeight).toBe(desktopHeight)
  })

  /** 跨断点实时切换（评审 F1）：宽→窄→宽两个方向形态都要对（真实浏览器真实缩放）。 */
  test('跨断点实时切换：宽→窄→宽两个方向形态都对', async ({ page }) => {
    // 桌面形态起家（1280×800）：桌面导航 + 精简按钮。
    await page.setViewportSize({ width: 1280, height: 800 })
    await page.goto('/')
    await expect(page.getByRole('button', { name: '精简导航' })).toBeVisible()
    await expect(page.locator('.orbit-nav [aria-label="工作区导航"]')).toHaveCount(1)
    // 宽→窄：实时切到窄屏形态——汉堡在、桌面导航离场（F1 修复方向：变窄切窄屏）。
    await page.setViewportSize({ width: 390, height: 844 })
    await expect(page.getByRole('button', { name: '打开导航' })).toBeVisible({ timeout: 15000 })
    await expect(page.locator('.orbit-nav [aria-label="工作区导航"]')).toHaveCount(0)
    // 窄→宽：实时回桌面形态——精简按钮与导航回来，汉堡离场。
    await page.setViewportSize({ width: 1280, height: 800 })
    await expect(page.getByRole('button', { name: '精简导航' })).toBeVisible({ timeout: 15000 })
    await expect(page.getByRole('button', { name: '打开导航' })).toHaveCount(0)
    await expect(page.locator('.orbit-nav [aria-label="工作区导航"]')).toHaveCount(1)
  })

  /** 320px（FR-K14 的下限探底）：顶栏不换行不横向滚动，标题单行省略，抽屉六项可用。 */
  test.describe('320 视口', () => {
    test.use({ viewport: { width: 320, height: 640 } })

    test('顶栏不换行、无横向滚动条、抽屉可用', async ({ page }) => {
      await page.goto('/mcp')
      // 窄屏形态 + 最长页名（MCP 管理）在 320 下：无横向滚动条。
      await expect(page.getByRole('button', { name: '打开导航' })).toBeVisible()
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
      // 标题单行（高度小于两行文字）。
      const titleHeight = await page.evaluate(() => {
        const el = (globalThis as {
          document?: { querySelector(sel: string): { getBoundingClientRect(): { height: number } } | null }
        }).document?.querySelector('.kb-topbar .kb-topbar-title')
        return el === null || el === undefined ? -1 : el.getBoundingClientRect().height
      })
      expect(titleHeight > 0 && titleHeight < 30).toBe(true)
      // 抽屉照常可用。
      await page.getByRole('button', { name: '打开导航' }).click()
      await expect(page.locator('.ant-drawer-open .kb-side-nav')).toBeVisible()
      await expect(page.locator('.ant-drawer-open').getByRole('menuitem', { name: '备忘', exact: true })).toBeVisible()
    })
  })
})