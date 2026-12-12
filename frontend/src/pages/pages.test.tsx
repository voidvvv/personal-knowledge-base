import { render, screen } from '@testing-library/react'
import { describe, expect, it, vi } from 'vitest'
import { MemoryRouter } from 'react-router'
import App from '../App'
import DocumentsPage from './DocumentsPage'
import KbPage from './KbPage'
import NotFoundPage from './NotFoundPage'
import OverviewPage from './OverviewPage'
import StylesPage from './dev/StylesPage'
import { renderWithProviders } from '../test/utils'

vi.mock('@/features/category/api', () => ({
  createCategory: vi.fn(),
  updateCategory: vi.fn(),
  deleteCategory: vi.fn(),
  fetchCategories: vi.fn().mockResolvedValue({ items: [], total: 0, page: 1, limit: 20 }),
  fetchCategory: vi.fn(),
}))

vi.mock('@/features/document/api', () => ({
  deleteDocument: vi.fn(),
  uploadDocuments: vi.fn(),
  fetchDocument: vi.fn(),
  fetchDocuments: vi.fn().mockResolvedValue({ items: [], total: 0, page: 1, limit: 10 }),
  retryDocument: vi.fn(),
  fetchDocumentChunks: vi.fn(),
  fetchChunkVector: vi.fn(),
}))

/** 页面骨架与 App 组合可渲染。 */
describe('pages', () => {
  it('appShell_rendersOverviewWithNav', async () => {
    render(<App />)
    expect(await screen.findByRole('heading', { level: 1, name: '知识星图' })).toBeInTheDocument()
  })

  it('notFound_renders404Result', () => {
    render(
      <MemoryRouter initialEntries={['/missing']}>
        <NotFoundPage />
      </MemoryRouter>,
    )
    expect(screen.getByText('404')).toBeInTheDocument()
  })

  it('stylesPage_rendersSections', () => {
    render(<StylesPage />)
    expect(screen.getByText('antd 组件')).toBeInTheDocument()
    expect(screen.getByText('Tailwind 工具类')).toBeInTheDocument()
  })

  it('eachSkeletonPage_rendersItsTitle', async () => {
    const cases = [
      [KbPage, '知识库管理'],
      [DocumentsPage, '文档管理'],
      [OverviewPage, '知识星图'],
    ] as const
    for (const [Page, title] of cases) {
      const view = renderWithProviders(<Page />)
      expect(screen.getByRole('heading', { level: 1 })).toHaveTextContent(title)
      view.unmount()
    }
  })
})
