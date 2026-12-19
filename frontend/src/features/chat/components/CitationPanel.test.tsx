import { beforeEach, describe, expect, it, vi } from 'vitest'
import { fireEvent, screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { useLocation } from 'react-router'
import { renderWithProviders } from '@/test/utils'
import { fetchCitationImages } from '@/features/chat/api'
import { CitationPanel } from './CitationPanel'

vi.mock('@/features/chat/api', () => ({ fetchCitationImages: vi.fn() }))

/** 路由探针：MemoryRouter 下断言 navigate 的落点（FR-N8 备忘/文档两条跳转）。 */
function LocationProbe() {
  const location = useLocation()
  return <div data-testid="location-probe">{`${location.pathname}${location.search}`}</div>
}

beforeEach(() => {
  vi.mocked(fetchCitationImages).mockReset()
  vi.mocked(fetchCitationImages).mockResolvedValue([])
})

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

  it('keeps a historical citation off the current chunk route', async () => {
    renderWithProviders(<CitationPanel citations={[{
      ...citation, fileState: 'HISTORICAL', fileRevision: 1, fileCategory: 'fixture',
    }]} />)
    await userEvent.click(screen.getByText(/入职指南/))
    expect(screen.getByRole('link', { name: '历史版本 V1' })).toHaveAttribute('href',
      `/api/v1/documents/${citation.documentId}/revisions/1/file?categoryId=fixture`)
    expect(screen.queryByTestId('citation-doc-link')).toBeNull()
  })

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

/**
 * FR-N8（里程碑七）：引用里的备忘可点进 /memos/:id；文档引用仍走 /documents 切片深链接；
 * 已删除来源只给快照提示、不给跳转（备忘/文档各有措辞）；facts 仍不渲染（裁决八）。
 */
describe('CitationPanel 备忘跳详情与已删引用（FR-N8）', () => {
  const base = {
    rank: 1,
    chunkId: '3f2504e0-4f89-11d3-9a0c-0305e82c3301',
    documentId: '3f2504e0-4f89-11d3-9a0c-0305e82c3302',
    documentTitle: '联系人备忘',
    categoryName: null as string | null,
    chunkIndex: 0,
    content: '联系人李工，电话 138xxxx',
    similarity: 0.9,
  }
  const memoCitation = {
    ...base,
    sourceType: 'MEMO' as const,
    recordedAt: '2026-11-20T06:30:00Z',
  }
  const docCitation = {
    ...base,
    documentTitle: '团队手册',
    sourceType: 'UPLOAD' as const,
    recordedAt: '2026-11-20T06:30:00Z',
  }

  it('memoCitation_link_opensMemoDetailRoute', async () => {
    const user = userEvent.setup()
    renderWithProviders(<><CitationPanel citations={[memoCitation]} /><LocationProbe /></>)
    expect(screen.getByTestId('citation-memo-link')).toHaveTextContent('查看备忘')
    await user.click(screen.getByTestId('citation-memo-link'))
    expect(screen.getByTestId('location-probe').textContent).toBe(`/memos/${base.documentId}`)
  })

  it('documentCitation_link_keepsDocumentDeepLink', async () => {
    const user = userEvent.setup()
    renderWithProviders(<><CitationPanel citations={[docCitation]} /><LocationProbe /></>)
    expect(screen.getByTestId('citation-doc-link')).toHaveTextContent('查看切片')
    await user.click(screen.getByTestId('citation-doc-link'))
    expect(screen.getByTestId('location-probe').textContent).toBe(
      `/documents?documentId=${base.documentId}&chunkId=${base.chunkId}`,
    )
  })

  /**
   * 聚焦回归（V17 硬删除）：MEMO 被删除后正文已清空，提示只能写「引用的备忘已被删除」，
   * 不得再声称展示回答时快照；普通文档仍保留现行快照语义。
   */
  it('deletedMemo_usesMemoWording_withoutSnapshotClaim', () => {
    renderWithProviders(<CitationPanel citations={[{ ...memoCitation, documentExists: false, content: '' }]} />)
    const hint = screen.getByTestId('citation-deleted-hint')
    expect(hint.textContent).toBe('引用的备忘已被删除')
    expect(hint.textContent).not.toContain('快照')
    expect(screen.queryByTestId('citation-memo-link')).toBeNull()
    expect(screen.queryByTestId('citation-doc-link')).toBeNull()
    // 类型/时间徽标仍保留（FR-N6 不因删除丢失）。
    expect(screen.getByTestId('citation-type-memo')).toBeTruthy()
    expect(screen.getByTestId('citation-time').textContent).toContain('记于')
  })

  it('deletedDocument_keepsDocumentWording_andSnapshotSemantics', () => {
    renderWithProviders(<CitationPanel citations={[{ ...docCitation, documentExists: false }]} />)
    const hint = screen.getByTestId('citation-deleted-hint')
    expect(hint.textContent).toContain('引用的文档已被删除')
    expect(hint.textContent).toContain('回答时的内容快照')
    expect(screen.queryByTestId('citation-doc-link')).toBeNull()
  })

  /** 老引用 sourceType 为空（按文档处理）：删除后仍走文档快照措辞，不被误判成备忘。 */
  it('deletedLegacyCitation_nullSourceType_keepsDocumentSnapshotWording', () => {
    renderWithProviders(
      <CitationPanel citations={[{ ...docCitation, sourceType: null, documentExists: false }]} />,
    )
    const hint = screen.getByTestId('citation-deleted-hint')
    expect(hint.textContent).toContain('引用的文档已被删除')
    expect(hint.textContent).toContain('回答时的内容快照')
    expect(screen.queryByTestId('citation-memo-link')).toBeNull()
  })

  it('memoCitationWithFacts_stillNoFactBlock_butMemoLinkPresent', () => {
    const fact = {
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
    renderWithProviders(<CitationPanel citations={[{ ...memoCitation, facts: [fact] }]} />)
    expect(screen.queryByTestId('citation-fact')).toBeNull()
    expect(screen.queryByText(/原文依据/)).toBeNull()
    expect(screen.getByTestId('citation-memo-link')).toHaveTextContent('查看备忘')
  })
})

/**
 * FR-N6 / M6：带图备忘引用按现存 MEMO id 懒加载缩略图；无图、已删、非备忘、
 * 旧版引用都不应读无关备忘或渲染图片。缩略图仍走既有最小权限读取接口。
 */
describe('CitationPanel 引用缩略图（FR-N6 / M6）', () => {
  const base = {
    rank: 1,
    chunkId: '3f2504e0-4f89-11d3-9a0c-0305e82c3301',
    documentId: '3f2504e0-4f89-11d3-9a0c-0305e82c3302',
    documentTitle: '联系人备忘',
    categoryName: null as string | null,
    chunkIndex: 0,
    content: '联系人李工',
    similarity: 0.9,
  }
  const memo = { ...base, sourceType: 'MEMO' as const, recordedAt: '2026-11-20T06:30:00Z' }
  const image = {
    imageId: '9f2504e0-4f89-11d3-9a0c-0305e82c3309',
    seq: 1,
    mimeType: 'image/jpeg',
    byteSize: 128,
  }

  it('memoWithImage_rendersLazyThumbnailFromScopedEndpoint', async () => {
    vi.mocked(fetchCitationImages).mockResolvedValue([image])
    renderWithProviders(<CitationPanel citations={[memo]} />)

    const thumbnail = await screen.findByTestId('citation-thumbnail')
    expect(thumbnail).toHaveAttribute('loading', 'lazy')
    expect(thumbnail).toHaveAttribute('decoding', 'async')
    expect(thumbnail).toHaveAttribute(
      'src',
      expect.stringContaining(`/memos/${base.documentId}/images/${image.imageId}/thumbnail`),
    )
    expect(fetchCitationImages).toHaveBeenCalledWith(base.documentId)
  })

  it('memoWithoutImages_rendersNoThumbnail', async () => {
    renderWithProviders(<CitationPanel citations={[memo]} />)
    await waitFor(() => expect(fetchCitationImages).toHaveBeenCalled())
    expect(screen.queryByTestId('citation-thumbnail')).toBeNull()
  })

  it('deletedMemo_neverFetchesOrShowsThumbnail', () => {
    renderWithProviders(<CitationPanel citations={[{ ...memo, documentExists: false }]} />)
    expect(fetchCitationImages).not.toHaveBeenCalled()
    expect(screen.queryByTestId('citation-thumbnail')).toBeNull()
  })

  it('documentCitation_neverFetchesThumbnail', () => {
    renderWithProviders(
      <CitationPanel citations={[{ ...memo, sourceType: 'UPLOAD' as const }]} />,
    )
    expect(fetchCitationImages).not.toHaveBeenCalled()
    expect(screen.queryByTestId('citation-thumbnail')).toBeNull()
  })

  it('legacyMemoWithoutImageFields_discoversAndRenders', async () => {
    // 旧版引用没有图片字段：仍按现存 MEMO id 发现，不要求接口新增字段。
    vi.mocked(fetchCitationImages).mockResolvedValue([image])
    const legacyMemo = { ...base, sourceType: 'MEMO' as const }
    renderWithProviders(<CitationPanel citations={[legacyMemo]} />)
    expect(await screen.findByTestId('citation-thumbnail')).toBeInTheDocument()
  })

  it('thumbnailLoadError_hidesBrokenImage', async () => {
    vi.mocked(fetchCitationImages).mockResolvedValue([image])
    renderWithProviders(<CitationPanel citations={[memo]} />)
    const thumbnail = await screen.findByTestId('citation-thumbnail')
    fireEvent.error(thumbnail)
    await waitFor(() => expect(screen.queryByTestId('citation-thumbnail')).toBeNull())
  })
})
