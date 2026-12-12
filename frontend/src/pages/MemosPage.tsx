import { useEffect, useMemo, useRef, useState, type ChangeEvent } from 'react'
import { CameraOutlined, DeleteOutlined, PictureOutlined } from '@/shared/icons'
import {
  Alert, Button, Input, Popconfirm, Radio, Select, Skeleton, Switch, Typography, message,
} from 'antd'
import { useNavigate, Link } from 'react-router'
import { MESSAGES } from '@/i18n/zh-CN'
import { ApiError } from '@/shared/api/client'
import { SoftBadge } from '@/shared/components/SoftBadge'
import { formatBeijingDateTime } from '@/shared/format/time'
import { useDebouncedValue } from '@/shared/hooks/useDebouncedValue'
import { useCategories } from '@/features/category/hooks'
import { memoImageUrl } from '@/features/memo/api'
import {
  clearMemoDraft, hasMemoDraftContent, isMemoDraftEmpty, readMemoDraft, writeMemoDraft,
  type MemoDraftImageRef,
} from '@/features/memo/draft'
import { compressImage } from '@/features/memo/image'
import {
  useCreateMemo, useDeleteMemo, useInfiniteMemos, useMemoDetail, useRetryMemoIngest,
} from '@/features/memo/hooks'
import type { Memo, MemoImage } from '@/features/memo/schemas'
import { hasPendingSuggestion } from '@/features/memo/schemas'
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

/**
 * 新建区里的一张图片。选图后先占位（processing），压缩完才变成 ready；
 * 移除按 id 处理，迟到的压缩结果找不到占位就丢弃，不会把已删的图塞回表单。
 */
interface SelectedImage extends MemoDraftImageRef {
  id: string
  status: 'processing' | 'ready'
  file?: File
}

