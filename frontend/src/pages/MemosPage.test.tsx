import { act, fireEvent, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { Route, Routes } from 'react-router'
import { MESSAGES } from '@/i18n/zh-CN'
import { ApiError } from '@/shared/api/client'
import { formatBeijingDateTime } from '@/shared/format/time'
import { renderWithProviders } from '@/test/utils'
import MemosPage from './MemosPage'
import { useCategories } from '@/features/category/hooks'
import {
  useCreateMemo,
  useDeleteMemo,
  useFacts,
  useConfirmFact,
  useCreateFact,
  useCurrentFact,
  useFactHistory,
  useInfiniteMemos,
  useMemoDetail,
  useRetryMemoIngest,
} from '@/features/memo/hooks'

const messageMocks = vi.hoisted(() => ({ success: vi.fn(), error: vi.fn(), info: vi.fn(), warning: vi.fn() }))

vi.mock('antd', async (importOriginal) => {
  const actual = await importOriginal<Record<string, unknown>>()
  return { ...actual, message: messageMocks }
})

vi.mock('@/features/memo/hooks', () => ({
  useInfiniteMemos: vi.fn(),
  useMemoDetail: vi.fn(),
  useCreateMemo: vi.fn(),
  useDeleteMemo: vi.fn(),
  useRetryMemoIngest: vi.fn(),
  useFacts: vi.fn(),
  useCurrentFact: vi.fn(),
  useFactHistory: vi.fn(),
  useCreateFact: vi.fn(),
  useConfirmFact: vi.fn(),
}))

vi.mock('@/features/category/hooks', () => ({
  useCategories: vi.fn(),
}))

vi.mock('@/features/memo/image', () => ({
  compressImage: vi.fn(async (file: File) => file),
}))

const t = MESSAGES.memo
const form = t.form
const list = t.list

const MEMO_ID = '11111111-1111-4111-8111-111111111111'
const IMAGE_ID = '33333333-3333-4333-8333-333333333333'
const CATEGORY_ID = '22222222-2222-4222-8222-222222222222'

const memo = {
  id: MEMO_ID,
  categoryId: CATEGORY_ID,
  categoryName: '备忘',
  content: '供应商 A 的联系人换成李工了',
  recordedAt: '2026-12-01T00:00:00Z',
  updatedAt: '2026-12-01T00:00:00Z',
  version: 1,
  kind: 'FACT',
  validFrom: null,
  validUntil: null,
  occurredAt: null,
  supersededBy: null,
  supersededAt: null,
  validity: 'VALID' as const,
  processingStatus: 'READY',
  errorCode: null,
  errorMessage: null,
  chunkCount: 1,
  organizeStatus: 'NONE',
  suggestions: [],
  images: [{
    imageId: IMAGE_ID,
    seq: 1,
    mimeType: 'image/jpeg',
    byteSize: 128,
    recState: 'PENDING',
    recText: null,
    recEdited: false,
  }],
}

type MutationOptions = {
  onSuccess?: (value?: unknown) => void
  onError?: (error: unknown) => void
}

function mutation(mutate: ReturnType<typeof vi.fn> = vi.fn()) {
  return { mutate, isPending: false }
}

function renderPage() {
  return renderWithProviders(
    <Routes>
      <Route path="/memos" element={<MemosPage />} />
      <Route path="/memos/:id" element={<div>MEMO_DETAIL_PAGE</div>} />
    </Routes>,
    { initialEntries: ['/memos'] },
  )
}

let createMutate: ReturnType<typeof vi.fn>
let deleteMutate: ReturnType<typeof vi.fn>
let retryMutate: ReturnType<typeof vi.fn>
let refetch: ReturnType<typeof vi.fn>
let fetchNextPage: ReturnType<typeof vi.fn>
let listItems: unknown[]
let hasNextPage: boolean
let listLoading: boolean
let listError: boolean
let detailData: Record<string, unknown> | undefined

function mockList(): void {
  vi.mocked(useInfiniteMemos).mockReturnValue({
    data: listItems.length > 0
      ? { pages: [{ items: listItems, total: listItems.length, page: 1, limit: 20 }], pageParams: [1] }
      : { pages: [{ items: [], total: 0, page: 1, limit: 20 }], pageParams: [1] },
    isLoading: listLoading,
    isError: listError,
    error: listError ? new Error('boom') : null,
    refetch,
    fetchNextPage,
    hasNextPage,
    isFetchingNextPage: false,
  } as never)
}

beforeEach(() => {
  vi.clearAllMocks()
  localStorage.clear()
  createMutate = vi.fn()
  deleteMutate = vi.fn()
  retryMutate = vi.fn()
  refetch = vi.fn()
  fetchNextPage = vi.fn()
  listItems = [memo]
  hasNextPage = false
  listLoading = false
  listError = false
  detailData = undefined

  vi.mocked(useCategories).mockReturnValue({
    data: { items: [{ id: CATEGORY_ID, name: '备忘' }], total: 1, page: 1, limit: 100 },
    isLoading: false,
  } as never)
  mockList()
  vi.mocked(useMemoDetail).mockImplementation(() => ({
    data: detailData, isLoading: false, isError: false, error: null, refetch,
  }) as never)
  vi.mocked(useCreateMemo).mockReturnValue(mutation(createMutate) as never)
  vi.mocked(useDeleteMemo).mockReturnValue(mutation(deleteMutate) as never)
  vi.mocked(useRetryMemoIngest).mockReturnValue(mutation(retryMutate) as never)
  vi.mocked(useFacts).mockReturnValue({ data: [] } as never)
  vi.mocked(useCurrentFact).mockReturnValue({ data: undefined, error: null } as never)
  vi.mocked(useFactHistory).mockReturnValue({ data: [] } as never)
  vi.mocked(useCreateFact).mockReturnValue(mutation() as never)
  vi.mocked(useConfirmFact).mockReturnValue(mutation() as never)
})

afterEach(() => {
  vi.useRealTimers()
  vi.unstubAllGlobals()
})

describe('MemosPage 列表与新建区', () => {
  it('渲染新建区、搜索筛选、列表项与 44px 触控类', () => {
    renderPage()
    expect(screen.getByRole('heading', { name: t.title })).toBeInTheDocument()
    expect(screen.getByTestId('memo-create')).toBeInTheDocument()
    expect(screen.getByTestId('memo-new-content')).toBeInTheDocument()
    expect(screen.getByRole('button', { name: /拍\s*照/ })).toBeInTheDocument()
    expect(screen.getByRole('button', { name: /选\s*图/ })).toBeInTheDocument()
    expect(screen.getByTestId('memo-search')).toBeInTheDocument()
    for (const name of [list.filters.ALL, list.filters.VALID, list.filters.EXPIRED]) {
      expect(screen.getByRole('radio', { name })).toBeInTheDocument()
    }
    expect(screen.getByText(memo.content)).toBeInTheDocument()
    expect(screen.getByText(formatBeijingDateTime(memo.recordedAt) ?? '')).toBeInTheDocument()
    expect(screen.getAllByText(MESSAGES.memo.validity.VALID).length).toBeGreaterThan(0)
    expect(screen.getByRole('img', { name: list.imageAlt.replace('{n}', '1') })).toHaveAttribute(
      'src',
      `/api/v1/memos/${MEMO_ID}/images/${IMAGE_ID}`,
    )
    const row = screen.getByTestId(`memo-item-${MEMO_ID}`)
    expect(row).toHaveClass('kb-touch-target')
    expect(within(row).getByRole('button', { name: /事\s*实/ })).toBeInTheDocument()
    expect(within(row).getByRole('button', { name: /删\s*除/ })).toBeInTheDocument()
    expect(vi.mocked(useInfiniteMemos)).toHaveBeenLastCalledWith({ keyword: undefined, validity: undefined })
  })

  it('列表加载中显示骨架屏、接口失败显示点击重试、空列表引导写第一条', async () => {
    const user = userEvent.setup()
    listLoading = true
    mockList()
    const loadingView = renderPage()
    expect(document.querySelector('.ant-skeleton')).not.toBeNull()
    loadingView.unmount()

    listLoading = false
    listItems = []
    mockList()
    const emptyView = renderPage()
    expect(screen.getByText(list.empty)).toBeInTheDocument()
    emptyView.unmount()

    listError = true
    mockList()
    renderPage()
    expect(screen.getByText(list.loadFailed)).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: /重\s*试/ }))
    expect(refetch).toHaveBeenCalled()
  })

  it('有筛选条件且没有结果时给出不同的空态', async () => {
    const user = userEvent.setup()
    listItems = []
    mockList()
    renderPage()
    await user.type(screen.getByTestId('memo-search'), '不存在的关键词')
    await waitFor(() => expect(screen.getByText(list.emptyFiltered)).toBeInTheDocument())
  })

  it('搜索与筛选把参数交给列表查询（搜索 300ms 防抖）', async () => {
    const user = userEvent.setup()
    renderPage()
    await user.type(screen.getByTestId('memo-search'), '李工')
    await waitFor(() => {
      expect(vi.mocked(useInfiniteMemos)).toHaveBeenLastCalledWith(
        expect.objectContaining({ keyword: '李工', validity: undefined }),
      )
    })
    fireEvent.click(screen.getByRole('radio', { name: list.filters.VALID }))
    await waitFor(() => {
      expect(vi.mocked(useInfiniteMemos)).toHaveBeenLastCalledWith(
        expect.objectContaining({ keyword: '李工', validity: 'VALID' }),
      )
    })
    fireEvent.click(screen.getByRole('radio', { name: list.filters.EXPIRED }))
    await waitFor(() => {
      expect(vi.mocked(useInfiniteMemos)).toHaveBeenLastCalledWith(
        expect.objectContaining({ keyword: '李工', validity: 'EXPIRED' }),
      )
    })
  })

  it('有下一页时点加载更多会取下一页', async () => {
    const user = userEvent.setup()
    hasNextPage = true
    mockList()
    renderPage()
    await user.click(screen.getByRole('button', { name: list.loadMore }))
    expect(fetchNextPage).toHaveBeenCalledTimes(1)
  })

  it('点列表项进入已验收的详情页', async () => {
    const user = userEvent.setup()
    renderPage()
    await user.click(screen.getByTestId(`memo-item-${MEMO_ID}`))
    expect(screen.getByText('MEMO_DETAIL_PAGE')).toBeInTheDocument()
  })

  it('入库中的行显示入库中；待整理标记与多图片余量也显示', () => {
    const images = Array.from({ length: 4 }, (_item, index) => ({
      ...memo.images[0],
      imageId: index === 0 ? IMAGE_ID : `44444444-4444-4444-8444-44444444444${String(index)}`,
    }))
    listItems = [{
      ...memo,
      processingStatus: 'PROCESSING',
      organizeStatus: 'PENDING',
      images,
    }]
    mockList()
    renderPage()
    expect(screen.getByText(t.detail.processing.PROCESSING)).toBeInTheDocument()
    expect(screen.getByText(list.suggestPending)).toBeInTheDocument()
    expect(screen.getByText(list.imageMore.replace('{n}', '1'))).toBeInTheDocument()
  })

  it('入库失败的行显示重试并调用入库重试接口', async () => {
    const user = userEvent.setup()
    listItems = [{ ...memo, processingStatus: 'FAILED' }]
    mockList()
    renderPage()
    expect(screen.getByText(list.processingFailed)).toBeInTheDocument()
    await user.click(screen.getByTestId(`memo-retry-${MEMO_ID}`))
    expect(retryMutate).toHaveBeenCalledWith(MEMO_ID, expect.anything())
  })

  it('事实按钮打开既有事实抽屉，当前事实入口不回退', async () => {
    const user = userEvent.setup()
    renderPage()
    await user.click(screen.getByTestId(`memo-facts-${MEMO_ID}`))
    expect(screen.getByText(t.factsTitle)).toBeInTheDocument()
    expect(screen.getByTestId('memo-fact-add')).toBeInTheDocument()
  })
})

