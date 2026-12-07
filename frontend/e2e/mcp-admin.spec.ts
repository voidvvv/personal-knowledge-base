import { createServer } from 'node:net'
import { expect, test, type Page } from '@playwright/test'
import { cleanupByPrefix, cleanupCategory, createCategory, uploadTxtAndWaitReady } from './helpers'

/**
 * M4 MCP 管理页端到端（16.12）：真实浏览器对着真实运行的 MCP 本地开发服务（wrangler dev）。
 * 运行条件：后端（KB_E2E_API_ORIGIN）、MCP 服务（KB_M4_MCP_URL，默认 http://localhost:8789）、
 * 本地令牌（KB_M4_MCP_TOKEN，未设置时整组跳过）。数据自建自清（前缀 E2E-M4-MCP）。
 */
const MCP_URL = process.env.KB_M4_MCP_URL ?? 'http://localhost:8789'
const MCP_TOKEN = process.env.KB_M4_MCP_TOKEN ?? ''
/** 日志断言用的令牌标签：签发令牌时的 --label（README 第十节），默认 m4-e2e（评审 S-3）。 */
const TOKEN_LABEL = process.env.KB_M4_TOKEN_LABEL ?? 'm4-e2e'

test.skip(MCP_TOKEN === '', 'KB_M4_MCP_TOKEN 未设置：跳过 MCP 管理页端到端')

test.describe.configure({ mode: 'serial' })

const PREFIX = 'E2E-M4-MCP'
let kbId = ''
let kbName = ''

const DEMO_DOC = [
  '会议室预订说明。青竹厅最大容量 20 人，配投影仪；云杉厅最大容量 50 人，配白板。',
  '预订流程：OA 系统提交申请，部门主管审批后生效。取消需提前 2 小时。',
].join('\n')

test.beforeAll(async ({ request }) => {
  await cleanupByPrefix(request, PREFIX)
  kbName = `${PREFIX}-${Date.now()}`
  const cat = await createCategory(request, kbName, '会议室预订与办公行政知识库，用于 M4 管理页端到端')
  kbId = cat.id
})

test.afterAll(async ({ request }) => {
  await cleanupCategory(request, kbId)
})

/** 连接动作助手：填地址（裸 host:port，顺带覆盖地址解析）与令牌，点连接。 */
async function connectMcp(page: Page, address: string, token: string): Promise<void> {
  await page.goto('/mcp')
  await page.getByTestId('mcp-address').fill(address)
  await page.getByTestId('mcp-token').fill(token)
  await page.getByRole('button', { name: /连\s*接/ }).click()
}

/** 选择试调工具：打开 Select 下拉并点选工具名。 */
async function pickTool(page: Page, name: string): Promise<void> {
  await page.getByTestId('mcp-runner-tool').click()
  await page.locator('.ant-select-dropdown:visible').getByTitle(name, { exact: true })
    .click()
}

/**
 * 不可达地址（评审 S-1）：KB_M4_MCP_DEAD_URL 可指定；默认向操作系统申请一个空闲端口
 * （bind 0 随机分配后立刻关闭——本机无监听，连接必然失败）。
 */
async function findDeadAddress(): Promise<string> {
  const configured = process.env.KB_M4_MCP_DEAD_URL?.trim() ?? ''
  if (configured !== '') {
    return configured.replace(/^https?:\/\//, '')
  }
  return await new Promise((resolve, reject) => {
    const server = createServer()
    server.on('error', reject)
    server.listen(0, '127.0.0.1', () => {
      const port = (server.address() as { port: number }).port
      server.close(() => { resolve(`localhost:${port}`) })
    })
  })
}

test.describe('MCP 管理页（真实 MCP 服务）', () => {
  test('连接成功列出三个工具，试调 list/search/非法参数，日志可见，错令牌/不可达提示可读', async ({ page, request }) => {
    test.setTimeout(420000)

    // 数据：上传演示文档到演示库（真实切片/向量化，等 READY 后再连接）
    const { chunkCount } = await uploadTxtAndWaitReady(page, request, kbId, kbName, 'e2e-mcp-admin.txt', DEMO_DOC)
    expect(chunkCount).toBeGreaterThan(0)

    // 1. 连接成功：三个工具可见，已连接 Tag 可见
    await connectMcp(page, MCP_URL.replace(/^https?:\/\//, ''), MCP_TOKEN)
    await expect(page.getByText('工具清单')).toBeVisible({ timeout: 30000 })
    for (const tool of ['search_knowledge_base', 'search_knowledge_base_in', 'list_knowledge_bases']) {
      await expect(page.getByText(tool).first()).toBeVisible()
    }
    await expect(page.getByText('已连接')).toBeVisible()

    // 2. 试调 list_knowledge_bases：返回示例库（默认知识库 + 演示库）
    await pickTool(page, 'list_knowledge_bases')
    await page.getByRole('button', { name: /调\s*用/ }).click()
    const result = page.getByTestId('mcp-runner-result')
    await expect(result).toBeVisible({ timeout: 30000 })
    await expect(result).toContainText('默认知识库')
    await expect(result).toContainText('E2E-M4-MCP')

    // 3. 试调 search_knowledge_base：返回片段（青竹厅/云杉厅）
    await pickTool(page, 'search_knowledge_base')
    await page.getByTestId('mcp-runner-arg-question').fill('会议室预订的最大容量是多少？')
    await page.getByRole('button', { name: /调\s*用/ }).click()
    await expect(result).toContainText('青竹厅', { timeout: 60000 })

    // 4. 参数非法：limit=99 超界 → 服务端回 isError=true 工具结果 → 页面错误样式突出
    await page.getByTestId('mcp-runner-arg-limit').fill('99')
    await page.getByRole('button', { name: /调\s*用/ }).click()
    await expect(page.getByTestId('mcp-runner-result-error')).toBeVisible({ timeout: 30000 })
    await expect(page.getByTestId('mcp-runner-result')).toContainText('limit 参数非法')

    // 5. 日志表格出现刚才的调用（异步写日志，点刷新直到行出现；标签走环境变量，评审 S-3）
    await page.getByTestId('mcp-logs-refresh').click()
    const logsTable = page.getByTestId('mcp-logs-table')
    await expect(logsTable.getByText(TOKEN_LABEL).first()).toBeVisible({ timeout: 30000 })
    await expect(logsTable.getByText('list_knowledge_bases').first()).toBeVisible()
    await expect(logsTable.getByText('search_knowledge_base').first()).toBeVisible()

    // 6. 错令牌：401 → 「令牌无效或已作废」
    await connectMcp(page, MCP_URL.replace(/^https?:\/\//, ''), 'kbmcp_wrong-token-for-e2e')
    const tokenAlert = page.getByRole('alert').filter({ hasText: '连接失败' })
    await expect(tokenAlert).toBeVisible({ timeout: 30000 })
    await expect(tokenAlert).toContainText('令牌无效或已作废')

    // 7. 不可达地址（动态空闲端口或 KB_M4_MCP_DEAD_URL，评审 S-1）：网络错误文案
    await connectMcp(page, await findDeadAddress(), MCP_TOKEN)
    const netAlert = page.getByRole('alert').filter({ hasText: '连接失败' })
    await expect(netAlert).toBeVisible({ timeout: 30000 })
    await expect(netAlert).toContainText('无法连接到地址')
  })
})
