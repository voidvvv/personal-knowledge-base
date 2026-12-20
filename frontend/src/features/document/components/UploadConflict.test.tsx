import { afterEach, beforeEach, expect, it, vi } from 'vitest'
import { screen, waitFor } from '@testing-library/react'
import { App, ConfigProvider } from 'antd'
import userEvent from '@testing-library/user-event'
import { renderWithProviders } from '@/test/utils'
import { cancelRevision, fetchHistory, submitRevision } from '../revisions'
import { UploadConflict } from './UploadConflict'

vi.mock(import('../revisions'), async (importOriginal) => ({
  ...(await importOriginal()),
  fetchHistory: vi.fn(),
  cancelRevision: vi.fn(),
  submitRevision: vi.fn(),
}))

const file = new File(['new content'], 'manual.md')
const match = { id: 'one', fileName: file.name, status: 'READY', fileSize: 20, digest: 'abc', wikiPages: 2 }
const snapshot = { revision: 3, generation: 8, fileName: file.name, digest: 'abc', current: true, size: 20 }
const finish = vi.fn()

function setup(matches = [match]) {
  renderWithProviders(
    <ConfigProvider theme={{ token: { motion: false } }}>
      <App>
        <UploadConflict
          categoryId="category"
          file={file}
          result={{ fileName: file.name, accepted: false, copyBaseline: 'copy-token', matches }}
          disabled={false}
          setBusy={vi.fn()}
          finish={finish}
          keep={vi.fn()}
          skip={vi.fn()}
        />
      </App>
    </ConfigProvider>,
  )
  return userEvent.setup()
}

beforeEach(() => {
  vi.stubEnv('VITE_FILE_REVISIONS', 'true')
  vi.mocked(fetchHistory).mockResolvedValue([snapshot])
})
afterEach(() => {
  vi.unstubAllEnvs()
  vi.resetAllMocks()
})

it('does not request history when disabled', () => {
  vi.stubEnv('VITE_FILE_REVISIONS', 'false')
  setup()
  expect(screen.queryByText('生成新版本')).toBeNull()
  expect(screen.getByText('保留为独立文档')).toBeVisible()
  expect(fetchHistory).not.toHaveBeenCalled()
})

it('requires a target and confirmation, and reuses the file and operation after a lost response', async () => {
  const user = setup([match, { ...match, id: 'two' }])
  const action = screen.getByRole('button', { name: '生成新版本' })
  expect(fetchHistory).not.toHaveBeenCalled()
  expect(screen.queryByRole('radio', { checked: true })).toBeNull()
  await user.click(screen.getByLabelText('选择文档 2'))
  await screen.findByText('V3 → V4')
  expect(fetchHistory).toHaveBeenCalledWith('two', 'category')
  await user.click(action)
  await user.click(await screen.findByRole('button', { name: /取\s*消/ }))
  expect(submitRevision).not.toHaveBeenCalled()
  vi.mocked(submitRevision)
    .mockRejectedValueOnce(new Error('网络中断'))
    .mockResolvedValueOnce({ documentId: 'two', state: 'PUBLISHED', revision: 4 })
  for (let attempt = 0; attempt < 2; attempt++) {
    await waitFor(() => expect(screen.queryByRole('dialog')).toBeNull())
    await user.click(screen.getByRole('button', { name: '生成新版本' }))
    await user.click(await screen.findByRole('button', { name: '确认生成新版本' }))
    if (!attempt) await screen.findByText('网络中断')
  }
  await waitFor(() => expect(finish).toHaveBeenCalledTimes(1))
  expect(submitRevision).toHaveBeenCalledWith('two', 'category', snapshot, expect.any(String), file)
  expect(vi.mocked(submitRevision).mock.calls[0]).toEqual(vi.mocked(submitRevision).mock.calls[1])
})

it('blocks a stale match without losing the independent copy option', async () => {
  vi.mocked(fetchHistory).mockResolvedValue([{ ...snapshot, digest: 'changed' }])
  const user = setup()
  await screen.findByText(/目标已变化/)
  await user.click(screen.getByRole('button', { name: '生成新版本' }))
  expect(screen.queryByText('确认生成新版本')).toBeNull()
  expect(screen.getByText('保留为独立文档')).toBeVisible()
})

it('keeps a failed update available for retry without reporting success', async () => {
  vi.mocked(submitRevision).mockResolvedValue({ documentId: 'one', state: 'FAILED', revision: 0 })
  const user = setup()
  await screen.findByText('V3 → V4')
  await user.click(screen.getByRole('button', { name: '生成新版本' }))
  await user.click(await screen.findByText('确认生成新版本'))
  await screen.findByText('更新失败，原版本仍可用')
  expect(finish).not.toHaveBeenCalled()
  expect(screen.getByText('保留为独立文档')).toBeVisible()
})

it('cancels only the submitted operation and keeps the original version', async () => {
  let rejectUpdate: (error: Error) => void
  vi.mocked(submitRevision).mockImplementationOnce(() => new Promise((_, reject) => {
    rejectUpdate = reject
  }))
  vi.mocked(cancelRevision).mockResolvedValueOnce(null)
  const user = setup()
  await screen.findByText('V3 → V4')
  await user.click(screen.getByRole('button', { name: '生成新版本' }))
  await user.click(await screen.findByText('确认生成新版本'))
  await user.click(await screen.findByText('取消更新'))
  expect(cancelRevision).toHaveBeenCalledWith('one', 'category', vi.mocked(submitRevision).mock.calls[0]?.[3])
  await waitFor(() => rejectUpdate(new Error('状态已变化')))
  await screen.findByText('更新已取消，原版本仍可用')
  expect(finish).not.toHaveBeenCalled()
})
