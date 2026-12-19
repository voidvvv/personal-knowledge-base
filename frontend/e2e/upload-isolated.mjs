// Executed only by UploadBrowserIntegrationTest against its disposable database.
import { createServer } from 'vite'
import { chromium, expect } from '@playwright/test'
import { randomUUID } from 'node:crypto'
import { Buffer } from 'node:buffer'
import process from 'node:process'

process.env.KB_PROXY_TARGET = 'http://127.0.0.1:8087'
process.env.VITE_API_BASE_URL = ''
process.env.VITE_FILE_REVISIONS = 'true'
const server = await createServer({ server: { host: '127.0.0.1', port: 5179, strictPort: true } })
const baseURL = 'http://127.0.0.1:5179'
let browser
try {
  await server.listen()
  browser = await chromium.launch()
  for (const width of [1440, 390]) {
    const page = await browser.newPage({ baseURL, viewport: { width, height: 844 }, isMobile: width === 390, hasTouch: width === 390 })
    page.setDefaultTimeout(12000)
    const name = '回归-' + randomUUID()
    const response = await page.request.post('/api/v1/categories', { data: { name, description: '合成测试' } })
    expect(response.status()).toBe(201)
    const category = (await response.json()).data.id
    await page.goto('/documents?category=' + category)
    const dialog = page.getByRole('dialog')
    async function upload(content) {
      await page.getByRole('button', { name: '上传文档' }).click()
      await dialog.locator('input[type=file]').setInputFiles({ name: 'manual.txt', mimeType: 'text/plain', buffer: Buffer.from(content) })
      const result = page.waitForResponse(r => r.request().method() === 'POST' && r.url().endsWith('/documents'))
      await dialog.getByText('开始上传').click()
      return (await (await result).json()).data.results[0]
    }
    const initial = await upload('OLD-2048')
    expect(initial.accepted).toBe(true)
    await expect(dialog).toHaveCount(0)
    await expect(page.getByText('完成', { exact: true })).toBeVisible()
    const same = await upload('OLD-2048')
    expect(same.documentId).toBe(initial.documentId)
    expect(same.unchanged).toBe(true)
    await expect(dialog.getByText(/关联 Wiki/)).toBeVisible()
    await dialog.locator('.ant-modal-close').click()
    await expect(dialog).toHaveCount(0)
    const different = await upload('NEW-8192')
    expect(different.accepted).toBe(false)
    await expect(dialog.getByText('同名文件内容不同')).toBeVisible()
    await dialog.getByText('保留为独立文档').click()
    await expect(dialog.getByText('已受理')).toBeVisible()
    await dialog.locator('.ant-modal-close').click()
    await expect(dialog).toHaveCount(0)
    await expect(page.getByText('完成', { exact: true })).toHaveCount(2)
    await page.getByRole('button', { name: /删\s*除/ }).first().click()
    await expect(dialog.getByText(/1 份资料/)).toBeVisible()
    const removed = page.waitForResponse(r => r.request().method() === 'DELETE')
    await dialog.getByRole('button', { name: /删\s*除/ }).click()
    expect((await removed).status()).toBe(200)
    const destination = '目标-' + randomUUID()
    const target = await page.request.post('/api/v1/categories', { data: { name: destination, description: '合成目标' } })
    expect(target.status()).toBe(201)
    await page.reload()
    await page.getByRole('button', { name: /移\s*库/ }).click()
    await dialog.getByRole('combobox').click()
    await page.getByText(destination, { exact: false }).last().click()
    await dialog.getByText('预览影响').click()
    const moved = page.waitForResponse(r => r.url().includes('/move?'))
    await page.getByText('确认移库', { exact: true }).click()
    expect((await moved).status()).toBe(200)
    const movedCategory = (await target.json()).data.id
    const movedPath = new URL((await moved).url()).pathname.replace(/\/move$/, '/revisions')
    const history = await page.request.get(movedPath + '?categoryId=' + movedCategory)
    expect(history.status()).toBe(200)
    const baseline = (await history.json()).data[0]
    const params = new URLSearchParams({
      categoryId: movedCategory, operation: randomUUID(), baseline: '1', generation: String(baseline.generation), deferred: 'true',
    })
    const queued = await page.request.post(movedPath + '?' + params, {
      multipart: { file: { name: 'queued.txt', mimeType: 'text/plain', buffer: Buffer.from('CANCEL-777') } },
    })
    expect((await queued.json()).data.state).toBe('BUILDING')
    await page.goto('/documents?category=' + movedCategory)
    await page.getByRole('button', { name: /查\s*看/ }).click()
    await expect(page.getByText('当前生效 V1')).toBeVisible()
    const cancelled = page.waitForResponse(r => r.request().method() === 'POST' && r.url().includes('/cancel?'))
    await page.getByRole('button', { name: '取消基于 V1 的更新' }).click()
    expect((await cancelled).status()).toBe(200)
    await expect(page.getByRole('button', { name: '取消基于 V1 的更新' })).toHaveCount(0)
    await expect(page.getByText('当前生效 V1')).toBeVisible()
    await page.getByLabel('上传新版本', { exact: true }).setInputFiles({
      name: 'fresh.txt', mimeType: 'text/plain', buffer: Buffer.from('REPLACED-777'),
    })
    await page.getByText('确认更新', { exact: true }).click()
    await expect(page.getByText('当前生效 V2')).toBeVisible()
    await page.getByText('查看历史与文件差异').click()
    await page.getByText('对比正文', { exact: true }).click()
    await expect(page.locator('.ant-modal-confirm').getByText(/REPLACED-777/)).toBeVisible()
    await page.locator('.ant-modal-confirm button.ant-btn-primary').click()
    await expect(page.locator('.ant-modal-confirm')).toHaveCount(0)
    await page.getByText('恢复 V1', { exact: true }).click()
    await page.getByText('确认更新', { exact: true }).click()
    await expect(page.getByText('当前生效 V3')).toBeVisible()
    await page.goto('/kb')
    await page.getByRole('row').filter({ hasText: destination }).getByRole('button', { name: /删\s*除/ }).click()
    await page.getByText('确认删除', { exact: true }).click()
    await expect(page.getByText(/1 份资料/)).toBeVisible()
    const forced = page.waitForResponse(r => r.request().method() === 'DELETE')
    await page.getByText('确认删除全部内容').click()
    expect((await forced).status()).toBe(200)
    console.log('PKB browser passed', width)
    await page.close()
  }
} finally {
  await browser?.close()
  await server.close()
}
