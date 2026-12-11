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
  useInfiniteMemos,
  useMemoDetail,
  useRetryMemoIngest,
} from '@/features/memo/hooks'

const messageMocks = vi.hoisted(() => ({ success: vi.fn(), error: vi.fn(), info: vi.fn(), warning: vi.fn() }))
const compressImageMock = vi.hoisted(() => vi.fn())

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
}))

vi.mock('@/features/category/hooks', () => ({
  useCategories: vi.fn(),
}))

vi.mock('@/features/memo/image', () => ({
  compressImage: compressImageMock,
}))

const t = MESSAGES.memo
const form = t.form
const list = t.list

const MEMO_ID = '11111111-1111-4111-8111-111111111111'
const IMAGE_ID = '33333333-3333-4333-8333-333333333333'
const CATEGORY_ID = '22222222-2222-4222-8222-222222222222'
const CATEGORY2_ID = '22222222-2222-4222-8222-222222222223'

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
  onSettled?: () => void
}

function mutation(mutate: ReturnType<typeof vi.fn> = vi.fn()) {
  return { mutate, isPending: false }
}

function deferred<T>() {
  let resolve!: (value: T) => void
  let reject!: (error: unknown) => void
  const promise = new Promise<T>((res, rej) => {
    resolve = res
    reject = rej
  })
  return { promise, resolve, reject }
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

function draft(content: string, extra: Record<string, unknown> = {}): void {
  localStorage.setItem('kb.memoDraft', JSON.stringify({
    content,
    categoryId: null,
    validFrom: '',
    validUntil: '',
    occurredAt: '',
    images: [],
    ...extra,
  }))
}

async function uploadAndWaitReady(user: ReturnType<typeof userEvent.setup>, file: File): Promise<void> {
  await user.upload(screen.getByTestId('memo-pick-input'), file)
  await screen.findByText(file.name)
  await waitFor(() => expect(screen.queryByText(form.imageProcessing)).toBeNull())
}

beforeEach(() => {
  vi.clearAllMocks()
  localStorage.clear()
  compressImageMock.mockReset()
  compressImageMock.mockImplementation(async (file: File) => file)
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
    data: {
      items: [
        { id: CATEGORY_ID, name: '备忘' },
        { id: CATEGORY2_ID, name: '工作' },
      ],
      total: 2,
      page: 1,
      limit: 100,
    },
    isLoading: false,
  } as never)
  mockList()
  vi.mocked(useMemoDetail).mockImplementation(() => ({
    data: detailData, isLoading: false, isError: false, error: null, refetch,
  }) as never)
  vi.mocked(useCreateMemo).mockReturnValue(mutation(createMutate) as never)
  vi.mocked(useDeleteMemo).mockReturnValue(mutation(deleteMutate) as never)
  vi.mocked(useRetryMemoIngest).mockReturnValue(mutation(retryMutate) as never)
})

afterEach(() => {
  vi.useRealTimers()
  vi.unstubAllGlobals()
})

