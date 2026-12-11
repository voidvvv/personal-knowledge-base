import { describe, expect, it, vi, beforeEach } from 'vitest'
import { screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { renderWithProviders } from '@/test/utils'
import { ApiError } from '@/shared/api/client'
import { MESSAGES } from '@/i18n/zh-CN'
import { MemoFactsDrawer } from './MemoFactsDrawer'
import {
  useConfirmFact,
  useCreateFact,
  useCurrentFact,
  useFactHistory,
  useFacts,
} from '@/features/memo/hooks'

vi.mock('@/features/memo/hooks', () => ({
  useFacts: vi.fn(),
  useCurrentFact: vi.fn(),
  useFactHistory: vi.fn(),
  useCreateFact: vi.fn(),
  useConfirmFact: vi.fn(),
}))

const MEMO_ID = '11111111-1111-4111-8111-111111111111'
const FACT_ID = '44444444-4444-4444-8444-444444444444'

const memo = {
  id: MEMO_ID,
  categoryId: '22222222-2222-4222-8222-222222222222',
  categoryName: '备忘',
  content: '正文',
  recordedAt: '2026-12-01T00:00:00Z',
  updatedAt: '2026-12-01T00:00:00Z',
  version: 1,
  kind: null,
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
}

const fact = {
  id: FACT_ID,
  documentId: MEMO_ID,
  categoryId: memo.categoryId,
  subjectKey: '供应商 A',
  attributeKey: '联系人',
  valueType: 'TEXT',
  valueText: '李工',
  validFrom: '2026-12-01T00:00:00Z',
  validUntil: null,
  recordedAt: '2026-12-01T00:00:00Z',
  sourceRevision: 1,
  evidenceStart: 0,
  evidenceEnd: null,
  evidenceText: null,
  status: 'CONFIRMED' as const,
  supersededBy: null,
}

const t = MESSAGES.memo

function mutation() {
  return { mutate: vi.fn(), isPending: false }
}

beforeEach(() => {
  vi.clearAllMocks()
  vi.mocked(useFacts).mockReturnValue({ data: [] } as never)
  vi.mocked(useCurrentFact).mockReturnValue({ data: undefined, error: null } as never)
  vi.mocked(useFactHistory).mockReturnValue({ data: [] } as never)
  vi.mocked(useCreateFact).mockReturnValue(mutation() as never)
  vi.mocked(useConfirmFact).mockReturnValue(mutation() as never)
})

describe('MemoFactsDrawer 既有事实路径', () => {
  it('关闭时不显示标题', () => {
    renderWithProviders(<MemoFactsDrawer memo={null} onClose={vi.fn()} />)
    expect(screen.queryByText(t.factsTitle)).toBeNull()
  })

  it('展示事实与历史，候选事实可确认', async () => {
    const user = userEvent.setup()
    const confirmMutate = vi.fn()
    vi.mocked(useFacts).mockReturnValue({
      data: [{ ...fact, status: 'CANDIDATE' }],
    } as never)
    vi.mocked(useFactHistory).mockReturnValue({ data: [fact] } as never)
    vi.mocked(useConfirmFact).mockReturnValue({ mutate: confirmMutate } as never)
    renderWithProviders(<MemoFactsDrawer memo={memo as never} onClose={vi.fn()} />)
    expect(screen.getByText(t.factsTitle)).toBeInTheDocument()
    expect(screen.getAllByText(/供应商 A \/ 联系人 = 李工/).length).toBeGreaterThan(0)
    await user.click(screen.getByTestId(`memo-fact-confirm-${FACT_ID}`))
    expect(confirmMutate).toHaveBeenCalledWith({ memoId: MEMO_ID, factId: FACT_ID })
  })

  it('新增并确认事实时带上表单值', async () => {
    const user = userEvent.setup()
    const createMutate = vi.fn()
    vi.mocked(useCreateFact).mockReturnValue({ mutate: createMutate } as never)
    renderWithProviders(<MemoFactsDrawer memo={memo as never} onClose={vi.fn()} />)
    await user.type(screen.getByLabelText(t.subject), '供应商 A')
    await user.clear(screen.getByLabelText(t.attribute))
    await user.type(screen.getByLabelText(t.attribute), '联系人')
    await user.type(screen.getByLabelText(t.value), '李工')
    await user.type(screen.getByLabelText(t.validFrom), '2026-12-01')
    await user.click(screen.getByTestId('memo-fact-add'))
    expect(createMutate).toHaveBeenCalledWith({
      memoId: MEMO_ID,
      input: expect.objectContaining({
        subjectKey: '供应商 A',
        attributeKey: '联系人',
        valueText: '李工',
        validFrom: '2026-12-01',
        confirm: true,
      }),
    })
  })

  it('查当前值展示命中值；缺少当前值显示专用文案', async () => {
    const user = userEvent.setup()
    vi.mocked(useCurrentFact).mockReturnValue({ data: fact, error: null } as never)
    const view = renderWithProviders(<MemoFactsDrawer memo={memo as never} onClose={vi.fn()} />)
    await user.type(screen.getByLabelText(t.subject), '供应商 A')
    await user.clear(screen.getByLabelText(t.attribute))
    await user.type(screen.getByLabelText(t.attribute), '联系人')
    await user.click(screen.getByTestId('memo-fact-lookup'))
    await waitFor(() => expect(useCurrentFact).toHaveBeenLastCalledWith({
      categoryId: memo.categoryId,
      subjectKey: '供应商 A',
      attributeKey: '联系人',
      asOfValid: undefined,
    }))
    expect(screen.getByText(`${t.currentValue}：李工`)).toBeInTheDocument()

    view.unmount()
    vi.mocked(useCurrentFact).mockReturnValue({
      data: undefined,
      error: new ApiError(404, 'MEMO_CURRENT_VALUE_MISSING', 'missing', null, null),
    } as never)
    renderWithProviders(<MemoFactsDrawer memo={memo as never} onClose={vi.fn()} />)
    expect(screen.getByText(`${t.currentValue}：${t.currentMissing}`)).toBeInTheDocument()
  })
})
