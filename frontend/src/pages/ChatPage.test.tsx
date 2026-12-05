import { beforeEach, describe, expect, it, vi } from 'vitest'
import { screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { renderWithProviders } from '@/test/utils'
import { useUiStore } from '@/stores/uiStore'
import { useChatStore } from '@/features/chat/chatStore'
import ChatPage from './ChatPage'

const streamMock = vi.fn()
const createSessionMock = vi.fn(async () => ({
  id: '3f2504e0-4f89-11d3-9a0c-0305e82c9999',
  categoryId: '3f2504e0-4f89-11d3-9a0c-0305e82c8888',
  title: '',
  createdAt: '',
  updatedAt: '',
}))

vi.mock('@/features/chat/api', () => ({
  createSession: (...args: unknown[]) => createSessionMock(...(args as [])),
  deleteSession: vi.fn(async () => undefined),
  fetchMessages: vi.fn(async () => ({ items: [], total: 0, page: 1, limit: 20 })),
  sendMessageNonStream: vi.fn(),
}))

vi.mock('@/shared/sse/useChatStream', () => ({
  streamChat: (...args: unknown[]) => streamMock(...(args as [])),
}))

vi.mock('@/features/category/api', () => ({
  fetchCategories: vi.fn(async () => ({
    items: [{
      id: "3f2504e0-4f89-11d3-9a0c-0305e82c8888",
      name: "M4测试库",
      description: null,
      documentCount: 1,
      readyDocumentCount: 1,
      chunkCount: 2,
      version: 0,
      createdAt: "",
      updatedAt: "",
    }],
    total: 1,
    page: 1,
    limit: 100,
  })),
}))

/** 9.3 测试页（FR-E1/E2/E6）：引导态、输入门控、发送链路、错误与重试。 */
describe("ChatPage", () => {
  beforeEach(() => {
    streamMock.mockReset()
    createSessionMock.mockClear()
    useUiStore.setState({ isSidebarCollapsed: false, selectedCategoryId: null })
    useChatStore.getState().reset()
  })

  it('guideState_inputDisabled_withoutCategory', async () => {
    renderWithProviders(<ChatPage />)
    expect(screen.getByTestId('chat-guide')).toBeTruthy()
    const textarea = screen.getByRole('textbox')
    expect((textarea as HTMLTextAreaElement).disabled).toBe(true)
  })

  it('sendFlow_createsSession_thenStreams', async () => {
    useUiStore.setState({ isSidebarCollapsed: false, selectedCategoryId: '3f2504e0-4f89-11d3-9a0c-0305e82c8888' })
    streamMock.mockImplementation(async (_body, handlers) => {
      handlers.onSources([{ rank: 1, chunkId: 'c-1', documentId: 'd-1', documentTitle: '指南', chunkIndex: 0, content: '内容', similarity: 0.9 }])
      handlers.onDelta('回答', 'a-1')
      handlers.onDone({ promptTokens: 5, completionTokens: 3 })
    })
    renderWithProviders(<ChatPage />)
    const user = userEvent.setup()
    const textarea = screen.getByRole('textbox')
    await user.type(textarea, '入职流程是什么{Enter}')
    expect(createSessionMock).toHaveBeenCalledWith('3f2504e0-4f89-11d3-9a0c-0305e82c8888')
    expect(streamMock).toHaveBeenCalledTimes(1)
    expect(screen.getByTestId('assistant-bubble')).toBeTruthy()
  })

  it('streamError_showsRetry_andRetryResends', async () => {
    useUiStore.setState({ isSidebarCollapsed: false, selectedCategoryId: '3f2504e0-4f89-11d3-9a0c-0305e82c8888' })
    streamMock.mockImplementation(async (_body, handlers) => {
      handlers.onSources([])
      handlers.onError('对话模型服务暂时不可用')
    })
    renderWithProviders(<ChatPage />)
    const user = userEvent.setup()
    const textarea = screen.getByRole('textbox')
    await user.type(textarea, '第一问{Enter}')
    await screen.findByTestId("error-alert")
    expect(screen.getByTestId("retry-button")).toBeTruthy()
    await user.click(screen.getByTestId("retry-button"))
    expect(streamMock).toHaveBeenCalledTimes(2)
  })
})
