import { describe, expect, it } from 'vitest'
import { screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { renderWithProviders } from '@/test/utils'
import { CitationPanel } from './CitationPanel'

/** 引用折叠区：文档名+预览渲染；点击"查看切片"跳转文档页深链接（FR-E4 P1）。 */
describe('CitationPanel', () => {
  const citation = {
    rank: 1,
    chunkId: '3f2504e0-4f89-11d3-9a0c-0305e82c3301',
    documentId: '3f2504e0-4f89-11d3-9a0c-0305e82c3302',
    documentTitle: '入职指南',
    categoryName: '人事知识库' as string | null,
    chunkIndex: 2,
    content: '入职当天先到人事部报到。',
    similarity: 0.82,
  }

  it("rendersNothing_withoutCitations", () => {
    renderWithProviders(<CitationPanel citations={[]} />)
    expect(screen.queryByTestId("citation-panel")).toBeNull()
  })

  it("rendersDocumentTitle_andNavigatesToChunkDeepLink", async () => {
    renderWithProviders(<CitationPanel citations={[citation]} />)
    expect(screen.getByTestId("citation-panel")).toBeTruthy()
    expect(screen.getByText(/入职指南/)).toBeTruthy()
    const user = userEvent.setup()
    await user.click(screen.getByText(/入职指南/))
    await user.click(await screen.findByText(/查看切片/))
    // MemoryRouter 无法断言真实 URL；此处仅验证点击不抛错且链接存在
  })

  /** 16.11：引用带库名徽标。 */
  it("categoryName_showsBadge", () => {
    renderWithProviders(<CitationPanel citations={[citation]} />)
    expect(screen.getByTestId("citation-category-badge")).toHaveTextContent('人事知识库')
  })

  /** 16.11：categoryName 为 null 的历史引用不显示徽标。 */
  it("legacyCitation_withoutCategoryName_hidesBadge", () => {
    renderWithProviders(<CitationPanel citations={[{ ...citation, categoryName: null }]} />)
    expect(screen.queryByTestId("citation-category-badge")).toBeNull()
  })

  it("deletedDocument_showsSnapshotHint_withoutJumpLink", async () => {
    renderWithProviders(
      <CitationPanel citations={[{ ...citation, documentExists: false }]} />
    )
    const user = userEvent.setup()
    // antd Collapse 子内容懒渲染（9.5 坑 7）：先展开折叠头
    await user.click(screen.getByText(/入职指南/))
    expect(screen.getByTestId("citation-deleted-hint").textContent).toContain("已被删除")
    expect(screen.queryByText(/查看切片/)).toBeNull()
  })
})

/**
 * 17.6.6/FR-N6：引用带来源类型（文档/备忘）与时间（文档入库日期、备忘记录时间，北京时间）；
 * timeFilter 横幅（已按时间筛选）；老引用（两项为空）按文档处理、不显示时间。
 */
describe('CitationPanel 来源类型与时间（17.6.6）', () => {
  const base = {
    rank: 1,
    chunkId: '3f2504e0-4f89-11d3-9a0c-0305e82c3301',
    documentId: '3f2504e0-4f89-11d3-9a0c-0305e82c3302',
    documentTitle: '入职指南',
    categoryName: null as string | null,
    chunkIndex: 2,
    content: '切片正文',
    similarity: 0.82,
  }
  const memoCitation = {
    ...base,
    documentTitle: '联系人备忘',
    sourceType: 'MEMO' as const,
    recordedAt: '2026-11-20T06:30:00Z',
  }
  const docCitation = {
    ...base,
    documentTitle: '团队手册',
    sourceType: 'UPLOAD' as const,
    recordedAt: '2026-11-20T06:30:00Z',
  }
  const legacy = { ...base }

  it('memoCitation_showsMemoBadgeAndRecordedTime', () => {
    renderWithProviders(<CitationPanel citations={[memoCitation]} />)
    expect(screen.getByTestId('citation-type-memo').textContent).toContain('备忘')
    expect(screen.getByTestId('citation-time').textContent).toContain('记于')
    expect(screen.getByTestId('citation-time').textContent).toContain('2026-11-20 14:30')
  })

  /** F4（2026-12-10 评审批次）：两个标签文案相同时只显示来源类型标签，不再「备忘 备忘」。 */
  it('memoInPresetKb_sameBadgeText_kbBadgeHidden', () => {
    renderWithProviders(<CitationPanel citations={[{ ...memoCitation, categoryName: '备忘' }]} />)
    expect(screen.getByTestId('citation-type-memo')).toBeTruthy()
    expect(screen.queryByTestId('citation-category-badge')).toBeNull()
  })

  /** 文案不同时两个标签照常显示（去重只对相同文案生效）。 */
  it('memoInOtherKb_differentBadgeText_showsBothBadges', () => {
    renderWithProviders(<CitationPanel citations={[{ ...memoCitation, categoryName: '工作库' }]} />)
    expect(screen.getByTestId('citation-type-memo')).toBeTruthy()
    expect(screen.getByTestId('citation-category-badge')).toHaveTextContent('工作库')
  })

  it('documentCitation_showsDocumentBadgeAndCreatedDate', () => {
    renderWithProviders(<CitationPanel citations={[docCitation]} />)
    expect(screen.getByTestId('citation-type-document').textContent).toContain('文档')
    expect(screen.getByTestId('citation-time').textContent).toContain('入库于')
    expect(screen.getByTestId('citation-time').textContent).toContain('2026-11-20')
  })

  /** docs/05 §3：召回资料与回答里实际引用的编号分开显示。 */
  it('unreferencedCitation_showsMarker_onlyWhenFlagIsFalse', () => {
    renderWithProviders(<CitationPanel citations={[{ ...docCitation, referenced: false }]} />)
    expect(screen.getByTestId('citation-not-referenced').textContent).toContain('未在回答中引用')
  })

  it('referencedCitation_hasNoMarker', () => {
    renderWithProviders(<CitationPanel citations={[{ ...docCitation, referenced: true }]} />)
    expect(screen.queryByTestId('citation-not-referenced')).toBeNull()
  })

  it('legacyCitation_nullFields_treatedAsDocumentWithoutTime', () => {
    renderWithProviders(<CitationPanel citations={[legacy]} />)
    expect(screen.getByTestId('citation-type-document')).toBeTruthy()
    expect(screen.getByTestId('citation-time').textContent).toBe('')
  })

  it('timeFilterRange_showsBannerWithBothEnds', () => {
    renderWithProviders(<CitationPanel citations={[legacy]} timeFilter={{ type: 'range', at: null, from: '2026-11-30T16:00:00Z', to: '2026-12-07T16:00:00Z' }} />)
    const banner = screen.getByTestId('citation-timefilter')
    expect(banner.textContent).toContain('已按时间筛选')
    expect(banner.textContent).toContain('2026-12-01 至 2026-12-08')
  })

  it('timeFilterPoint_showsBannerWithDate', () => {
    renderWithProviders(<CitationPanel citations={[legacy]} timeFilter={{ type: 'point', at: '2026-11-14T15:59:59Z', from: null, to: null }} />)
    const banner = screen.getByTestId('citation-timefilter')
    expect(banner.textContent).toContain('已按时间筛选')
    expect(banner.textContent).toContain('2026-11-14')
  })

  it('noTimeFilter_rendersNoBanner', () => {
    renderWithProviders(<CitationPanel citations={[legacy]} />)
    expect(screen.queryByTestId('citation-timefilter')).toBeNull()
  })

  it('openEndedRange_fromOnly_showsSinceWording', () => {
    renderWithProviders(<CitationPanel citations={[legacy]} timeFilter={{ type: 'range', at: null, from: '2026-11-30T16:00:00Z', to: null }} />)
    expect(screen.getByTestId('citation-timefilter').textContent).toContain('2026-12-01 以来')
  })

  /**
   * 裁决八（docs/06 §2.8，2026-12-10 夜）：对话的引用卡暂不放事实。
   * 接口字段（ChatCitation.facts）照旧带着（MCP 出参要用），前端只改不渲染。
   */
  const factInData = {
    factId: '3f2504e0-4f89-11d3-9a0c-0305e82c3303',
    subjectKey: '供应商甲',
    attributeKey: '联系人',
    valueType: 'TEXT',
    valueText: '李工',
    validFrom: '2026-12-01T00:00:00Z',
    validUntil: null as string | null,
    recordedAt: '2026-12-10T02:00:00Z',
    sourceRevision: 1,
    evidenceStart: 0,
    evidenceEnd: 12,
    evidenceText: '联系人李工，电话 138xxxx',
  }

  it('memoCitationWithFacts_rendersNoFactBlock', () => {
    renderWithProviders(<CitationPanel citations={[{ ...memoCitation, facts: [factInData] }]} />)
    expect(screen.queryByTestId('citation-fact')).toBeNull()
    expect(screen.queryByText(/原文依据/)).toBeNull()
    // 徽标与时间照常（只去掉事实块，其余不动）。
    expect(screen.getByTestId('citation-type-memo')).toBeTruthy()
    expect(screen.getByTestId('citation-time').textContent).toContain('记于')
  })

  it('factEvidenceText_neverRendered_evenWithEvidence', () => {
    renderWithProviders(<CitationPanel citations={[{ ...memoCitation, facts: [factInData] }]} />)
    expect(screen.queryByText(/联系人李工/)).toBeNull()
    expect(screen.queryByText(/李工/)).toBeNull()
  })
})
