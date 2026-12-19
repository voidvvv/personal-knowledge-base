import { afterEach, describe, expect, it, vi } from 'vitest'
import { renderWithProviders } from '@/test/utils'
import { MESSAGES } from '@/i18n/zh-CN'
import { checkFile, UploadModal, SUPPORTED_EXTENSIONS, MAX_FILES_PER_REQUEST } from './UploadModal'
import { uploadDocuments } from '../api'

vi.mock('../api', () => ({ uploadDocuments: vi.fn() }))
vi.mock('@/features/category/api', () => ({
  fetchCategories: vi.fn().mockResolvedValue({ items: [], total: 0, page: 1, limit: 100 }),
}))

describe('upload validation', () => {
  it('checkFile_validatesExtensionSizeAndEmpty', () => {
    expect(checkFile('说明.txt', 10)).toBe('ok')
    expect(checkFile('手册.MD', 10)).toBe('ok')
    expect(checkFile('旧表.xls', 10)).toBe('ok')
    expect(checkFile('清单.csv', 10)).toBe('ok')
    expect(checkFile('程序.exe', 10)).toBe('unsupported')
    expect(checkFile('无扩展名', 10)).toBe('unsupported')
    expect(checkFile('空.txt', 0)).toBe('empty')
    expect(checkFile('大.pdf', 20 * 1024 * 1024 + 1)).toBe('tooLarge')
  })

  it('constants_matchPlanLimits', () => {
    expect(SUPPORTED_EXTENSIONS).toEqual(['txt', 'md', 'pdf', 'docx', 'xlsx', 'xls', 'csv'])
    expect(MAX_FILES_PER_REQUEST).toBe(5)
  })
})

describe('UploadModal', () => {
  afterEach(() => {
    vi.clearAllMocks()
  })

  it('submitWithoutCategory_warns', async () => {
    const { default: userEvent } = await import('@testing-library/user-event')
    const { screen } = await import('@testing-library/react')
    renderWithProviders(<UploadModal open onClose={vi.fn()} />)
    const { within } = await import('@testing-library/react')
    const dialog = screen.getByRole('dialog')
    await userEvent.click(within(dialog).getByRole('button', { name: new RegExp(MESSAGES.documents.uploadSubmit) }))
    await vi.waitFor(() => {
      expect(uploadDocuments).not.toHaveBeenCalled()
    })
  })

  it('keeps conflicts visible and confirms only the chosen file', async () => {
    const user = (await import('@testing-library/user-event')).default.setup()
    const { screen, within } = await import('@testing-library/react')
    const conflict = { fileName: 'a.txt', accepted: false, message: '同名文件内容不同', copyBaseline: 'a'.repeat(64) }
    vi.mocked(uploadDocuments).mockResolvedValueOnce({
      results: [conflict, { fileName: 'b.txt', accepted: true }],
    }).mockResolvedValueOnce({ results: [{ fileName: 'a.txt', accepted: true }] })
    renderWithProviders(<UploadModal open defaultCategoryId='cat' onClose={vi.fn()} />)
    const dialog = screen.getByRole('dialog')
    const files = [new File(['a'], 'a.txt'), new File(['b'], 'b.txt')]
    const input = dialog.querySelector('input[type="file"]')
    if (!(input instanceof HTMLInputElement)) throw new Error('未找到文件上传控件')
    await user.upload(input, files)
    await user.click(within(dialog).getByRole('button', { name: new RegExp(MESSAGES.documents.uploadSubmit) }))
    await screen.findByText('同名文件内容不同')
    expect(uploadDocuments).toHaveBeenCalledTimes(1)
    await user.click(screen.getByText('保留为独立文档'))
    expect(uploadDocuments).toHaveBeenLastCalledWith('cat', [files[0]], {
      requestId: expect.any(String), baseline: conflict.copyBaseline,
    })
    await vi.waitFor(() => expect(screen.queryByText('同名文件内容不同')).toBeNull())
  })

  it('uploadFlow_splitsBatchesOfFive', async () => {
    const userEvent = (await import('@testing-library/user-event')).default
    const { screen } = await import('@testing-library/react')
    vi.mocked(uploadDocuments).mockResolvedValue({
      results: [{ fileName: 'a.txt', accepted: true, documentId: 'd1' }],
    })
    const files = Array.from({ length: 7 }, (_, i) => new File(['x'], 'file' + i + '.txt', { type: 'text/plain' }))
    const { within } = await import('@testing-library/react')
    renderWithProviders(
      <UploadModal
        open
        defaultCategoryId='cat-1'
        onClose={vi.fn()}
      />,
    )
    const dialog = screen.getByRole('dialog')
    const input = dialog.querySelector('input[type="file"]') as HTMLInputElement
    await userEvent.upload(input, files)
    await userEvent.click(within(dialog).getByRole('button', { name: new RegExp(MESSAGES.documents.uploadSubmit) }))
    await vi.waitFor(() => {
      expect(uploadDocuments).toHaveBeenCalledTimes(2)
    })
    const firstCall = vi.mocked(uploadDocuments).mock.calls[0]
    expect(firstCall[1]).toHaveLength(5)
    expect(firstCall[0]).toBe('cat-1')
  })

  it('sameFileTwice_rendersDistinctRowsAndRemovesIndependently', async () => {
    const userEvent = (await import('@testing-library/user-event')).default
    const { screen, within } = await import('@testing-library/react')
    renderWithProviders(<UploadModal open defaultCategoryId='cat-1' onClose={vi.fn()} />)
    const dialog = screen.getByRole('dialog')
    const input = dialog.querySelector('input[type="file"]') as HTMLInputElement
    // 同名同大小的两个文件一次选入：B4 自增序号 key，不再产生重复 React key
    const file1 = new File(['x'], '同名.txt', { type: 'text/plain' })
    const file2 = new File(['x'], '同名.txt', { type: 'text/plain' })
    await userEvent.upload(input, [file1, file2])
    const rows = within(dialog).getAllByText('同名.txt')
    expect(rows).toHaveLength(2)
    // 移除其中一行，另一行仍独立存在（antd 中文按钮文案带空格间隔，匹配时先去空白）
    const cancelButtons = Array.from(dialog.querySelectorAll('button'))
      .filter((button) => button.textContent?.replace(/\s+/g, '').includes(MESSAGES.common.cancel))
    expect(cancelButtons).toHaveLength(2)
    const firstCancel = cancelButtons[0]
    if (!firstCancel) {
      throw new Error('应存在两个移除按钮')
    }
    await userEvent.click(firstCancel)
    expect(within(dialog).getAllByText('同名.txt')).toHaveLength(1)
  })
})
