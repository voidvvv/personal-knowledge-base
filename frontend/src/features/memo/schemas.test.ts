import { describe, expect, it } from 'vitest'
import { hasPendingSuggestion, memoSchema, type MemoSuggestion } from './schemas'

const baseMemo = {
  id: '11111111-1111-4111-8111-111111111111',
  categoryId: '22222222-2222-4222-8222-222222222222',
  categoryName: '备忘',
  content: '供应商 A 的联系人换成李工了',
  recordedAt: '2026-12-10T06:32:00Z',
  updatedAt: '2026-12-10T06:32:01Z',
  version: 2,
  kind: 'EVENT',
  validFrom: null,
  validUntil: null,
  occurredAt: null,
  supersededBy: null,
  supersededAt: null,
  validity: 'VALID',
  processingStatus: 'READY',
  errorCode: null,
  errorMessage: null,
  chunkCount: 1,
  organizeStatus: 'NONE',
  images: [],
}

describe('memo schemas', () => {
  it('缺 suggestions 时按空数组（保持数组语义）', () => {
    const parsed = memoSchema.parse(baseMemo)
    expect(parsed.suggestions).toEqual([])
    expect(hasPendingSuggestion(parsed)).toBe(false)
  })

  it('解析三类建议并按 state=PENDING 判定列表记号', () => {
    const parsed = memoSchema.parse({
      ...baseMemo,
      suggestions: [
        { type: 'kind', state: 'ADOPTED', value: 'FACT' },
        {
          type: 'validity',
          state: 'PENDING',
          validUntil: '2026-12-31T15:59:59Z',
          evidence: '月底停用',
        },
        {
          type: 'supersede',
          state: 'IGNORED',
          targetMemoId: '33333333-3333-4333-8333-333333333333',
          targetPreview: '旧的联系人还是李工',
          reason: '同一个人',
        },
      ],
    })
    expect(parsed.suggestions).toHaveLength(3)
    expect(hasPendingSuggestion(parsed)).toBe(true)
    expect(hasPendingSuggestion({ suggestions: parsed.suggestions.filter((item) => item.state !== 'PENDING') }))
      .toBe(false)
  })

  it('旧数据里 suggestions 为 undefined 时不崩', () => {
    const parsed = memoSchema.parse({ ...baseMemo, suggestions: undefined })
    expect(parsed.suggestions).toEqual([])
  })

  it('hasPendingSuggestion 对缺失数组按空处理', () => {
    expect(hasPendingSuggestion({ suggestions: undefined as unknown as MemoSuggestion[] })).toBe(false)
  })
})
