import { act, fireEvent, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it, vi, beforeEach, afterEach } from 'vitest'
import { Route, Routes } from 'react-router'
import { MESSAGES } from '@/i18n/zh-CN'
import { ApiError } from '@/shared/api/client'
import { formatBeijingDateTime } from '@/shared/format/time'
import { renderWithProviders } from '@/test/utils'
import MemoDetailPage from './MemoDetailPage'
import {
  useAdoptMemoSuggestion,
  useAppendMemoImages,
  useDeleteMemo,
  useDeleteMemoImage,
  useIgnoreMemoSuggestion,
  useInvalidateMemo,
  useMemoDetail,
  useMemos,
  useRetryMemoImageRecognition,
  useRetryMemoIngest,
  useSetMemoValidity,
  useSupersedeMemo,
  useUnsupersedeMemo,
  useUpdateMemo,
  useUpdateMemoImageText,
} from '@/features/memo/hooks'

const messageMocks = vi.hoisted(() => ({ success: vi.fn(), error: vi.fn(), info: vi.fn(), warning: vi.fn() }))

vi.mock('antd', async (importOriginal) => {
  const actual = await importOriginal<Record<string, unknown>>()
  return { ...actual, message: messageMocks }
})

vi.mock('@/features/memo/hooks', () => ({
  useMemoDetail: vi.fn(),
  useUpdateMemo: vi.fn(),
  useInvalidateMemo: vi.fn(),
  useSetMemoValidity: vi.fn(),
  useSupersedeMemo: vi.fn(),
  useUnsupersedeMemo: vi.fn(),
  useAppendMemoImages: vi.fn(),
  useDeleteMemoImage: vi.fn(),
  useRetryMemoIngest: vi.fn(),
  useDeleteMemo: vi.fn(),
  useMemos: vi.fn(),
  useAdoptMemoSuggestion: vi.fn(),
  useIgnoreMemoSuggestion: vi.fn(),
  useUpdateMemoImageText: vi.fn(),
  useRetryMemoImageRecognition: vi.fn(),
}))

vi.mock('@/features/memo/image', () => ({
  compressImage: vi.fn(async (file: File) => file),
}))

const t = MESSAGES.memo.detail

const MEMO_ID = '11111111-1111-4111-8111-111111111111'
const IMAGE_ID = '33333333-3333-4333-8333-333333333333'
const CATEGORY_ID = '22222222-2222-4222-8222-222222222222'
const CANDIDATE_ID = '55555555-5555-4555-8555-555555555555'

const image = {
  imageId: IMAGE_ID,
  seq: 1,
  mimeType: 'image/jpeg',
  byteSize: 128,
  recState: 'PENDING',
  recText: null,
  recEdited: false,
}

const memo = {
  id: MEMO_ID,
  categoryId: CATEGORY_ID,
  categoryName: '备忘',
  content: '编辑前的正文',
  recordedAt: '2026-12-01T00:00:00Z',
  updatedAt: '2026-12-01T00:00:00Z',
  version: 3,
  kind: 'EVENT',
  validFrom: '2026-11-30T16:00:00Z',
  validUntil: '2026-12-31T15:59:59Z',
  occurredAt: '2026-10-09T16:00:00Z',
  supersededBy: null,
  supersededAt: null,
  validity: 'VALID' as const,
  processingStatus: 'READY',
  errorCode: null,
  errorMessage: null,
  chunkCount: 1,
  organizeStatus: 'NONE',
  suggestions: [],
  images: [image],
}

const candidate = {
  ...memo,
  id: CANDIDATE_ID,
  content: '候选备忘正文，用来展示取代目标',
  version: 0,
}

type MutationOptions = {
  onSuccess?: (value?: unknown) => void
  onError?: (error: unknown) => void
}

function mutation(mutate: ReturnType<typeof vi.fn> = vi.fn()) {
  return { mutate, isPending: false }
}

function renderDetail() {
  return renderWithProviders(
    <Routes>
      <Route path="/memos" element={<div>MEMO_LIST_PAGE</div>} />
      <Route path="/memos/:id" element={<MemoDetailPage />} />
    </Routes>,
    { initialEntries: [`/memos/${MEMO_ID}`] },
  )
}

let updateMutate: ReturnType<typeof vi.fn>
let invalidateMutate: ReturnType<typeof vi.fn>
let setValidityMutate: ReturnType<typeof vi.fn>
let supersedeMutate: ReturnType<typeof vi.fn>
let unsupersedeMutate: ReturnType<typeof vi.fn>
let appendMutate: ReturnType<typeof vi.fn>
let deleteImageMutate: ReturnType<typeof vi.fn>
let updateImageTextMutate: ReturnType<typeof vi.fn>
let retryImageRecognitionMutate: ReturnType<typeof vi.fn>
let retryMutate: ReturnType<typeof vi.fn>
let deleteMutate: ReturnType<typeof vi.fn>
let adoptSuggestionMutate: ReturnType<typeof vi.fn>
let ignoreSuggestionMutate: ReturnType<typeof vi.fn>
let refetch: ReturnType<typeof vi.fn>

