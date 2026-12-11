import { useEffect, useRef, useState, type ChangeEvent, type ReactNode } from 'react'
import { ArrowLeftOutlined } from '@ant-design/icons'
import {
  Alert, Button, Input, Modal, Popconfirm, Select, Skeleton, Space, Switch, Typography, message,
} from 'antd'
import { Link, useNavigate, useParams } from 'react-router'
import { MESSAGES } from '@/i18n/zh-CN'
import { ApiError } from '@/shared/api/client'
import { SoftBadge } from '@/shared/components/SoftBadge'
import { formatBeijingDateTime, formatBeijingInput } from '@/shared/format/time'
import type { Memo, MemoImage, MemoSuggestionType } from '@/features/memo/schemas'
import { memoImageUrl } from '@/features/memo/api'
import { compressImage } from '@/features/memo/image'
import MemoSuggestions from '@/features/memo/components/MemoSuggestions'
import { useDelayedDelete } from '@/features/memo/useDelayedDelete'
import {
  useAdoptMemoSuggestion,
  useAppendMemoImages,
  useDeleteMemo,
  useDeleteMemoImage,
  useIgnoreMemoSuggestion,
  useInvalidateMemo,
  useMemoDetail,
  useMemos,
  useRetryMemoImageRecognition,
  useRetryMemoIngest,
  useSetMemoValidity,
  useSupersedeMemo,
  useUnsupersedeMemo,
  useUpdateMemo,
  useUpdateMemoImageText,
} from '@/features/memo/hooks'

const t = MESSAGES.memo.detail

const VALIDITY_TONE = {
  VALID: 'success',
  EXPIRED: 'warning',
  SUPERSEDED: 'neutral',
  NOT_STARTED: 'neutral',
} as const

type FieldErrors = Record<string, string>

function beijingTime(value: string | null | undefined, fallback: string): string {
  if (!value) {
    return fallback
  }
  return formatBeijingDateTime(value) ?? value
}

function kindText(kind: string | null): string {
  if (!kind) {
    return t.kindEmpty
  }
  return t.kindLabels[kind as keyof typeof t.kindLabels] ?? kind
}

function processingText(status: string): string {
  return t.processing[status as keyof typeof t.processing] ?? status
}

function imageErrorMessage(error: unknown): string {
  if (error instanceof ApiError) {
    const known = t.imageErrors[error.code as keyof typeof t.imageErrors]
    if (known) {
      return known
    }
    if (error.status === 413) {
      return t.imageErrors.FILE_TOO_LARGE
    }
    if (error.status === 415) {
      return t.imageErrors.UNSUPPORTED_FILE_TYPE
    }
    if (error.status === 507) {
      return t.imageErrors.STORAGE_FULL
    }
  }
  return t.imageErrors.default
}

function fieldErrorsFrom(error: ApiError): FieldErrors {
  const result: FieldErrors = {}
  for (const detail of error.details ?? []) {
    result[detail.field] = detail.message
  }
  return result
}

function Field(props: { label: string; children: ReactNode }) {
  return (
    <div style={{ display: 'flex', flexWrap: 'wrap', gap: 8, padding: '4px 0' }}>
      <Typography.Text type="secondary" style={{ minWidth: 96 }}>
        {props.label}
      </Typography.Text>
      <div style={{ flex: '1 1 220px', minWidth: 0, wordBreak: 'break-word' }}>{props.children}</div>
    </div>
  )
}

/** 17.9.3 一张图的识别状态文案：识别中 / 待识别 / 失败 / 关闭 / 空。 */
function imageRecognitionText(image: MemoImage, recognitionEnabled: boolean): string {
  if (image.recState === 'PROCESSING' || image.recState === 'PENDING') {
    return t.imageRecognizing
  }
  if (!recognitionEnabled || image.recState === 'DISABLED') {
    return t.imageRecognitionDisabled
  }
  if (image.recState === 'FAILED') {
    return t.imageUnrecognized
  }
  return ''
}

