import { afterEach, describe, expect, it, vi } from 'vitest'
import { renderWithProviders } from '@/test/utils'
import { MESSAGES } from '@/i18n/zh-CN'
import { ApiError } from '@/shared/api/client'
import { submitWebPage } from './api'
import { WebCollectModal } from './components/WebCollectModal'

vi.mock('./api', () => ({ submitWebPage: vi.fn() }))
vi.mock('@/features/category/api', () => ({
  fetchCategories: vi.fn().mockResolvedValue({ items: [], total: 0, page: 1, limit: 100 }),
}))

/**
 * 9.3 网页采集弹窗测试：空 URL 内联报错不发请求；受理后关闭并通知父组件；
 * 提交期错误内联展示且弹窗不关闭；无正文失败提示后关闭。
 */
describe('WebCollectModal', () => {
  afterEach(() => {
    vi.clearAllMocks()
  })

  it('emptyUrl_showsInlineError_withoutApiCall', async () => {
    const userEvent = (await import('@testing-library/user-event')).default
    const { screen, within } = await import('@testing-library/react')
    renderWithProviders(<WebCollectModal open defaultCategoryId='cat-1' onClose={vi.fn()} />)
    const dialog = screen.getByRole('dialog')
    await userEvent.click(within(dialog).getByRole('button', { name: MESSAGES.webingest.submit }))
    await vi.waitFor(() => {
      expect(within(dialog).getByText(MESSAGES.webingest.urlRequired, { exact: false })).toBeTruthy()
    })
    expect(submitWebPage).not.toHaveBeenCalled()
  })

  it('acceptedRequest_closesWithQueuedMessage_andNotifiesParent', async () => {
    const userEvent = (await import('@testing-library/user-event')).default
    const { screen, within } = await import('@testing-library/react')
    vi.mocked(submitWebPage).mockResolvedValueOnce({
      documentId: 'a1b2c3d4-0000-4000-8000-000000000009',
      status: 'PENDING',
      errorCode: null,
      errorMessage: null,
      title: '页面',
      changed: true,
    })
    const onClose = vi.fn()
    const onSubmitted = vi.fn()
    renderWithProviders(
      <WebCollectModal open defaultCategoryId='cat-1' onClose={onClose} onSubmitted={onSubmitted} />,
    )
    const dialog = screen.getByRole('dialog')
    await userEvent.type(within(dialog).getByRole('textbox'), 'http://public.example/a')
    await userEvent.click(within(dialog).getByRole('button', { name: MESSAGES.webingest.submit }))
    await vi.waitFor(() => {
      expect(onClose).toHaveBeenCalled()
    })
    expect(onSubmitted).toHaveBeenCalled()
    expect(submitWebPage).toHaveBeenCalledWith('http://public.example/a', 'cat-1')
  })

  it('submitRejection_showsInlineError_andStaysOpen', async () => {
    const userEvent = (await import('@testing-library/user-event')).default
    const { screen, within } = await import('@testing-library/react')
    vi.mocked(submitWebPage).mockRejectedValueOnce(
      new ApiError(422, 'WEB_URL_BLOCKED', 'URL 指向内网、本机或保留地址，已被安全策略拦截', null, null),
    )
    const onClose = vi.fn()
    renderWithProviders(
      <WebCollectModal open defaultCategoryId='cat-1' onClose={onClose} />,
    )
    const dialog = screen.getByRole('dialog')
    await userEvent.type(within(dialog).getByRole('textbox'), 'http://127.0.0.1/')
    await userEvent.click(within(dialog).getByRole('button', { name: MESSAGES.webingest.submit }))
    await vi.waitFor(() => {
      expect(within(dialog).getByText('已被安全策略拦截', { exact: false })).toBeTruthy()
    })
    expect(onClose).not.toHaveBeenCalled()
  })

  it('noTextResponse_warnsAndCloses', async () => {
    const userEvent = (await import('@testing-library/user-event')).default
    const { screen, within } = await import('@testing-library/react')
    vi.mocked(submitWebPage).mockResolvedValueOnce({
      documentId: 'a1b2c3d4-0000-4000-8000-00000000000a',
      status: 'FAILED',
      errorCode: 'WEB_PAGE_NO_TEXT',
      errorMessage: '页面没有提取到正文，可能需要 JavaScript 渲染',
      title: '空页面',
      changed: true,
    })
    const onClose = vi.fn()
    const onSubmitted = vi.fn()
    renderWithProviders(
      <WebCollectModal open defaultCategoryId='cat-1' onClose={onClose} onSubmitted={onSubmitted} />,
    )
    const dialog = screen.getByRole('dialog')
    await userEvent.type(within(dialog).getByRole('textbox'), 'http://public.example/empty')
    await userEvent.click(within(dialog).getByRole('button', { name: MESSAGES.webingest.submit }))
    await vi.waitFor(() => {
      expect(onClose).toHaveBeenCalled()
    })
    expect(onSubmitted).toHaveBeenCalled()
  })
})
