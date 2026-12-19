import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { fireEvent, render, screen, waitFor } from '@testing-library/react'
import { App, ConfigProvider } from 'antd'
import { MemoryRouter, Route, Routes } from 'react-router'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import { useChatStore } from '@/features/chat/chatStore'
import { useUiStore } from '@/stores/uiStore'
import { wiki, type WikiDetail, type WikiVersion } from '@/features/wiki/api'
import WikiPage from './WikiPage'

const remove = vi.hoisted(() => vi.fn())
vi.mock('@/features/chat/api', () => ({ deleteSession: remove }))
vi.mock('@/features/category/hooks', () => ({
  useCategories: () => ({ data: { items: [{ id: 'A', name: '甲库' }, { id: 'B', name: '乙库' }] } }),
}))
vi.mock('@/features/document/api', () => ({
  fetchDocuments: async () => ({ items: [{ id: 'doc', title: '原始记录' }] }),
}))

const date = '2026-12-01T00:00:00Z'
const version: WikiVersion = {
  pageId: 'p', version: 2, baseVersion: 1, state: 'PUBLISHED', origin: 'MANUAL',
  pageType: 'GUIDE', title: '甲库指南', aliases: ['手册'], warnings: ['需核实'],
  createdAt: date, publishedAt: date, markdown: '记录',
  blocks: [{ markdown: '记录 [[关联]]', citations: [{ chunkId: 'c', quote: '原句' }] }],
}
const page = { id: 'p', categoryId: 'A', slug: 'guide', currentVersion: 2, protectedPage: false }
const detail: WikiDetail = {
  page, version, links: [], backlinks: [],
  sources: [{ documentId: 'doc', documentTitle: '原始记录', chunkId: 'c', chunkIndex: 0, blockNumber: 0,
    quote: '原句', quoteStart: 0, contentHash: 'hash', headingPath: '正文', publishedIngestRevision: 1 }],
}
const summary = { ...page, ...version, publishedAt: date }
const policies = ['A', 'B'].map(categoryId => ({ categoryId, enabled: true, autoCompile: false, autoPublish: false }))
function mount(query = 'category=A') {
  const client = new QueryClient({ defaultOptions: { queries: { retry: false, gcTime: 0 } } })
  render(<QueryClientProvider client={client}><ConfigProvider theme={{ token: { motion: false } }}><App>
    <MemoryRouter initialEntries={['/wiki?' + query]}><Routes>
      <Route path="/wiki" element={<WikiPage />} />
      <Route path="/chat" element={<div>问答页</div>} />
    </Routes></MemoryRouter>
  </App></ConfigProvider></QueryClientProvider>)
}
async function click(label: string | RegExp) {
  fireEvent.click(await screen.findByText(label))
}
async function select(label: string, name: string) {
  fireEvent.mouseDown(screen.getByLabelText(label))
  fireEvent.click(await screen.findByText(name, { selector: '.ant-select-item-option-content' }))
}