function MemoImages(props: {
  memoId: string
  images: MemoImage[]
  editing: boolean
  addPending: boolean
  removePending: boolean
  recognitionEnabled: boolean
  textPendingId: string | null
  retryPending: boolean
  onPickFiles: (files: File[]) => void
  onRemove: (image: MemoImage) => void
  onSaveText: (imageId: string, text: string) => void
  onRetry: () => void
}) {
  const fileInputRef = useRef<HTMLInputElement>(null)
  const [broken, setBroken] = useState<Record<string, boolean>>({})
  const [editingTextId, setEditingTextId] = useState<string | null>(null)
  const [textDraft, setTextDraft] = useState('')
  const failed = props.images.some((image) => image.recState === 'FAILED')

  return (
    <section aria-label={t.images} style={{ marginTop: 16 }}>
      <Typography.Title level={5}>{t.images}</Typography.Title>
      <Space wrap size={8} style={{ marginBottom: 4 }}>
        <Typography.Text type="secondary">
          {`${t.imageRecognition}：${props.recognitionEnabled ? t.imageRecognitionOn : t.imageRecognitionOff}`}
        </Typography.Text>
        {props.recognitionEnabled && failed && (
          <Button
            size="small"
            className="kb-touch-target"
            data-testid="memo-image-retry"
            loading={props.retryPending}
            onClick={props.onRetry}
          >
            {t.retryImageRecognition}
          </Button>
        )}
      </Space>
      {props.images.length === 0 && <Typography.Text type="secondary">{t.noImages}</Typography.Text>}
      <div
        style={{
          display: 'grid',
          gridTemplateColumns: 'repeat(auto-fill, minmax(140px, 1fr))',
          gap: 12,
          marginTop: 8,
        }}
      >
        {props.images.map((image, index) => {
          const statusText = imageRecognitionText(image, props.recognitionEnabled)
          return (
            <figure key={image.imageId} style={{ margin: 0, minWidth: 0 }}>
              {broken[image.imageId] === true ? (
                <div
                  style={{
                    minHeight: 100,
                    display: 'flex',
                    alignItems: 'center',
                    justifyContent: 'center',
                    borderRadius: 8,
                    background: 'var(--kb-color-fill)',
                    color: 'var(--kb-color-text-secondary)',
                    padding: 8,
                    textAlign: 'center',
                  }}
                >
                  {t.imageBroken}
                </div>
              ) : (
                <img
                  src={memoImageUrl(props.memoId, image.imageId)}
                  alt={t.imageAlt.replace('{n}', String(index + 1))}
                  style={{ width: '100%', maxWidth: '100%', height: 'auto', borderRadius: 8, display: 'block' }}
                  onError={() => setBroken((previous) => ({ ...previous, [image.imageId]: true }))}
                />
              )}
              <figcaption style={{ marginTop: 4 }}>
                {editingTextId === image.imageId ? (
                  <div>
                    <Input.TextArea
                      data-testid={`memo-image-text-input-${image.imageId}`}
                      aria-label={t.editImageText}
                      rows={4}
                      value={textDraft}
                      onChange={(event) => setTextDraft(event.target.value)}
                    />
                    <Space wrap size={4} style={{ marginTop: 4 }}>
                      <Button
                        size="small"
                        type="primary"
                        className="kb-touch-target"
                        data-testid={`memo-image-text-save-${image.imageId}`}
                        loading={props.textPendingId === image.imageId}
                        disabled={props.textPendingId !== null}
                        onClick={() => {
                          props.onSaveText(image.imageId, textDraft)
                          setEditingTextId(null)
                        }}
                      >
                        {t.saveImageText}
                      </Button>
                      <Button
                        size="small"
                        className="kb-touch-target"
                        onClick={() => setEditingTextId(null)}
                      >
                        {t.cancelEditImageText}
                      </Button>
                    </Space>
                  </div>
                ) : (
                  <>
                    {image.recText ? (
                      <Typography.Text type="secondary" style={{ fontSize: 12, wordBreak: 'break-word' }}>
                        {t.aiText}：{image.recText}
                      </Typography.Text>
                    ) : (
                      <Typography.Text type="secondary" style={{ fontSize: 12 }}>
                        {statusText}
                      </Typography.Text>
                    )}
                    {image.recText && image.recEdited && (
                      <SoftBadge tone="neutral" text={t.imageEdited} />
                    )}
                    {image.recState === 'FAILED' && image.recError && (
                      <Typography.Text type="secondary" style={{ display: 'block', fontSize: 12 }}>
                        {image.recError}
                      </Typography.Text>
                    )}
                    {(image.recText !== null || image.recState === 'DONE'
                      || image.recState === 'FAILED') && (
                      <Button
                        type="text"
                        size="small"
                        className="kb-touch-target"
                        data-testid={`memo-image-edit-text-${image.imageId}`}
                        disabled={props.textPendingId !== null}
                        onClick={() => {
                          setTextDraft(image.recText ?? '')
                          setEditingTextId(image.imageId)
                        }}
                      >
                        {t.editImageText}
                      </Button>
                    )}
                  </>
                )}
                {props.editing && (
                  <Popconfirm
                    title={t.removeImageConfirm}
                    okText={t.removeImage}
                    cancelText={t.cancel}
                    onConfirm={() => props.onRemove(image)}
                    okButtonProps={{ danger: true }}
                  >
                    <Button
                      danger
                      size="small"
                      className="kb-touch-target"
                      disabled={props.removePending}
                      style={{ marginTop: 4 }}
                    >
                      {t.removeImage}
                    </Button>
                  </Popconfirm>
                )}
              </figcaption>
            </figure>
          )
        })}
      </div>
      {props.editing && (
        <div style={{ marginTop: 12 }}>
          <input
            ref={fileInputRef}
            type="file"
            accept="image/*"
            multiple
            hidden
            data-testid="memo-image-input"
            onChange={(event: ChangeEvent<HTMLInputElement>) => {
              const files = Array.from(event.target.files ?? [])
              event.target.value = ''
              if (files.length > 0) {
                props.onPickFiles(files)
              }
            }}
          />
          <Button
            className="kb-touch-target"
            loading={props.addPending}
            onClick={() => fileInputRef.current?.click()}
          >
            {props.addPending ? t.uploading : t.addImages}
          </Button>
        </div>
      )}
    </section>
  )
}

