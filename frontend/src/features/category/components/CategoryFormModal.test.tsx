import { screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it, vi } from 'vitest'
import { ApiError } from '@/shared/api/client'
import { renderWithProviders } from '@/test/utils'
import { CategoryFormModal } from './CategoryFormModal'
import { createCategory, updateCategory } from '@/features/category/api'
import type { Category } from '@/shared/api/schemas'

vi.mock('@/features/category/api', () => ({
  createCategory: vi.fn(),
  updateCategory: vi.fn(),
  deleteCategory: vi.fn(),
  fetchCategories: vi.fn(),
  fetchCategory: vi.fn(),
}))

const category: Category = {
  id: '6c1f0d9a-2b3e-4c1a-9d7e-0a1b2c3d4e5f',
  name: '旧名',
  description: '旧描述',
  documentCount: 0,
  descriptionPresent: true,
  readyDocumentCount: 0,
  memoCount: 0,
  chunkCount: 0,
  version: 4,
  createdAt: '2026-12-05T02:00:00Z',
  updatedAt: '2026-12-05T02:00:00Z',
}

function openModal(initial: Category | null) {
  return renderWithProviders(<CategoryFormModal open initial={initial} onClose={vi.fn()} />)
}

describe('CategoryFormModal', () => {
  it('createSubmit_callsApiWithTypedValues', async () => {
    vi.mocked(createCategory).mockResolvedValue(category)
    openModal(null)
    await userEvent.type(screen.getByLabelText('名称'), '新知识库')
    await userEvent.type(screen.getByLabelText('描述'), '新建描述')
    await userEvent.click(screen.getByRole('button', { name: /保\s*存/ }))
    await waitFor(() => {
      expect(createCategory).toHaveBeenCalledWith({ name: '新知识库', description: '新建描述' })
    })
  })

  it('editMode_prefillsAndSendsVersion', async () => {
    vi.mocked(updateCategory).mockResolvedValue(category)
    openModal(category)
    const nameInput = screen.getByLabelText('名称') as HTMLInputElement
    expect(nameInput.value).toBe('旧名')
    await userEvent.clear(nameInput)
    await userEvent.type(nameInput, '新名')
    await userEvent.click(screen.getByRole('button', { name: /保\s*存/ }))
    await waitFor(() => {
      expect(updateCategory).toHaveBeenCalledWith(category.id, {
        name: '新名',
        description: '旧描述',
        version: 4,
      })
    })
  })

  it('duplicateError_shownUnderNameField', async () => {
    vi.mocked(createCategory).mockRejectedValue(
      new ApiError(409, 'CATEGORY_NAME_DUPLICATE', '知识库名称"重名库"已存在', null, null),
    )
    openModal(null)
    await userEvent.type(screen.getByLabelText('名称'), '重名库')
    await userEvent.type(screen.getByLabelText('描述'), '重名库的描述')
    await userEvent.click(screen.getByRole('button', { name: /保\s*存/ }))
    expect(await screen.findByText('知识库名称"重名库"已存在')).toBeInTheDocument()
  })

  it('createSubmit_blankDescription_blockedWithInlineError', async () => {
    vi.mocked(createCategory).mockResolvedValue(category)
    openModal(null)
    await userEvent.type(screen.getByLabelText('名称'), '缺描述库')
    await userEvent.click(screen.getByRole('button', { name: /保\s*存/ }))
    expect(await screen.findByText('请输入描述')).toBeInTheDocument()
    expect(createCategory).not.toHaveBeenCalled()
  })

  it('modal_showsDescriptionGuidanceAboveTextarea', () => {
    openModal(null)
    expect(screen.getByText('描述用于 AI 自动匹配知识库，请用一句话说明这个知识库的内容范围')).toBeInTheDocument()
  })})
