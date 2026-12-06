import { App, Alert, Button, Input, Modal, Space } from 'antd'
import { useCallback, useState } from 'react'
import { CategorySingleSelect } from '@/features/category/components/CategorySingleSelect'
import { MESSAGES } from '@/i18n/zh-CN'
import { ApiError } from '@/shared/api/client'
import { submitWebPage } from '../api'

/**
 * 9.3 网页采集弹窗：URL + 知识库选择 + 提交。
 * 提交时就能发现的问题（非法/被拦截/不可达/超时/非网页/超限）在弹窗内直接显示原因，弹窗不关闭；
 * 受理 → 提示"已加入处理队列"并关闭；页面无正文 → 提示原因并关闭（列表出现 FAILED 记录）。
 */
export function WebCollectModal({ open, defaultCategoryId, onClose, onSubmitted }: {
  open: boolean
  defaultCategoryId?: string
  onClose: () => void
  onSubmitted?: () => void
}) {
  const { message } = App.useApp()
  const [url, setUrl] = useState('')
  const [categoryId, setCategoryId] = useState<string | undefined>(defaultCategoryId)
  const [submitting, setSubmitting] = useState(false)
  const [inlineError, setInlineErrorState] = useState<string | null>(null)

  const close = useCallback(() => {
    setUrl('')
    setInlineErrorState(null)
    onClose()
  }, [onClose])

  const submit = useCallback(async () => {
    if (!categoryId) {
      message.warning(MESSAGES.documents.uploadCategoryRequired)
      return
    }
    const trimmed = url.trim()
    if (!trimmed) {
      setInlineErrorState(MESSAGES.webingest.urlRequired)
      return
    }
    setSubmitting(true)
    setInlineErrorState(null)
    try {
      const result = await submitWebPage(trimmed, categoryId)
      if (result.status === 'FAILED') {
        // 7.6：页面没有提取到正文 → 提示原因并关闭弹窗（列表里出现 FAILED 记录）
        message.warning(MESSAGES.webingest.failedNotice + result.errorMessage)
        onSubmitted?.()
        close()
        return
      }
      message.success(MESSAGES.webingest.queuedMessage)
      onSubmitted?.()
      close()
    } catch (error) {
      // 提交时就能发现的问题：弹窗内直接显示原因，不关闭
      setInlineErrorState(error instanceof ApiError ? error.message : MESSAGES.webingest.submitFailed)
    } finally {
      setSubmitting(false)
    }
  }, [url, categoryId, message, close, onSubmitted])

  const renderInlineError = () =>
    inlineError === null
      ? null
      : <Alert type='error' showIcon title={inlineError} style={{ marginBottom: 12 }} />

  return (
    <Modal
      title={MESSAGES.webingest.modalTitle}
      open={open}
      onCancel={close}
      footer={null}
      destroyOnHidden
    >
      {renderInlineError()}
      <Space orientation='vertical' style={{ width: '100%' }} size='middle'>
        <Input
          value={url}
          placeholder={MESSAGES.webingest.urlPlaceholder}
          onChange={(event) => setUrl(event.target.value)}
          onPressEnter={() => void submit()}
        />
        <CategorySingleSelect value={categoryId} onChange={(next) => setCategoryId(next)} />
        <Button type='primary' loading={submitting} onClick={() => void submit()}>
          {MESSAGES.webingest.submit}
        </Button>
      </Space>
    </Modal>
  )
}