function SupersedeDialog(props: {
  memo: Memo
  open: boolean
  pending: boolean
  errorText: string | null
  onClose: () => void
  onConfirm: (byMemoId: string) => void
}) {
  const candidatesQuery = useMemos({ categoryId: props.memo.categoryId, validity: 'VALID', limit: 100 })
  const [selectedId, setSelectedId] = useState<string | null>(null)
  const candidates = (candidatesQuery.data?.items ?? []).filter((item) =>
    item.id !== props.memo.id
    && item.supersededBy === null
    && item.processingStatus === 'READY'
    && item.validity === 'VALID')
  const selected = candidates.find((item) => item.id === selectedId) ?? null

  return (
    <Modal
      open={props.open}
      title={t.supersedeTitle}
      onCancel={props.onClose}
      footer={[
        <Button key="cancel" onClick={props.onClose}>{t.cancel}</Button>,
        <Button
          key="confirm"
          type="primary"
          data-testid="memo-supersede-confirm"
          disabled={selected === null || props.pending}
          loading={props.pending}
          onClick={() => {
            if (selected !== null) {
              props.onConfirm(selected.id)
            }
          }}
        >
          {t.supersedeConfirm}
        </Button>,
      ]}
    >
      {candidatesQuery.isLoading && <Skeleton active />}
      {candidatesQuery.isError && (
        <Alert
          type="error"
          message={t.actionFailed}
          action={<Button size="small" onClick={() => void candidatesQuery.refetch()}>{t.retry}</Button>}
        />
      )}
      {!candidatesQuery.isLoading && !candidatesQuery.isError && candidates.length === 0 && (
        <Alert type="info" message={t.supersedeNoCandidates} />
      )}
      {candidates.length > 0 && (
        <Space direction="vertical" style={{ width: '100%' }} size="middle">
          <Select
            data-testid="memo-supersede-select"
            style={{ width: '100%' }}
            placeholder={t.supersedePick}
            value={selectedId}
            onChange={(value: string) => setSelectedId(value)}
            options={candidates.map((item) => ({
              value: item.id,
              label: `${item.categoryName} · ${(item.content || t.emptyContent).slice(0, 30)}`,
            }))}
          />
          {selected !== null && (
            <Alert
              type="info"
              message={t.supersedePreview}
              description={(
                <div style={{ wordBreak: 'break-word' }}>
                  {t.supersedePreviewValue
                    .replace('{category}', selected.categoryName)
                    .replace('{content}', selected.content || t.emptyContent)}
                </div>
              )}
            />
          )}
        </Space>
      )}
      {props.errorText !== null && (
        <Alert style={{ marginTop: 12 }} type="error" message={props.errorText} />
      )}
    </Modal>
  )
}

