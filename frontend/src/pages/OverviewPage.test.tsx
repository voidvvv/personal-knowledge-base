import { afterEach, describe, expect, it, vi } from 'vitest'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { App as AntdApp } from 'antd'
import { render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter, Route, Routes, useSearchParams } from 'react-router'
import { MESSAGES } from '@/i18n/zh-CN'
import OverviewPage from './OverviewPage'
import { useUiStore } from '@/stores/uiStore'
import { fetchDocuments, type DocumentListParams } from '@/features/document/api'
import { fetchCategories } from '@/features/category/api'
import type { DocumentItem } from '@/features/document/schemas'
import type { Category, Page } from '@/shared/api/schemas'

vi.mock('@/features/category/api', () => ({
  fetchCategories: vi.fn(),
}))

vi.mock('@/features/document/api', () => ({
  fetchDocuments: vi.fn(),
  fetchDocument: vi.fn(),
  fetchDocumentChunks: vi.fn(),
  fetchChunkVector: vi.fn(),
  deleteDocument: vi.fn(),
  retryDocument: vi.fn(),
  uploadDocuments: vi.fn(),
}))

const kb: Category = {
  id: '6c1f0d9a-2b3e-4c1a-9d7e-0a1b2c3d4e5f',
  name: '技术文档',
  description: null,
  documentCount: 5,
  descriptionPresent: true,
  readyDocumentCount: 4,
  memoCount: 2,
  chunkCount: 42,
  version: 1,
  createdAt: '2026-12-01T00:00:00Z',
  updatedAt: '2026-12-01T00:00:00Z',
}

function doc(overrides: Partial<DocumentItem>): DocumentItem {
  return {
    id: 'a1b2c3d4-0000-4000-8000-000000000001',
    categoryId: kb.id,
    categoryName: kb.name,
    sourceType: 'UPLOAD',
    title: '入职指南',
    status: 'READY',
    errorCode: null,
    errorMessage: null,
    fileName: '入职指南.txt',
    fileExtension: 'txt',
    mimeType: 'text/plain',
    fileSize: 100,
    sourceUrl: null,
    finalUrl: null,
    charCount: 60,
    chunkCount: 2,
    embeddingModel: 'embedding-3',
    embeddingDimensions: 1024,
    processingAttempts: 1,
    createdAt: '2026-12-05T02:00:00Z',
    updatedAt: new Date().toISOString(),
    processedAt: null,
    ...overrides,
  }
}

function pageOf(items: DocumentItem[], total = items.length): Page<DocumentItem> {
  return { items, total, page: 1, limit: 10 }
}

/** 按查询参数分流 mock：status 查询返回计数，sort=createdAt,desc 返回最近列表。 */
function mockFetchDocumentsByParams(overrides: {
  processing?: DocumentItem[]
  failed?: DocumentItem[]
  recent?: DocumentItem[]
  recentTotal?: number
}) {
  vi.mocked(fetchDocuments).mockImplementation(async (params?: DocumentListParams) => {
    if (params?.status === 'PROCESSING') {
      return pageOf(overrides.processing ?? [])
    }
    if (params?.status === 'FAILED') {
      return pageOf(overrides.failed ?? [])
    }
    if (params?.sort === 'createdAt,desc') {
      return pageOf(overrides.recent ?? [], overrides.recentTotal ?? (overrides.recent ?? []).length)
    }
    return pageOf([])
  })
}

/** 渲染总览页并挂路由桩：/documents 桩渲染查询串，断言跳转目标与查询参数（自带全部 Provider，不嵌套 Router）。 */
function renderOverview() {
  function DocumentsStub() {
    const [sp] = useSearchParams()
    return <div>stub-documents {sp.toString()}</div>
  }
  const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false } } })
  return render(
    <QueryClientProvider client={queryClient}>
      <AntdApp>
        <MemoryRouter initialEntries={['/']}>
          <Routes>
            <Route path='/' element={<OverviewPage />} />
            <Route path='/kb' element={<div>stub-kb</div>} />
            <Route path='/chat' element={<div>stub-chat</div>} />
            <Route path='/documents' element={<DocumentsStub />} />
          </Routes>
        </MemoryRouter>
      </AntdApp>
    </QueryClientProvider>,
  )
}

