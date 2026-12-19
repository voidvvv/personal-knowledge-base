import { App, Button, Collapse, Descriptions, Drawer, Empty, Input, Listy, Typography } from 'antd'
import { useCallback, useEffect, useState } from 'react'
import { MESSAGES } from '@/i18n/zh-CN'
import { copyText } from '@/shared/clipboard/copyText'
import { formatBytes } from '@/shared/format/formatBytes'
import { formatDateTime } from '@/shared/format/time'
import { useChunkVector, useDocument, useDocumentChunks } from '../hooks'
import { RevisionPanel } from './RevisionPanel'
import { StatusBadge } from './StatusBadge'
import type { ChunkItem } from '../schemas'

const VECTOR_PREVIEW_COUNT = 8

/** 9.3 文档详情抽屉：元信息 + 切片列表 + 切片详情（完整文本、向量维度、数值预览、复制完整向量）。
 * 支持深链接定位：initialChunkId 用于测试页引用跳转（P1）。 */
export function DocumentDetailDrawer({
  documentId,
  initialChunkId,
  initialChunkIndex,
  onClose,
}: {
  documentId: string | null
  initialChunkId?: string | null
  initialChunkIndex?: number
  onClose: () => void
}) {
  const { message } = App.useApp()
  const documentQuery = useDocument(documentId)
  const [chunkKeyword, setChunkKeyword] = useState('')
  const sourcePage = !chunkKeyword && initialChunkIndex !== undefined ? Math.floor(initialChunkIndex / 100) + 1 : 1
  const chunksQuery = useDocumentChunks(documentId, chunkKeyword || undefined, sourcePage)
  const [expandedChunkId, setExpandedChunkId] = useState<string | null>(initialChunkId ?? null)
  const vectorQuery = useChunkVector(expandedChunkId)
  const chunkList = chunksQuery.data?.items ?? []
  const documentData = documentQuery.data

  useEffect(() => {
    if (initialChunkId && chunksQuery.isSuccess) {
      document.getElementById(`document-chunk-${initialChunkId}`)?.scrollIntoView?.({ block: 'nearest' })
    }
  }, [initialChunkId, chunksQuery.isSuccess])

  const copyVector = useCallback(async () => {
    const vector = vectorQuery.data
    if (!vector) {
      return
    }
    const ok = await copyText(JSON.stringify(vector.values))
    if (ok) {
      message.success(MESSAGES.documents.vectorCopied)
    } else {
      message.error(MESSAGES.documents.vectorCopyFailed)
    }
  }, [vectorQuery.data, message])

  const renderVector = (chunkId: string) => {
    const vector = vectorQuery.data && vectorQuery.data.chunkId === chunkId ? vectorQuery.data : null
    if (!vector) {
      return <Typography.Text type='secondary'>{MESSAGES.documents.vectorLoading}</Typography.Text>
    }
    return (
      <div>
        <Typography.Paragraph>
          {MESSAGES.documents.vectorDims}: {vector.dimensions} ｜ norm: {vector.norm.toFixed(4)}
        </Typography.Paragraph>
        <Typography.Paragraph>
          {MESSAGES.documents.vectorPreview}: [{vector.values.slice(0, VECTOR_PREVIEW_COUNT).map((v) => v.toFixed(4)).join(', ')}…]
        </Typography.Paragraph>
        <Button size='small' onClick={() => void copyVector()}>{MESSAGES.documents.vectorCopy}</Button>
      </div>
    )
  }

  return (
    <Drawer
      data-testid='document-drawer'
      open={documentId !== null}
      onClose={onClose}
      title={MESSAGES.documents.drawerTitle}
      size='large'
      destroyOnHidden
    >
      {documentQuery.isError && <Typography.Text type='danger'>{MESSAGES.documents.drawerLoadFailed}</Typography.Text>}
      {!documentQuery.isError && documentData && (
        <>
          <Typography.Title level={5}>{documentData.title}</Typography.Title>
          <Descriptions size='small' column={2}>
            <Descriptions.Item label={MESSAGES.documents.drawerFieldCategory}>{documentData.categoryName}</Descriptions.Item>
            <Descriptions.Item label={MESSAGES.documents.drawerFieldSource}>
              {documentData.sourceType === 'UPLOAD' ? MESSAGES.documents.sourceUpload : '网页'}
            </Descriptions.Item>
            <Descriptions.Item label={MESSAGES.documents.drawerFieldStatus}>
              <StatusBadge status={documentData.status} reason={documentData.errorMessage} />
            </Descriptions.Item>
            <Descriptions.Item label={MESSAGES.documents.drawerFieldSize}>{formatBytes(documentData.fileSize ?? 0)}</Descriptions.Item>
            <Descriptions.Item label={MESSAGES.documents.drawerFieldChars}>{documentData.charCount}</Descriptions.Item>
            <Descriptions.Item label={MESSAGES.documents.drawerFieldChunks}>{documentData.chunkCount}</Descriptions.Item>
            <Descriptions.Item label={MESSAGES.documents.drawerFieldModel}>{documentData.embeddingModel ?? '-'}</Descriptions.Item>
            <Descriptions.Item label={MESSAGES.documents.drawerFieldDims}>{documentData.embeddingDimensions ?? '-'}</Descriptions.Item>
            <Descriptions.Item label={MESSAGES.documents.drawerFieldAttempts}>{documentData.processingAttempts}</Descriptions.Item>
            {documentData.sourceType === 'WEB' && (
              <Descriptions.Item label={MESSAGES.documents.drawerFieldSourceUrl} span={2}>
                {documentData.sourceUrl ?? '-'}
              </Descriptions.Item>
            )}
            <Descriptions.Item label={MESSAGES.documents.drawerFieldCreated}>{formatDateTime(documentData.createdAt)}</Descriptions.Item>
          </Descriptions>
          {documentData.status === 'READY' && (
            <Button size="small" href={`/wiki?category=${documentData.categoryId}&tab=tasks&document=${documentData.id}`}>
              在 Wiki 中编译此文档
            </Button>
          )}

          {import.meta.env.VITE_FILE_REVISIONS === 'true' && documentData.sourceType === 'UPLOAD' && documentData.status === 'READY' && (
            <RevisionPanel key={documentData.id} doc={documentData} />
          )}
          <Input.Search
            placeholder={MESSAGES.documents.searchPlaceholder}
            allowClear
            onSearch={(value) => setChunkKeyword(value)}
            style={{ marginTop: 16, maxWidth: 320 }}
          />
          <Typography.Title level={5} style={{ marginTop: 16 }}>{MESSAGES.documents.drawerChunks}</Typography.Title>
          {/* 复核批次（2026-12-07）：弃用的 antd List 迁移到 antd 6.6+ 推荐的 Listy（同一 antd
              包内，无新增依赖路径）；rowHoverable=false + item padding 12px 0 保持原 List.Item
              的观感与交互（List.Item 无悬停底色）。空态沿用同一 Empty。 */}
          {chunkList.length === 0 ? (
            <Empty description={MESSAGES.documents.drawerChunks} />
          ) : (
            <Listy
              items={chunkList}
              rowKey="id"
              rowHoverable={false}
              styles={{ item: { padding: '12px 0' } }}
              itemRender={(chunk: ChunkItem) => (
                <div id={`document-chunk-${chunk.id}`} style={{ width: '100%' }}>
                  <Collapse size='small' activeKey={expandedChunkId === chunk.id ? [chunk.id] : []} items={[{
                  key: chunk.id,
                  label: `#${chunk.chunkIndex} ${chunk.content.slice(0, 60)} (${chunk.charCount})`,
                  children: (
                    <div>
                      <Typography.Paragraph>
                        {MESSAGES.documents.chunkHeadingPath}: {chunk.headingPath ?? '-'}
                      </Typography.Paragraph>
                      <Typography.Paragraph style={{ whiteSpace: 'pre-wrap' }}>{chunk.content}</Typography.Paragraph>
                      {renderVector(chunk.id)}
                    </div>
                  ),
                  }]} onChange={(keys) => setExpandedChunkId(keys.length > 0 ? String(keys[0]) : null)} />
                </div>
              )}
            />
          )}
        </>
      )}
    </Drawer>
  )
}
