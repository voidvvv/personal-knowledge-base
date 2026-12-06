import { test, expect } from '@playwright/test'
import { askAndWaitAnswer, createCategory, cleanupByPrefix, cleanupCategory, uploadTxtAndWaitReady } from './helpers'

/**
 * M2 多选知识库端到端（16.11 / FR-E1、E3、E4）：选两个库提问，回答的引用带库名。
 * 数据自建自清（前缀 E2E-M2）。
 */
const PREFIX = 'E2E-M2'

test.describe('对话页多选知识库', () => {
  const kbA = `${PREFIX}-甲库-${Date.now()}`
  const kbB = `${PREFIX}-乙库-${Date.now()}`
  let catA = ''
  let catB = ''

  test.beforeAll(async ({ request }) => {
    await cleanupByPrefix(request, PREFIX)
    const a = await createCategory(request, kbA, '多选端到端甲库')
    const b = await createCategory(request, kbB, '多选端到端乙库')
    catA = a.id
    catB = b.id
  })

  test.afterAll(async ({ request }) => {
    await cleanupCategory(request, catA)
    await cleanupCategory(request, catB)
  })

  /** 选两个库提问：得到回答，引用面板每条引用带库名徽标（FR-E4 v2）。 */
  test('multiSelect_askTwoCategories_citationsCarryKbName', async ({ page, request }) => {
    await uploadTxtAndWaitReady(page, request, catA, kbA, 'e2e-m2-a.txt',
      '会议室预订说明。青竹厅最大容量 20 人，配投影仪。预订流程：OA 系统提交申请，部门主管审批后生效。')
    await uploadTxtAndWaitReady(page, request, catB, kbB, 'e2e-m2-b.txt',
      '差旅报销说明。交通费凭发票报销，住宿费上限每晚 400 元，餐补每天 100 元。报销需部门主管审批。')

    // 测试页：多选两个库（先点甲库，再点乙库）
    await page.goto('/chat')
    await page.locator('aside .ant-select').click()
    const dropdown = page.locator('.ant-select-dropdown:visible')
    await dropdown.getByTitle(kbA).click()
    await dropdown.getByTitle(kbB).click()
    // 两个库都在选择器里（两个标签）
    await expect(page.locator('aside .ant-select-selection-item')).toHaveCount(2)

    // 提问并等待回答流完
    const last = await askAndWaitAnswer(page, '会议室预订的房间名和最大容量是什么？')
    await expect(last).toContainText('青竹厅')

    // 引用面板：引用带库名徽标（本问命中甲库文档，徽标显示甲库名）
    await expect(last.getByTestId('citation-panel')).toBeVisible()
    const badge = last.getByTestId('citation-category-badge')
    await expect(badge.first()).toBeVisible()
    await expect(badge.first()).toHaveText(kbA)
    await expect(badge).toHaveCount(1)

    // 第二问跨库命中乙库：引用徽标显示乙库名（FR-E3 v2 统一排序）
    const second = await askAndWaitAnswer(page, '住宿费的上限是多少？')
    const badgeB = second.getByTestId('citation-category-badge')
    await expect(second.getByTestId('citation-panel')).toBeVisible()
    await expect(badgeB.first()).toHaveText(kbB)
  })
})
