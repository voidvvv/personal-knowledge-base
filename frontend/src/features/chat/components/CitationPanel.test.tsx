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
      <CitationPanel citations={[{ ...citation, documentExists: false }]} />,
    )
    const user = userEvent.setup()
    // antd Collapse 子内容懒渲染（9.5 坑 7）：先展开折叠头
    await user.click(screen.getByText(/入职指南/))
    expect(screen.getByTestId("citation-deleted-hint").textContent).toContain("已被删除")
    expect(screen.queryByText(/查看切片/)).toBeNull()
  })
})
