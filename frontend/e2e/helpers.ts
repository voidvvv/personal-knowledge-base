/**
 * 端到端测试公共助手：后端 API 直连（Playwright request context）与页面操作。
 * 数据约定：用例自建自清（名称带 E2E-M5 前缀），不碰库里已有数据。
 */
import { expect, test, type APIRequestContext, type Page } from '@playwright/test'

// 多人同机并行开发：端点可用环境变量覆盖（KB_E2E_API_ORIGIN / KB_E2E_FRONT_ORIGIN），默认不变。
const apiOrigin = process.env.KB_E2E_API_ORIGIN ?? 'http://localhost:8080'
export const API = `${apiOrigin}/api/v1`

export interface Category {
  id: string
  name: string
  documentCount: number
  chunkCount: number
}

export interface Envelope<T> {
  success: boolean
  code: string
  message: string | null
  data: T
}

/** 成功响应断言并返回 data；失败抛出带错误码的异常。 */
export async function apiOk<T>(request: APIRequestContext, method: string, path: string, body?: unknown): Promise<T> {
  const response = await request.fetch(API + path, {
    method,
    headers: body === undefined ? undefined : { 'content-type': 'application/json' },
    data: body === undefined ? undefined : JSON.stringify(body),
  })
  const envelope = (await response.json()) as Envelope<T>
  if (!response.ok() || !envelope.success) {
    throw new Error(`API ${method} ${path} 失败: HTTP ${response.status()} ${envelope.code} ${envelope.message}`)
  }
  return envelope.data
}

/** 期望失败时用：返回完整响应体（含 code/message），不抛异常。 */
export async function apiRaw(
  request: APIRequestContext,
  method: string,
  path: string,
  body?: unknown,
): Promise<{ status: number; body: Envelope<unknown> }> {
  const response = await request.fetch(API + path, {
    method,
    headers: body === undefined ? undefined : { 'content-type': 'application/json' },
    data: body === undefined ? undefined : JSON.stringify(body),
  })
  return { status: response.status(), body: (await response.json()) as Envelope<unknown> }
}

/** 删除知识库（force 级联，仅清理已核对范围的测试数据，已删除视同成功）。 */
export async function cleanupCategory(request: APIRequestContext, id: string): Promise<void> {
  if (!id) {
    return
  }
  const preview = await apiRaw(request, 'GET', `/categories/${id}/delete-impact`)
  if (preview.status === 404) return
  const proof = preview.body.data as { confirmation?: string } | undefined
  if (preview.status !== 200 || !proof?.confirmation) throw new Error('测试库删除预览失败')
  const removed = await apiRaw(request, 'DELETE', `/categories/${id}?force=true&confirmation=${proof.confirmation}`)
  if (removed.status !== 200 && removed.status !== 404) throw new Error('测试库清理失败，请重新检查影响范围')
}

/** 创建知识库。 */
export async function createCategory(request: APIRequestContext, name: string, description?: string): Promise<Category> {
  return apiOk<Category>(request, 'POST', '/categories', {
    name,
    description: description ?? null,
  })
}

/**
 * 列出所有知识库并按名称前缀强删——每个套件开头清理“自己家族”的残留
 * （上次失败中断留下的同名/同前缀数据，重试与新运行不再互相干扰）。
 * 只删自己的前缀，不碰库里已有数据。
 */
export async function cleanupByPrefix(request: APIRequestContext, prefix: string) {
  const data = await apiOk<{ items: Array<{ id: string; name: string }> }>(request, 'GET', '/categories?limit=100')
  for (const item of data.items) {
    if (item.name.startsWith(prefix)) {
      await cleanupCategory(request, item.id)
    }
  }
}

/** 在文档管理页按知识库过滤列表：行定位与断言只看本库数据，隔离同名残留（13.2.1 #2）。 */
export async function filterByCategory(page: Page, kbName: string): Promise<void> {
  await pickCategory(page, page.locator('.ant-select').first(), kbName)
}

/** 等待文档到达任一目标状态（轮询 GET /documents/{id}）。 */
export async function waitForDocumentStatus(
  request: APIRequestContext,
  documentId: string,
  targets: string[],
  timeoutMs = 120000,
): Promise<Envelope<Record<string, unknown>>['data']> {
  const deadline = Date.now() + timeoutMs
  while (Date.now() < deadline) {
    const data = await apiOk<Record<string, unknown>>(request, 'GET', `/documents/${documentId}`)
    if (targets.includes(String(data.status))) {
      return data
    }
    await new Promise((resolve) => setTimeout(resolve, 1500))
  }
  throw new Error(`等待文档 ${documentId} 到达 ${targets.join('/')} 超时`)
}

