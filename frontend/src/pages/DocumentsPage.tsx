import { useQueryClient } from '@tanstack/react-query'
import { moveDocument } from '@/features/document/api'
import { fetchImpact } from '@/shared/api/impact'
import { ImpactSummary } from '@/shared/components/ImpactSummary'
import {GlassButton} from '@/components/liquid-glass'
import { App, Button, Input, Modal, Select, Space, Table, Typography } from 'antd'
import { FileTextOutlined, ReloadOutlined } from '@/shared/icons'
import { useCallback, useState } from 'react'
import { useSearchParams } from 'react-router'
import { MESSAGES } from '@/i18n/zh-CN'
import { ApiError } from '@/shared/api/client'
import { PageHeader } from '@/shared/components/PageHeader'
import { formatBytes } from '@/shared/format/formatBytes'
import { useDebouncedValue } from '@/shared/hooks/useDebouncedValue'
import { CategorySingleSelect } from '@/features/category/components/CategorySingleSelect'
import {
  useDeleteDocument,
  useDocuments,
  usePollingTimeout,
  useRetryDocument,
  hasActiveDocuments,
} from '@/features/document/hooks'
import { StatusBadge } from '@/features/document/components/StatusBadge'
import { UploadModal } from '@/features/document/components/UploadModal'
import { WebCollectModal } from '@/features/webingest/components/WebCollectModal'
import { DocumentDetailDrawer } from '@/features/document/components/DocumentDetailDrawer'
import { formatDateTime } from '@/shared/format/time'
import type { DocumentItem } from '@/features/document/schemas'

const SEARCH_DEBOUNCE_MS = 300
const PAGE_SIZE = 20

/** 16.13.6 表格列样式（类名锁在 global.css）。 */
const CELL_DIM = () => ({ className: 'kb-cell-dim' })
const CELL_NUM = () => ({ className: 'kb-cell-num' })

/**
 * 9.3 文档管理页：筛选栏 + 上传弹窗 + 文档表格（状态轮询）+ 详情抽屉。
 */