/** P7 备忘详情（全屏页，手机优先；桌面内容区最多 720px 居中）。 */
export default function MemoDetailPage() {
  const params = useParams<{ id: string }>()
  const memoId = params.id ?? ''
  const navigate = useNavigate()
  const memoQuery = useMemoDetail(memoId)

  const updateMutation = useUpdateMemo()
  const invalidateMutation = useInvalidateMemo()
  const setValidityMutation = useSetMemoValidity()
  const supersedeMutation = useSupersedeMemo()
  const unsupersedeMutation = useUnsupersedeMemo()
  const appendMutation = useAppendMemoImages()
  const deleteImageMutation = useDeleteMemoImage()
  const updateImageTextMutation = useUpdateMemoImageText()
  const retryImageRecognitionMutation = useRetryMemoImageRecognition()
  const retryMutation = useRetryMemoIngest()
  const deleteMutation = useDeleteMemo()
  const adoptSuggestionMutation = useAdoptMemoSuggestion()
  const ignoreSuggestionMutation = useIgnoreMemoSuggestion()

  const [editing, setEditing] = useState(false)
  /** 进入编辑时快照的服务端版本；查询缓存后台刷新不覆盖它，保存只认它（旧版本触发现有 409）。 */
  const [editBaseVersion, setEditBaseVersion] = useState(0)
  const [editContent, setEditContent] = useState('')
  const [editKind, setEditKind] = useState<string | null>(null)
  const [editValidFrom, setEditValidFrom] = useState('')
  const [editValidUntil, setEditValidUntil] = useState('')
  const [editOccurredAt, setEditOccurredAt] = useState('')
  const [editRecognitionEnabled, setEditRecognitionEnabled] = useState(true)
  const [fieldErrors, setFieldErrors] = useState<FieldErrors>({})
  const [conflict, setConflict] = useState(false)
  const [supersedeOpen, setSupersedeOpen] = useState(false)
  const [supersedeError, setSupersedeError] = useState<string | null>(null)
  const [suggestionError, setSuggestionError] = useState<string | null>(null)

  const { pendingId, requestDelete, undo } = useDelayedDelete({
    onDelete: (id) => {
      deleteMutation.mutate(id, {
        onSuccess: () => {
          void message.success(t.deleted)
          navigate('/memos')
        },
        onError: (error) => {
          // 已经在别处删掉：对用户来说结果一致，直接回列表。
          if (error instanceof ApiError && error.status === 404) {
            void message.info(t.deleted)
            navigate('/memos')
            return
          }
          void message.error(t.deleteFailed)
        },
      })
    },
  })

  // 换到另一条详情（同组件复用）时，旧的 5 秒定时器必须作废。
  useEffect(() => {
    undo()
  }, [memoId, undo])

  const memo = memoQuery.data
  const applyEdit = (target: Memo) => {
    setEditBaseVersion(target.version)
    setEditContent(target.content)
    setEditKind(target.kind)
    setEditValidFrom(formatBeijingInput(target.validFrom))
    setEditValidUntil(formatBeijingInput(target.validUntil))
    setEditOccurredAt(formatBeijingInput(target.occurredAt))
    setEditRecognitionEnabled(target.imageRecognitionEnabled ?? true)
    setFieldErrors({})
    setConflict(false)
  }

  if (memoId === '') {
    return (
      <div style={{ maxWidth: 720, margin: '0 auto', width: '100%' }}>
        <Alert type="warning" message={t.notFound} />
        <Button className="kb-touch-target" style={{ marginTop: 16 }} onClick={() => navigate('/memos')}>
          {t.back}
        </Button>
      </div>
    )
  }

  if (memoQuery.isLoading) {
    return (
      <div style={{ maxWidth: 720, margin: '0 auto', width: '100%' }}>
        <Skeleton active paragraph={{ rows: 8 }} />
      </div>
    )
  }

  if (memoQuery.isError) {
    const error = memoQuery.error
    const notFound = error instanceof ApiError && error.status === 404
    return (
      <div style={{ maxWidth: 720, margin: '0 auto', width: '100%' }}>
        <Alert
          type={notFound ? 'warning' : 'error'}
          message={notFound ? t.notFound : t.loadFailed}
          description={notFound ? null : error instanceof Error ? error.message : null}
          action={notFound
            ? <Button className="kb-touch-target" onClick={() => navigate('/memos')}>{t.back}</Button>
            : <Button className="kb-touch-target" onClick={() => void memoQuery.refetch()}>{t.retry}</Button>}
        />
        <Button className="kb-touch-target" style={{ marginTop: 16 }} onClick={() => navigate('/memos')}>
          {t.back}
        </Button>
      </div>
    )
  }

  if (memo === undefined) {
    return null
  }

  const images = memo.images ?? []
  const processing = memo.processingStatus ?? 'READY'
  const canRestore = memo.validity === 'EXPIRED'

  const startEdit = () => {
    applyEdit(memo)
    setEditing(true)
  }

  const saveEdit = () => {
    updateMutation.mutate({
      id: memo.id,
      version: editBaseVersion,
      content: editContent,
      kind: editKind,
      validFrom: editValidFrom.trim() === '' ? null : editValidFrom.trim(),
      validUntil: editValidUntil.trim() === '' ? null : editValidUntil.trim(),
      occurredAt: editOccurredAt.trim() === '' ? null : editOccurredAt.trim(),
      imageRecognitionEnabled: editRecognitionEnabled,
    }, {
      onSuccess: () => {
        setEditing(false)
        setFieldErrors({})
        setConflict(false)
        void message.success(t.saved)
      },
      onError: (error) => {
        if (error instanceof ApiError) {
          if (error.code === 'MEMO_VERSION_CONFLICT' || error.status === 409) {
            setConflict(true)
            return
          }
          if (error.code === 'VALIDATION_FAILED') {
            const errors = fieldErrorsFrom(error)
            setFieldErrors(errors)
            if (Object.keys(errors).length === 0) {
              void message.error(error.message)
            }
            return
          }
        }
        void message.error(t.actionFailed)
      },
    })
  }

  const markInvalid = () => {
    invalidateMutation.mutate(memo.id, {
      onSuccess: () => void message.success(t.invalidated),
      onError: () => void message.error(t.actionFailed),
    })
  }

  const restore = () => {
    setValidityMutation.mutate({ id: memo.id, input: { validFrom: memo.validFrom, validUntil: null } }, {
      onSuccess: () => void message.success(t.restored),
      onError: () => void message.error(t.actionFailed),
    })
  }

  const unsupersede = () => {
    unsupersedeMutation.mutate(memo.id, {
      onSuccess: () => void message.success(t.unsuperseded),
      onError: () => void message.error(t.actionFailed),
    })
  }

  const addImages = (files: File[]) => {
    void Promise.all(files.map((file) => compressImage(file))).then((compressed) => {
      appendMutation.mutate({ id: memo.id, files: compressed }, {
        onSuccess: () => void message.success(t.imageAdded),
        onError: (error) => void message.error(imageErrorMessage(error)),
      })
    })
  }

  const removeImage = (image: MemoImage) => {
    deleteImageMutation.mutate({ id: memo.id, imageId: image.imageId }, {
      onSuccess: () => void message.success(t.imageDeleted),
      onError: (error) => void message.error(imageErrorMessage(error)),
    })
  }

  const saveImageText = (imageId: string, text: string) => {
    updateImageTextMutation.mutate({ id: memo.id, imageId, text }, {
      onSuccess: () => void message.success(t.imageTextSaved),
      onError: () => void message.error(t.actionFailed),
    })
  }

  const retryImageRecognition = () => {
    retryImageRecognitionMutation.mutate(memo.id, {
      onSuccess: () => void message.success(t.imageRecognitionRetried),
      onError: () => void message.error(t.imageRetryFailed),
    })
  }

  /** 17.8.4 采纳/忽略的 409 文案：冲突要清楚，建议保持待处理，刷新后还能看到。 */
  const suggestionErrorText = (error: unknown): string => {
    if (error instanceof ApiError) {
      if (error.code === 'MEMO_SUGGESTION_CONFLICT') {
        return t.suggestions.conflict
      }
      if (error.code === 'MEMO_SUPERSEDE_CONFLICT') {
        return t.suggestions.supersedeConflict
      }
    }
    return t.suggestions.actionFailed
  }

  const adoptSuggestion = (type: MemoSuggestionType) => {
    setSuggestionError(null)
    adoptSuggestionMutation.mutate({ id: memo.id, type }, {
      onSuccess: () => void message.success(t.suggestions.adoptSuccess),
      onError: (error) => {
        setSuggestionError(suggestionErrorText(error))
        void memoQuery.refetch()
      },
    })
  }

  const ignoreSuggestion = (type: MemoSuggestionType) => {
    setSuggestionError(null)
    ignoreSuggestionMutation.mutate({ id: memo.id, type }, {
      onSuccess: () => void message.success(t.suggestions.ignoreSuccess),
      onError: (error) => {
        setSuggestionError(suggestionErrorText(error))
        void memoQuery.refetch()
      },
    })
  }

  return (
    <div style={{ maxWidth: 720, margin: '0 auto', width: '100%' }}>
      <div className="kb-touch-row" style={{ marginBottom: 12 }}>
        <Button className="kb-touch-target" icon={<ArrowLeftOutlined />} onClick={() => navigate('/memos')}>
          {t.back}
        </Button>
      </div>

      <Typography.Title level={4} style={{ marginTop: 0 }}>{t.heading}</Typography.Title>

      {pendingId === memo.id && (
        <Alert
          type="warning"
          showIcon
          style={{ marginBottom: 12 }}
          message={t.deleteUndoBar}
          action={<Button size="small" className="kb-touch-target" data-testid="memo-undo" onClick={undo}>{t.undo}</Button>}
        />
      )}
      {deleteMutation.isPending && <Alert type="info" style={{ marginBottom: 12 }} message={t.deleting} />}
      {processing === 'FAILED' && (
        <Alert
          type="error"
          showIcon
          style={{ marginBottom: 12 }}
          message={t.processing.FAILED}
          description={memo.errorMessage ?? t.ingestFailedDetail}
          action={(
            <Button
              size="small"
              className="kb-touch-target"
              data-testid="memo-retry-ingest"
              loading={retryMutation.isPending}
              onClick={() => retryMutation.mutate(memo.id, {
                onSuccess: () => void message.success(t.retryIngest),
                onError: () => void message.error(t.actionFailed),
              })}
            >
              {t.retryIngest}
            </Button>
          )}
        />
      )}
      {(processing === 'PENDING' || processing === 'PROCESSING') && (
        <Alert type="info" showIcon style={{ marginBottom: 12 }} message={processingText(processing)} />
      )}
      {conflict && (
        <Alert
          type="error"
          showIcon
          style={{ marginBottom: 12 }}
          message={t.conflict}
          action={(
            <Button
              size="small"
              className="kb-touch-target"
              onClick={() => {
                setConflict(false)
                setEditing(false)
                void memoQuery.refetch()
              }}
            >
              {t.conflictAction}
            </Button>
          )}
        />
      )}

      {editing ? (
        <section aria-label={t.editTitle}>
          <Typography.Title level={5}>{t.editTitle}</Typography.Title>
          <label htmlFor="memo-detail-content">{t.content}</label>
          <Input.TextArea
            id="memo-detail-content"
            data-testid="memo-detail-content"
            rows={8}
            value={editContent}
            status={fieldErrors.content === undefined ? undefined : 'error'}
            placeholder={t.contentPlaceholder}
            onChange={(event) => setEditContent(event.target.value)}
          />
          {fieldErrors.content !== undefined && (
            <Typography.Text type="danger" data-testid="memo-field-error-content">{fieldErrors.content}</Typography.Text>
          )}

          <label htmlFor="memo-detail-kind" style={{ display: 'block', marginTop: 12 }}>{t.kind}</label>
          <Select
            id="memo-detail-kind"
            data-testid="memo-detail-kind"
            allowClear
            style={{ width: '100%' }}
            value={editKind ?? undefined}
            placeholder={t.kindEmpty}
            status={fieldErrors.kind === undefined ? undefined : 'error'}
            onChange={(value: string | undefined) => setEditKind(value ?? null)}
            options={Object.entries(t.kindLabels).map(([value, label]) => ({ value, label }))}
          />
          {fieldErrors.kind !== undefined && (
            <Typography.Text type="danger">{fieldErrors.kind}</Typography.Text>
          )}

          <label htmlFor="memo-valid-from" style={{ display: 'block', marginTop: 12 }}>{t.validFrom}</label>
          <Input
            id="memo-valid-from"
            data-testid="memo-valid-from"
            value={editValidFrom}
            placeholder={t.timePlaceholder}
            status={fieldErrors.validFrom === undefined ? undefined : 'error'}
            onChange={(event) => setEditValidFrom(event.target.value)}
          />
          {fieldErrors.validFrom !== undefined && (
            <Typography.Text type="danger">{fieldErrors.validFrom}</Typography.Text>
          )}

          <label htmlFor="memo-valid-until" style={{ display: 'block', marginTop: 12 }}>{t.validUntil}</label>
          <Input
            id="memo-valid-until"
            data-testid="memo-valid-until"
            value={editValidUntil}
            placeholder={t.timePlaceholder}
            status={fieldErrors.validUntil === undefined ? undefined : 'error'}
            onChange={(event) => setEditValidUntil(event.target.value)}
          />
          {fieldErrors.validUntil !== undefined && (
            <Typography.Text type="danger">{fieldErrors.validUntil}</Typography.Text>
          )}

          <label htmlFor="memo-occurred-at" style={{ display: 'block', marginTop: 12 }}>{t.occurredAt}</label>
          <Input
            id="memo-occurred-at"
            data-testid="memo-occurred-at"
            value={editOccurredAt}
            placeholder={t.timePlaceholder}
            status={fieldErrors.occurredAt === undefined ? undefined : 'error'}
            onChange={(event) => setEditOccurredAt(event.target.value)}
          />
          {fieldErrors.occurredAt !== undefined && (
            <Typography.Text type="danger">{fieldErrors.occurredAt}</Typography.Text>
          )}

          <label htmlFor="memo-detail-image-recognition" style={{ display: 'block', marginTop: 12 }}>
            {t.imageRecognition}
          </label>
          <Space align="center" size={8}>
            <Switch
              id="memo-detail-image-recognition"
              data-testid="memo-detail-image-recognition"
              checked={editRecognitionEnabled}
              onChange={(checked: boolean) => setEditRecognitionEnabled(checked)}
            />
            <Typography.Text type="secondary" style={{ fontSize: 12 }}>
              {t.imageRecognitionHint}
            </Typography.Text>
          </Space>
        </section>
      ) : (
        <section aria-label={t.content}>
          <Typography.Paragraph
            style={{ whiteSpace: 'pre-wrap', wordBreak: 'break-word', overflowWrap: 'anywhere', fontSize: 16 }}
          >
            {memo.content === '' ? t.emptyContent : memo.content}
          </Typography.Paragraph>
          <Field label={t.category}>
            <Typography.Text>{memo.categoryName}</Typography.Text>
          </Field>
          <Field label={t.kind}>
            <Typography.Text>{kindText(memo.kind)}</Typography.Text>
          </Field>
          <Field label={t.recordedAt}>
            <Typography.Text>{beijingTime(memo.recordedAt, t.notSet)}</Typography.Text>
          </Field>
          <Field label={t.updatedAt}>
            <Typography.Text>{beijingTime(memo.updatedAt, t.notSet)}</Typography.Text>
          </Field>
          <Field label={t.validFrom}>
            <Typography.Text>{beijingTime(memo.validFrom, t.notSet)}</Typography.Text>
          </Field>
          <Field label={t.validUntil}>
            <Typography.Text>{beijingTime(memo.validUntil, t.notSet)}</Typography.Text>
          </Field>
          <Field label={t.occurredAt}>
            <Typography.Text>{beijingTime(memo.occurredAt, t.unknownOccurredAt)}</Typography.Text>
          </Field>
          <Field label={t.validityLabel}>
            <SoftBadge tone={VALIDITY_TONE[memo.validity]} text={MESSAGES.memo.validity[memo.validity]} />
          </Field>
          <Field label={t.processingLabel}>
            <SoftBadge
              tone={processing === 'FAILED' ? 'danger' : processing === 'READY' ? 'success' : 'neutral'}
              text={processingText(processing)}
            />
          </Field>
          <Field label={t.imageRecognition}>
            <Typography.Text>
              {(memo.imageRecognitionEnabled ?? true)
                && (memo.imageRecognitionStatus ?? 'NONE') !== 'DISABLED'
                ? t.imageRecognitionOn : t.imageRecognitionOff}
            </Typography.Text>
          </Field>
          {memo.supersededBy !== null && (
            <Field label={t.supersededBy}>
              <Link to={`/memos/${memo.supersededBy}`}>{t.supersededByLink}</Link>
              <Typography.Text type="secondary" style={{ display: 'block', wordBreak: 'break-all', fontSize: 12 }}>
                {memo.supersededBy}
              </Typography.Text>
            </Field>
          )}
        </section>
      )}

      <MemoImages
        memoId={memo.id}
        images={images}
        editing={editing}
        addPending={appendMutation.isPending}
        removePending={deleteImageMutation.isPending}
        recognitionEnabled={(memo.imageRecognitionEnabled ?? true)
          && (memo.imageRecognitionStatus ?? 'NONE') !== 'DISABLED'}
        textPendingId={updateImageTextMutation.isPending
          ? updateImageTextMutation.variables?.imageId ?? null : null}
        retryPending={retryImageRecognitionMutation.isPending}
        onPickFiles={addImages}
        onRemove={removeImage}
        onSaveText={saveImageText}
        onRetry={retryImageRecognition}
      />

      {!editing && (
        <MemoSuggestions
          memo={memo}
          pending={adoptSuggestionMutation.isPending || ignoreSuggestionMutation.isPending}
          errorText={suggestionError}
          onAdopt={adoptSuggestion}
          onIgnore={ignoreSuggestion}
        />
      )}

      <div className="kb-touch-row" style={{ marginTop: 16 }}>
        {editing ? (
          <>
            <Button
              type="primary"
              className="kb-touch-target"
              data-testid="memo-save"
              loading={updateMutation.isPending}
              disabled={updateMutation.isPending}
              onClick={saveEdit}
            >
              {updateMutation.isPending ? t.saving : t.save}
            </Button>
            <Button
              className="kb-touch-target"
              data-testid="memo-cancel"
              onClick={() => {
                setEditing(false)
                setFieldErrors({})
                setConflict(false)
              }}
            >
              {t.cancel}
            </Button>
          </>
        ) : (
          <>
            <Button type="primary" className="kb-touch-target" data-testid="memo-edit" onClick={startEdit}>
              {t.edit}
            </Button>
            {!canRestore && (
              <Button
                className="kb-touch-target"
                data-testid="memo-invalidate"
                loading={invalidateMutation.isPending}
                onClick={markInvalid}
              >
                {t.invalidate}
              </Button>
            )}
            {canRestore && (
              <Button
                className="kb-touch-target"
                data-testid="memo-restore"
                loading={setValidityMutation.isPending}
                onClick={restore}
              >
                {t.restore}
              </Button>
            )}
            {memo.supersededBy === null ? (
              <Button
                className="kb-touch-target"
                data-testid="memo-supersede"
                onClick={() => {
                  setSupersedeError(null)
                  setSupersedeOpen(true)
                }}
              >
                {t.markSuperseded}
              </Button>
            ) : (
              <Button
                className="kb-touch-target"
                data-testid="memo-unsupersede"
                loading={unsupersedeMutation.isPending}
                onClick={unsupersede}
              >
                {t.unsupersede}
              </Button>
            )}
            <Popconfirm
              title={t.deleteConfirmTitle}
              description={t.deleteConfirmBody}
              okText={t.deleteConfirmOk}
              cancelText={t.cancel}
              okButtonProps={{ danger: true }}
              onConfirm={() => requestDelete(memo.id)}
            >
              <Button
                danger
                className="kb-touch-target"
                data-testid="memo-delete"
                disabled={pendingId === memo.id}
                loading={deleteMutation.isPending}
              >
                {t.delete}
              </Button>
            </Popconfirm>
          </>
        )}
      </div>

      {supersedeOpen && (
        <SupersedeDialog
          memo={memo}
          open={supersedeOpen}
          pending={supersedeMutation.isPending}
          errorText={supersedeError}
          onClose={() => setSupersedeOpen(false)}
          onConfirm={(byMemoId) => {
            setSupersedeError(null)
            supersedeMutation.mutate({ id: memo.id, byMemoId }, {
              onSuccess: () => {
                setSupersedeOpen(false)
                void message.success(t.superseded)
              },
              onError: (error) => {
                if (error instanceof ApiError && error.code === 'MEMO_SUPERSEDE_CYCLE') {
                  setSupersedeError(t.supersedeCycle)
                  return
                }
                if (error instanceof ApiError && error.code === 'MEMO_SUPERSEDE_CONFLICT') {
                  setSupersedeError(t.supersedeConflict)
                  return
                }
                setSupersedeError(t.supersedeFailed)
              },
            })
          }}
        />
      )}
    </div>
  )
}