function imageRef(image: SelectedImage): MemoDraftImageRef {
  return {
    name: image.name,
    type: image.type,
    size: image.size,
    lastModified: image.lastModified,
  }
}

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
  /** 17.9.3 按条图片识别开关：默认开；随保存提交。 */
  const [imageRecognitionEnabled, setImageRecognitionEnabled] = useState(true)
  const [draftRestored, setDraftRestored] = useState(
    initialDraft !== null && hasMemoDraftContent(initialDraft),
  )
  /** 重开后读到的图片引用：只用于提示「需重新选择」，不会变回 File。 */
  const [restoredImageRefs, setRestoredImageRefs] = useState<MemoDraftImageRef[]>(
    initialDraft?.images ?? [],
  )
  const [optionsOpen, setOptionsOpen] = useState(false)
  const [images, setImages] = useState<SelectedImage[]>([])
  const [fieldErrors, setFieldErrors] = useState<FieldErrors>({})
  const [saveError, setSaveError] = useState<string | null>(null)
  const [lastSavedId, setLastSavedId] = useState<string | null>(null)
  const [keyword, setKeyword] = useState('')
  const [filter, setFilter] = useState<ListFilter>('ALL')
  const [offline, setOffline] = useState(() => typeof navigator !== 'undefined' && navigator.onLine === false)

  const cameraInputRef = useRef<HTMLInputElement>(null)
  const pickInputRef = useRef<HTMLInputElement>(null)
  const loadMoreRef = useRef<HTMLDivElement>(null)
  /** 选图批次代号：清空/保存成功/卸载时自增，迟到的压缩结果直接丢弃。 */
  const imageGenerationRef = useRef(0)
  const imageSeqRef = useRef(0)
  /** 同步提交闸门：请求在途时即使按钮还没重渲染，也挡住第二次 mutate。 */
  const submitInFlightRef = useRef(false)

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
  const processingImageCount = images.filter((image) => image.status === 'processing').length
  const readyImageFiles = images.flatMap((image) => (image.status === 'ready' && image.file !== undefined
    ? [image.file] : []))
  /** 草稿图片引用：本次会话选中的图优先；重开后没有 File，就保留读到的旧引用提示。 */
  const draftImages = useMemo(
    () => (images.length > 0 ? images.map(imageRef) : restoredImageRefs),
    [images, restoredImageRefs],
  )

  const { pendingId, requestDelete, undo } = useDelayedDelete({
    onDelete: (id) => {
      deleteMemo.mutate(id, {
        onSuccess: () => void message.success(list.deleted),
        onError: () => void message.error(list.deleteFailed),
      })
    },
  })

  // 本地草稿：每次改动写回单键 kb.memoDraft；全空时清键。
  // 图片只写引用元数据，不写字节；处理中的图片也先写引用，关页面后能提示重新选择。
  useEffect(() => {
    const draft = {
      content,
      categoryId: categoryId ?? null,
      validFrom,
      validUntil,
      occurredAt,
      images: draftImages,
    }
    if (isMemoDraftEmpty(draft)) {
      clearMemoDraft()
      return
    }
    writeMemoDraft(draft)
  }, [content, categoryId, validFrom, validUntil, occurredAt, draftImages])

  // 卸载时让迟到的压缩结果失效，避免关闭页面后仍改状态。
  useEffect(() => () => {
    imageGenerationRef.current += 1
  }, [])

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

  const resetImagePipeline = () => {
    // 自增代号：正在压缩的批次完成后不再改本表单（清空/保存成功/卸载都走这里）。
    imageGenerationRef.current += 1
    setImages([])
    setRestoredImageRefs([])
  }

  const resetForm = () => {
    setContent('')
    setCategoryId(undefined)
    setValidFrom('')
    setValidUntil('')
    setOccurredAt('')
    setImageRecognitionEnabled(true)
    resetImagePipeline()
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
    // 正在压缩/已有请求在途：都不派发新的保存，避免只提交文字或重复提交。
    if (submitInFlightRef.current || createMemo.isPending) {
      return
    }
    if (processingImageCount > 0) {
      setSaveError(form.imagesProcessing)
      return
    }
    if (content.trim() === '' && readyImageFiles.length === 0) {
      setSaveError(form.contentRequired)
      return
    }
    const draft = {
      content,
      categoryId: effectiveCategoryId ?? null,
      validFrom,
      validUntil,
      occurredAt,
      images: draftImages,
    }
    // 保存前先落草稿：请求发不出去或超时，内容也还在。
    writeMemoDraft(draft)
    setSaveError(null)
    setFieldErrors({})
    setLastSavedId(null)
    submitInFlightRef.current = true
    createMemo.mutate({
      content,
      categoryId: effectiveCategoryId,
      validFrom: validFrom.trim() === '' ? null : validFrom.trim(),
      validUntil: validUntil.trim() === '' ? null : validUntil.trim(),
      occurredAt: occurredAt.trim() === '' ? null : occurredAt.trim(),
      imageRecognitionEnabled,
      images: readyImageFiles,
    }, {
      onSuccess: (memo) => {
        clearMemoDraft()
        resetForm()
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
      onSettled: () => {
        submitInFlightRef.current = false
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
    const remaining = MAX_MEMO_IMAGES - images.length
    if (remaining <= 0) {
      void message.warning(form.maxImages)
      return
    }
    const accepted = picked.slice(0, remaining)
    if (picked.length > remaining) {
      void message.warning(form.maxImages)
    }
    const generation = imageGenerationRef.current
    const placeholders: SelectedImage[] = accepted.map((file) => {
      imageSeqRef.current += 1
      return {
        id: `memo-image-${String(imageSeqRef.current)}`,
        name: file.name,
        type: file.type,
        size: file.size,
        lastModified: file.lastModified,
        status: 'processing',
      }
    })
    // 重新选图后，之前重开时读到的旧引用不再有意义。
    setRestoredImageRefs([])
    setImages((previous) => [...previous, ...placeholders].slice(0, MAX_MEMO_IMAGES))
    accepted.forEach((file, index) => {
      const placeholder = placeholders[index]
      void compressImage(file).then((compressed) => {
        if (generation !== imageGenerationRef.current) {
          return
        }
        setImages((previous) => previous.map((image) => (image.id === placeholder.id
          ? {
            ...image,
            status: 'ready',
            file: compressed,
            name: compressed.name,
            type: compressed.type,
            size: compressed.size,
            lastModified: compressed.lastModified,
          }
          : image)))
      }).catch(() => {
        if (generation !== imageGenerationRef.current) {
          return
        }
        // 失败就撤掉占位，不让一个坏图卡住保存；草稿随状态更新。
        setImages((previous) => previous.filter((image) => image.id !== placeholder.id))
        void message.error(form.imageProcessFailed)
      })
    })
  }

  const handleFileInput = (event: ChangeEvent<HTMLInputElement>) => {
    const picked = Array.from(event.target.files ?? [])
    event.target.value = ''
    handlePickedFiles(picked)
  }

  const removeImage = (id: string) => {
    setImages((previous) => previous.filter((image) => image.id !== id))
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
      <article
        key={memo.id}
        className="kb-memo-item"
        data-testid={`memo-item-${memo.id}`}
        onClick={(event) => {
          // 鼠标点非链接、非按钮区域也能打开；键盘与读屏走行内链接。
          const target = event.target as HTMLElement | null
          if (target !== null && target.closest('a,button') !== null) {
            return
          }
          openRow(memo)
        }}
      >
        <Link
          to={`/memos/${memo.id}`}
          className="kb-memo-item-main kb-touch-target"
          aria-label={`${list.open}：${safeContent}`}
        >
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
            {/* 17.8.3：列表记号看建议数组里是否有 state=PENDING；organizeStatus=PENDING 是任务状态，不是「有建议」 */}
            {hasPendingSuggestion(memo) && <SoftBadge tone="neutral" text={list.suggestPending} />}
          </div>
        </Link>
        <div
          className="kb-memo-item-actions"
          onClick={(event) => event.stopPropagation()}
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
          <Popconfirm
            styles={{ root: { maxWidth: 'min(310px, calc(100vw - 48px))' } }}
            title={list.deleteConfirmTitle}
            description={list.deleteConfirmBody}
            okText={list.deleteConfirmOk}
            cancelText={MESSAGES.common.cancel}
            okButtonProps={{ danger: true }}
            onConfirm={() => requestDelete(memo.id)}
          >
            <Button
              size="small"
              type="text"
              className="folio-memo-delete"
              aria-label={list.delete + '：' + safeContent.slice(0, 28)}
              title={list.delete}
              icon={<DeleteOutlined />}
              data-testid={`memo-delete-${memo.id}`}
              disabled={pendingId === memo.id}
            />
          </Popconfirm>
        </div>
      </article>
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
            disabled={images.length >= MAX_MEMO_IMAGES}
            onClick={() => cameraInputRef.current?.click()}
          >
            {form.camera}
          </Button>
          <Button
            icon={<PictureOutlined />}
            className="kb-touch-target"
            disabled={images.length >= MAX_MEMO_IMAGES}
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

        {images.length > 0 && (
          <div className="kb-memo-files" data-testid="memo-selected-files">
            <span>{form.imageCount.replace('{n}', String(images.length))}</span>
            {images.map((image) => (
              <span className="kb-memo-file" key={image.id}>
                <span className="kb-memo-file-name">{image.name}</span>
                {image.status === 'processing' && (
                  <span data-testid={`memo-image-processing-${image.id}`}>{form.imageProcessing}</span>
                )}
                <Button
                  type="text"
                  size="small"
                  className="kb-touch-target"
                  aria-label={`${form.removeImage} ${image.name}`}
                  onClick={() => removeImage(image.id)}
                >
                  ×
                </Button>
              </span>
            ))}
          </div>
        )}
        {processingImageCount > 0 && (
          <Typography.Text type="secondary" data-testid="memo-images-processing">
            {form.imagesProcessing}
          </Typography.Text>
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
            <div className="kb-memo-option-row">
              <Typography.Text>{form.imageRecognition}</Typography.Text>
              <Switch
                data-testid="memo-image-recognition"
                checked={imageRecognitionEnabled}
                onChange={(checked: boolean) => setImageRecognitionEnabled(checked)}
              />
            </div>
            <Typography.Text type="secondary" style={{ fontSize: 12 }}>
              {form.imageRecognitionHint}
            </Typography.Text>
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
        {restoredImageRefs.length > 0 && (
          <Alert
            type="info"
            showIcon
            style={{ marginTop: 12 }}
            data-testid="memo-draft-images-notice"
            message={form.draftImagesLost.replace('{n}', String(restoredImageRefs.length))}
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
        <Typography.Title level={4}>{MESSAGES.memo.title}</Typography.Title>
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
          className="folio-memo-undo"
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
    </div>
  )
}
