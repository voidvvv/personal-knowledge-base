import { act, screen, waitFor, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { renderWithProviders } from '@/test/utils'
import { useUiStore } from '@/stores/uiStore'
import { useChatStore } from '@/features/chat/chatStore'
import { SHELL_NARROW_MEDIA_QUERY } from '@/app/layout/shell'
import ChatPage from './ChatPage'

const CAT1 = '3f2504e0-4f89-11d3-9a0c-0305e82c8888'
const CAT2 = '4f2504e0-4f89-11d3-9a0c-0305e82c7777'

const streamMock = vi.fn()
const createSessionMock = vi.fn(async () => ({
  id: '3f2504e0-4f89-11d3-9a0c-0305e82c9999',
  categoryIds: [CAT1],
  title: '',
  createdAt: '',
  updatedAt: '',
}))
const deleteSessionMock = vi.fn(async () => undefined)
type CitationImageSummary = { imageId: string; seq: number; mimeType: string; byteSize: number }
const citationImagesMock = vi.fn(async (): Promise<CitationImageSummary[]> => [])

vi.mock('@/features/chat/api', () => ({
  createSession: (...args: unknown[]) => createSessionMock(...(args as [])),
  deleteSession: (...args: unknown[]) => deleteSessionMock(...(args as [])),
  fetchMessages: vi.fn(async () => ({ items: [], total: 0, page: 1, limit: 20 })),
  sendMessageNonStream: vi.fn(),
  fetchCitationImages: (...args: unknown[]) => citationImagesMock(...(args as [])),
}))

vi.mock('@/shared/sse/useChatStream', () => ({
  streamChat: (...args: unknown[]) => streamMock(...(args as [])),
}))

function category(id: string, name: string, documentCount = 1, memoCount = 0, chunkCount = 2) {
  return {
    id,
    name,
    description: null,
    descriptionPresent: true,
    documentCount,
    readyDocumentCount: documentCount,
    memoCount,
    chunkCount,
    version: 0,
    createdAt: '',
    updatedAt: '',
  }
}

const fetchCategoriesMock = vi.fn(async () => ({
  items: [category(CAT1, 'M4测试库')],
  total: 1,
  page: 1,
  limit: 100,
}))

vi.mock('@/features/category/api', () => ({
  fetchCategories: (...args: unknown[]) => fetchCategoriesMock(...(args as [])),
}))

const originalMatchMedia = window.matchMedia
const originalInnerHeight = window.innerHeight
const originalVisualViewport = Object.getOwnPropertyDescriptor(window, 'visualViewport')

/** 只让外壳窄屏查询命中（其余查询按全局桩返回不命中）。 */
function stubNarrowScreen(): void {
  const stub = (query: string): MediaQueryList => ({
    matches: query === SHELL_NARROW_MEDIA_QUERY,
    media: query,
    onchange: null,
    addListener: () => undefined,
    removeListener: () => undefined,
    addEventListener: () => undefined,
    removeEventListener: () => undefined,
    dispatchEvent: () => false,
  })
  window.matchMedia = stub as unknown as typeof window.matchMedia
}

interface FakeViewport {
  height: number
  offsetTop: number
  listeners: Set<() => void>
}

function installVisualViewport(height: number, offsetTop = 0): FakeViewport {
  const fake: FakeViewport = { height, offsetTop, listeners: new Set<() => void>() }
  Object.defineProperty(window, 'innerHeight', { configurable: true, value: 800 })
  Object.defineProperty(window, 'visualViewport', {
    configurable: true,
    value: {
      get height() {
        return fake.height
      },
      get offsetTop() {
        return fake.offsetTop
      },
      addEventListener: (type: string, listener: () => void) => {
        if (type === 'resize' || type === 'scroll') {
          fake.listeners.add(listener)
        }
      },
      removeEventListener: (_type: string, listener: () => void) => {
        fake.listeners.delete(listener)
      },
    },
  })
  return fake
}

function fireViewportChange(fake: FakeViewport): void {
  act(() => {
    for (const listener of [...fake.listeners]) {
      listener()
    }
  })
}

beforeEach(() => {
  streamMock.mockReset()
  createSessionMock.mockClear()
  deleteSessionMock.mockClear()
  citationImagesMock.mockReset()
  citationImagesMock.mockResolvedValue([])
  fetchCategoriesMock.mockReset()
  fetchCategoriesMock.mockResolvedValue({
    items: [category(CAT1, 'M4测试库')],
    total: 1,
    page: 1,
    limit: 100,
  })
  useUiStore.setState({ isSidebarCollapsed: false, selectedCategoryIds: [] })
  useChatStore.getState().reset()
})

afterEach(() => {
  window.matchMedia = originalMatchMedia
  Object.defineProperty(window, 'innerHeight', { configurable: true, value: originalInnerHeight })
  if (originalVisualViewport === undefined) {
    Reflect.deleteProperty(window, 'visualViewport')
  } else {
    Object.defineProperty(window, 'visualViewport', originalVisualViewport)
  }
})

async function openDrawer(user: ReturnType<typeof userEvent.setup>) {
  await user.click(screen.getByTestId('chat-category-trigger'))
  return screen.findByRole('dialog', { name: '选择知识库' })
}

/** FR-N8 / 02·19.6：窄屏底部选库、固定输入、服务端/客户端行为与桌面一致。 */
describe('ChatPage 手机形态（FR-N8 / 19.6）', () => {
  it('narrow_hidesSidePanel_showsBottomSheetTrigger', () => {
    stubNarrowScreen()
    renderWithProviders(<ChatPage />)
    expect(document.querySelector('aside.kb-chat-side')).toBeNull()
    expect(document.querySelector('.kb-chat-layout')).toHaveClass('kb-chat-layout-narrow')
    const trigger = screen.getByTestId('chat-category-trigger')
    expect(trigger).toHaveTextContent('选择知识库 · 已选 0 个')
    expect(screen.getByRole('textbox', { name: '向知识库提问' })).toBeDisabled()
  })

  /** 空会话：点选项只更新集合，面板保持打开（可继续多选），「完成」收起。 */
  it('narrow_selectCategory_updatesStore_keepsDrawerOpen_doneCloses', async () => {
    stubNarrowScreen()
    fetchCategoriesMock.mockResolvedValue({
      items: [category(CAT1, '甲库'), category(CAT2, '乙库', 2, 1, 4)],
      total: 2,
      page: 1,
      limit: 100,
    })
    const user = userEvent.setup()
    renderWithProviders(<ChatPage />)
    const dialog = await openDrawer(user)
    await user.click(within(dialog).getByRole('checkbox', { name: /甲库/ }))
    await waitFor(() => expect(useUiStore.getState().selectedCategoryIds).toEqual([CAT1]))
    expect(screen.getByRole('dialog', { name: '选择知识库' })).toBeInTheDocument()
    await user.click(within(dialog).getByTestId('mobile-select-all'))
    await waitFor(() => expect(useUiStore.getState().selectedCategoryIds).toEqual([CAT1, CAT2]))
    // 取消勾选走另一条分支，再选回，验证多选可增可减。
    await user.click(within(dialog).getByRole('checkbox', { name: /甲库/ }))
    await waitFor(() => expect(useUiStore.getState().selectedCategoryIds).toEqual([CAT2]))
    await user.click(within(dialog).getByRole('checkbox', { name: /甲库/ }))
    await waitFor(() => expect(useUiStore.getState().selectedCategoryIds).toEqual([CAT2, CAT1]))
    await user.click(screen.getByTestId('mobile-category-done'))
    await waitFor(() => {
      expect(document.querySelector('.ant-drawer-open')).toBeNull()
    }, { timeout: 2000 })
  })

  /** 面板承载统计行、清空会话与 44px 触控目标；关闭后选中状态保持（uiStore 不被面板清掉）。 */
  it('narrow_drawer_showsStats_clear_andKeepsSelectionAfterClose', async () => {
    stubNarrowScreen()
    fetchCategoriesMock.mockResolvedValue({
      items: [category(CAT1, '甲库', 1, 4, 2)],
      total: 1,
      page: 1,
      limit: 100,
    })
    useUiStore.setState({ isSidebarCollapsed: false, selectedCategoryIds: [CAT1] })
    const user = userEvent.setup()
    renderWithProviders(<ChatPage />)
    const dialog = await openDrawer(user)
    expect(within(dialog).getByText(/已选 1 个知识库/)).toBeInTheDocument()
    expect(within(dialog).getByText(/4 条备忘/)).toBeInTheDocument()
    expect(within(dialog).getByRole('button', { name: '清空会话' })).toHaveClass('kb-touch-target')
    expect(within(dialog).getByTestId('mobile-category-done')).toHaveClass('kb-touch-target')
    await user.click(screen.getByTestId('mobile-category-done'))
    await waitFor(() => {
      expect(document.querySelector('.ant-drawer-open')).toBeNull()
    }, { timeout: 2000 })
    expect(useUiStore.getState().selectedCategoryIds).toEqual([CAT1])
    expect(screen.getByTestId('chat-category-trigger')).toHaveTextContent('已选 1 个')
  })

  /** FR-E1：已有会话时增删库仍确认「将开启新会话」，确认后清空会话并应用新集合。 */
  it('narrow_changeCategory_withSession_confirmsAndClears', async () => {
    stubNarrowScreen()
    fetchCategoriesMock.mockResolvedValue({
      items: [category(CAT1, '甲库'), category(CAT2, '乙库')],
      total: 2,
      page: 1,
      limit: 100,
    })
    useUiStore.setState({ isSidebarCollapsed: false, selectedCategoryIds: [CAT1] })
    useChatStore.setState({ sessionId: 'session-1' })
    const user = userEvent.setup()
    renderWithProviders(<ChatPage />)
    const dialog = await openDrawer(user)
    await user.click(within(dialog).getByRole('checkbox', { name: /乙库/ }))
    expect((await screen.findAllByText(/将开启新会话/)).length).toBeGreaterThan(0)
    await user.click(screen.getByRole('button', { name: /OK|确定/ }))
    await waitFor(() => expect(useChatStore.getState().sessionId).toBeNull())
    expect(deleteSessionMock).toHaveBeenCalledWith('session-1')
    expect(useUiStore.getState().selectedCategoryIds).toEqual([CAT1, CAT2])
    await waitFor(() => {
      expect(document.querySelector('.ant-drawer-open')).toBeNull()
    }, { timeout: 2000 })
  })

  it('narrow_clearSession_fromDrawer_resetsChat', async () => {
    stubNarrowScreen()
    useChatStore.setState({ sessionId: 'session-1' })
    const user = userEvent.setup()
    renderWithProviders(<ChatPage />)
    const dialog = await openDrawer(user)
    await user.click(within(dialog).getByRole('button', { name: '清空会话' }))
    await waitFor(() => expect(useChatStore.getState().sessionId).toBeNull())
    expect(deleteSessionMock).toHaveBeenCalledWith('session-1')
  })

  /** 键盘/focus：触发按钮可用键盘 Enter 打开，面板有读屏名，输入/清空/完成都有可访问名。 */
  it('narrow_trigger_keyboardOperable_andAccessibleNames', async () => {
    stubNarrowScreen()
    useUiStore.setState({ isSidebarCollapsed: false, selectedCategoryIds: [CAT1, CAT2] })
    const user = userEvent.setup()
    renderWithProviders(<ChatPage />)
    expect(screen.getByRole('button', { name: '选择知识库（已选 2 个）' })).toBeInTheDocument()
    expect(screen.getByRole('textbox', { name: '向知识库提问' })).toBeInTheDocument()
    const trigger = screen.getByTestId('chat-category-trigger')
    trigger.focus()
    expect(trigger).toHaveFocus()
    await user.keyboard('{Enter}')
    const dialog = await screen.findByRole('dialog', { name: '选择知识库' })
    expect(within(dialog).getByRole('button', { name: '清空会话' })).toBeInTheDocument()
    expect(within(dialog).getByRole('button', { name: /完\s*成/ })).toBeInTheDocument()
    expect(within(dialog).getByRole('group', { name: '选择知识库' })).toBeInTheDocument()
  })

  /** 02·19.6：visualViewport.resize/scroll 更新 --kb-keyboard-inset（不用 window.resize）。 */
  it('narrow_visualViewportChange_updatesKeyboardInsetVariable', () => {
    stubNarrowScreen()
    const fake = installVisualViewport(800)
    renderWithProviders(<ChatPage />)
    const layout = document.querySelector('.kb-chat-layout')
    expect(layout).not.toBeNull()
    expect((layout as HTMLElement).style.getPropertyValue('--kb-keyboard-inset')).toBe('0px')
    fake.height = 500
    fireViewportChange(fake)
    expect((layout as HTMLElement).style.getPropertyValue('--kb-keyboard-inset')).toBe('300px')
    fake.offsetTop = 30
    fake.height = 520
    fireViewportChange(fake)
    expect((layout as HTMLElement).style.getPropertyValue('--kb-keyboard-inset')).toBe('250px')
  })

  it('narrow_inputZone_isFixedMobileVariant', () => {
    stubNarrowScreen()
    renderWithProviders(<ChatPage />)
    expect(document.querySelector('.kb-chat-input-zone')).toHaveClass('kb-chat-input-zone-mobile')
    expect(document.querySelector('.kb-chat-scroll')).toHaveClass('kb-chat-scroll-narrow')
  })

  /** FR-N6 / M7：窄屏引用卡里的带图备忘按现存 MEMO id 懒加载并渲染缩略图。 */
  it('narrow_memoCitationWithImage_rendersThumbnail', async () => {
    stubNarrowScreen()
    useUiStore.setState({ isSidebarCollapsed: false, selectedCategoryIds: [CAT1] })
    citationImagesMock.mockResolvedValue([{
      imageId: '9f2504e0-4f89-11d3-9a0c-0305e82c3309',
      seq: 1,
      mimeType: 'image/jpeg',
      byteSize: 128,
    }])
    useChatStore.setState({
      sessionId: 'session-1',
      messages: [{
        id: 'message-1',
        role: 'ASSISTANT',
        content: '这是回答 [1]',
        status: 'COMPLETE',
        errorMessage: null,
        usage: null,
        timeFilter: null,
        citations: [{
          rank: 1,
          chunkId: '3f2504e0-4f89-11d3-9a0c-0305e82c3301',
          documentId: '3f2504e0-4f89-11d3-9a0c-0305e82c3302',
          documentTitle: '联系人备忘',
          categoryName: null,
          chunkIndex: 0,
          content: '联系人李工',
          similarity: 0.9,
          documentExists: true,
          sourceType: 'MEMO',
          recordedAt: '2026-11-20T06:30:00Z',
          referenced: true,
        }],
      }],
    })
    renderWithProviders(<ChatPage />)
    const thumbnail = await screen.findByTestId('citation-thumbnail')
    expect(thumbnail).toHaveAttribute('loading', 'lazy')
    expect(thumbnail).toHaveClass('kb-cite-thumb')
    expect(thumbnail.getAttribute('src')).toContain(
      '/memos/3f2504e0-4f89-11d3-9a0c-0305e82c3302/images/9f2504e0-4f89-11d3-9a0c-0305e82c3309/thumbnail',
    )
  })

  /** 桌面形态保持原样：固定左栏 aside、卡片内输入区、没有手机触发按钮与底部面板。 */
  it('desktop_keepsSidePanel_andHidesMobileTrigger', async () => {
    const user = userEvent.setup()
    renderWithProviders(<ChatPage />)
    expect(document.querySelector('aside.kb-chat-side')).not.toBeNull()
    expect(document.querySelector('.kb-chat-layout')).not.toHaveClass('kb-chat-layout-narrow')
    expect(screen.queryByTestId('chat-category-trigger')).toBeNull()
    expect(document.querySelector('.kb-chat-input-zone')).not.toHaveClass('kb-chat-input-zone-mobile')
    expect(screen.queryByRole('dialog', { name: '选择知识库' })).toBeNull()
    // 桌面左栏的清空按钮沿用原 testid/类名，点击仍重置会话。
    await user.click(screen.getByTestId('clear-session-button'))
    await waitFor(() => expect(useChatStore.getState().sessionId).toBeNull())
  })
})