beforeEach(() => {
  vi.clearAllMocks()
  updateMutate = vi.fn()
  invalidateMutate = vi.fn()
  setValidityMutate = vi.fn()
  supersedeMutate = vi.fn()
  unsupersedeMutate = vi.fn()
  appendMutate = vi.fn()
  deleteImageMutate = vi.fn()
  updateImageTextMutate = vi.fn()
  retryImageRecognitionMutate = vi.fn()
  retryMutate = vi.fn()
  deleteMutate = vi.fn()
  adoptSuggestionMutate = vi.fn()
  ignoreSuggestionMutate = vi.fn()
  refetch = vi.fn()

  vi.mocked(useMemoDetail).mockReturnValue({
    data: memo, isLoading: false, isError: false, error: null, refetch,
  } as never)
  vi.mocked(useUpdateMemo).mockReturnValue(mutation(updateMutate) as never)
  vi.mocked(useInvalidateMemo).mockReturnValue(mutation(invalidateMutate) as never)
  vi.mocked(useSetMemoValidity).mockReturnValue(mutation(setValidityMutate) as never)
  vi.mocked(useSupersedeMemo).mockReturnValue(mutation(supersedeMutate) as never)
  vi.mocked(useUnsupersedeMemo).mockReturnValue(mutation(unsupersedeMutate) as never)
  vi.mocked(useAppendMemoImages).mockReturnValue(mutation(appendMutate) as never)
  vi.mocked(useDeleteMemoImage).mockReturnValue(mutation(deleteImageMutate) as never)
  vi.mocked(useUpdateMemoImageText).mockReturnValue(mutation(updateImageTextMutate) as never)
  vi.mocked(useRetryMemoImageRecognition).mockReturnValue(
    mutation(retryImageRecognitionMutate) as never,
  )
  vi.mocked(useRetryMemoIngest).mockReturnValue(mutation(retryMutate) as never)
  vi.mocked(useDeleteMemo).mockReturnValue(mutation(deleteMutate) as never)
  vi.mocked(useAdoptMemoSuggestion).mockReturnValue(mutation(adoptSuggestionMutate) as never)
  vi.mocked(useIgnoreMemoSuggestion).mockReturnValue(mutation(ignoreSuggestionMutate) as never)
  vi.mocked(useMemos).mockReturnValue({
    data: { items: [candidate], total: 1, page: 1, limit: 100 },
    isLoading: false,
    isError: false,
    refetch: vi.fn(),
  } as never)
})

afterEach(() => {
  vi.useRealTimers()
})

describe('MemoDetailPage 读取与展示', () => {
  it('加载时显示骨架屏', () => {
    vi.mocked(useMemoDetail).mockReturnValue({
      data: undefined, isLoading: true, isError: false, error: null, refetch,
    } as never)
    const { container } = renderDetail()
    expect(container.querySelector('.ant-skeleton')).not.toBeNull()
  })

  it('缺少编号时显示不存在', () => {
    renderWithProviders(<MemoDetailPage />, { initialEntries: ['/'] })
    expect(screen.getByText(t.notFound)).toBeInTheDocument()
  })

  it('404 显示不存在并可返回列表', async () => {
    const user = userEvent.setup()
    vi.mocked(useMemoDetail).mockReturnValue({
      data: undefined,
      isLoading: false,
      isError: true,
      error: new ApiError(404, 'NOT_FOUND', '不存在', null, null),
      refetch,
    } as never)
    renderDetail()
    expect(screen.getByText(t.notFound)).toBeInTheDocument()
    const backButtons = screen.getAllByRole('button', { name: t.back })
    await user.click(backButtons[backButtons.length - 1])
    expect(screen.getByText('MEMO_LIST_PAGE')).toBeInTheDocument()
  })

  it('接口失败显示错误并可重试', async () => {
    const user = userEvent.setup()
    vi.mocked(useMemoDetail).mockReturnValue({
      data: undefined, isLoading: false, isError: true, error: new Error('boom'), refetch,
    } as never)
    renderDetail()
    expect(screen.getByText(t.loadFailed)).toBeInTheDocument()
    expect(screen.getByText('boom')).toBeInTheDocument()
    await user.click(screen.getByRole('button', { name: /重\s*试/ }))
    expect(refetch).toHaveBeenCalledTimes(1)
  })

  it('无数据且未报错时不渲染正文', () => {
    vi.mocked(useMemoDetail).mockReturnValue({
      data: undefined, isLoading: false, isError: false, error: null, refetch,
    } as never)
    renderDetail()
    expect(screen.queryByText(t.heading)).toBeNull()
  })

  it('展示正文、所属库、类别、时间、状态与图片', () => {
    renderDetail()
    expect(screen.getByText(t.heading)).toBeInTheDocument()
    expect(screen.getByText(memo.content)).toBeInTheDocument()
    expect(screen.getByText(memo.categoryName)).toBeInTheDocument()
    expect(screen.getByText('事件')).toBeInTheDocument()
    expect(screen.getByText(formatBeijingDateTime(memo.validFrom) ?? '')).toBeInTheDocument()
    expect(screen.getByText(formatBeijingDateTime(memo.validUntil) ?? '')).toBeInTheDocument()
    expect(screen.getByText(formatBeijingDateTime(memo.occurredAt) ?? '')).toBeInTheDocument()
    expect(screen.getByText(MESSAGES.memo.validity.VALID)).toBeInTheDocument()
    expect(screen.getByText(t.processing.READY)).toBeInTheDocument()
    const rendered = screen.getByRole('img', { name: /备忘图片 1/ })
    expect(rendered).toHaveAttribute('src', `/api/v1/memos/${MEMO_ID}/images/${IMAGE_ID}`)
  })

  it('空正文、空类别、空发生日期与无图片都有占位', () => {
    vi.mocked(useMemoDetail).mockReturnValue({
      data: { ...memo, content: '', kind: null, occurredAt: null, validFrom: null, images: [] },
      isLoading: false,
      isError: false,
      error: null,
      refetch,
    } as never)
    renderDetail()
    expect(screen.getByText(t.emptyContent)).toBeInTheDocument()
    expect(screen.getAllByText(t.kindEmpty).length).toBeGreaterThan(0)
    expect(screen.getByText(t.unknownOccurredAt)).toBeInTheDocument()
    expect(screen.getAllByText(t.notSet).length).toBeGreaterThan(0)
    expect(screen.getByText(t.noImages)).toBeInTheDocument()
  })

  it('图片坏掉时显示占位，识别文字标 AI', () => {
    vi.mocked(useMemoDetail).mockReturnValue({
      data: { ...memo, images: [{ ...image, recText: '名片上写着李工' }] },
      isLoading: false,
      isError: false,
      error: null,
      refetch,
    } as never)
    renderDetail()
    expect(screen.getByText(`${t.aiText}：名片上写着李工`)).toBeInTheDocument()
    fireEvent.error(screen.getByRole('img', { name: /备忘图片 1/ }))
    expect(screen.getByText(t.imageBroken)).toBeInTheDocument()
  })

  it('识别中的图片显示识别中而不是未识别', () => {
    renderDetail()
    expect(screen.getByText(t.imageRecognizing)).toBeInTheDocument()
    expect(screen.queryByText(t.imageUnrecognized)).not.toBeInTheDocument()
  })

  it('识别失败显示未识别提示与重试入口', () => {
    vi.mocked(useMemoDetail).mockReturnValue({
      data: { ...memo, images: [{ ...image, recState: 'FAILED', recError: '上游超时' }] },
      isLoading: false,
      isError: false,
      error: null,
      refetch,
    } as never)
    renderDetail()
    expect(screen.getByText(t.imageUnrecognized)).toBeInTheDocument()
    expect(screen.getByText('上游超时')).toBeInTheDocument()
    expect(screen.getByTestId('memo-image-retry')).toBeInTheDocument()
  })

  it('识别的文字标 AI 与已修改，改文字调用新接口', async () => {
    vi.mocked(useMemoDetail).mockReturnValue({
      data: {
        ...memo,
        images: [{
          ...image, recState: 'DONE', recText: '名片：李工', recEdited: true,
        }],
      },
      isLoading: false,
      isError: false,
      error: null,
      refetch,
    } as never)
    const user = userEvent.setup()
    renderDetail()
    expect(screen.getByText(`${t.aiText}：名片：李工`)).toBeInTheDocument()
    expect(screen.getByText(t.imageEdited)).toBeInTheDocument()
    await user.click(screen.getByTestId(`memo-image-edit-text-${IMAGE_ID}`))
    fireEvent.change(screen.getByTestId(`memo-image-text-input-${IMAGE_ID}`), {
      target: { value: '名片：王工' },
    })
    await user.click(screen.getByTestId(`memo-image-text-save-${IMAGE_ID}`))
    expect(updateImageTextMutate).toHaveBeenCalledWith(
      { id: MEMO_ID, imageId: IMAGE_ID, text: '名片：王工' },
      expect.anything(),
    )
  })

  it('被取代时给出去向链接和撤销入口', () => {
    vi.mocked(useMemoDetail).mockReturnValue({
      data: { ...memo, validity: 'SUPERSEDED', supersededBy: CANDIDATE_ID },
      isLoading: false,
      isError: false,
      error: null,
      refetch,
    } as never)
    renderDetail()
    expect(screen.getByText(t.supersededByLink)).toBeInTheDocument()
    expect(screen.getByRole('button', { name: t.unsupersede })).toBeInTheDocument()
  })

  it('入库失败显示原因并可重试', async () => {
    const user = userEvent.setup()
    vi.mocked(useMemoDetail).mockReturnValue({
      data: { ...memo, processingStatus: 'FAILED', errorMessage: '向量服务超时' },
      isLoading: false,
      isError: false,
      error: null,
      refetch,
    } as never)
    retryMutate.mockImplementation((_id, options: MutationOptions) => options.onSuccess?.())
    renderDetail()
    expect(screen.getByText('向量服务超时')).toBeInTheDocument()
    await user.click(screen.getByTestId('memo-retry-ingest'))
    expect(retryMutate).toHaveBeenCalledWith(MEMO_ID, expect.anything())
    expect(messageMocks.success).toHaveBeenCalledWith(t.retryIngest)
  })

  it('入库中显示入库中', () => {
    vi.mocked(useMemoDetail).mockReturnValue({
      data: { ...memo, processingStatus: 'PENDING' },
      isLoading: false,
      isError: false,
      error: null,
      refetch,
    } as never)
    renderDetail()
    expect(screen.getAllByText(t.processing.PENDING).length).toBeGreaterThan(0)
  })
})