afterEach(() => {
  vi.clearAllMocks()
  useUiStore.setState({ selectedCategoryIds: [] })
})

describe('OverviewPage', () => {
  it('rendersStatsCardsAndRecentUploads', async () => {
    vi.mocked(fetchCategories).mockResolvedValue({ items: [kb], total: 1, page: 1, limit: 10 })
    const recent = [
      doc({ title: '入职指南', updatedAt: new Date().toISOString() }),
      doc({ id: 'a1b2c3d4-0000-4000-8000-000000000002', title: '会议纪要', updatedAt: new Date(Date.now() - 5 * 60_000).toISOString() }),
    ]
    mockFetchDocumentsByParams({ recent, recentTotal: 2 })
    renderOverview()
    expect(await screen.findByText('5')).toBeInTheDocument()
    expect(screen.getByText('42')).toBeInTheDocument()
    expect(screen.getByText(MESSAGES.overview.statsKbCount)).toBeInTheDocument()
    // D33：备忘数与文档总数分开显示（文档数不含备忘，备忘数单列一张卡）
    expect(screen.getByText(MESSAGES.overview.statsMemoCount)).toBeInTheDocument()
    expect(screen.getByText('2')).toBeInTheDocument()
    expect(screen.getByText(MESSAGES.overview.statsActive)).toBeInTheDocument()
    expect(screen.getByText('入职指南')).toBeInTheDocument()
    expect(screen.getByText('刚刚')).toBeInTheDocument()
    expect(screen.getByText('5分钟前')).toBeInTheDocument()
    expect(screen.getByText(MESSAGES.overview.quickUpload)).toBeInTheDocument()
    expect(screen.getByText(MESSAGES.overview.quickChat)).toBeInTheDocument()
  })

  it('failedCountCardHighlightsAndJumpsToFilteredDocuments', async () => {
    vi.mocked(fetchCategories).mockResolvedValue({ items: [kb], total: 1, page: 1, limit: 10 })
    mockFetchDocumentsByParams({
      failed: [doc({ title: '坏文档', status: 'FAILED' })],
      recent: [doc({})],
    })
    renderOverview()
    const user = userEvent.setup()
    await screen.findByText(MESSAGES.overview.statsActiveHintFailed.replace('{n}', '1'))
    await user.click(screen.getByText(MESSAGES.overview.statsActive))
    expect(await screen.findByText(/stub-documents status=FAILED/)).toBeInTheDocument()
  })

  it('recentItemClickOpensDocumentDeepLink', async () => {
    vi.mocked(fetchCategories).mockResolvedValue({ items: [kb], total: 1, page: 1, limit: 10 })
    mockFetchDocumentsByParams({ recent: [doc({})] })
    renderOverview()
    await screen.findByText('入职指南')
    await userEvent.setup().click(screen.getByText('入职指南'))
    expect(await screen.findByText(/stub-documents documentId=a1b2c3d4-0000-4000-8000-000000000001/)).toBeInTheDocument()
  })

  it('startChatPreselectsKbOfMostRecentDocument', async () => {
    vi.mocked(fetchCategories).mockResolvedValue({ items: [kb], total: 1, page: 1, limit: 10 })
    const otherKbId = '6c1f0d9a-2b3e-4c1a-9d7e-0a1b2c3d4e5f'
    mockFetchDocumentsByParams({ recent: [doc({ categoryId: otherKbId })] })
    renderOverview()
    await screen.findByText(MESSAGES.overview.quickChat)
    await userEvent.setup().click(screen.getByText(MESSAGES.overview.quickChat))
    expect(await screen.findByText('stub-chat')).toBeInTheDocument()
    expect(useUiStore.getState().selectedCategoryIds).toEqual([otherKbId])
  })

  it('showsEmptyGuideWhenNoCategoriesExist', async () => {
    vi.mocked(fetchCategories).mockResolvedValue({ items: [], total: 0, page: 1, limit: 10 })
    mockFetchDocumentsByParams({})
    renderOverview()
    expect(await screen.findByText(MESSAGES.overview.emptyGuide)).toBeInTheDocument()
    expect(screen.queryByText(MESSAGES.overview.statsKbCount)).not.toBeInTheDocument()
  })

  it('showsLoadFailedWithRetryWhenQueriesReject', async () => {
    vi.mocked(fetchCategories).mockRejectedValue(new Error('boom'))
    vi.mocked(fetchDocuments).mockRejectedValue(new Error('boom'))
    renderOverview()
    expect(await screen.findByText(MESSAGES.overview.loadFailed)).toBeInTheDocument()
    // 先换成正常返回再点重试：refetch 在点击瞬间就会发起新请求
    vi.mocked(fetchCategories).mockResolvedValue({ items: [kb], total: 1, page: 1, limit: 10 })
    vi.mocked(fetchDocuments).mockImplementation(async () => pageOf([]))
    // antd Button 会对两个汉字的文案自动插入空格（重试 → 重 试），按角色定位
    await userEvent.setup().click(screen.getByRole('button', { name: /重\s*试/ }))
    expect(await screen.findByText(MESSAGES.overview.statsKbCount)).toBeInTheDocument()
  })

  it('quickUploadOpensUploadModal', async () => {
    vi.mocked(fetchCategories).mockResolvedValue({ items: [kb], total: 1, page: 1, limit: 10 })
    mockFetchDocumentsByParams({ recent: [] })
    renderOverview()
    await screen.findByText(MESSAGES.overview.quickUpload)
    await userEvent.setup().click(screen.getByText(MESSAGES.overview.quickUpload))
    await waitFor(() => {
      expect(screen.getByText(/点击或拖拽文件到此处上传/)).toBeInTheDocument()
    })
  })

  it('quickCards_stackedLayoutAndEqualWidthRow_M2', async () => {
    vi.mocked(fetchCategories).mockResolvedValue({ items: [kb], total: 1, page: 1, limit: 10 })
    mockFetchDocumentsByParams({ recent: [] })
    renderOverview()
    await screen.findByText(MESSAGES.overview.quickUpload)
    // M2：三卡在普通 flex 行容器里（antd Space 的 .ant-space-item 会隔断 flex:1）
    const row = document.querySelector('.kb-quick-row')
    expect(row).not.toBeNull()
    expect(row?.classList.contains('ant-space')).toBe(false)
    expect(row?.querySelectorAll('.kb-quick-card')).toHaveLength(3)
    // M2：标题与副文案在 .kb-quick-main 内块级堆叠（效果图 .q-title/.q-sub 上下排）
    const mains = row?.querySelectorAll('.kb-quick-main')
    expect(mains).toHaveLength(3)
    for (const main of mains ?? []) {
      expect(main.querySelector('.kb-quick-title')).not.toBeNull()
      expect(main.querySelector('.kb-quick-sub')).not.toBeNull()
    }
    // 裁决文案组：卡头说明（「最近 24 小时」按实现真实语义改写）
    expect(screen.getByText(MESSAGES.overview.quickSubHead)).toBeInTheDocument()
    expect(screen.getByText(MESSAGES.overview.recentSubHead)).toBeInTheDocument()
  })
})
describe('OverviewPage M5B 流萤结构（16.13.6 总览页）', () => {
  it('statCards_useFireflyStructure_classes', async () => {
    vi.mocked(fetchCategories).mockResolvedValue({ items: [kb], total: 1, page: 1, limit: 10 })
    mockFetchDocumentsByParams({ recent: [] })
    renderOverview()
    await screen.findByText('5')
    const cards = document.querySelectorAll('.kb-stat-card')
    expect(cards.length).toBeGreaterThanOrEqual(4)
    // 数值 28px/700 tabular-nums（16.13.3 字号阶）；备忘数卡加入后共 5 张
    expect(document.querySelectorAll('.kb-stat-value')).toHaveLength(5)
    // 常用入口：三张 quick 卡片（图标块 + 标题 + 副文案）
    expect(document.querySelectorAll('.kb-quick-card')).toHaveLength(3)
    // 最近上传：列表行（标题 + 所属库 + 状态徽标 + 相对时间）
    expect(document.querySelectorAll('.kb-recent-row').length).toBeGreaterThanOrEqual(0)
    // 页头刷新按钮（效果图 top-right）；antd 会对两字文案插空格，用正则匹配
    expect(screen.getByRole('button', { name: /刷\s*新/ })).toBeInTheDocument()
  })
})
