import { test, expect } from '@playwright/test'
import { askAndWaitAnswer, createCategory, cleanupByPrefix, cleanupCategory, uploadTxtAndWaitReady } from './helpers'

/**
 * 缺陷回归（2026-12-06 群反馈）：知识库测试页对话后切换侧边栏菜单，菜单项消失。
 * 根因：@ant-design/x 与 antd 曾解析到两份 @ant-design/cssinjs 实例，测试页卸载时
 * 另一实例的 token 清理把全局 css-var <style> 一并清扫，菜单项塌成 0 高（内容消失）。
 * 口径：测试页提问并收到回答 → 点侧边栏切换三个页面 → 每页正文可见、菜单齐全 →
 * 回到测试页仍正常。数据自建自清（前缀 E2E-SIDEBAR）。
 */
const PREFIX = 'E2E-SIDEBAR'

test.describe('知识库测试页对话后切换菜单（缺陷回归）', () => {
  const kbName = `${PREFIX}-${Date.now()}`
  let categoryId = ''

  test.beforeAll(async ({ request }) => {
    await cleanupByPrefix(request, PREFIX)
    const cat = await createCategory(request, kbName, '侧边栏菜单回归用知识库')
    categoryId = cat.id
  })

  test.afterAll(async ({ request }) => {
    await cleanupCategory(request, categoryId)
  })

  test('对话后切换菜单：新页面内容可见、菜单齐全、回到测试页正常', async ({ page, request }) => {
    await uploadTxtAndWaitReady(page, request, categoryId, kbName, 'e2e-sidebar.txt',
      [
        '会议室预订说明。青竹厅最大容量 20 人，配投影仪；云杉厅最大容量 50 人，配白板。',
        '预订流程：OA 系统提交申请，部门主管审批后生效。取消需提前 2 小时。',
        '茶水间可自取咖啡；会议室使用完毕请关闭设备与灯光。',
      ].join('\n'))

    // 测试页：选库、提问、等回答流完
    await page.goto('/chat')
    await page.locator('aside .ant-select').click()
    await page.locator('.ant-select-dropdown:visible').getByTitle(kbName).click()
    // （偶发修复批次）原先在 askAndWaitAnswer 之前还有一次手动 fill+Enter，形成双重发送：
    // 第一问若先完成，第二问会真发出去（多一轮真实 LLM 往返）；若仍在流式中则被 guard 丢弃。
    // 统一交给 askAndWaitAnswer，只发一次。
    const answer = await askAndWaitAnswer(page, '会议室预订的房间名和最大容量是什么？')
    await expect(answer.getByTestId('assistant-content')).toContainText(/青竹|云杉/)

    // 对话后依次切换三个菜单：每页断言正文可见 + 侧边栏四个菜单项全部可见
    const navTargets = [
      { label: '总览', heading: '知识星图' },
      { label: '知识库', heading: '知识库管理' },
      { label: '文档管理', heading: '文档管理' },
    ]
    for (const nav of navTargets) {
      await page.locator('.orbit-nav').getByLabel(nav.label, { exact: true }).click()
      await expect(page.getByRole('heading', { name: nav.heading, exact: true })).toBeVisible({ timeout: 15000 })
      for (const item of ['总览', '知识库', '文档管理', '备忘', '引用问答', 'MCP 管理', '知识 Wiki']) {
        await expect(page.locator('.orbit-nav').getByLabel(item, { exact: true })).toBeVisible({ timeout: 15000 })
      }
    }

    // 回到测试页：会话气泡仍在（会话保存在全局 store），页面可用
    await page.locator('.orbit-nav').getByLabel('引用问答', { exact: true }).click()
    await expect(page.getByTestId('assistant-bubble').last()).toBeVisible({ timeout: 15000 })
  })
})