describe('MemoDetailPage 修改', () => {
  it('保存带版本号并原样带回未编辑字段', async () => {
    const user = userEvent.setup()
    updateMutate.mockImplementation((_args, options: MutationOptions) => options.onSuccess?.())
    renderDetail()
    await user.click(screen.getByTestId('memo-edit'))
    const textarea = screen.getByTestId('memo-detail-content')
    await user.clear(textarea)
    await user.type(textarea, '编辑后的正文')
    await user.click(screen.getByTestId('memo-save'))

    expect(updateMutate).toHaveBeenCalledTimes(1)
    const saved = updateMutate.mock.calls[0][0]
    expect(saved).toMatchObject({
      id: MEMO_ID,
      version: 3,
      content: '编辑后的正文',
      kind: 'EVENT',
    })
    // ISO 回填：编辑框写北京时间字面量，保存后仍是同一时刻（无日期/时区移动）。
    expect(saved.validFrom.endsWith('+08:00')).toBe(true)
    expect(new Date(saved.validFrom).toISOString()).toBe(new Date(memo.validFrom).toISOString())
    expect(new Date(saved.validUntil).toISOString()).toBe(new Date(memo.validUntil).toISOString())
    expect(new Date(saved.occurredAt).toISOString()).toBe(new Date(memo.occurredAt).toISOString())
    expect(messageMocks.success).toHaveBeenCalledWith(t.saved)
    expect(screen.getByTestId('memo-edit')).toBeInTheDocument()
  })

  it('编辑框回填北京时间，日期输入可改写并原样提交', async () => {
    const user = userEvent.setup()
    renderDetail()
    await user.click(screen.getByTestId('memo-edit'))
    expect(screen.getByTestId('memo-valid-from')).toHaveValue('2026-12-01T00:00:00+08:00')
    expect(screen.getByTestId('memo-valid-until')).toHaveValue('2026-12-31T23:59:59+08:00')
    expect(screen.getByTestId('memo-occurred-at')).toHaveValue('2026-10-10T00:00:00+08:00')

    await user.clear(screen.getByTestId('memo-valid-from'))
    await user.type(screen.getByTestId('memo-valid-from'), '2026-12-05')
    await user.click(screen.getByTestId('memo-save'))
    expect(updateMutate.mock.calls[0][0]).toMatchObject({ validFrom: '2026-12-05' })
  })

  it('编辑中缓存刷新不覆盖草稿，保存仍用进入编辑时的版本并得到 409', async () => {
    const user = userEvent.setup()
    let current = memo
    vi.mocked(useMemoDetail).mockImplementation(() => ({
      data: current, isLoading: false, isError: false, error: null, refetch,
    }) as never)
    updateMutate.mockImplementation((_args, options: MutationOptions) => {
      options.onError?.(new ApiError(409, 'MEMO_VERSION_CONFLICT', 'conflict', null, null))
    })
    renderDetail()
    await user.click(screen.getByTestId('memo-edit'))
    await user.type(screen.getByTestId('memo-detail-content'), '（本地草稿）')

    // 模拟后台轮询/重取把查询缓存换成别处保存后的 v4；本地草稿与旧版本快照必须保留。
    current = { ...memo, version: 4, content: '服务器上别处保存的新正文' }
    await user.type(screen.getByTestId('memo-detail-content'), '！')
    await user.click(screen.getByTestId('memo-save'))

    const saved = updateMutate.mock.calls[0][0]
    expect(saved).toMatchObject({ version: 3, content: '编辑前的正文（本地草稿）！' })
    expect(screen.getByText(t.conflict)).toBeInTheDocument()

    // 冲突后刷新详情/重新进入编辑，版本快照更新到 v4。
    await user.click(screen.getByRole('button', { name: /刷新详情/ }))
    expect(refetch).toHaveBeenCalled()
    await user.click(screen.getByTestId('memo-edit'))
    await user.click(screen.getByTestId('memo-save'))
    expect(updateMutate.mock.calls[1][0]).toMatchObject({ version: 4 })
  })

  it('取消修改不发请求', async () => {
    const user = userEvent.setup()
    renderDetail()
    await user.click(screen.getByTestId('memo-edit'))
    await user.click(screen.getByTestId('memo-cancel'))
    expect(updateMutate).not.toHaveBeenCalled()
  })

  it('清空可选字段时传 null', async () => {
    const user = userEvent.setup()
    renderDetail()
    await user.click(screen.getByTestId('memo-edit'))
    await user.clear(screen.getByTestId('memo-valid-from'))
    await user.clear(screen.getByTestId('memo-valid-until'))
    await user.clear(screen.getByTestId('memo-occurred-at'))
    await user.click(screen.getByTestId('memo-save'))
    expect(updateMutate.mock.calls[0][0]).toMatchObject({
      validFrom: null, validUntil: null, occurredAt: null,
    })
  })

  it('409 显示冲突原文且不退出编辑', async () => {
    const user = userEvent.setup()
    updateMutate.mockImplementation((_args, options: MutationOptions) => {
      options.onError?.(new ApiError(409, 'MEMO_VERSION_CONFLICT', 'conflict', null, null))
    })
    renderDetail()
    await user.click(screen.getByTestId('memo-edit'))
    await user.click(screen.getByTestId('memo-save'))
    expect(screen.getByText(t.conflict)).toBeInTheDocument()
    expect(screen.getByTestId('memo-save')).toBeInTheDocument()
  })

  it('400 把 details 按字段内联展示', async () => {
    const user = userEvent.setup()
    updateMutate.mockImplementation((_args, options: MutationOptions) => {
      options.onError?.(new ApiError(400, 'VALIDATION_FAILED', '请求参数不合法', [
        { field: 'content', message: '正文最长 4000 字符' },
        { field: 'validFrom', message: '时间写法不合法' },
      ], null))
    })
    renderDetail()
    await user.click(screen.getByTestId('memo-edit'))
    await user.click(screen.getByTestId('memo-save'))
    expect(screen.getByText('正文最长 4000 字符')).toBeInTheDocument()
    expect(screen.getByText('时间写法不合法')).toBeInTheDocument()
  })

  it('其他保存错误走提示', async () => {
    const user = userEvent.setup()
    updateMutate.mockImplementation((_args, options: MutationOptions) => {
      options.onError?.(new Error('network'))
    })
    renderDetail()
    await user.click(screen.getByTestId('memo-edit'))
    await user.click(screen.getByTestId('memo-save'))
    expect(messageMocks.error).toHaveBeenCalledWith(t.actionFailed)
  })
})

