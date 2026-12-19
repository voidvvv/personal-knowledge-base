import { afterEach, describe, expect, it, vi } from 'vitest'
import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { App as AntdApp } from 'antd'
import { render, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { MemoryRouter } from 'react-router'
import { renderWithProviders } from '@/test/utils'
import { MESSAGES } from '@/i18n/zh-CN'
import type { DocumentItem } from '@/features/document/schemas'
import DocumentsPage from './DocumentsPage'
import {
  deleteDocument,
  fetchDocument,
  fetchDocuments,
  retryDocument,
  fetchDocumentChunks,
} from '@/features/document/api'
import { fetchCategories } from '@/features/category/api'

vi.mock('@/shared/api/impact', () => ({
  fetchImpact: vi.fn().mockResolvedValue({
    confirmation: 'document-proof', documents: [], versions: [{ id: 'v', title: '受影响页面', version: 2, state: 'REVIEW', mixed: true }],
    sessions: 0, citations: 1, categoryName: '技术文档',
  }),
}))

vi.mock('@/features/document/api', () => ({
  deleteDocument: vi.fn(),
  uploadDocuments: vi.fn(),
  fetchDocument: vi.fn(),
  fetchDocuments: vi.fn(),
  retryDocument: vi.fn(),
  fetchDocumentChunks: vi.fn(),
  fetchChunkVector: vi.fn(),
}))

vi.mock('@/features/category/api', () => ({
  fetchCategories: vi.fn().mockResolvedValue({ items: [], total: 0, page: 1, limit: 100 }),
}))

const doc: DocumentItem = {
  id: 'a1b2c3d4-0000-4000-8000-000000000001',
  categoryId: '6c1f0d9a-2b3e-4c1a-9d7e-0a1b2c3d4e5f',
  categoryName: '技术文档',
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
  updatedAt: '2026-12-05T02:00:42Z',
  processedAt: '2026-12-05T02:00:42Z',
}

function pageResponse(items: DocumentItem[], total = items.length) {
  return { items, total, page: 1, limit: 20 }
}

afterEach(() => {
  vi.clearAllMocks()
})

describe('DocumentsPage', () => {
  it('render_showsListAndStatus', async () => {
    vi.mocked(fetchDocuments).mockResolvedValue(pageResponse([doc]))
    renderWithProviders(<DocumentsPage />)
    await waitFor(() => {
      expect(screen.getByText('入职指南')).toBeInTheDocument()
    })
    expect(screen.getByText(MESSAGES.documents.statusReady)).toBeInTheDocument()
    expect(screen.getByText('技术文档')).toBeInTheDocument()
    // 时间列本地化：YYYY-MM-DD HH:mm，不再是原始 ISO 字符串
    expect(screen.getByText(/\d{4}-\d{2}-\d{2} \d{2}:\d{2}/)).toBeInTheDocument()
    expect(screen.queryByText(/2026-12-05T/)).not.toBeInTheDocument()
  })

  it('render_showsEmptyTableWithoutDocuments', async () => {
    vi.mocked(fetchDocuments).mockResolvedValue(pageResponse([]))
    renderWithProviders(<DocumentsPage />)
    await waitFor(() => {
      expect(fetchDocuments).toHaveBeenCalled()
    })
    expect(screen.queryByText('入职指南')).not.toBeInTheDocument()
  })

  it('failedRow_showsRetryButtonAndCallsRetry', async () => {
    vi.mocked(fetchDocuments).mockResolvedValue(pageResponse([{ ...doc, id: 'a1b2c3d4-0000-4000-8000-000000000002', status: 'FAILED' as const, errorMessage: '向量化服务暂时不可用，已自动重试 3 次' }]))
    vi.mocked(retryDocument).mockResolvedValue(undefined)
    renderWithProviders(<DocumentsPage />)
    await waitFor(() => {
      expect(screen.getByText(MESSAGES.documents.statusFailed)).toBeInTheDocument()
    })
    const retryButtons = screen.getAllByRole('button', { name: /重\s*试/ })
    await userEvent.click(retryButtons[retryButtons.length - 1])
    await waitFor(() => {
      expect(retryDocument).toHaveBeenCalledWith('a1b2c3d4-0000-4000-8000-000000000002')
    })
  })

  it('deleteRow_confirmsThenCallsApi', async () => {
    vi.mocked(fetchDocuments).mockResolvedValue(pageResponse([doc]))
    vi.mocked(deleteDocument).mockResolvedValue(undefined)
    renderWithProviders(<DocumentsPage />)
    await waitFor(() => {
      expect(screen.getByText('入职指南')).toBeInTheDocument()
    })
    await userEvent.click(screen.getAllByRole('button', { name: /删\s*除/ })[0])
    const dialog = await screen.findByRole('dialog')
    const { within } = await import('@testing-library/react')
    expect(dialog).toHaveTextContent('受影响页面 V2 · 待审 · 混合来源')
    await userEvent.click(within(dialog).getByRole('button', { name: /删\s*除/ }))
    await waitFor(() => {
      expect(deleteDocument).toHaveBeenCalledWith('a1b2c3d4-0000-4000-8000-000000000001', 'document-proof')
    })
  })

  it('filters_refresh_and_modals_updateQueryAndOpen', async () => {
    vi.mocked(fetchDocuments).mockResolvedValue(pageResponse([doc], 40))
    vi.mocked(fetchCategories).mockResolvedValue({
      items: [{
        id: doc.categoryId,
        name: '技术文档',
        description: null,
        descriptionPresent: false,
        documentCount: 1,
        readyDocumentCount: 1,
        memoCount: 0,
        chunkCount: 2,
        version: 0,
        createdAt: '',
        updatedAt: '',
      }],
      total: 1,
      page: 1,
      limit: 100,
    })
    const user = userEvent.setup()
    renderWithProviders(<DocumentsPage />)
    await waitFor(() => expect(screen.getByText('入职指南')).toBeInTheDocument())

    // 知识库筛选（CategorySingleSelect 的 onChange）
    const combos = screen.getAllByRole('combobox')
    await user.click(combos[0])
    await user.click(await screen.findByTitle('技术文档（1 文档 / 2 切片）'))
    await waitFor(() => expect(fetchDocuments).toHaveBeenLastCalledWith(
      expect.objectContaining({ categoryId: doc.categoryId, page: 1 }),
    ))

    // 状态筛选
    await user.click(combos[1])
    await user.click(await screen.findByTitle(MESSAGES.documents.statusReady))
    await waitFor(() => expect(fetchDocuments).toHaveBeenLastCalledWith(
      expect.objectContaining({ status: 'READY', page: 1 }),
    ))

    // 关键词搜索（Input.Search 的 onSearch）
    await user.type(screen.getByPlaceholderText(MESSAGES.documents.searchPlaceholder), '指南{Enter}')
    await waitFor(() => expect(fetchDocuments).toHaveBeenLastCalledWith(
      expect.objectContaining({ keyword: '指南', page: 1 }),
    ), { timeout: 2000 })

    // 刷新与两个采集入口
    await user.click(screen.getByRole('button', { name: new RegExp(MESSAGES.documents.refreshAction) }))
    await user.click(screen.getByRole('button', { name: new RegExp(MESSAGES.documents.webCollectButton) }))
    await user.click(screen.getByRole('button', { name: new RegExp(MESSAGES.documents.uploadButton) }))
    expect(fetchDocuments).toHaveBeenCalled()
  })

  it('viewButton_opensDetailDrawer', async () => {
    vi.mocked(fetchDocuments).mockResolvedValue(pageResponse([doc]))
    vi.mocked(fetchDocument).mockResolvedValue(doc)
    vi.mocked(fetchDocumentChunks).mockResolvedValue({ items: [], total: 0, page: 1, limit: 20 })
    renderWithProviders(<DocumentsPage />)
    await waitFor(() => {
      expect(screen.getByText('入职指南')).toBeInTheDocument()
    })
    await userEvent.click(screen.getByRole('button', { name: /查\s*看/ }))
    await waitFor(() => {
      expect(screen.getByText(MESSAGES.documents.drawerTitle)).toBeInTheDocument()
    })
    await waitFor(() => {
      expect(screen.getByText(MESSAGES.documents.drawerFieldModel)).toBeInTheDocument()
    })
  })

  it('uploadButton_opensUploadModal', async () => {
    vi.mocked(fetchDocuments).mockResolvedValue(pageResponse([]))
    renderWithProviders(<DocumentsPage />)
    await userEvent.click(await screen.findByRole('button', { name: MESSAGES.documents.uploadButton }))
    expect((await screen.findAllByText(MESSAGES.documents.uploadModalTitle)).length).toBeGreaterThan(0)
  })

  it('refreshButton_showsRefreshLabel_notRetry', async () => {
    vi.mocked(fetchDocuments).mockResolvedValue(pageResponse([]))
    renderWithProviders(<DocumentsPage />)
    // B3：刷新按钮文案是"刷新"，不再是"重试"
    const refresh = await screen.findByRole('button', { name: /刷\s*新/ })
    expect(refresh).toBeInTheDocument()
    expect(screen.queryByRole('button', { name: /重\s*试/ })).not.toBeInTheDocument()
  })

  it('retryFailure_fallsBackToRetryFailedMessage', async () => {
    vi.mocked(fetchDocuments).mockResolvedValue(pageResponse([
      { ...doc, id: 'a1b2c3d4-0000-4000-8000-000000000003', status: 'FAILED' as const },
    ]))
    vi.mocked(retryDocument).mockRejectedValue(new Error('网络断开'))
    renderWithProviders(<DocumentsPage />)
    await screen.findByText(MESSAGES.documents.statusFailed)
    const retryButtons = screen.getAllByRole('button', { name: /重\s*试/ })
    await userEvent.click(retryButtons[retryButtons.length - 1])
    // B3：重试失败的兜底文案不再是"删除失败"
    expect(await screen.findByText(MESSAGES.documents.retryFailed)).toBeInTheDocument()
    expect(screen.queryByText(MESSAGES.documents.deleteFailed)).not.toBeInTheDocument()
  })
})

  it('webCollectButton_opensWebCollectModal', async () => {
    vi.mocked(fetchDocuments).mockResolvedValue(pageResponse([]))
    renderWithProviders(<DocumentsPage />)
    await userEvent.click(await screen.findByRole('button', { name: MESSAGES.documents.webCollectButton }))
    expect((await screen.findAllByText(MESSAGES.webingest.modalTitle)).length).toBeGreaterThan(0)
  })

  it('webRow_showsSourceColumnWeb', async () => {
    vi.mocked(fetchDocuments).mockResolvedValue(pageResponse([
      { ...doc, id: 'a1b2c3d4-0000-4000-8000-00000000000b', sourceType: 'WEB' as const,
        sourceUrl: 'http://public.example/x', title: '网页文档' },
    ]))
    renderWithProviders(<DocumentsPage />)
    await waitFor(() => {
      expect(screen.getByText('网页文档')).toBeInTheDocument()
    })
    expect(screen.getByText(MESSAGES.documents.sourceWeb)).toBeInTheDocument()
    expect(screen.queryByText(MESSAGES.documents.sourceUpload)).not.toBeInTheDocument()
  })

  it('statusDeepLink_initializesStatusFilterFromUrl', async () => {
    vi.mocked(fetchDocuments).mockResolvedValue(pageResponse([
      { ...doc, status: 'FAILED' as const, errorMessage: '解析失败' },
    ]))
    render(
      <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
        <AntdApp>
          <MemoryRouter initialEntries={['/documents?status=FAILED']}>
            <DocumentsPage />
          </MemoryRouter>
        </AntdApp>
      </QueryClientProvider>,
    )
    await waitFor(() => {
      expect(fetchDocuments).toHaveBeenCalledWith(
        expect.objectContaining({ status: 'FAILED' }),
      )
    })
    expect(screen.getByText(MESSAGES.documents.statusFailed)).toBeInTheDocument()
  })
