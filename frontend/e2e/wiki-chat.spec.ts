import { expect, test } from '@playwright/test'
import { askAndWaitAnswer, cleanupCategory, createCategory, uploadTxtAndWaitReady, type Category } from './helpers'

test('Wiki 切库后同一问题发往不同会话，引用只属于当前库', async ({ page, request }) => {
  test.setTimeout(180000)
  const libraries: Category[] = []
  const scopes: string[][] = []
  const sessions: string[] = []
  try {
    for (const room of ['青竹', '云杉']) {
      const library = await createCategory(request, 'E2E-Wiki-' + room + Date.now(), '会议室资料')
      libraries.push(library)
      await uploadTxtAndWaitReady(page, request, library.id, library.name, room + '.txt',
        '会议室预订说明。本库唯一的会议室名称是' + room + '厅。')
    }
    // 仅模拟可选的 Wiki 开关、策略和空索引。会话、消息、检索均走后端。
    await page.route('**/api/v1/wiki/**', route => {
      const path = route.request().url()
      const data = path.endsWith('/status')
        ? { enabled: true, autoCompileEnabled: false, chatEnabled: false }
        : path.endsWith('/policies')
          ? libraries.map(({ id }) => ({ categoryId: id, enabled: true, autoCompile: false, autoPublish: false }))
          : []
      return route.fulfill({ json: { success: true, code: 'OK', message: null, details: null, data } })
    })
    page.on('request', req => {
      if (req.method() !== 'POST') return
      if (req.url().endsWith('/chat/sessions')) scopes.push(req.postDataJSON().categoryIds)
      const match = req.url().match(/\/chat\/sessions\/([^/]+)\/messages/)
      if (match) sessions.push(match[1])
    })
    await page.goto('/wiki?category=' + libraries[0].id)
    for (const [index, library] of libraries.entries()) {
      if (index > 0) {
        await page.locator('.orbit-nav').getByLabel('知识 Wiki', { exact: true }).click()
        await page.locator('.wiki-library').click()
        await page.locator('.ant-select-dropdown:visible').getByTitle(library.name).click()
      }
      await page.getByRole('button', { name: '在此库提问' }).click()
      if (index > 0) {
        await expect(page.getByRole('dialog')).toContainText('将开启新会话')
        await page.getByRole('button', { name: /确\s*定/ }).click()
      }
      await expect(page.getByTestId('assistant-bubble')).toHaveCount(0)
      const answer = await askAndWaitAnswer(page, '会议室名称是什么？')
      await expect(answer.getByTestId('citation-category-badge')).toHaveText([library.name])
    }
    expect(scopes).toEqual(libraries.map(({ id }) => [id]))
    expect(sessions).toHaveLength(2)
    expect(sessions[0]).not.toBe(sessions[1])
  } finally {
    for (const { id } of libraries) await cleanupCategory(request, id)
  }
})