describe('MemoDetailPage 有效期与取代', () => {
  it('标失效调用失效接口', async () => {
    const user = userEvent.setup()
    invalidateMutate.mockImplementation((_id, options: MutationOptions) => options.onSuccess?.())
    renderDetail()
    await user.click(screen.getByTestId('memo-invalidate'))
    expect(invalidateMutate).toHaveBeenCalledWith(MEMO_ID, expect.anything())
    expect(messageMocks.success).toHaveBeenCalledWith(t.invalidated)
  })

  it('恢复清空有效期至并保留生效时间', async () => {
    const user = userEvent.setup()
    vi.mocked(useMemoDetail).mockReturnValue({
      data: { ...memo, validity: 'EXPIRED' },
      isLoading: false,
      isError: false,
      error: null,
      refetch,
    } as never)
    setValidityMutate.mockImplementation((_args, options: MutationOptions) => options.onSuccess?.())
    renderDetail()
    await user.click(screen.getByTestId('memo-restore'))
    expect(setValidityMutate).toHaveBeenCalledWith({
      id: MEMO_ID,
      input: { validFrom: memo.validFrom, validUntil: null },
    }, expect.anything())
    expect(messageMocks.success).toHaveBeenCalledWith(t.restored)
  })

  it('撤销取代调用撤销接口', async () => {
    const user = userEvent.setup()
    vi.mocked(useMemoDetail).mockReturnValue({
      data: { ...memo, validity: 'SUPERSEDED', supersededBy: CANDIDATE_ID },
      isLoading: false,
      isError: false,
      error: null,
      refetch,
    } as never)
    unsupersedeMutate.mockImplementation((_id, options: MutationOptions) => options.onSuccess?.())
    renderDetail()
    await user.click(screen.getByTestId('memo-unsupersede'))
    expect(unsupersedeMutate).toHaveBeenCalledWith(MEMO_ID, expect.anything())
    expect(messageMocks.success).toHaveBeenCalledWith(t.unsuperseded)
  })

  it('取代弹层先展示目标正文，确认后提交目标编号', async () => {
    const user = userEvent.setup()
    supersedeMutate.mockImplementation((_args, options: MutationOptions) => options.onSuccess?.())
    renderDetail()
    await user.click(screen.getByTestId('memo-supersede'))
    await user.click(screen.getByTestId('memo-supersede-select'))
    await user.click(await screen.findByText(/候选备忘正文/))
    expect(screen.getByText(t.supersedePreview)).toBeInTheDocument()
    expect(screen.getAllByText(new RegExp(candidate.content)).length).toBeGreaterThan(0)
    await user.click(screen.getByTestId('memo-supersede-confirm'))
    expect(supersedeMutate).toHaveBeenCalledWith({ id: MEMO_ID, byMemoId: CANDIDATE_ID }, expect.anything())
    expect(messageMocks.success).toHaveBeenCalledWith(t.superseded)
  })

  it('没有候选时提示', async () => {
    const user = userEvent.setup()
    vi.mocked(useMemos).mockReturnValue({
      data: { items: [memo], total: 1, page: 1, limit: 100 },
      isLoading: false,
      isError: false,
      refetch: vi.fn(),
    } as never)
    renderDetail()
    await user.click(screen.getByTestId('memo-supersede'))
    expect(screen.getByText(t.supersedeNoCandidates)).toBeInTheDocument()
  })

  it('候选加载失败可重试', async () => {
    const user = userEvent.setup()
    const candidatesRefetch = vi.fn()
    vi.mocked(useMemos).mockReturnValue({
      data: undefined, isLoading: false, isError: true, refetch: candidatesRefetch,
    } as never)
    renderDetail()
    await user.click(screen.getByTestId('memo-supersede'))
    await user.click(screen.getByRole('button', { name: /重\s*试/ }))
    expect(candidatesRefetch).toHaveBeenCalled()
  })

  it('取代冲突与循环错误显示在弹层里', async () => {
    const user = userEvent.setup()
    supersedeMutate.mockImplementation((_args, options: MutationOptions) => {
      options.onError?.(new ApiError(409, 'MEMO_SUPERSEDE_CONFLICT', 'conflict', null, null))
    })
    renderDetail()
    await user.click(screen.getByTestId('memo-supersede'))
    await user.click(screen.getByTestId('memo-supersede-select'))
    await user.click(await screen.findByText(/候选备忘正文/))
    await user.click(screen.getByTestId('memo-supersede-confirm'))
    expect(screen.getByText(t.supersedeConflict)).toBeInTheDocument()
  })
})

