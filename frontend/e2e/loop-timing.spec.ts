import { mkdirSync, writeFileSync } from 'node:fs'
import { expect, test } from '@playwright/test'
import { askAndWaitAnswer, cleanupByPrefix, cleanupCategory, createCategory, pickCategory, uploadTxtAndWaitReady } from './helpers'

/**
 * 需求 1.3 成功标准 2：新用户 5 分钟核心闭环实测。
 * UI 全程（真实密钥）：建库 → 上传 → 等处理完成 → 选库提问 → 看到带引用回答，记录实际耗时。
 */
test.describe.configure({ mode: 'serial' })

let KB_LOOP = ''

test.beforeAll(async ({ request }) => {
  // 用例开头清理“自己家族”的残留，不碰库里已有数据
  await cleanupByPrefix(request, 'E2E-M5-闭环计时')
})

test('5 分钟核心闭环计时（真实密钥）', async ({ page, request }) => {
  test.setTimeout(420000)
  KB_LOOP = `E2E-M5-闭环计时-${Date.now()}-r${test.info().retry}`
  const kbx = await createCategory(request, KB_LOOP, 'M5 闭环计时')
  await page.goto('/kb')
  const t0 = Date.now()
  await page.getByRole('button', { name: '新建知识库' }).click()
  const modal = page.locator('.ant-modal:visible')
  await modal.getByLabel('名称').fill(KB_LOOP)
  await modal.getByRole('button', { name: '保 存' }).click()
  await expect(page.getByRole('row', { name: new RegExp(KB_LOOP) })).toBeVisible({ timeout: 15000 })
  await uploadTxtAndWaitReady(page, request, kbx.id, KB_LOOP, 'loop-guide.txt', [
    '《闭环验证指南》',
    '',
    '## 预订会议室',
    '用"观澜"房间，最多六人。',
    '申请时注明日期与时段。',
  ].join('\n'))

  // 测试页提问
  await page.goto('/chat')
  await pickCategory(page, page.locator('aside .ant-select'), KB_LOOP)
  await askAndWaitAnswer(page, '预订会议室用哪个房间？')
  await expect(page.getByTestId('citation-panel')).toBeVisible()
  const t1 = Date.now()
  const seconds = Math.round((t1 - t0) / 1000)
  mkdirSync('../docs', { recursive: true })
  writeFileSync('../docs/m5-loop-timing.txt', `5 分钟核心闭环实测（UI 全程、真实密钥）：${seconds} 秒（< 5 分钟达标线 300 秒）\n`, 'utf-8')
  console.log(`LOOP_TIMING_SECONDS=${seconds}`)
  await cleanupCategory(request, kbx.id)
})
