import { useEffect, useMemo, useRef, useState, type ChangeEvent } from 'react'
import { CameraOutlined, PictureOutlined } from '@ant-design/icons'
import {
  Alert, Button, Input, Popconfirm, Radio, Select, Skeleton, Typography, message,
} from 'antd'
import { useNavigate } from 'react-router'
import { MESSAGES } from '@/i18n/zh-CN'
import { ApiError } from '@/shared/api/client'
import { SoftBadge } from '@/shared/components/SoftBadge'
import { formatBeijingDateTime } from '@/shared/format/time'
import { useDebouncedValue } from '@/shared/hooks/useDebouncedValue'
import { useCategories } from '@/features/category/hooks'
import { memoImageUrl } from '@/features/memo/api'
import { MemoFactsDrawer } from '@/features/memo/components/MemoFactsDrawer'
import {
  clearMemoDraft, hasMemoDraftContent, isMemoDraftEmpty, readMemoDraft, writeMemoDraft,
} from '@/features/memo/draft'
import { compressImage } from '@/features/memo/image'
import {
  useCreateMemo, useDeleteMemo, useInfiniteMemos, useMemoDetail, useRetryMemoIngest,
} from '@/features/memo/hooks'
import type { Memo, MemoImage } from '@/features/memo/schemas'
import { useDelayedDelete } from '@/features/memo/useDelayedDelete'

const t = MESSAGES.memo
const form = t.form
const list = t.list

const PRESET_MEMO_NAME = '备忘'
/** 20.5：单条上限 9 张；前端先挡一道，服务端仍照同一上限校验。 */
const MAX_MEMO_IMAGES = 9
const SEARCH_DEBOUNCE_MS = 300

const VALIDITY_TONE = {
  VALID: 'success',
  EXPIRED: 'warning',
  SUPERSEDED: 'neutral',
  NOT_STARTED: 'neutral',
} as const

type ListFilter = 'ALL' | 'VALID' | 'EXPIRED'
type FieldErrors = Record<string, string>

function fieldErrorsFrom(error: ApiError): FieldErrors {
  const result: FieldErrors = {}
  for (const detail of error.details ?? []) {
    result[detail.field] = detail.message
  }
  return result
}

function saveErrorMessage(error: unknown): string {
  if (error instanceof Error && error.name === 'AbortError') {
    return form.requestTimeout
  }
  return form.requestFailed
}

function imageAlt(index: number): string {
  return list.imageAlt.replace('{n}', String(index + 1))
}

function beijingRecordedAt(value: string): string {
  return formatBeijingDateTime(value) ?? value
}

/**
 * P6 备忘列表与新建区（docs/01 P6、docs/02 19.3.1/19.3.2、19.7）。
 * 手机优先：新建区常驻首屏，列表整行可点，点进已验收的 /memos/:id 详情页。
 * 桌面同一套组件，内容区限宽 720px 居中（19.8）。
 */