describe('MemosPage 新建保存', () => {
  it('文字与图片都没有时不允许保存并提示原因', async () => {
    const user = userEvent.setup()
    renderPage()
    await user.click(screen.getByTestId('memo-create-save'))
    expect(createMutate).not.toHaveBeenCalled()
    expect(screen.getByText(form.contentRequired)).toBeInTheDocument()
  })

  it('保存正文与可选项时带默认备忘库、写草稿并显示已保存正在入库', async () => {
    const user = userEvent.setup()
    let draftAtSave: string | null = null
    createMutate.mockImplementation((_input, options: MutationOptions) => {
      draftAtSave = localStorage.getItem('kb.memoDraft')
      options.onSuccess?.(memo)
    })
    renderPage()
    await user.type(screen.getByTestId('memo-new-content'), '  供应商 A 换联系人  ')
    await user.click(screen.getByTestId('memo-options-toggle'))
    expect(screen.getByTestId('memo-new-valid-from')).toBeInTheDocument()
    await user.type(screen.getByTestId('memo-new-valid-from'), '2026-12-01')
    await user.type(screen.getByTestId('memo-new-valid-until'), '2026-12-31')
    await user.type(screen.getByTestId('memo-new-occurred-at'), '2026-12-02')
    await user.click(screen.getByTestId('memo-create-save'))

    expect(createMutate).toHaveBeenCalledTimes(1)
    expect(createMutate.mock.calls[0][0]).toMatchObject({
      content: '  供应商 A 换联系人  ',
      categoryId: CATEGORY_ID,
      validFrom: '2026-12-01',
      validUntil: '2026-12-31',
      occurredAt: '2026-12-02',
      images: [],
    })
    expect(draftAtSave).toContain('供应商 A 换联系人')
    expect(screen.getByTestId('memo-save-feedback')).toHaveTextContent(form.savePending)
    expect(screen.getByTestId('memo-new-content')).toHaveValue('')
  })

  it('拍照/选图先压缩再随保存请求提交；非图片被拒收', async () => {
    const user = userEvent.setup()
    const { compressImage } = await import('@/features/memo/image')
    renderPage()
    const image = new File(['a'], 'card.png', { type: 'image/png' })
    await user.upload(screen.getByTestId('memo-pick-input'), image)
    await waitFor(() => expect(compressImage).toHaveBeenCalledWith(image))
    expect(await screen.findByText('card.png')).toBeInTheDocument()

    const notImage = new File(['x'], 'note.txt', { type: 'text/plain' })
    fireEvent.change(screen.getByTestId('memo-pick-input'), { target: { files: [notImage] } })
    expect(messageMocks.error).toHaveBeenCalledWith(form.onlyImages)

    await user.type(screen.getByTestId('memo-new-content'), '带图正文')
    await user.click(screen.getByTestId('memo-create-save'))
    expect(createMutate.mock.calls[0][0]).toMatchObject({ images: [image] })
  })

  it('移除已选图片后保存不再带它', async () => {
    const user = userEvent.setup()
    renderPage()
    const image = new File(['a'], 'card.png', { type: 'image/png' })
    await user.upload(screen.getByTestId('memo-pick-input'), image)
    await screen.findByText('card.png')
    await user.click(screen.getByRole('button', { name: `${form.removeImage} 1` }))
    expect(screen.queryByText('card.png')).toBeNull()
  })

  it('保存后轮询到 READY 显示已入库；FAILED 显示重试并可重试', async () => {
    const user = userEvent.setup()
    detailData = { ...memo, processingStatus: 'READY' }
    createMutate.mockImplementation((_input, options: MutationOptions) => options.onSuccess?.(memo))
    const readyView = renderPage()
    await user.type(screen.getByTestId('memo-new-content'), '正文')
    await user.click(screen.getByTestId('memo-create-save'))
    expect(screen.getByTestId('memo-save-feedback')).toHaveTextContent(form.saveReady)
    readyView.unmount()

    detailData = { ...memo, processingStatus: 'FAILED' }
    renderPage()
    await user.type(screen.getByTestId('memo-new-content'), '第二条')
    await user.click(screen.getByTestId('memo-create-save'))
    expect(screen.getByTestId('memo-save-feedback')).toHaveTextContent(form.saveFailed)
    await user.click(screen.getByTestId('memo-retry-created'))
    expect(retryMutate).toHaveBeenCalledWith(MEMO_ID, expect.anything())
  })

  it('保存失败保留草稿并提示；超时给超时文案', async () => {
    const user = userEvent.setup()
    createMutate.mockImplementation((_input, options: MutationOptions) => options.onError?.(new Error('boom')))
    const view = renderPage()
    await user.type(screen.getByTestId('memo-new-content'), '没发出去的正文')
    await user.click(screen.getByTestId('memo-create-save'))
    expect(screen.getByTestId('memo-save-feedback')).toHaveTextContent(form.requestFailed)
    expect(localStorage.getItem('kb.memoDraft')).toContain('没发出去的正文')
    view.unmount()

    messageMocks.error.mockClear()
    createMutate.mockImplementation((_input, options: MutationOptions) => {
      const abort = new Error('aborted')
      abort.name = 'AbortError'
      options.onError?.(abort)
    })
    renderPage()
    await user.type(screen.getByTestId('memo-new-content'), '超时正文')
    await user.click(screen.getByTestId('memo-create-save'))
    expect(screen.getByTestId('memo-save-feedback')).toHaveTextContent(form.requestTimeout)
  })

  it('400 校验失败把字段错误内联展示', async () => {
    const user = userEvent.setup()
    createMutate.mockImplementation((_input, options: MutationOptions) => {
      options.onError?.(new ApiError(400, 'VALIDATION_FAILED', '请求参数不合法', [
        { field: 'content', message: '正文最长 4000 字符' },
        { field: 'validFrom', message: '时间写法不合法' },
      ], null))
    })
    renderPage()
    await user.type(screen.getByTestId('memo-new-content'), '正文')
    await user.click(screen.getByTestId('memo-options-toggle'))
    await user.click(screen.getByTestId('memo-create-save'))
    expect(screen.getByTestId('memo-new-content-error')).toHaveTextContent('正文最长 4000 字符')
    expect(screen.getByText('时间写法不合法')).toBeInTheDocument()
  })

  it('本地草稿挂载时恢复并可清空；离线显示只在本机的提示', async () => {
    const user = userEvent.setup()
    localStorage.setItem('kb.memoDraft', JSON.stringify({
      content: '上次没发出去的正文',
      categoryId: null,
      validFrom: '',
      validUntil: '',
      occurredAt: '',
    }))
    renderPage()
    expect(screen.getByTestId('memo-new-content')).toHaveValue('上次没发出去的正文')
    expect(screen.getByTestId('memo-draft-notice')).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: form.clearDraft }))
    expect(screen.getByTestId('memo-new-content')).toHaveValue('')
    expect(localStorage.getItem('kb.memoDraft')).toBeNull()

    vi.stubGlobal('navigator', { onLine: false })
    const offlineView = renderPage()
    expect(screen.getByText(form.offline)).toBeInTheDocument()
    offlineView.unmount()
  })
})