export default function DocumentsPage() {
  const { modal, message } = App.useApp()
  const [searchParams, setSearchParams] = useSearchParams()
  const [categoryId, setCategoryId] = useState<string | undefined>(()=>searchParams.get('category')??undefined)
  // 总览页失败卡片深链接（/documents?status=FAILED）：挂载时初始化状态筛选
  const [status, setStatus] = useState<string | undefined>(() => searchParams.get('status') ?? undefined)
  const [searchText, setSearchText] = useState(()=>searchParams.get('q')??'')
  const keyword = useDebouncedValue(searchText, SEARCH_DEBOUNCE_MS)
  const [page, setPage] = useState(1)
  const params = { categoryId, status, keyword: keyword || undefined, page, limit: PAGE_SIZE }
  const query = useDocuments(params)
  const cache = useQueryClient()
  const [moving, setMoving] = useState<DocumentItem>()
  const [destination, setDestination] = useState<string>()
  const previewMove = async () => {
    if (!moving || !destination) return
    try {
      const impact = await fetchImpact('documents', moving.id, destination)
      setMoving(undefined)
      if (!impact.allowed) {
        modal.warning({
          title: '暂不能移库',
          content: <><p>存在关联引用、任务或目标库文件冲突。原资料保持不变。</p><ImpactSummary impact={impact} /></>,
        })
        return
      }
      modal.confirm({
        title: '确认移入所选知识库？',
        content: <><p>移库后，原知识库将无法再检索此资料。</p><ImpactSummary impact={impact} /></>,
        okText: '确认移库', cancelText: '取消',
        onOk: async () => {
          try {
            await moveDocument(moving.id, destination, impact.confirmation)
            await cache.invalidateQueries()
            message.success('已移库')
          } catch (error) {
            message.error(error instanceof Error ? error.message : '移库失败')
          }
        },
      })
    } catch (error) {
      message.error(error instanceof Error ? error.message : '影响预览失败')
    }
  }
  const deleteMutation = useDeleteDocument()
  const retryMutation = useRetryDocument()
  const [uploadOpen, setUploadOpen] = useState(false)
  const [webOpen, setWebOpen] = useState(false)
  // 测试页引用跳转深链接（9.3）：/documents?documentId=…&chunkId=…，挂载时初始化
  const [detailId, setDetailId] = useState<string | null>(() => searchParams.get('documentId'))
  const deepLinkChunkId = searchParams.get("chunkId")
  const polling = query.data ? hasActiveDocuments(query.data.items) : false
  const pollTimedOut = usePollingTimeout(polling)

  const handleDelete = useCallback(async (doc: DocumentItem) => {
    let impact
    try {
      impact = await fetchImpact('documents', doc.id)
    } catch (error) {
      message.error(error instanceof Error ? error.message : MESSAGES.documents.deleteFailed)
      return
    }
    modal.confirm({
      title: MESSAGES.documents.deleteAction,
      content: <>{MESSAGES.documents.deleteConfirm}<ImpactSummary impact={impact} /></>,
      okText: MESSAGES.documents.deleteAction,
      okButtonProps: { danger: true },
      cancelText: MESSAGES.common.cancel,
      onOk: async () => {
        try {
          await deleteMutation.mutateAsync({ id: doc.id, confirmation: impact.confirmation })
          message.success(MESSAGES.documents.deletedMessage)
        } catch (error) {
          message.error(error instanceof ApiError ? error.message : MESSAGES.documents.deleteFailed)
        }
      },
    })
  }, [modal, message, deleteMutation])

  const handleRetry = useCallback(async (doc: DocumentItem) => {
    try {
      await retryMutation.mutateAsync(doc.id)
      message.success(MESSAGES.documents.retryQueuedMessage)
    } catch (error) {
      message.error(error instanceof ApiError ? error.message : MESSAGES.documents.retryFailed)
    }
  }, [message, retryMutation])

  const columns = [
    {
      title: MESSAGES.documents.columns.title,
      dataIndex: 'title',
      key: 'title',
      onCell: () => ({ className: 'kb-cell-title' }),
      render: (_: unknown, doc: DocumentItem) => (
        <button type="button" className="kb-doc-name" onClick={()=>setDetailId(doc.id)}>
          <FileTextOutlined aria-hidden="true" className="kb-doc-name-icon" />
          {doc.title}
        </button>
      ),
    },
    { title: MESSAGES.documents.columns.category, dataIndex: 'categoryName', key: 'categoryName', onCell: CELL_DIM },
    {
      title: MESSAGES.documents.columns.source,
      key: 'source',
      onCell: CELL_DIM,
      render: (_: unknown, doc: DocumentItem) => (
        <Typography.Text>{doc.sourceType === 'WEB' ? MESSAGES.documents.sourceWeb : MESSAGES.documents.sourceUpload}</Typography.Text>
      ),
    },
    {
      title: MESSAGES.documents.columns.status,
      key: 'status',
      render: (_: unknown, doc: DocumentItem) => <StatusBadge status={doc.status} reason={doc.errorMessage} />,
    },
    { title: MESSAGES.documents.columns.chunkCount, dataIndex: 'chunkCount', key: 'chunkCount', onCell: CELL_NUM },
    {
      title: MESSAGES.documents.columns.fileSize,
      key: 'fileSize',
      onCell: CELL_DIM,
      render: (_: unknown, doc: DocumentItem) => <Typography.Text>{formatBytes(doc.fileSize ?? 0)}</Typography.Text>,
    },
    {
      title: MESSAGES.documents.columns.updatedAt,
      key: 'updatedAt',
      onCell: CELL_DIM,
      render: (_: unknown, doc: DocumentItem) => <Typography.Text>{formatDateTime(doc.updatedAt)}</Typography.Text>,
    },
    {
      title: MESSAGES.documents.columns.actions,
      key: 'actions',
      render: (_: unknown, doc: DocumentItem) => (
        <Space size='small'>
          <Button type='link' size='small' onClick={() => setDetailId(doc.id)}>{MESSAGES.documents.viewAction}</Button>
          {doc.status === 'FAILED' && (
            <Button type='link' size='small' className='kb-retry-link' onClick={() => void handleRetry(doc)}>{MESSAGES.documents.retryAction}</Button>
          )}
          {doc.sourceType === 'UPLOAD' && doc.status === 'READY' && (
            <Button type='link' size='small' onClick={() => { setDestination(undefined); setMoving(doc) }}>移库</Button>
          )}
          <Button type='link' size='small' danger onClick={() => handleDelete(doc)}>{MESSAGES.documents.deleteAction}</Button>
        </Space>
      ),
    },
  ]

  return (
    <div>
      <PageHeader title={MESSAGES.pages.documents} description={MESSAGES.pages.documentsDesc} />
      <div className="kb-filter-bar">
        <CategorySingleSelect
          value={categoryId}
          allowClear
          onChange={(next) => { setCategoryId(next); setPage(1) }}
        />
        <Select
          value={status}
          allowClear
          style={{ minWidth: 160 }}
          placeholder={MESSAGES.documents.filterStatus}
          options={[
            { value: 'PENDING', label: MESSAGES.documents.statusPending },
            { value: 'PROCESSING', label: MESSAGES.documents.statusProcessing },
            { value: 'READY', label: MESSAGES.documents.statusReady },
            { value: 'FAILED', label: MESSAGES.documents.statusFailed },
          ]}
          onChange={(next) => { setStatus(next); setPage(1) }}
        />
        <Input.Search defaultValue={searchText}
          allowClear
          placeholder={MESSAGES.documents.searchPlaceholder}
          onSearch={(value) => { setSearchText(value); setPage(1) }}
          style={{ width: 240 }}
        />
        <div className="kb-filter-spacer" />
        <Button icon={<ReloadOutlined />} onClick={() => void query.refetch()}>{MESSAGES.documents.refreshAction}</Button>
        <Button onClick={() => setWebOpen(true)}>{MESSAGES.documents.webCollectButton}</Button>
        <GlassButton material="tinted" className="bg-indigo-600 text-white" onClick={() => setUploadOpen(true)}>{MESSAGES.documents.uploadButton}</GlassButton>
      </div>
      {pollTimedOut && (
        <Typography.Paragraph type='warning'>{MESSAGES.documents.pollTimedOut}</Typography.Paragraph>
      )}
       {query.isError && <Button danger onClick={()=>void query.refetch()}>文档加载失败，点击重试</Button>}
      <Table<DocumentItem> className="folio-docs"
        rowKey='id'
        columns={columns}
        dataSource={query.data?.items ?? []}
        loading={query.isLoading}
        pagination={{
          total: query.data?.total ?? 0,
          pageSize: PAGE_SIZE,
          current: page,
          onChange: setPage,
        }}
      />
      <Modal open={!!moving} title={`移动「${moving?.title ?? ''}」`} onCancel={() => setMoving(undefined)}
        okText="预览影响" onOk={() => void previewMove()} okButtonProps={{ disabled: !destination || destination === moving?.categoryId }}>
        <CategorySingleSelect value={destination} onChange={setDestination} placeholder="选择目标知识库" />
      </Modal>
      <UploadModal
        open={uploadOpen}
        defaultCategoryId={categoryId}
        onClose={() => setUploadOpen(false)}
        onUploaded={() => void query.refetch()}
      />
      <WebCollectModal
        open={webOpen}
        defaultCategoryId={categoryId}
        onClose={() => setWebOpen(false)}
        onSubmitted={() => void query.refetch()}
      />
      <DocumentDetailDrawer
        documentId={detailId}
        initialChunkId={deepLinkChunkId}
        initialChunkIndex={searchParams.get('chunkIndex')?.match(/^\d{1,6}$/) ? Number(searchParams.get('chunkIndex')) : undefined}
        onClose={() => {
          setDetailId(null)
          if (searchParams.get('documentId') !== null) {
            setSearchParams({}, { replace: true })
          }
        }}
      />
    </div>
  )
}
