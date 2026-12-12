import { beforeEach, describe, expect, it, vi } from 'vitest'
import { screen, waitFor } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { renderWithProviders } from '@/test/utils'
import { useUiStore } from '@/stores/uiStore'
import { useChatStore } from '@/features/chat/chatStore'
import { MESSAGES } from '@/i18n/zh-CN'
import ChatPage from './ChatPage'

const streamMock = vi.fn()
const createSessionMock = vi.fn(async () => ({
  id: '3f2504e0-4f89-11d3-9a0c-0305e82c9999',
  categoryIds: ['3f2504e0-4f89-11d3-9a0c-0305e82c8888'],
  title: '',
  createdAt: '',
  updatedAt: '',
}))

vi.mock('@/features/chat/api', () => ({
  createSession: (...args: unknown[]) => createSessionMock(...(args as [])),
  deleteSession: vi.fn(async () => undefined),
  fetchMessages: vi.fn(async () => ({ items: [], total: 0, page: 1, limit: 20 })),
  sendMessageNonStream: vi.fn(),
  fetchCitationImages: vi.fn(async () => []),
}))

vi.mock('@/shared/sse/useChatStream', () => ({
  streamChat: (...args: unknown[]) => streamMock(...(args as [])),
}))

const fetchCategoriesMock = vi.fn(async () => ({
  items: [{
    id: "3f2504e0-4f89-11d3-9a0c-0305e82c8888",
    name: "M4测试库",
    description: null,
    documentCount: 1,
    descriptionPresent: true,
    readyDocumentCount: 1,
    memoCount: 0,
    chunkCount: 2,
    version: 0,
    createdAt: "",
    updatedAt: "",
  }],
  total: 1,
  page: 1,
  limit: 100,
}))

vi.mock('@/features/category/api', () => ({
  fetchCategories: (...args: unknown[]) => fetchCategoriesMock(...(args as [])),
}))