describe('MemoDetailPage 图片', () => {
  it('追加图片会先压缩再上传', async () => {
    const user = userEvent.setup()
    appendMutate.mockImplementation((_args, options: MutationOptions) => options.onSuccess?.())
    renderDetail()
    await user.click(screen.getByTestId('memo-edit'))
    const file = new File(['raw'], 'photo.png', { type: 'image/png' })
    await user.upload(screen.getByTestId('memo-image-input'), file)
    await waitFor(() => expect(appendMutate).toHaveBeenCalledTimes(1))
    expect(appendMutate.mock.calls[0][0]).toMatchObject({ id: MEMO_ID, files: [file] })
    expect(messageMocks.success).toHaveBeenCalledWith(t.imageAdded)
  })

  it('删除图片调用删除接口', async () => {
    const user = userEvent.setup()
    deleteImageMutate.mockImplementation((_args, options: MutationOptions) => options.onSuccess?.())
    renderDetail()
    await user.click(screen.getByTestId('memo-edit'))
    await user.click(screen.getByRole('button', { name: t.removeImage }))
    const confirmButtons = await screen.findAllByRole('button', { name: t.removeImage })
    await user.click(confirmButtons[confirmButtons.length - 1])
    expect(deleteImageMutate).toHaveBeenCalledWith({ id: MEMO_ID, imageId: IMAGE_ID }, expect.anything())
    expect(messageMocks.success).toHaveBeenCalledWith(t.imageDeleted)
  })

  it('图片错误码映射成可读提示', async () => {
    const user = userEvent.setup()
    appendMutate.mockImplementation((_args, options: MutationOptions) => {
      options.onError?.(new ApiError(413, 'FILE_TOO_LARGE', 'too large', null, null))
    })
    renderDetail()
    await user.click(screen.getByTestId('memo-edit'))
    await user.upload(screen.getByTestId('memo-image-input'), new File(['x'], 'x.jpg', { type: 'image/jpeg' }))
    await waitFor(() => expect(messageMocks.error).toHaveBeenCalledWith(t.imageErrors.FILE_TOO_LARGE))
  })
})