/** 上传一份 txt（走文档管理页 UI）并等待到 READY，返回 documentId 与切片数。 */
export async function uploadTxtAndWaitReady(
  page: Page,
  request: APIRequestContext,
  categoryId: string,
  kbName: string,
  fileName: string,
  content: string,
  timeoutMs = 120000,
): Promise<{ documentId: string; chunkCount: number }> {
  await page.goto('/documents')
  await page.getByRole('button', { name: '上传文档' }).click()
  const uploadModal = page.locator('.ant-modal:visible')
  await pickCategory(page, uploadModal.locator('.ant-select'), kbName)
  await uploadModal.locator('input[type=file]').setInputFiles({
    name: fileName,
    mimeType: 'text/plain',
    buffer: Buffer.from(content, 'utf-8'),
  })
  await uploadModal.getByRole('button', { name: /开\s*始\s*上\s*传/ }).click()
  await expect(uploadModal).toBeHidden({ timeout: 60000 })
  // 轮询列表 API 等到 READY
  const deadline = Date.now() + timeoutMs
  while (Date.now() < deadline) {
    const data = await apiOk<{ items: Array<Record<string, unknown>> }>(request, 'GET',
      `/documents?categoryId=${categoryId}&limit=10`)
    const baseName = fileName.replace(/\.[^.]+$/, '')
    const doc = data.items.find((item) => item.title === baseName)
    if (doc !== undefined && doc.status === 'READY') {
      return { documentId: String(doc.id), chunkCount: Number(doc.chunkCount ?? 0) }
    }
    if (doc !== undefined && doc.status === 'FAILED') {
      throw new Error(`上传的文档处理失败: ${String(doc.errorMessage ?? '')}`)
    }
    await new Promise((resolve) => setTimeout(resolve, 1500))
  }
  throw new Error(`等待文档 ${fileName} READY 超时`)
}



/** —— 页面操作助手 —— */

/** 打开 antd Select 并按文本选中选项（支持 showSearch 过滤输入）。 */
export async function pickCategory(page: Page, trigger: ReturnType<Page['getByRole']>, labelPart: string) {
  await trigger.click()
  const listbox = page.locator('.ant-select-dropdown:visible')
  await listbox.getByTitle(labelPart).click()
}

/** 页内读取“已关闭的 /messages SSE 条目数”（e2e tsconfig 无 DOM lib，用结构化断言取数）。 */
function countClosedChatStreams(page: Page): Promise<number> {
  return page.evaluate(() => {
    const perf = (globalThis as { performance?: { getEntriesByType(type: string): ReadonlyArray<{ name?: string; responseEnd?: number }> } }).performance
    const entries = perf?.getEntriesByType('resource') ?? []
    return entries.filter((e) =>
      typeof e.name === 'string'
      && e.name.includes('/chat/sessions/')
      && e.name.endsWith('/messages')
      && typeof e.responseEnd === 'number'
      && e.responseEnd > 0).length
  })
}

/** 在测试页提问并等待流式回答完成（气泡出现、正文非空、离开 STREAMING）。 */
export async function askAndWaitAnswer(page: Page, question: string, timeoutMs = 90000) {
  const input = page.getByTestId('chat-input').getByRole('textbox')
  // 基线：提问前“已关闭的 /messages SSE 流条目数”（后面按增量等本次流的关闭）
  const sseClosed0 = await countClosedChatStreams(page)
  await input.fill(question)
  await input.press('Enter')
  // 不依赖捕捉流式开始（快回答可能一帧内完成）：等助手气泡出现且回答文本渲染，再确认不再流式
  const last = page.getByTestId('assistant-bubble').last()
  await expect(last).toBeVisible({ timeout: 30000 })
  // done 判定：STREAMING 状态的“生成中…”标签消失（完成后 status 离开 STREAMING）。
  // 完成发生在检查开始之前时，标签从未出现过，toBeHidden 同样立即通过。
  await expect(last.getByText('生成中…')).toBeHidden({ timeout: timeoutMs })
  // 收敛判定（偶发修复批次新增）：等“正文非空”或“错误提示可见”先到者。传输层偶发丢一个请求时
  // 产品正确显示“生成失败”气泡并提供重试按钮——走产品自己的重试路径（真实用户行为）最多 3 次，
  // 不掩盖产品缺陷：重试后的交换仍受下面同样的强 done 信号约束（原始正文断言仍保留在收口处）。
  const deadline = Date.now() + timeoutMs
  let retried = false
  for (;;) {
    const content = (await last.getByTestId('assistant-content').textContent().catch(() => null)) ?? ''
    if (/\S/.test(content)) {
      break
    }
    const errorAlert = last.getByTestId('error-alert')
    if (await errorAlert.isVisible().catch(() => false)) {
      if (retried) {
        throw new Error(`回答流失败且重试后仍失败：${(await errorAlert.textContent().catch(() => null)) ?? '(无错误文本)'}`)
      }
      retried = true
      await test.info().attach('askAndWaitAnswer-retry', { body: `问题「${question}」发送失败（页面显示生成失败），点击产品重试按钮重发（上限 3 次）` })
      await last.getByTestId('retry-button').click()
      continue
    }
    if (Date.now() > deadline) {
      throw new Error('等待回答收敛超时（正文与错误提示都未出现）')
    }
    await page.waitForTimeout(200)
  }
  // 正文区域出现非空白文本（只认气泡正文；引用头/切片预览不算——13.2.1 缺陷 1 的教训）。
  await expect(last.getByTestId('assistant-content')).toContainText(/\S/, { timeout: 15000 })
  // 强 done 信号（偶发修复批次新增）：快回答时“生成中…”可能从未渲染，上面两步会提前放行；
  // ResourceTiming 的 /messages 条目只在响应体真正收完（responseEnd>0）时才出现——等“新增一条
  // 已关闭的 /messages 条目”，保证 done 已处理且 SSE 连接已关闭，后续步骤不再与在途流竞速。
  await expect.poll(() => countClosedChatStreams(page), { timeout: 30000 }).toBeGreaterThan(sseClosed0)
  return last
}
