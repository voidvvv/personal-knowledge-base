import { mkdirSync } from 'node:fs'
import { expect, test } from '@playwright/test'
import { askAndWaitAnswer, cleanupByPrefix, cleanupCategory, createCategory, filterByCategory, pickCategory, uploadTxtAndWaitReady } from './helpers'

/**
 * M5 验收证据：每个页面截图，存到 docs/screenshots/。
 * 演示数据用 API 造（E2E-M5-演示库），走一遍真实链路后截图，结束 force 删除。
 */
test.describe.configure({ mode: 'serial' })

const SHOT_DIR = '../docs/screenshots'
let KB_DEMO = ''

const DEMO_DOC = [
  '《个人知识库使用指南》',
  '',
  '## 产品定位',
  '个人知识库是一个本地运行的个人 AI RAG 向量知识库，支持文档上传与网页采集。',
  '',
  '## 上传与检索',
  '上传 txt、md、pdf、docx、xlsx、xls、csv 文件后，系统自动切片并向量化。',
  '提问时后端自动检索相关切片，回答带引用来源，SSE 流式输出。',
  '',
  '## 网页采集',
  '在文档管理页提交公开网页地址，正文会采集为知识切片。',
].join('\n')

let kbDemoId: string

test.beforeAll(async ({ request }) => {
  // 用例开头清理“自己家族”的残留，不碰库里已有数据
  await cleanupByPrefix(request, 'E2E-M5-演示库')
})

test('M5 截图：四个页面 + 抽屉/弹窗/对话证据', async ({ page, request }) => {
  test.setTimeout(420000)
  KB_DEMO = `E2E-M5-演示库-${Date.now()}-r${test.info().retry}`
  mkdirSync(SHOT_DIR, { recursive: true })

  // 演示数据
  const kb = await createCategory(request, KB_DEMO, 'M5 验收截图演示库')
  kbDemoId = kb.id
  await uploadTxtAndWaitReady(page, request, kbDemoId, KB_DEMO, 'demo-guide.txt', DEMO_DOC)

  // 1. 总览页
  await page.setViewportSize({ width: 1600, height: 900 })
  await page.goto('/')
  await expect(page.getByRole('heading', { level: 1, name: '总览' })).toBeVisible()
  await page.screenshot({ path: `${SHOT_DIR}/01-总览.png`, fullPage: true })

  // 2. 知识库管理页
  await page.goto('/kb')
  await expect(page.getByRole('heading', { level: 1, name: '知识库管理' })).toBeVisible()
  await expect(page.getByRole('row', { name: new RegExp(KB_DEMO) })).toBeVisible()
  await page.screenshot({ path: `${SHOT_DIR}/02-知识库管理.png`, fullPage: true })

  // 3. 文档管理页（含演示文档行）
  await page.goto('/documents')
  await filterByCategory(page, KB_DEMO)
  const demoRow = page.getByRole('row', { name: /demo-guide/ })
  await expect(demoRow.getByText('完成', { exact: true })).toBeVisible({ timeout: 60000 })
  await page.screenshot({ path: `${SHOT_DIR}/03-文档管理.png`, fullPage: true })

  // 4. 文档详情抽屉：展开切片，显示向量维度与预览
  await demoRow.getByRole('button', { name: /查\s*看/ }).click()
  const drawer = page.locator('.ant-drawer:visible')
  await expect(drawer.getByText('切片列表')).toBeVisible({ timeout: 15000 })
  await drawer.getByText(/#\d+/).first().click()
  await expect(drawer.getByText(/向量维度: 1024/)).toBeVisible({ timeout: 15000 })
  await page.screenshot({ path: `${SHOT_DIR}/04-文档详情抽屉-切片与向量.png`, fullPage: true })

  // 5. 上传弹窗
  await page.keyboard.press('Escape')
  await page.getByRole('button', { name: '上传文档' }).click()
  const uploadModal = page.locator('.ant-modal:visible')
  await expect(uploadModal.getByText(/点击或拖拽文件到此处上传/)).toBeVisible()
  await page.screenshot({ path: `${SHOT_DIR}/05-上传弹窗.png`, fullPage: true })
  await uploadModal.getByRole('button', { name: '关闭' }).click()
  await expect(uploadModal).toBeHidden({ timeout: 10000 })

  // 6. 网页采集弹窗
  await page.getByRole('button', { name: '网页采集' }).click()
  const webModal = page.locator('.ant-modal:visible')
  await expect(webModal.getByPlaceholder(/请输入网页地址/)).toBeVisible()
  await page.screenshot({ path: `${SHOT_DIR}/06-网页采集弹窗.png`, fullPage: true })
  await webModal.getByRole('button', { name: '关闭' }).click()
  await expect(webModal).toBeHidden({ timeout: 10000 })

  // 7. 测试页：带引用的回答 → 引用展开 → 引导态（三张对话页截图）
  await page.goto('/chat')
  await pickCategory(page, page.locator('aside .ant-select'), KB_DEMO)
  const answer = await askAndWaitAnswer(page, '上传哪些格式的文件？')
  await expect(page.getByTestId('citation-panel')).toBeVisible()
  await expect(answer.getByTestId('assistant-content')).toContainText(/\S/)
  await page.screenshot({ path: `${SHOT_DIR}/07-知识库测试-带引用的回答.png`, fullPage: true })

  // 引用展开：点开引用折叠面板，出现“查看切片”
  await answer.locator('.ant-collapse-header').first().click()
  await expect(answer.getByText('查看切片').first()).toBeVisible({ timeout: 15000 })
  await page.screenshot({ path: `${SHOT_DIR}/08-知识库测试-引用展开.png`, fullPage: true })

  // 8. 测试页引导态（新开一个页面上下文模拟刷新，回到初始引导）
  const guide = await page.context().newPage()
  await guide.goto('/chat')
  await expect(guide.getByTestId('chat-guide')).toBeVisible()
  await guide.screenshot({ path: `${SHOT_DIR}/09-知识库测试-引导态.png`, fullPage: true })
  await guide.close()

  // 9. 收尾：force 删除演示库（截图是文件证据，界面数据即清）
  await cleanupCategory(request, kbDemoId)
})