describe('MemoDetailPage 删除 5 秒撤销', () => {
  function confirmDelete() {
    fireEvent.click(screen.getByTestId('memo-delete'))
    fireEvent.click(screen.getByRole('button', { name: /永久删除/ }))
  }

  it('确认后 5 秒内不发 DELETE，点撤销什么都不发生', () => {
    vi.useFakeTimers()
    renderDetail()
    confirmDelete()
    expect(deleteMutate).not.toHaveBeenCalled()
    expect(screen.getByText(t.deleteUndoBar)).toBeInTheDocument()
    fireEvent.click(screen.getByTestId('memo-undo'))
    act(() => {
      vi.advanceTimersByTime(5000)
    })
    expect(deleteMutate).not.toHaveBeenCalled()
    expect(screen.getByTestId('memo-edit')).toBeInTheDocument()
  })

  it('5 秒到点才发唯一一次 DELETE，成功后回列表', () => {
    vi.useFakeTimers()
    deleteMutate.mockImplementation((_id, options: MutationOptions) => options.onSuccess?.())
    renderDetail()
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
    expect(screen.getByText('MEMO_LIST_PAGE')).toBeInTheDocument()
  })

  it('5 秒内卸载页面不发 DELETE', () => {
    vi.useFakeTimers()
    const view = renderDetail()
    confirmDelete()
    view.unmount()
    act(() => {
      vi.advanceTimersByTime(5000)
    })
    expect(deleteMutate).not.toHaveBeenCalled()
  })

  it('删除失败给出提示', () => {
    vi.useFakeTimers()
    deleteMutate.mockImplementation((_id, options: MutationOptions) => options.onError?.(new Error('boom')))
    renderDetail()
    confirmDelete()
    act(() => {
      vi.advanceTimersByTime(5000)
    })
    expect(messageMocks.error).toHaveBeenCalledWith(t.deleteFailed)
  })

  it('404 删除视为已删除并回列表', () => {
    vi.useFakeTimers()
    deleteMutate.mockImplementation((_id, options: MutationOptions) => {
      options.onError?.(new ApiError(404, 'NOT_FOUND', 'gone', null, null))
    })
    renderDetail()
    confirmDelete()
    act(() => {
      vi.advanceTimersByTime(5000)
    })
    expect(messageMocks.info).toHaveBeenCalledWith(t.deleted)
    expect(screen.getByText('MEMO_LIST_PAGE')).toBeInTheDocument()
  })
})

describe('MemoDetailPage 返回入口', () => {
  it('返回按钮回到 /memos 备忘列表', async () => {
    const user = userEvent.setup()
    renderDetail()
    await user.click(screen.getByRole('button', { name: /返回备忘/ }))
    expect(screen.getByText('MEMO_LIST_PAGE')).toBeInTheDocument()
  })

  it('内容区限宽 720px 且宽度 100%', () => {
    const { container } = renderDetail()
    const wrapper = container.querySelector('div[style*="max-width"]')
    expect(wrapper).not.toBeNull()
    expect((wrapper as HTMLElement).style.maxWidth).toBe('720px')
    expect((wrapper as HTMLElement).style.width).toBe('100%')
  })
})

