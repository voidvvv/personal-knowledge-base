import { afterEach, describe, expect, it, vi } from 'vitest'
import { renderWithProviders } from '@/test/utils'
import { MESSAGES } from '@/i18n/zh-CN'
import type { DocumentItem } from '@/features/document/schemas'
import { DocumentDetailDrawer } from './DocumentDetailDrawer'
import { fetchDocument, fetchDocumentChunks, fetchChunkVector } from '../api'

vi.mock('../api', () => ({
  fetchDocument: vi.fn(),
  fetchDocumentChunks: vi.fn(),
  fetchChunkVector: vi.fn(),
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
  chunkCount: 1,
  embeddingModel: 'embedding-3',
  embeddingDimensions: 1024,
  processingAttempts: 1,
  createdAt: '2026-12-05T02:00:00Z',
  updatedAt: '2026-12-05T02:00:42Z',
  processedAt: '2026-12-05T02:00:42Z',
}

const chunk = {
  id: 'b2c3d4e5-0000-4000-8000-000000000001',
  documentId: doc.id,
  chunkIndex: 0,
  headingPath: '第一章',
  content: '切片正文内容',
  charCount: 6,
  embeddingModel: 'embedding-3',
  embeddingDimensions: 1024,
}

afterEach(() => {
  vi.clearAllMocks()
})

describe('DocumentDetailDrawer', () => {
  it('renderShowsMetaAndChunks_andExpandLoadsVector', async () => {
    const userEvent = (await import('@testing-library/user-event')).default
    const { screen, waitFor } = await import('@testing-library/react')
    vi.mocked(fetchDocument).mockResolvedValue(doc)
    vi.mocked(fetchDocumentChunks).mockResolvedValue({ items: [chunk], total: 1, page: 1, limit: 20 })
    vi.mocked(fetchChunkVector).mockResolvedValue({
      chunkId: chunk.id,
      model: 'embedding-3',
      dimensions: 4,
      norm: 1.23,
      values: [0.1, 0.2, 0.3, 0.4],
    })
    const writeText = vi.fn().mockResolvedValue(undefined)
    Object.defineProperty(navigator, 'clipboard', { value: { writeText }, configurable: true })

    renderWithProviders(<DocumentDetailDrawer documentId={doc.id} onClose={vi.fn()} />)
    await waitFor(() => {
      expect(screen.getByText('入职指南')).toBeInTheDocument()
    })
    expect(screen.getAllByText(MESSAGES.documents.drawerFieldModel).length).toBeGreaterThan(0)
    expect((await screen.findAllByText(/切片正文内容/)).length).toBeGreaterThan(0)
    // 复核批次（2026-12-07）：切片列表从弃用的 antd List 迁移到 antd 6.6+ 推荐的 Listy
    // （弃用告警 [antd: List] … use Listy instead 的回归锁：列表根节点是 .ant-listy，
    // 再无 .ant-list 元素）
    expect(document.querySelector('.ant-listy')).not.toBeNull()
    expect(document.querySelector('.ant-list')).toBeNull()
    // 创建时间本地化显示：YYYY-MM-DD HH:mm，不再是原始 ISO 字符串
    expect(screen.getByText(/\d{4}-\d{2}-\d{2} \d{2}:\d{2}/)).toBeInTheDocument()
    expect(screen.queryByText(/2026-12-05T/)).not.toBeInTheDocument()

    await userEvent.click(screen.getByText(/#0 切片正文内容/))
    await waitFor(() => {
      expect(fetchChunkVector).toHaveBeenCalledWith(chunk.id)
    })
    expect(await screen.findByText(/norm: 1\.23/)).toBeInTheDocument()

    await userEvent.click(screen.getByRole('button', { name: new RegExp(MESSAGES.documents.vectorCopy) }))
    await waitFor(() => {
      expect(writeText).toHaveBeenCalledWith('[0.1,0.2,0.3,0.4]')
    })
    // message.success 在 writeText 的 promise resolve 之后才渲染，同步断言会偶发抢跑：
    // 用 findByText 等待提示出现，不依赖微任务时序
    expect(await screen.findByText(MESSAGES.documents.vectorCopied)).toBeInTheDocument()
  })

  it('loadErrorShowsMessage', async () => {
    const { screen, waitFor } = await import('@testing-library/react')
    vi.mocked(fetchDocument).mockRejectedValue(new Error('加载失败'))
    renderWithProviders(<DocumentDetailDrawer documentId={doc.id} onClose={vi.fn()} />)
    await waitFor(() => {
      expect(screen.getByText(MESSAGES.documents.drawerLoadFailed)).toBeInTheDocument()
    })
  })
})

  it('webDocument_showsSourceUrlRow', async () => {
    const { screen, waitFor } = await import('@testing-library/react')
    vi.mocked(fetchDocument).mockResolvedValue({
      ...doc,
      sourceType: 'WEB' as const,
      fileName: null,
      fileExtension: null,
      sourceUrl: 'http://public.example/page',
      title: '网页文档',
    })
    vi.mocked(fetchDocumentChunks).mockResolvedValue({ items: [], total: 0, page: 1, limit: 20 })
    renderWithProviders(<DocumentDetailDrawer documentId={doc.id} onClose={vi.fn()} />)
    await waitFor(() => {
      expect(screen.getByText('网页文档')).toBeInTheDocument()
    })
    expect(screen.getByText(MESSAGES.documents.drawerFieldSourceUrl)).toBeInTheDocument()
    expect(screen.getByText('http://public.example/page')).toBeInTheDocument()
  })