describe('Wiki 工作区', () => {
  beforeEach(() => {
    vi.restoreAllMocks()
    remove.mockReset()
    useChatStore.getState().reset()
    useUiStore.getState().setSelectedCategories([])
    vi.spyOn(wiki, 'status').mockResolvedValue({ enabled: true, autoCompileEnabled: true, chatEnabled: true })
    vi.spyOn(wiki, 'policies').mockResolvedValue(policies)
    vi.spyOn(wiki, 'index').mockImplementation(async id => id === 'A' ? [summary] : [])
    vi.spyOn(wiki, 'detail').mockResolvedValue(detail)
    vi.spyOn(wiki, 'reviews').mockResolvedValue([{ page, version }])
    vi.spyOn(wiki, 'evidence').mockResolvedValue(detail.sources)
  })

  it.each([['A'], ['A', 'B']].map(ids => ({ ids })))('从 $ids 切到乙库须确认，取消不改原会话', async ({ ids }) => {
    useUiStore.getState().setSelectedCategories(ids)
    useChatStore.getState().startSession('old')
    mount('category=B')
    await click('在此库提问')
    await click(/取\s*消|Cancel/)
    expect(useUiStore.getState().selectedCategoryIds).toEqual(ids)
    expect(useChatStore.getState().sessionId).toBe('old')
    expect(remove).not.toHaveBeenCalled()
    await click('在此库提问')
    fireEvent.click(await screen.findByRole('button', { name: /确\s*定|OK/ }))
    expect(await screen.findByText('问答页')).toBeVisible()
    expect(remove).toHaveBeenCalledWith('old')
    expect(useUiStore.getState().selectedCategoryIds).toEqual(['B'])
    expect(useChatStore.getState().sessionId).toBeNull()
  })

  it('同库保留已有会话', async () => {
    useUiStore.getState().setSelectedCategories(['A'])
    useChatStore.getState().startSession('same')
    mount()
    await click('在此库提问')
    expect(await screen.findByText('问答页')).toBeVisible()
    expect(useChatStore.getState().sessionId).toBe('same')
    expect(remove).not.toHaveBeenCalled()
  })

  it('混合链接不展示其他库的正文、编辑和导出操作', async () => {
    mount('category=B&page=p')
    expect(await screen.findByText('此页面不属于当前知识库')).toBeVisible()
    expect(screen.queryByText('甲库指南')).toBeNull()
    expect(screen.queryByText('提出编辑')).toBeNull()
    expect(screen.queryByText('导出 Markdown')).toBeNull()
  })

  it('搜索命中后切库同步清空输入、原文与结果', async () => {
    vi.spyOn(wiki, 'search').mockResolvedValue({ pages: [{ page: summary, excerpt: '', sources: [] }],
      originalSources: [{ documentId: 'doc', revision: 1, headingPath: null, chunkId: 'c', chunkIndex: 0, documentTitle: '记录', content: '原文命中' }] })
    mount()
    const input = await screen.findByLabelText('搜索 Wiki 和原文')
    fireEvent.change(input, { target: { value: '甲库' } })
    fireEvent.keyDown(input, { key: 'Enter', keyCode: 13 })
    expect(await screen.findByText('原文命中')).toBeVisible()
    await select('Wiki 知识库', '乙库')
    expect(await screen.findByText('暂无发布页面')).toBeVisible()
    expect(screen.getByLabelText('搜索 Wiki 和原文')).toHaveValue('')
    expect(screen.queryByText('原文命中')).toBeNull()
    expect(wiki.search).toHaveBeenCalledExactlyOnceWith('A', '甲库')
  })

  it('从任务定位待编译文档并重试失败任务', async () => {
    const task = { id: 't', categoryId: 'A', documentId: 'doc', ingestRevision: 1,
      state: 'FAILED', attempts: 1, model: 'local', promptTokens: 3, completionTokens: 2,
      updatedAt: date, errorMessage: '无法解析原文' }
    vi.spyOn(wiki, 'tasks').mockResolvedValue([task])
    vi.spyOn(wiki, 'compile').mockResolvedValue(task)
    vi.spyOn(wiki, 'retry').mockResolvedValue(task)
    mount('category=A&tab=tasks&document=doc')
    expect(await screen.findByText('无法解析原文')).toBeVisible()
    await click('编译文档')
    expect(await screen.findByText('已登记编译任务')).toBeVisible()
    expect(wiki.compile).toHaveBeenCalledWith('doc')
    await click(/重\s*试/)
    expect(wiki.retry).toHaveBeenCalledWith('t')
  })

  it('建议审核先展示来源，驳回失败保留选择，可重试发布', async () => {
    vi.spyOn(wiki, 'decide').mockRejectedValueOnce(new Error('版本冲突')).mockResolvedValue({ page, version })
    mount('category=A&tab=reviews')
    await click('甲库指南')
    expect(await screen.findByText('原句')).toBeVisible()
    await click(/驳\s*回/)
    expect(await screen.findByText('版本冲突')).toBeVisible()
    expect(wiki.decide).toHaveBeenCalledWith('p', 2, false)
    await click('审核发布')
    expect(await screen.findByText('提出编辑')).toBeVisible()
    expect(wiki.decide).toHaveBeenLastCalledWith('p', 2, true)
  })

  it('新页面编辑可增删块、附加和移除原文，重复附加不产生重复引句', async () => {
    vi.spyOn(wiki, 'sources').mockResolvedValue([{ documentId: 'doc', revision: 1, headingPath: null,
      chunkId: 'c', chunkIndex: 0, documentTitle: '原始记录', content: '示例引句' }])
    mount()
    await click('新建页面')
    fireEvent.change(await screen.findByLabelText('标题'), { target: { value: '入门' } })
    fireEvent.change(screen.getByLabelText('页面名称'), { target: { value: 'intro' } })
    await click('添加内容块')
    expect(screen.getByLabelText('内容块 2')).toBeVisible()
    await select('选择原始文档', '原始记录')
    await click(/^附\s*加$/)
    await click(/^附\s*加$/)
    expect(screen.getByLabelText('引句 1')).toHaveValue('示例引句')
    expect(screen.queryByLabelText('引句 2')).toBeNull()
    await click('移除引句')
    expect(screen.queryByLabelText('引句 1')).toBeNull()
    fireEvent.click(screen.getAllByText('删除块')[1])
    expect(screen.queryByLabelText('内容块 2')).toBeNull()
  })

  it('历史版本比较、回滚错误和重试均携带当前基线', async () => {
    vi.spyOn(wiki, 'history').mockResolvedValue([version, { ...version, version: 1 }])
    vi.spyOn(wiki, 'diff').mockResolvedValue([{ kind: 'ADDED', text: '新增' }, { kind: 'REMOVED', text: '删除' }, { kind: 'KEEP', text: '不变' }])
    vi.spyOn(wiki, 'rollback').mockRejectedValueOnce(new Error('基线过期')).mockResolvedValue({ page, version })
    mount()
    await click('版本历史')
    await click(/版本 1 ·/)
    await click('与当前页面比较')
    expect(await screen.findByText('+ 新增')).toBeVisible()
    expect(wiki.diff).toHaveBeenCalledWith('p', 2, 1)
    await click('关闭差异')
    await click('回滚并发布为新版本')
    expect(await screen.findByText('基线过期')).toBeVisible()
    await click('回滚并发布为新版本')
    await waitFor(() => expect(screen.queryByText('Wiki 版本历史')).toBeNull())
    expect(wiki.rollback).toHaveBeenLastCalledWith('p', 1, 2)
  })

  it('编辑块与别名后提交，失败保留草稿，成功进入审核', async () => {
    vi.spyOn(wiki, 'edit').mockRejectedValueOnce(new Error('引用无效')).mockResolvedValue({ page, version })
    mount()
    await click('提出编辑')
    fireEvent.change(await screen.findByLabelText('别名'), { target: { value: '手册、 说明' } })
    fireEvent.change(screen.getByLabelText('内容块 1'), { target: { value: '修改' } })
    fireEvent.change(screen.getByLabelText('引句 1'), { target: { value: '原文' } })
    await click('提交审核')
    expect(await screen.findByText('引用无效')).toBeVisible()
    expect(screen.getByLabelText('内容块 1')).toHaveValue('修改')
    await click('提交审核')
    expect(await screen.findByText('待审核建议')).toBeVisible()
    expect(wiki.edit).toHaveBeenLastCalledWith('A', 2, expect.objectContaining({
      aliases: ['手册', '说明'], blocks: [{ markdown: '修改', citations: [{ chunkId: 'c', quote: '原文' }] }],
    }))
  })
})