describe('MemoDetailPage 整理建议', () => {
  const suggestionItems = [
    { type: 'kind', state: 'PENDING', value: 'FACT' },
    {
      type: 'validity',
      state: 'PENDING',
      validFrom: null,
      validUntil: '2026-12-31T15:59:59Z',
      evidence: '月底前给答复',
    },
    {
      type: 'supersede',
      state: 'PENDING',
      targetMemoId: CANDIDATE_ID,
      targetPreview: '候选备忘正文，用来展示取代目标',
      reason: '写的是同一个人',
    },
  ]

  function renderWithSuggestions(extra: Record<string, unknown> = {}) {
    vi.mocked(useMemoDetail).mockReturnValue({
      data: { ...memo, organizeStatus: 'SUCCEEDED', suggestions: suggestionItems, ...extra },
      isLoading: false,
      isError: false,
      error: null,
      refetch,
    } as never)
    return renderDetail()
  }

  it('展示类别、期限依据原文与取代目标正文', () => {
    renderWithSuggestions()
    expect(screen.getByText(t.suggestions.title)).toBeInTheDocument()
    expect(screen.getByText(t.suggestions.kindValue.replace('{kind}', '事实'))).toBeInTheDocument()
    expect(screen.getByText(`${t.suggestions.evidence}：月底前给答复`)).toBeInTheDocument()
    expect(screen.getByText(`${t.suggestions.target}：候选备忘正文，用来展示取代目标`)).toBeInTheDocument()
    expect(screen.getByText(`${t.suggestions.reason}：写的是同一个人`)).toBeInTheDocument()
  })

  it('采纳与忽略分别调用接口并提示成功', async () => {
    const user = userEvent.setup()
    adoptSuggestionMutate.mockImplementation((_args, options: MutationOptions) => options.onSuccess?.())
    ignoreSuggestionMutate.mockImplementation((_args, options: MutationOptions) => options.onSuccess?.())
    renderWithSuggestions()

    await user.click(screen.getByTestId('memo-suggestion-adopt-kind'))
    expect(adoptSuggestionMutate).toHaveBeenCalledWith(
      { id: MEMO_ID, type: 'kind' }, expect.anything(),
    )
    expect(messageMocks.success).toHaveBeenCalledWith(t.suggestions.adoptSuccess)

    await user.click(screen.getByTestId('memo-suggestion-ignore-validity'))
    expect(ignoreSuggestionMutate).toHaveBeenCalledWith(
      { id: MEMO_ID, type: 'validity' }, expect.anything(),
    )
    expect(messageMocks.success).toHaveBeenCalledWith(t.suggestions.ignoreSuccess)
  })

  it('采纳取代冲突显示目标被删除/取代的可读文案，建议保持待处理', async () => {
    const user = userEvent.setup()
    adoptSuggestionMutate.mockImplementation((_args, options: MutationOptions) => {
      options.onError?.(new ApiError(409, 'MEMO_SUPERSEDE_CONFLICT', 'conflict', null, null))
    })
    renderWithSuggestions()
    await user.click(screen.getByTestId('memo-suggestion-adopt-supersede'))
    expect(screen.getByText(t.suggestions.supersedeConflict)).toBeInTheDocument()
    expect(screen.getByTestId('memo-suggestion-supersede')).toBeInTheDocument()
    expect(refetch).toHaveBeenCalled()
  })

  it('已处理过的建议冲突显示通用冲突文案', async () => {
    const user = userEvent.setup()
    adoptSuggestionMutate.mockImplementation((_args, options: MutationOptions) => {
      options.onError?.(new ApiError(409, 'MEMO_SUGGESTION_CONFLICT', 'conflict', null, null))
    })
    renderWithSuggestions()
    await user.click(screen.getByTestId('memo-suggestion-adopt-kind'))
    expect(screen.getByText(t.suggestions.conflict)).toBeInTheDocument()
  })

  it('其他失败显示通用文案', async () => {
    const user = userEvent.setup()
    ignoreSuggestionMutate.mockImplementation((_args, options: MutationOptions) => {
      options.onError?.(new Error('boom'))
    })
    renderWithSuggestions()
    await user.click(screen.getByTestId('memo-suggestion-ignore-kind'))
    expect(screen.getByText(t.suggestions.actionFailed)).toBeInTheDocument()
  })

  it('整理中、整理失败、无建议给轻提示，不弹错误框（FR-L4）', () => {
    vi.mocked(useMemoDetail).mockReturnValue({
      data: { ...memo, organizeStatus: 'PENDING', suggestions: [] },
      isLoading: false, isError: false, error: null, refetch,
    } as never)
    const pendingView = renderDetail()
    expect(screen.getByTestId('memo-suggestions-processing')).toHaveTextContent(t.suggestions.processing)
    pendingView.unmount()

    vi.mocked(useMemoDetail).mockReturnValue({
      data: { ...memo, organizeStatus: 'FAILED', suggestions: [] },
      isLoading: false, isError: false, error: null, refetch,
    } as never)
    const failedView = renderDetail()
    expect(screen.getByTestId('memo-suggestions-failed')).toHaveTextContent(t.suggestions.failed)
    expect(messageMocks.error).not.toHaveBeenCalled()
    failedView.unmount()

    vi.mocked(useMemoDetail).mockReturnValue({
      data: { ...memo, organizeStatus: 'NO_SUGGESTION', suggestions: [] },
      isLoading: false, isError: false, error: null, refetch,
    } as never)
    renderDetail()
    expect(screen.getByTestId('memo-suggestions-none')).toHaveTextContent(t.suggestions.none)
  })

  it('建议已全部处理（ADOPTED/IGNORED）后不再显示建议区', () => {
    vi.mocked(useMemoDetail).mockReturnValue({
      data: {
        ...memo,
        organizeStatus: 'SUCCEEDED',
        suggestions: [
          { type: 'kind', state: 'ADOPTED', value: 'FACT' },
          { type: 'validity', state: 'IGNORED', validUntil: '2026-12-31T15:59:59Z', evidence: '月底前给答复' },
        ],
      },
      isLoading: false, isError: false, error: null, refetch,
    } as never)
    renderDetail()
    expect(screen.queryByTestId('memo-suggestions')).toBeNull()
  })

  it('采纳中按钮禁用', () => {
    adoptSuggestionMutate.mockImplementation(() => undefined)
    vi.mocked(useAdoptMemoSuggestion).mockReturnValue({ mutate: adoptSuggestionMutate, isPending: true } as never)
    renderWithSuggestions()
    expect(screen.getByTestId('memo-suggestion-adopt-kind')).toBeDisabled()
    expect(screen.getByTestId('memo-suggestion-ignore-kind')).toBeDisabled()
  })
})

