import { render, screen } from '@testing-library/react'
import { describe, expect, it, vi } from 'vitest'
import { MESSAGES } from '@/i18n/zh-CN'
import type { Memo, MemoSuggestion } from '@/features/memo/schemas'
import MemoSuggestions from './MemoSuggestions'

const s = MESSAGES.memo.detail.suggestions

function memoWith(suggestions: MemoSuggestion[], organizeStatus = 'SUCCEEDED'): Memo {
  return {
    id: '11111111-1111-4111-8111-111111111111',
    organizeStatus,
    suggestions,
  } as unknown as Memo
}

function renderSuggestions(
  suggestions: MemoSuggestion[],
  organizeStatus = 'SUCCEEDED',
  errorText: string | null = null,
) {
  return render(
    <MemoSuggestions
      memo={memoWith(suggestions, organizeStatus)}
      pending={false}
      errorText={errorText}
      onAdopt={vi.fn()}
      onIgnore={vi.fn()}
    />,
  )
}

describe('MemoSuggestions 回退与边界', () => {
  it('类别缺失/未知、坏时间、空目标与空理由都按回退文案显示', () => {
    const unknownKind = renderSuggestions([
      { type: 'kind', state: 'PENDING' },
      {
        type: 'validity',
        state: 'PENDING',
        validFrom: 'not-a-date',
        validUntil: null,
        evidence: '原句',
      },
      { type: 'supersede', state: 'PENDING', targetPreview: '', reason: '' },
    ] as MemoSuggestion[])
    expect(screen.getAllByText(new RegExp(MESSAGES.memo.detail.kindEmpty)).length).toBeGreaterThan(0)
    expect(screen.getByText(/not-a-date/)).toBeInTheDocument()
    expect(screen.getByText(new RegExp(`有效期至 ${MESSAGES.memo.detail.notSet}`))).toBeInTheDocument()
    // targetPreview 为空：显示目标已被删除；reason 为空：不显示理由行
    expect(screen.getByText(`${s.target}：${s.targetMissing}`)).toBeInTheDocument()
    expect(screen.queryByText(new RegExp(`^${s.reason}`))).toBeNull()
    unknownKind.unmount()

    renderSuggestions([{ type: 'kind', state: 'PENDING', value: 'LEGACY' }] as MemoSuggestion[])
    expect(screen.getByText(/LEGACY/)).toBeInTheDocument()
  })

  it('操作错误以可读 Alert 展示', () => {
    renderSuggestions(
      [{ type: 'kind', state: 'PENDING', value: 'FACT' }] as MemoSuggestion[],
      'SUCCEEDED',
      s.supersedeConflict,
    )
    expect(screen.getByTestId('memo-suggestions-error')).toHaveTextContent(s.supersedeConflict)
  })

  it('没有建议也不在整理状态时不渲染区域', () => {
    const { container } = renderSuggestions([])
    expect(container).toBeEmptyDOMElement()
  })
})