/** 9.3/16.11 测试页（FR-E1/E2/E6）：引导态、输入门控、发送链路、错误与重试。 */
describe("ChatPage", () => {
  beforeEach(() => {
    streamMock.mockReset()
    createSessionMock.mockClear()
    fetchCategoriesMock.mockClear()
    useUiStore.setState({ isSidebarCollapsed: false, selectedCategoryIds: [] })
    useChatStore.getState().reset()
  })

  it('guideState_inputDisabled_withoutCategory', async () => {
    renderWithProviders(<ChatPage />)
    expect(screen.getByTestId('chat-guide')).toBeTruthy()
    expect(screen.getByTestId('chat-guide')).toHaveTextContent('先选择要查阅的知识库')
    const textarea = screen.getByRole('textbox')
    expect((textarea as HTMLTextAreaElement).disabled).toBe(true)
  })

  /** 16.11：已选集合但未提问时，引导提示显示已选知识库个数。 */
  it('guideState_withSelection_showsSelectedCount', async () => {
    useUiStore.setState({
      isSidebarCollapsed: false,
      selectedCategoryIds: ['3f2504e0-4f89-11d3-9a0c-0305e82c8888', '4f2504e0-4f89-11d3-9a0c-0305e82c7777'],
    })
    renderWithProviders(<ChatPage />)
    expect(screen.getByTestId('chat-guide')).toHaveTextContent('已选择 2 个知识库，输入问题开始提问')
    const textarea = screen.getByRole('textbox')
    expect((textarea as HTMLTextAreaElement).disabled).toBe(false)
  })

  it('sendFlow_createsSession_thenStreams', async () => {
    useUiStore.setState({ isSidebarCollapsed: false, selectedCategoryIds: ['3f2504e0-4f89-11d3-9a0c-0305e82c8888'] })
    streamMock.mockImplementation(async (_body, handlers) => {
      handlers.onSources([{ rank: 1, chunkId: 'c-1', documentId: 'd-1', documentTitle: '指南', categoryName: 'M4测试库', chunkIndex: 0, content: '内容', similarity: 0.9 }])
      handlers.onDelta('回答', 'a-1')
      handlers.onDone({ promptTokens: 5, completionTokens: 3 })
    })
    renderWithProviders(<ChatPage />)
    const user = userEvent.setup()
    const textarea = screen.getByRole('textbox')
    await user.type(textarea, '入职流程是什么{Enter}')
    expect(createSessionMock).toHaveBeenCalledWith(['3f2504e0-4f89-11d3-9a0c-0305e82c8888'])
    expect(streamMock).toHaveBeenCalledTimes(1)
    expect(screen.getByTestId('assistant-bubble')).toBeTruthy()
  })

  it('streamError_showsRetry_andRetryResends', async () => {
    useUiStore.setState({ isSidebarCollapsed: false, selectedCategoryIds: ['3f2504e0-4f89-11d3-9a0c-0305e82c8888'] })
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

  /** 16.11/FR-E1：增删任何一个库都确认「将开启新会话」；确认后清空会话并应用新集合。 */
  it('categoryChange_withExistingSession_confirmsAndClears', async () => {
    const CAT1 = '3f2504e0-4f89-11d3-9a0c-0305e82c8888'
    const CAT2 = '4f2504e0-4f89-11d3-9a0c-0305e82c7777'
    fetchCategoriesMock.mockResolvedValue({
      items: [
        { id: CAT1, name: '甲库', description: null, documentCount: 1, descriptionPresent: true, readyDocumentCount: 1, memoCount: 1, chunkCount: 2, version: 0, createdAt: '', updatedAt: '' },
        { id: CAT2, name: '乙库', description: null, documentCount: 2, descriptionPresent: true, readyDocumentCount: 2, memoCount: 2, chunkCount: 4, version: 0, createdAt: '', updatedAt: '' },
      ],
      total: 2,
      page: 1,
      limit: 100,
    })
    useUiStore.setState({ isSidebarCollapsed: false, selectedCategoryIds: [CAT1] })
    streamMock.mockImplementation(async (_body, handlers) => {
      handlers.onSources([])
      handlers.onDelta('答', 'a-1')
      handlers.onDone({ promptTokens: 1, completionTokens: 1 })
    })
    renderWithProviders(<ChatPage />)
    const user = userEvent.setup()
    await user.type(screen.getByRole('textbox'), '第一问{Enter}')
    await screen.findByTestId('assistant-bubble')
    // 增选第二个库 → 触发「将开启新会话」确认
    await user.click(screen.getByRole('combobox'))
    await user.click(await screen.findByTitle(/乙库（/))
    expect(screen.getAllByText(/将开启新会话/).length).toBeGreaterThan(0)
    await user.click(screen.getByRole('button', { name: /OK|确定/ }))
    await waitFor(() => expect(useChatStore.getState().sessionId).toBeNull())
    expect(useUiStore.getState().selectedCategoryIds).toEqual([CAT1, CAT2])
  })
})

/** M5B 评审修改批次（S1 输入条 hint、S2 清空按钮小按钮）。 */
describe('ChatPage M5B 评审修改（S1/S2）', () => {
  beforeEach(() => {
    useUiStore.setState({ isSidebarCollapsed: false, selectedCategoryIds: [] })
    useChatStore.getState().reset()
  })

  it('inputHint_underInputBar_withSelectedCount_S1', () => {
    useUiStore.setState({
      isSidebarCollapsed: false,
      selectedCategoryIds: ['3f2504e0-4f89-11d3-9a0c-0305e82c8888', '4f2504e0-4f89-11d3-9a0c-0305e82c7777'],
    })
    renderWithProviders(<ChatPage />)
    const hint = document.querySelector('.kb-chat-input-hint')
    expect(hint).not.toBeNull()
    expect(hint?.textContent).toBe(
      MESSAGES.chat.inputHint.replace('{n}', '2'),
    )
  })

  it('clearSessionButton_leftSmallButton_S2', () => {
    renderWithProviders(<ChatPage />)
    expect(screen.getByTestId('clear-session-button')).toHaveClass('kb-chat-side-clear')
  })
})

/** D33/17.10 第 8 行：对话页左栏合计分行显示文档数、备忘数（备忘不并入文档）。 */
describe('ChatPage 左栏统计行（D33）', () => {
  it('selectedStats_showsMemoCountSeparately', async () => {
    const CAT1 = '3f2504e0-4f89-11d3-9a0c-0305e82c8888'
    fetchCategoriesMock.mockResolvedValue({
      items: [
        { id: CAT1, name: '甲库', description: null, documentCount: 1, descriptionPresent: true, readyDocumentCount: 1, memoCount: 4, chunkCount: 2, version: 0, createdAt: '', updatedAt: '' },
      ],
      total: 1,
      page: 1,
      limit: 100,
    })
    useUiStore.setState({ isSidebarCollapsed: false, selectedCategoryIds: [CAT1] })
    renderWithProviders(<ChatPage />)
    await screen.findByText((_, element) =>
      element?.className === 'kb-chat-side-stats' &&
      (element.textContent ?? '').includes('4 条备忘'))
    expect(document.querySelector('.kb-chat-side-stats')?.textContent).toContain('1 份文档')
    expect(document.querySelector('.kb-chat-side-stats')?.textContent).not.toContain('5 份文档')
  })
})