describe('MemoDetailPage 边界与回退', () => {
  it('未知枚举与坏时间原样显示，缺 images 按空数组', () => {
    vi.mocked(useMemoDetail).mockReturnValue({
      data: {
        ...memo,
        recordedAt: 'not-a-date',
        occurredAt: 'not-a-date',
        kind: 'LEGACY',
        processingStatus: 'WEIRD',
        images: undefined,
      },
      isLoading: false,
      isError: false,
      error: null,
      refetch,
    } as never)
    renderDetail()
    expect(screen.getAllByText('not-a-date').length).toBe(2)
    expect(screen.getByText('LEGACY')).toBeInTheDocument()
    expect(screen.getByText('WEIRD')).toBeInTheDocument()
    expect(screen.getByText(t.noImages)).toBeInTheDocument()
  })

  it('processingStatus 为空按已入库显示', () => {
    vi.mocked(useMemoDetail).mockReturnValue({
      data: { ...memo, processingStatus: null },
      isLoading: false,
      isError: false,
      error: null,
      refetch,
    } as never)
    renderDetail()
    expect(screen.getByText(t.processing.READY)).toBeInTheDocument()
  })

  it('已识别但没有文字的图片不显示未识别提示', () => {
    vi.mocked(useMemoDetail).mockReturnValue({
      data: { ...memo, images: [{ ...image, recState: 'DONE', recText: null }] },
      isLoading: false,
      isError: false,
      error: null,
      refetch,
    } as never)
    renderDetail()
    expect(screen.queryByText(t.imageUnrecognized)).toBeNull()
  })

  it('候选列表加载中显示骨架屏', async () => {
    const user = userEvent.setup()
    vi.mocked(useMemos).mockReturnValue({
      data: undefined, isLoading: true, isError: false, refetch: vi.fn(),
    } as never)
    renderDetail()
    await user.click(screen.getByTestId('memo-supersede'))
    expect(document.querySelector('.ant-modal .ant-skeleton')).not.toBeNull()
  })

  it('候选正文为空时用占位文案', async () => {
    const user = userEvent.setup()
    vi.mocked(useMemos).mockReturnValue({
      data: { items: [{ ...candidate, content: '' }], total: 1, page: 1, limit: 100 },
      isLoading: false,
      isError: false,
      refetch: vi.fn(),
    } as never)
    renderDetail()
    await user.click(screen.getByTestId('memo-supersede'))
    await user.click(screen.getByTestId('memo-supersede-select'))
    await user.click(await screen.findByText(new RegExp(t.emptyContent)))
    expect(screen.getAllByText(new RegExp(t.emptyContent)).length).toBeGreaterThan(0)
  })

  it('发生日期为空时编辑表单初始化为空并提交 null', async () => {
    const user = userEvent.setup()
    vi.mocked(useMemoDetail).mockReturnValue({
      data: { ...memo, occurredAt: null },
      isLoading: false,
      isError: false,
      error: null,
      refetch,
    } as never)
    renderDetail()
    await user.click(screen.getByTestId('memo-edit'))
    expect(screen.getByTestId('memo-occurred-at')).toHaveValue('')
    await user.click(screen.getByTestId('memo-save'))
    expect(updateMutate.mock.calls[0][0]).toMatchObject({ occurredAt: null })
  })

  it('保存中显示保存中且禁用按钮', async () => {
    const user = userEvent.setup()
    vi.mocked(useUpdateMemo).mockReturnValue({ mutate: updateMutate, isPending: true } as never)
    renderDetail()
    await user.click(screen.getByTestId('memo-edit'))
    expect(screen.getByText(t.saving)).toBeInTheDocument()
    expect(screen.getByTestId('memo-save')).toBeDisabled()
  })

  it('VALIDATION_FAILED 没有 details 时提示后端消息', async () => {
    const user = userEvent.setup()
    updateMutate.mockImplementation((_args, options: MutationOptions) => {
      options.onError?.(new ApiError(400, 'VALIDATION_FAILED', '请求参数不合法', null, null))
    })
    renderDetail()
    await user.click(screen.getByTestId('memo-edit'))
    await user.click(screen.getByTestId('memo-save'))
    expect(messageMocks.error).toHaveBeenCalledWith('请求参数不合法')
  })

  it('删除进行中显示正在删除', () => {
    vi.mocked(useDeleteMemo).mockReturnValue({ mutate: deleteMutate, isPending: true } as never)
    renderDetail()
    expect(screen.getByText(t.deleting)).toBeInTheDocument()
  })

  it('图片上传状态按错误码与 HTTP 状态给出可读提示', async () => {
    const cases = [
      [413, 'UNKNOWN', t.imageErrors.FILE_TOO_LARGE],
      [415, 'UNKNOWN', t.imageErrors.UNSUPPORTED_FILE_TYPE],
      [507, 'UNKNOWN', t.imageErrors.STORAGE_FULL],
      [500, 'UNKNOWN', t.imageErrors.default],
    ] as const
    for (const [status, code, expected] of cases) {
      messageMocks.error.mockClear()
      appendMutate.mockReset()
      appendMutate.mockImplementation((_args, options: MutationOptions) => {
        options.onError?.(new ApiError(status, code, 'x', null, null))
      })
      const user = userEvent.setup()
      const view = renderDetail()
      await user.click(screen.getByTestId('memo-edit'))
      await user.upload(screen.getByTestId('memo-image-input'), new File(['x'], 'x.jpg', { type: 'image/jpeg' }))
      await waitFor(() => expect(messageMocks.error).toHaveBeenCalledWith(expected))
      view.unmount()
    }
  })

  it('没有选择文件时不发上传请求', async () => {
    const user = userEvent.setup()
    renderDetail()
    await user.click(screen.getByTestId('memo-edit'))
    fireEvent.change(screen.getByTestId('memo-image-input'), { target: { files: null } })
    expect(appendMutate).not.toHaveBeenCalled()
  })

  it('图片上传中显示上传中', async () => {
    const user = userEvent.setup()
    vi.mocked(useAppendMemoImages).mockReturnValue({ mutate: appendMutate, isPending: true } as never)
    renderDetail()
    await user.click(screen.getByTestId('memo-edit'))
    expect(screen.getByText(t.uploading)).toBeInTheDocument()
  })

  it('取代循环错误显示在弹层里', async () => {
    const user = userEvent.setup()
    supersedeMutate.mockImplementation((_args, options: MutationOptions) => {
      options.onError?.(new ApiError(409, 'MEMO_SUPERSEDE_CYCLE', 'cycle', null, null))
    })
    renderDetail()
    await user.click(screen.getByTestId('memo-supersede'))
    await user.click(screen.getByTestId('memo-supersede-select'))
    await user.click(await screen.findByText(/候选备忘正文/))
    await user.click(screen.getByTestId('memo-supersede-confirm'))
    expect(screen.getByText(t.supersedeCycle)).toBeInTheDocument()
  })

  it('取代其他错误显示通用失败文案', async () => {
    const user = userEvent.setup()
    supersedeMutate.mockImplementation((_args, options: MutationOptions) => {
      options.onError?.(new ApiError(500, 'INTERNAL', 'boom', null, null))
    })
    renderDetail()
    await user.click(screen.getByTestId('memo-supersede'))
    await user.click(screen.getByTestId('memo-supersede-select'))
    await user.click(await screen.findByText(/候选备忘正文/))
    await user.click(screen.getByTestId('memo-supersede-confirm'))
    expect(screen.getByText(t.supersedeFailed)).toBeInTheDocument()
  })

  it('入库重试失败给出提示', async () => {
    const user = userEvent.setup()
    vi.mocked(useMemoDetail).mockReturnValue({
      data: { ...memo, processingStatus: 'FAILED' },
      isLoading: false,
      isError: false,
      error: null,
      refetch,
    } as never)
    retryMutate.mockImplementation((_id, options: MutationOptions) => options.onError?.(new Error('boom')))
    renderDetail()
    await user.click(screen.getByTestId('memo-retry-ingest'))
    expect(messageMocks.error).toHaveBeenCalledWith(t.actionFailed)
  })
})