export default function MemosPage() {
  const navigate = useNavigate()
  const categoriesQuery = useCategories({ limit: 100 })

  // 草稿只在挂载时读一次；之后由表单状态驱动写回。
  const [initialDraft] = useState(() => readMemoDraft())
  const [content, setContent] = useState(initialDraft?.content ?? '')
  const [categoryId, setCategoryId] = useState<string | undefined>(initialDraft?.categoryId ?? undefined)
  const [validFrom, setValidFrom] = useState(initialDraft?.validFrom ?? '')
  const [validUntil, setValidUntil] = useState(initialDraft?.validUntil ?? '')
  const [occurredAt, setOccurredAt] = useState(initialDraft?.occurredAt ?? '')
  const [draftRestored, setDraftRestored] = useState(
    initialDraft !== null && hasMemoDraftContent(initialDraft),
  )
  const [optionsOpen, setOptionsOpen] = useState(false)
  const [files, setFiles] = useState<File[]>([])
  const [fieldErrors, setFieldErrors] = useState<FieldErrors>({})
  const [saveError, setSaveError] = useState<string | null>(null)
  const [lastSavedId, setLastSavedId] = useState<string | null>(null)
  const [keyword, setKeyword] = useState('')
  const [filter, setFilter] = useState<ListFilter>('ALL')
  const [factsFor, setFactsFor] = useState<Memo | null>(null)
  const [offline, setOffline] = useState(() => typeof navigator !== 'undefined' && navigator.onLine === false)

  const cameraInputRef = useRef<HTMLInputElement>(null)
  const pickInputRef = useRef<HTMLInputElement>(null)
  const loadMoreRef = useRef<HTMLDivElement>(null)

  const debouncedKeyword = useDebouncedValue(keyword, SEARCH_DEBOUNCE_MS)
  const listParams = useMemo(() => ({
    keyword: debouncedKeyword.trim() === '' ? undefined : debouncedKeyword.trim(),
    validity: filter === 'ALL' ? undefined : filter,
  }), [debouncedKeyword, filter])

  const memosQuery = useInfiniteMemos(listParams)
  const { hasNextPage, isFetchingNextPage, fetchNextPage } = memosQuery
  const createMemo = useCreateMemo()
  const retryIngest = useRetryMemoIngest()
  const deleteMemo = useDeleteMemo()
  const createdQuery = useMemoDetail(lastSavedId ?? '')

  const categories = categoriesQuery.data?.items ?? []
  const preset = categories.find((item) => item.name === PRESET_MEMO_NAME)
  const effectiveCategoryId = categoryId ?? preset?.id

  const items = useMemo(
    () => memosQuery.data?.pages.flatMap((page) => page.items) ?? [],
    [memosQuery.data],
  )
  const hasFilter = debouncedKeyword.trim() !== '' || filter !== 'ALL'
  const createdStatus = lastSavedId === null ? null : createdQuery.data?.processingStatus ?? null

  const { pendingId, requestDelete, undo } = useDelayedDelete({
    onDelete: (id) => {
      deleteMemo.mutate(id, {
        onSuccess: () => void message.success(list.deleted),
        onError: () => void message.error(list.deleteFailed),
      })
    },
  })

  // 本地草稿：每次改动写回单键 kb.memoDraft；全空时清键。
  useEffect(() => {
    const draft = {
      content,
      categoryId: categoryId ?? null,
      validFrom,
      validUntil,
      occurredAt,
    }
    if (isMemoDraftEmpty(draft)) {
      clearMemoDraft()
      return
    }
    writeMemoDraft(draft)
  }, [content, categoryId, validFrom, validUntil, occurredAt])

  // 没有网络：输入中的内容留在本地草稿（FR-K12），联网后由老板点保存。
  useEffect(() => {
    const goOnline = () => setOffline(false)
    const goOffline = () => setOffline(true)
    window.addEventListener('online', goOnline)
    window.addEventListener('offline', goOffline)
    return () => {
      window.removeEventListener('online', goOnline)
      window.removeEventListener('offline', goOffline)
    }
  }, [])

  // 上拉加载更多（19.7 第 6 条）：有下一页时观察列表尾部；不支持 IntersectionObserver
  // 的环境（含 jsdom）退回“加载更多”按钮，行为不依赖触屏事件。
  useEffect(() => {
    const node = loadMoreRef.current
    if (node === null || !hasNextPage || typeof IntersectionObserver !== 'function') {
      return
    }
    const observer = new IntersectionObserver((entries) => {
      if (entries.some((entry) => entry.isIntersecting) && !isFetchingNextPage) {
        void fetchNextPage()
      }
    }, { rootMargin: '200px' })
    observer.observe(node)
    return () => observer.disconnect()
  }, [hasNextPage, isFetchingNextPage, fetchNextPage])

  const resetForm = () => {
    setContent('')
    setCategoryId(undefined)
    setValidFrom('')
    setValidUntil('')
    setOccurredAt('')
    setFiles([])
    setFieldErrors({})
    setSaveError(null)
    setDraftRestored(false)
    setLastSavedId(null)
  }

  const clearDraft = () => {
    resetForm()
    clearMemoDraft()
  }

  const setContentAndResetFeedback = (value: string) => {
    setContent(value)
    setSaveError(null)
    setLastSavedId(null)
  }

  const handleSave = () => {
    if (content.trim() === '' && files.length === 0) {
      setSaveError(form.contentRequired)
      return
    }
    const draft = {
      content,
      categoryId: effectiveCategoryId ?? null,
      validFrom,
      validUntil,
      occurredAt,
    }
    // 保存前先落草稿：请求发不出去或超时，内容也还在。
    writeMemoDraft(draft)
    setSaveError(null)
    setFieldErrors({})
    setLastSavedId(null)
    createMemo.mutate({
      content,
      categoryId: effectiveCategoryId,
      validFrom: validFrom.trim() === '' ? null : validFrom.trim(),
      validUntil: validUntil.trim() === '' ? null : validUntil.trim(),
      occurredAt: occurredAt.trim() === '' ? null : occurredAt.trim(),
      images: files,
    }, {
      onSuccess: (memo) => {
        clearMemoDraft()
        setContent('')
        setCategoryId(undefined)
        setValidFrom('')
        setValidUntil('')
        setOccurredAt('')
        setFiles([])
        setFieldErrors({})
        setDraftRestored(false)
        setLastSavedId(memo.id)
        void message.success(form.savePending)
      },
      onError: (error) => {
        // 草稿已写入，失败不丢内容；字段错误尽量内联展示。
        if (error instanceof ApiError && error.code === 'VALIDATION_FAILED') {
          const errors = fieldErrorsFrom(error)
          setFieldErrors(errors)
          if (Object.keys(errors).length > 0) {
            return
          }
        }
        setSaveError(saveErrorMessage(error))
      },
    })
  }

  const handlePickedFiles = (picked: File[]) => {
    if (picked.length === 0) {
      return
    }
    const nonImage = picked.find((file) => !file.type.startsWith('image/'))
    if (nonImage !== undefined) {
      void message.error(form.onlyImages)
      return
    }
    const remaining = MAX_MEMO_IMAGES - files.length
    if (remaining <= 0) {
      void message.warning(form.maxImages)
      return
    }
    const accepted = picked.slice(0, remaining)
    if (picked.length > remaining) {
      void message.warning(form.maxImages)
    }
    void Promise.all(accepted.map((file) => compressImage(file))).then((compressed) => {
      setFiles((previous) => [...previous, ...compressed].slice(0, MAX_MEMO_IMAGES))
    })
  }

  const handleFileInput = (event: ChangeEvent<HTMLInputElement>) => {
    const picked = Array.from(event.target.files ?? [])
    event.target.value = ''
    handlePickedFiles(picked)
  }

  const removeFile = (index: number) => {
    setFiles((previous) => previous.filter((_file, position) => position !== index))
  }

  const retryRowIngest = (memo: Memo) => {
    retryIngest.mutate(memo.id, {
      onSuccess: () => void message.success(form.retryIngest),
      onError: () => void message.error(form.requestFailed),
    })
  }

  const openRow = (memo: Memo) => {
    navigate(`/memos/${memo.id}`)
  }

  const renderThumbnails = (memo: Memo, images: MemoImage[]) => {
    if (images.length === 0) {
      return null
    }
    const shown = images.slice(0, 3)
    return (
      <div className="kb-memo-thumbs">
        {shown.map((image, index) => (
          <img
            key={image.imageId}
            className="kb-memo-thumb"
            src={memoImageUrl(memo.id, image.imageId)}
            alt={imageAlt(index)}
            loading="lazy"
          />
        ))}
        {images.length > shown.length && (
          <span className="kb-memo-file">{list.imageMore.replace('{n}', String(images.length - shown.length))}</span>
        )}
      </div>
    )
  }

  const renderMemo = (memo: Memo) => {
    const images = memo.images ?? []
    const processing = memo.processingStatus ?? 'READY'
    const failed = processing === 'FAILED'
    const ingesting = processing === 'PENDING' || processing === 'PROCESSING'
    const safeContent = memo.content === '' ? MESSAGES.memo.detail.emptyContent : memo.content
    return (
      <div
        key={memo.id}
        className="kb-memo-item kb-touch-target"
        role="button"
        tabIndex={0}
        data-testid={`memo-item-${memo.id}`}
        aria-label={`${list.open}：${safeContent}`}
        onClick={() => openRow(memo)}
        onKeyDown={(event) => {
          if (event.target !== event.currentTarget) {
            return
          }
          if (event.key === 'Enter' || event.key === ' ') {
            event.preventDefault()
            openRow(memo)
          }
        }}
      >
        <div className="kb-memo-item-main">
          <div className="kb-memo-item-content">{safeContent}</div>
          {renderThumbnails(memo, images)}
          <div className="kb-memo-item-meta">
            <span>{beijingRecordedAt(memo.recordedAt)}</span>
            <SoftBadge
              tone={VALIDITY_TONE[memo.validity]}
              text={MESSAGES.memo.validity[memo.validity]}
            />
            {failed && <SoftBadge tone="danger" text={list.processingFailed} />}
            {ingesting && (
              <SoftBadge
                tone="neutral"
                text={t.detail.processing[processing as keyof typeof t.detail.processing] ?? processing}
              />
            )}
            {memo.organizeStatus === 'PENDING' && <SoftBadge tone="neutral" text={list.suggestPending} />}
          </div>
        </div>
        <div
          className="kb-memo-item-actions"
          onClick={(event) => event.stopPropagation()}
          onKeyDown={(event) => event.stopPropagation()}
        >
          {failed && (
            <Button
              size="small"
              data-testid={`memo-retry-${memo.id}`}
              onClick={() => retryRowIngest(memo)}
            >
              {list.retryIngest}
            </Button>
          )}
          <Button
            size="small"
            data-testid={`memo-facts-${memo.id}`}
            onClick={() => setFactsFor(memo)}
          >
            {list.facts}
          </Button>
          <Popconfirm
            title={list.deleteConfirmTitle}
            description={list.deleteConfirmBody}
            okText={list.deleteConfirmOk}
            cancelText={MESSAGES.common.cancel}
            okButtonProps={{ danger: true }}
            onConfirm={() => requestDelete(memo.id)}
          >
            <Button
              size="small"
              danger
              data-testid={`memo-delete-${memo.id}`}
              disabled={pendingId === memo.id}
            >
              {list.delete}
            </Button>
          </Popconfirm>
        </div>
      </div>
    )
  }

  const feedbackType = saveError !== null
    ? 'error' as const
    : lastSavedId === null
      ? null
      : createdStatus === 'FAILED'
        ? 'error' as const
        : createdStatus === 'READY'
          ? 'success' as const
          : 'info' as const

  const feedbackText = saveError
    ?? (feedbackType === 'error' ? form.saveFailed : feedbackType === 'success' ? form.saveReady : form.savePending)

  return (
    <div className="kb-memo-page">
      <Typography.Title level={4} style={{ marginTop: 0 }}>{MESSAGES.memo.title}</Typography.Title>

      <section className="kb-memo-card" aria-label={form.createTitle} data-testid="memo-create">
        <div className="kb-memo-create-head">
          <Typography.Text strong>{form.createTitle}</Typography.Text>
          <Button
            type="text"
            className="kb-touch-target"
            aria-expanded={optionsOpen}
            data-testid="memo-options-toggle"
            onClick={() => setOptionsOpen((open) => !open)}
          >
            {optionsOpen ? form.hideOptions : form.addOptions}
          </Button>
        </div>

        <Input.TextArea
          data-testid="memo-new-content"
          aria-label={form.placeholder}
          rows={3}
          value={content}
          placeholder={form.placeholder}
          status={fieldErrors.content === undefined ? undefined : 'error'}
          onChange={(event) => setContentAndResetFeedback(event.target.value)}
        />
        {fieldErrors.content !== undefined && (
          <Typography.Text type="danger" data-testid="memo-new-content-error">{fieldErrors.content}</Typography.Text>
        )}

        <div className="kb-memo-create-actions">
          <input
            ref={cameraInputRef}
            type="file"
            accept="image/*"
            capture="environment"
            hidden
            data-testid="memo-camera-input"
            onChange={handleFileInput}
          />
          <input
            ref={pickInputRef}
            type="file"
            accept="image/*"
            multiple
            hidden
            data-testid="memo-pick-input"
            onChange={handleFileInput}
          />
          <Button
            icon={<CameraOutlined />}
            className="kb-touch-target"
            disabled={files.length >= MAX_MEMO_IMAGES}
            onClick={() => cameraInputRef.current?.click()}
          >
            {form.camera}
          </Button>
          <Button
            icon={<PictureOutlined />}
            className="kb-touch-target"
            disabled={files.length >= MAX_MEMO_IMAGES}
            onClick={() => pickInputRef.current?.click()}
          >
            {form.pickImage}
          </Button>
          <Button
            type="primary"
            className="kb-touch-target"
            data-testid="memo-create-save"
            loading={createMemo.isPending}
            disabled={createMemo.isPending}
            onClick={handleSave}
          >
            {createMemo.isPending ? form.saving : form.save}
          </Button>
        </div>

        {files.length > 0 && (
          <div className="kb-memo-files" data-testid="memo-selected-files">
            <span>{form.imageCount.replace('{n}', String(files.length))}</span>
            {files.map((file, index) => (
              <span className="kb-memo-file" key={`${file.name}-${String(index)}`}>
                <span className="kb-memo-file-name">{file.name}</span>
                <Button
                  type="text"
                  size="small"
                  className="kb-touch-target"
                  aria-label={`${form.removeImage} ${String(index + 1)}`}
                  onClick={() => removeFile(index)}
                >
                  ×
                </Button>
              </span>
            ))}
          </div>
        )}

        {optionsOpen && (
          <div className="kb-memo-options">
            <Select
              data-testid="memo-category"
              className="kb-touch-target kb-memo-category"
              style={{ width: '100%' }}
              allowClear
              placeholder={form.categoryPlaceholder}
              value={effectiveCategoryId}
              onChange={(value: string | undefined) => setCategoryId(value)}
              options={categories.map((item) => ({ value: item.id, label: item.name }))}
            />
            <Input
              data-testid="memo-new-valid-from"
              aria-label={form.validFrom}
              className="kb-touch-target"
              placeholder={form.validFrom}
              value={validFrom}
              status={fieldErrors.validFrom === undefined ? undefined : 'error'}
              onChange={(event) => setValidFrom(event.target.value)}
            />
            {fieldErrors.validFrom !== undefined && (
              <Typography.Text type="danger">{fieldErrors.validFrom}</Typography.Text>
            )}
            <Input
              data-testid="memo-new-valid-until"
              aria-label={form.validUntil}
              className="kb-touch-target"
              placeholder={form.validUntil}
              value={validUntil}
              status={fieldErrors.validUntil === undefined ? undefined : 'error'}
              onChange={(event) => setValidUntil(event.target.value)}
            />
            {fieldErrors.validUntil !== undefined && (
              <Typography.Text type="danger">{fieldErrors.validUntil}</Typography.Text>
            )}
            <Input
              data-testid="memo-new-occurred-at"
              aria-label={form.occurredAt}
              className="kb-touch-target"
              placeholder={`${form.occurredAt}（${form.timePlaceholder}）`}
              value={occurredAt}
              status={fieldErrors.occurredAt === undefined ? undefined : 'error'}
              onChange={(event) => setOccurredAt(event.target.value)}
            />
            {fieldErrors.occurredAt !== undefined && (
              <Typography.Text type="danger">{fieldErrors.occurredAt}</Typography.Text>
            )}
          </div>
        )}

        {draftRestored && (
          <Alert
            type="info"
            showIcon
            style={{ marginTop: 12 }}
            data-testid="memo-draft-notice"
            message={form.draftRestored}
            action={(
              <Button size="small" className="kb-touch-target" onClick={clearDraft}>
                {form.clearDraft}
              </Button>
            )}
          />
        )}
        {offline && (
          <Alert type="warning" showIcon style={{ marginTop: 12 }} message={form.offline} />
        )}
        {feedbackType !== null && (
          <Alert
            type={feedbackType}
            showIcon
            style={{ marginTop: 12 }}
            data-testid="memo-save-feedback"
            message={feedbackText}
            action={feedbackType === 'error' && lastSavedId !== null ? (
              <Button
                size="small"
                className="kb-touch-target"
                data-testid="memo-retry-created"
                loading={retryIngest.isPending}
                onClick={() => {
                  retryIngest.mutate(lastSavedId, {
                    onSuccess: () => void message.success(form.retryIngest),
                    onError: () => void message.error(form.requestFailed),
                  })
                }}
              >
                {form.retryIngest}
              </Button>
            ) : null}
          />
        )}
      </section>

      <div className="kb-memo-toolbar">
        <Input
          data-testid="memo-search"
          aria-label={list.searchPlaceholder}
          className="kb-memo-search kb-touch-target"
          allowClear
          placeholder={list.searchPlaceholder}
          value={keyword}
          onChange={(event) => setKeyword(event.target.value)}
        />
        <Radio.Group
          className="kb-memo-filter"
          optionType="button"
          buttonStyle="solid"
          value={filter}
          onChange={(event) => setFilter(event.target.value as ListFilter)}
          options={[
            { label: list.filters.ALL, value: 'ALL' },
            { label: list.filters.VALID, value: 'VALID' },
            { label: list.filters.EXPIRED, value: 'EXPIRED' },
          ]}
        />
      </div>

      {pendingId !== null && (
        <Alert
          type="warning"
          showIcon
          style={{ marginTop: 16 }}
          message={list.deleteUndoBar}
          action={(
            <Button size="small" className="kb-touch-target" data-testid="memo-undo" onClick={undo}>
              {list.undo}
            </Button>
          )}
        />
      )}

      {memosQuery.isLoading && (
        <div style={{ marginTop: 16 }}>
          <Skeleton active paragraph={{ rows: 5 }} />
        </div>
      )}

      {memosQuery.isError && (
        <Alert
          type="error"
          showIcon
          style={{ marginTop: 16 }}
          message={list.loadFailed}
          action={(
            <Button size="small" className="kb-touch-target" onClick={() => void memosQuery.refetch()}>
              {list.retry}
            </Button>
          )}
        />
      )}

      {!memosQuery.isLoading && !memosQuery.isError && items.length === 0 && (
        <div className="kb-memo-empty">{hasFilter ? list.emptyFiltered : list.empty}</div>
      )}

      {items.length > 0 && (
        <div className="kb-memo-list" data-testid="memo-list">
          {items.map(renderMemo)}
        </div>
      )}

      {hasNextPage === true && (
        <div ref={loadMoreRef} className="kb-memo-load-more">
          <Button
            className="kb-touch-target"
            loading={isFetchingNextPage}
            onClick={() => void fetchNextPage()}
          >
            {isFetchingNextPage ? list.loadingMore : list.loadMore}
          </Button>
        </div>
      )}

      <MemoFactsDrawer key={factsFor?.id ?? 'closed'} memo={factsFor} onClose={() => setFactsFor(null)} />
    </div>
  )
}
