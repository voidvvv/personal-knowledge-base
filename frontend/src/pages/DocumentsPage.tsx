import { App, Button, Input, Select, Space, Table, Typography } from 'antd'
import { ReloadOutlined } from '@ant-design/icons'
import { useCallback, useState } from 'react'
import { useSearchParams } from 'react-router'
import { MESSAGES } from '@/i18n/zh-CN'
import { ApiError } from '@/shared/api/client'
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

/**
 * 9.3 文档管理页：筛选栏 + 上传弹窗 + 文档表格（状态轮询）+ 详情抽屉。
 */
export default function DocumentsPage() {
  const { modal, message } = App.useApp()
  const [searchParams, setSearchParams] = useSearchParams()
  const [categoryId, setCategoryId] = useState<string | undefined>(undefined)
  // 总览页失败卡片深链接（/documents?status=FAILED）：挂载时初始化状态筛选
  const [status, setStatus] = useState<string | undefined>(() => searchParams.get('status') ?? undefined)
  const [searchText, setSearchText] = useState('')
  const keyword = useDebouncedValue(searchText, SEARCH_DEBOUNCE_MS)
  const [page, setPage] = useState(1)
  const params = { categoryId, status, keyword: keyword || undefined, page, limit: PAGE_SIZE }
  const query = useDocuments(params)
  const deleteMutation = useDeleteDocument()
  const retryMutation = useRetryDocument()
  const [uploadOpen, setUploadOpen] = useState(false)
  const [webOpen, setWebOpen] = useState(false)
  // 测试页引用跳转深链接（9.3）：/documents?documentId=…&chunkId=…，挂载时初始化
  const [detailId, setDetailId] = useState<string | null>(() => searchParams.get('documentId'))
  const deepLinkChunkId = searchParams.get("chunkId")
  const polling = query.data ? hasActiveDocuments(query.data.items) : false
  const pollTimedOut = usePollingTimeout(polling)

  const handleDelete = useCallback((doc: DocumentItem) => {
    modal.confirm({
      title: MESSAGES.documents.deleteAction,
      content: MESSAGES.documents.deleteConfirm,
      okText: MESSAGES.documents.deleteAction,
      okButtonProps: { danger: true },
      cancelText: MESSAGES.common.cancel,
      onOk: async () => {
        try {
          await deleteMutation.mutateAsync(doc.id)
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
    { title: MESSAGES.documents.columns.title, dataIndex: 'title', key: 'title' },
    { title: MESSAGES.documents.columns.category, dataIndex: 'categoryName', key: 'categoryName' },
    {
      title: MESSAGES.documents.columns.source,
      key: 'source',
      render: (_: unknown, doc: DocumentItem) => (
        <Typography.Text>{doc.sourceType === 'WEB' ? MESSAGES.documents.sourceWeb : MESSAGES.documents.sourceUpload}</Typography.Text>
      ),
    },
    {
      title: MESSAGES.documents.columns.status,
      key: 'status',
      render: (_: unknown, doc: DocumentItem) => <StatusBadge status={doc.status} reason={doc.errorMessage} />,
    },
    { title: MESSAGES.documents.columns.chunkCount, dataIndex: 'chunkCount', key: 'chunkCount' },
    { title: MESSAGES.documents.columns.fileSize, dataIndex: 'fileSize', key: 'fileSize' },
    {
      title: MESSAGES.documents.columns.updatedAt,
      key: 'updatedAt',
      render: (_: unknown, doc: DocumentItem) => <Typography.Text>{formatDateTime(doc.updatedAt)}</Typography.Text>,
    },
    {
      title: MESSAGES.documents.columns.actions,
      key: 'actions',
      render: (_: unknown, doc: DocumentItem) => (
        <Space size='small'>
          <Button size='small' onClick={() => setDetailId(doc.id)}>{MESSAGES.documents.viewAction}</Button>
          {doc.status === 'FAILED' && (
            <Button size='small' onClick={() => void handleRetry(doc)}>{MESSAGES.documents.retryAction}</Button>
          )}
          <Button size='small' danger onClick={() => handleDelete(doc)}>{MESSAGES.documents.deleteAction}</Button>
        </Space>
      ),
    },
  ]

  return (
    <div>
      <Typography.Title level={1}>{MESSAGES.pages.documents}</Typography.Title>
      <Space wrap style={{ marginBottom: 16 }}>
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
        <Input.Search
          allowClear
          placeholder={MESSAGES.documents.searchPlaceholder}
          onSearch={(value) => { setSearchText(value); setPage(1) }}
          style={{ width: 240 }}
        />
        <Button type='primary' onClick={() => setUploadOpen(true)}>{MESSAGES.documents.uploadButton}</Button>
        <Button onClick={() => setWebOpen(true)}>{MESSAGES.documents.webCollectButton}</Button>
        <Button icon={<ReloadOutlined />} onClick={() => void query.refetch()}>{MESSAGES.documents.refreshAction}</Button>
      </Space>
      {pollTimedOut && (
        <Typography.Paragraph type='warning'>{MESSAGES.documents.pollTimedOut}</Typography.Paragraph>
      )}
      <Table<DocumentItem>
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