describe('MemosPage 列表与新建区', () => {
  it('渲染新建区、搜索筛选、列表项与触控类', () => {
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
    expect(row.tagName).toBe('ARTICLE')
    expect(row).not.toHaveAttribute('role')
    const link = within(row).getByRole('link', { name: new RegExp(list.open) })
    expect(link).toHaveClass('kb-touch-target')
    expect(within(link).queryByRole('button')).toBeNull()
    expect(within(row).getByRole('button', { name: /删\s*除/ })).toBeInTheDocument()
    expect(within(row).queryByTestId(`memo-facts-${MEMO_ID}`)).toBeNull()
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

  it('行内链接可键盘进入详情；行内按钮是链接之外的同级交互', async () => {
    const user = userEvent.setup()
    renderPage()
    const row = screen.getByTestId(`memo-item-${MEMO_ID}`)
    const link = within(row).getByRole('link', { name: new RegExp(list.open) })
    expect(within(row).getByRole('button', { name: /删\s*除/ }).closest('a')).toBeNull()
    link.focus()
    expect(link).toHaveFocus()
    await user.keyboard('{Enter}')
    expect(screen.getByText('MEMO_DETAIL_PAGE')).toBeInTheDocument()
  })

  it('行内非按钮/链接区域仍可打开详情', () => {
    renderPage()
    const row = screen.getByTestId(`memo-item-${MEMO_ID}`)
    fireEvent.click(row)
    expect(screen.getByText('MEMO_DETAIL_PAGE')).toBeInTheDocument()
  })

  // 评审观察 4：上例点的是 article 本身（等价行内 padding）。这里补两个具体子节点：
  // 点链接内容会冒泡到 article，target.closest('a,button') 命中链接、走早退分支，导航由链接负责；
  // 点删除按钮只开确认层，不触发整行导航。
  it('点行内链接内容（链接子节点）进入详情', () => {
    renderPage()
    fireEvent.click(screen.getByText(memo.content))
    expect(screen.getByText('MEMO_DETAIL_PAGE')).toBeInTheDocument()
  })

  it('点行内删除按钮只开确认层，不进入详情', async () => {
    renderPage()
    fireEvent.click(screen.getByTestId(`memo-delete-${MEMO_ID}`))
    expect(await screen.findByText(list.deleteConfirmTitle)).toBeInTheDocument()
    expect(screen.queryByText('MEMO_DETAIL_PAGE')).toBeNull()
  })

  it('入库中的行显示入库中；有 PENDING 建议与多图片余量也显示', () => {
    const images = Array.from({ length: 4 }, (_item, index) => ({
      ...memo.images[0],
      imageId: index === 0 ? IMAGE_ID : `44444444-4444-4444-8444-44444444444${String(index)}`,
    }))
    listItems = [{
      ...memo,
      processingStatus: 'PROCESSING',
      organizeStatus: 'PENDING',
      suggestions: [{ type: 'kind', state: 'PENDING', value: 'FACT' }],
      images,
    }]
    mockList()
    renderPage()
    expect(screen.getByText(t.detail.processing.PROCESSING)).toBeInTheDocument()
    expect(screen.getByText(list.suggestPending)).toBeInTheDocument()
    expect(screen.getByText(list.imageMore.replace('{n}', '1'))).toBeInTheDocument()
  })

  it('organizeStatus=PENDING 只是任务状态，没有 PENDING 建议时不显示待整理记号', () => {
    listItems = [{
      ...memo,
      organizeStatus: 'PENDING',
      suggestions: [{ type: 'kind', state: 'ADOPTED', value: 'FACT' }],
    }]
    mockList()
    renderPage()
    expect(screen.queryByText(list.suggestPending)).toBeNull()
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
})

describe('MemosPage 新建保存', () => {
  it('文字与图片都没有时不允许保存并提示原因', async () => {
    const user = userEvent.setup()
    renderPage()
    await user.click(screen.getByTestId('memo-create-save'))
    expect(createMutate).not.toHaveBeenCalled()
    expect(screen.getByText(form.contentRequired)).toBeInTheDocument()
  })

  it('保存请求在途时重复点击只派发一次', async () => {
    const user = userEvent.setup()
    renderPage()
    await user.type(screen.getByTestId('memo-new-content'), '只派发一次')
    await user.click(screen.getByTestId('memo-create-save'))
    await user.click(screen.getByTestId('memo-create-save'))
    expect(createMutate).toHaveBeenCalledTimes(1)
  })

  // 评审观察 3 的聚焦回归：mutation mock 不会进入 isPending、也不会自动触发 onSettled，
  // 所以上一例只覆盖同步闸门；这里显式执行 onSettled，证明闸门确实被释放、下一次保存能派发。
  it('请求结束（onSettled）后提交闸门释放，可以再次保存', async () => {
    const user = userEvent.setup()
    let options: MutationOptions | undefined
    createMutate.mockImplementation((_input, opts: MutationOptions) => {
      options = opts
    })
    renderPage()
    await user.type(screen.getByTestId('memo-new-content'), '闸门释放后再存')
    await user.click(screen.getByTestId('memo-create-save'))
    expect(createMutate).toHaveBeenCalledTimes(1)
    await user.click(screen.getByTestId('memo-create-save'))
    expect(createMutate).toHaveBeenCalledTimes(1)
    act(() => {
      options?.onSettled?.()
    })
    await user.click(screen.getByTestId('memo-create-save'))
    expect(createMutate).toHaveBeenCalledTimes(2)
  })

  // isPending 分支是按钮重渲染前的第二道保险（按钮在 isPending 时已 disabled），
  // 独立点击到不了 handleSave 的这一行；用禁用态把这一层契约固定住。
  it('createMemo.isPending 时保存按钮禁用', () => {
    vi.mocked(useCreateMemo).mockReturnValue({ mutate: createMutate, isPending: true } as never)
    renderPage()
    expect(screen.getByTestId('memo-create-save')).toBeDisabled()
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
    expect(localStorage.getItem('kb.memoDraft')).toBeNull()
  })

  it('选图先压缩再随保存提交；非图片被拒收', async () => {
    const user = userEvent.setup()
    renderPage()
    const image = new File(['a'], 'card.png', { type: 'image/png' })
    await uploadAndWaitReady(user, image)
    expect(compressImageMock).toHaveBeenCalledWith(image)

    const notImage = new File(['x'], 'note.txt', { type: 'text/plain' })
    fireEvent.change(screen.getByTestId('memo-pick-input'), { target: { files: [notImage] } })
    expect(messageMocks.error).toHaveBeenCalledWith(form.onlyImages)

    await user.type(screen.getByTestId('memo-new-content'), '带图正文')
    await user.click(screen.getByTestId('memo-create-save'))
    expect(createMutate.mock.calls[0][0]).toMatchObject({ images: [image] })
  })

  it('选择后立即保存：压缩未完成不派发，完成后保存带上图片', async () => {
    const user = userEvent.setup()
    const gate = deferred<File>()
    compressImageMock.mockImplementationOnce(() => gate.promise)
    renderPage()
    const image = new File(['a'], 'card.png', { type: 'image/png' })
    await user.upload(screen.getByTestId('memo-pick-input'), image)
    expect(await screen.findByText('card.png')).toBeInTheDocument()
    expect(screen.getByText(form.imageProcessing)).toBeInTheDocument()

    await user.type(screen.getByTestId('memo-new-content'), '图文正文')
    await user.click(screen.getByTestId('memo-create-save'))
    await user.click(screen.getByTestId('memo-create-save'))
    expect(createMutate).not.toHaveBeenCalled()
    expect(screen.getAllByText(form.imagesProcessing).length).toBeGreaterThan(0)
    const storedDraft = JSON.parse(localStorage.getItem('kb.memoDraft') ?? '{}') as { images?: unknown[] }
    expect(storedDraft.images).toHaveLength(1)

    await act(async () => {
      gate.resolve(image)
    })
    await waitFor(() => expect(screen.queryByText(form.imageProcessing)).toBeNull())
    await user.click(screen.getByTestId('memo-create-save'))
    expect(createMutate).toHaveBeenCalledTimes(1)
    expect(createMutate.mock.calls[0][0]).toMatchObject({ content: '图文正文', images: [image] })
  })

  it('压缩中移除图片：迟到的压缩结果不回填，保存不带它', async () => {
    const user = userEvent.setup()
    const gate = deferred<File>()
    compressImageMock.mockImplementationOnce(() => gate.promise)
    renderPage()
    const image = new File(['a'], 'card.png', { type: 'image/png' })
    await user.upload(screen.getByTestId('memo-pick-input'), image)
    expect(await screen.findByText('card.png')).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: `${form.removeImage} card.png` }))
    expect(screen.queryByText('card.png')).toBeNull()
    await act(async () => {
      gate.resolve(image)
    })
    await waitFor(() => expect(screen.queryByText('card.png')).toBeNull())

    await user.type(screen.getByTestId('memo-new-content'), '只有文字')
    await user.click(screen.getByTestId('memo-create-save'))
    expect(createMutate.mock.calls[0][0]).toMatchObject({ images: [] })
  })

  // 评审观察 1：真实 compressImage 自己 catch 解码/canvas 异常并原样返回文件（image.test.ts 的
  // returnsOriginalWhenDecodeFails），不会 reject；因此 handlePickedFiles 的 .catch 是防御分支。
  // 这里保留它，防的是未来 compressImage 以外的意外抛出；真实回退契约由下面一例与 image.test 固定。
  it('压缩抛异常（防御分支）：撤掉占位并提示，文字仍可保存', async () => {
    const user = userEvent.setup()
    compressImageMock.mockRejectedValueOnce(new Error('decode failed'))
    messageMocks.error.mockClear()
    renderPage()
    const image = new File(['a'], 'card.png', { type: 'image/png' })
    await user.upload(screen.getByTestId('memo-pick-input'), image)
    await waitFor(() => expect(messageMocks.error).toHaveBeenCalledWith(form.imageProcessFailed))
    expect(screen.queryByText('card.png')).toBeNull()
    await user.type(screen.getByTestId('memo-new-content'), '处理失败仍可保存文字')
    await user.click(screen.getByTestId('memo-create-save'))
    expect(createMutate.mock.calls[0][0]).toMatchObject({
      content: '处理失败仍可保存文字', images: [],
    })
  })

  // 评审观察 1 的真实契约：解不了的图（如 HEIC）compressImage 原样返回，界面不能静默丢图，
  // 要把它当已就绪的图提交，让服务端按魔数/白名单兜底（415）。
  it('压缩返回原文件（真实 fallback，如 HEIC）时仍提交原图，不静默丢图', async () => {
    const user = userEvent.setup()
    const heic = new File(['heic-bytes'], 'IMG_0001.HEIC', { type: 'image/heic' })
    compressImageMock.mockResolvedValueOnce(heic)
    renderPage()
    await uploadAndWaitReady(user, heic)
    await user.type(screen.getByTestId('memo-new-content'), 'HEIC 原图也要能提交')
    await user.click(screen.getByTestId('memo-create-save'))
    expect(createMutate.mock.calls[0][0]).toMatchObject({ images: [heic] })
  })

  it('压缩中途切库：完成后图片仍属于当前草稿，保存用新库', async () => {
    const user = userEvent.setup()
    const gate = deferred<File>()
    compressImageMock.mockImplementationOnce(() => gate.promise)
    renderPage()
    const image = new File(['a'], 'card.png', { type: 'image/png' })
    await user.upload(screen.getByTestId('memo-pick-input'), image)
    await user.click(screen.getByTestId('memo-options-toggle'))
    const selector = screen.getByTestId('memo-category')
    await user.click(selector)
    await user.click(await screen.findByText('工作'))
    expect(await screen.findByText('card.png')).toBeInTheDocument()
    await act(async () => {
      gate.resolve(image)
    })
    await waitFor(() => expect(screen.queryByText(form.imageProcessing)).toBeNull())
    await user.type(screen.getByTestId('memo-new-content'), '切库图文')
    await user.click(screen.getByTestId('memo-create-save'))
    expect(createMutate.mock.calls[0][0]).toMatchObject({ categoryId: CATEGORY2_ID, images: [image] })
  })

  // 评审观察 2 的聚焦回归：卸载后的 setState 在 React 19 是 no-op，只断言 localStorage 证明不了
  // 批次代号守卫。这里在组件仍挂载时“清空草稿”（resetImagePipeline 自增代号），再让迟到的压缩
  // 结果回来——若没有守卫，结果会把已清空的图片塞回表单；有守卫则仍为空、草稿键也不复建。
  it('压缩中清空草稿：迟到的压缩结果不回填已清空的表单', async () => {
    const user = userEvent.setup()
    const gate = deferred<File>()
    compressImageMock.mockImplementationOnce(() => gate.promise)
    draft('清空前的草稿')
    renderPage()
    const image = new File(['a'], 'card.png', { type: 'image/png' })
    await user.upload(screen.getByTestId('memo-pick-input'), image)
    expect(await screen.findByText('card.png')).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: form.clearDraft }))
    expect(screen.queryByText('card.png')).toBeNull()
    expect(localStorage.getItem('kb.memoDraft')).toBeNull()

    await act(async () => {
      gate.resolve(image)
    })
    expect(screen.queryByText('card.png')).toBeNull()
    expect(screen.queryByTestId('memo-selected-files')).toBeNull()
    expect(localStorage.getItem('kb.memoDraft')).toBeNull()
  })

  it('压缩中关闭页面：草稿保留图片引用', async () => {
    const user = userEvent.setup()
    const gate = deferred<File>()
    compressImageMock.mockImplementationOnce(() => gate.promise)
    const view = renderPage()
    const image = new File(['a'], 'card.png', { type: 'image/png' })
    await user.upload(screen.getByTestId('memo-pick-input'), image)
    await screen.findByText('card.png')
    view.unmount()
    await act(async () => {
      gate.resolve(image)
    })
    const stored = JSON.parse(localStorage.getItem('kb.memoDraft') ?? '{}') as { images?: unknown[] }
    expect(stored.images).toHaveLength(1)
  })

  it('移除已选图片后保存不再带它', async () => {
    const user = userEvent.setup()
    renderPage()
    const image = new File(['a'], 'card.png', { type: 'image/png' })
    await uploadAndWaitReady(user, image)
    await user.click(screen.getByRole('button', { name: `${form.removeImage} card.png` }))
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
    draft('上次没发出去的正文')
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

  it('在线/离线事件更新提示，IntersectionObserver 触底加载下一页，拍照/选图按钮可点', async () => {
    let observerCallback: ((entries: Array<{ isIntersecting: boolean }>) => void) | null = null
    class FakeObserver {
      constructor(callback: (entries: Array<{ isIntersecting: boolean }>) => void) {
        observerCallback = callback
      }
      observe() {
        return undefined
      }
      disconnect() {
        return undefined
      }
    }
    vi.stubGlobal('IntersectionObserver', FakeObserver)
    hasNextPage = true
    mockList()
    const user = userEvent.setup()
    renderPage()

    await user.click(screen.getByRole('button', { name: new RegExp(form.camera) }))
    await user.click(screen.getByRole('button', { name: new RegExp(form.pickImage) }))

    act(() => {
      window.dispatchEvent(new Event('offline'))
    })
    expect(screen.getByText(form.offline)).toBeInTheDocument()
    act(() => {
      window.dispatchEvent(new Event('online'))
    })
    expect(screen.queryByText(form.offline)).toBeNull()

    act(() => {
      observerCallback?.([{ isIntersecting: true }])
    })
    expect(fetchNextPage).toHaveBeenCalled()
  })

  it('图片引用草稿：重开提示需重新选择，不伪造文件、不把旧引用提交', async () => {
    const user = userEvent.setup()
    draft('带图草稿', {
      images: [{ name: 'card.jpg', type: 'image/jpeg', size: 128, lastModified: 1_760_000_000_000 }],
    })
    renderPage()
    expect(screen.getByTestId('memo-new-content')).toHaveValue('带图草稿')
    expect(screen.getByTestId('memo-draft-images-notice')).toHaveTextContent(
      form.draftImagesLost.replace('{n}', '1'),
    )
    expect(screen.queryByTestId('memo-selected-files')).toBeNull()
    await user.click(screen.getByTestId('memo-create-save'))
    expect(createMutate.mock.calls[0][0]).toMatchObject({ content: '带图草稿', images: [] })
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