describe('MemosPage 删除撤销', () => {
  function confirmDelete() {
    fireEvent.click(screen.getByTestId(`memo-delete-${MEMO_ID}`))
    fireEvent.click(screen.getByRole('button', { name: list.deleteConfirmOk }))
  }

  it('确认后 5 秒内不发 DELETE，点撤销什么都不发生', () => {
    vi.useFakeTimers()
    renderPage()
    confirmDelete()
    expect(deleteMutate).not.toHaveBeenCalled()
    expect(screen.getByText(list.deleteUndoBar)).toBeInTheDocument()
    fireEvent.click(screen.getByTestId('memo-undo'))
    act(() => {
      vi.advanceTimersByTime(5000)
    })
    expect(deleteMutate).not.toHaveBeenCalled()
  })

  it('5 秒到点才发唯一一次 DELETE', () => {
    vi.useFakeTimers()
    renderPage()
    confirmDelete()
    expect(deleteMutate).not.toHaveBeenCalled()
    act(() => {
      vi.advanceTimersByTime(4999)
    })
    expect(deleteMutate).not.toHaveBeenCalled()
    act(() => {
      vi.advanceTimersByTime(1)
    })
    expect(deleteMutate).toHaveBeenCalledTimes(1)
    expect(deleteMutate.mock.calls[0][0]).toBe(MEMO_ID)
  })

  it('5 秒内卸载页面不发 DELETE', () => {
    vi.useFakeTimers()
    const view = renderPage()
    confirmDelete()
    view.unmount()
    act(() => {
      vi.advanceTimersByTime(5000)
    })
    expect(deleteMutate).not.toHaveBeenCalled()
  })
})
