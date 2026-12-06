import { Alert, Button, Card, Col, Empty, List, Row, Skeleton, Space, Statistic, Typography } from 'antd'
import { CloudUploadOutlined, GlobalOutlined, MessageOutlined } from '@ant-design/icons'
import { useMemo, useState } from 'react'
import { useNavigate } from 'react-router'
import { MESSAGES } from '@/i18n/zh-CN'
import { formatDateTime, formatRelativeTime } from '@/shared/format/time'
import { useCategories } from '@/features/category/hooks'
import { useDocuments } from '@/features/document/hooks'
import { StatusBadge } from '@/features/document/components/StatusBadge'
import { UploadModal } from '@/features/document/components/UploadModal'
import { WebCollectModal } from '@/features/webingest/components/WebCollectModal'
import { useUiStore } from '@/stores/uiStore'
import type { DocumentItem } from '@/features/document/schemas'

const RECENT_LIMIT = 10
const KB_LIMIT = 100

/** 总览页（需求 P1）：统计卡片（知识库数、文档数、切片数、处理中/失败）+ 常用入口 + 最近上传列表。 */
export default function OverviewPage() {
  const navigate = useNavigate()
  const categoriesQuery = useCategories({ limit: KB_LIMIT })
  const processingQuery = useDocuments({ status: 'PROCESSING', page: 1, limit: 1 })
  const failedQuery = useDocuments({ status: 'FAILED', page: 1, limit: 1 })
  const recentQuery = useDocuments({ sort: 'createdAt,desc', page: 1, limit: RECENT_LIMIT })
  const setSelectedCategories = useUiStore((s) => s.setSelectedCategories)
  const selectedCategoryIds = useUiStore((s) => s.selectedCategoryIds)
  const [uploadOpen, setUploadOpen] = useState(false)
  const [webOpen, setWebOpen] = useState(false)

  const kbTotal = categoriesQuery.data?.total ?? 0
  const docTotal = useMemo(() => (categoriesQuery.data?.items ?? []).reduce((sum, c) => sum + c.documentCount, 0), [categoriesQuery.data])
  const chunkTotal = useMemo(() => (categoriesQuery.data?.items ?? []).reduce((sum, c) => sum + c.chunkCount, 0), [categoriesQuery.data])
  const processingCount = processingQuery.data?.total ?? 0
  const failedCount = failedQuery.data?.total ?? 0
  const recentDocs = recentQuery.data?.items ?? []
  const isLoading = categoriesQuery.isLoading || recentQuery.isLoading
  const hasError = categoriesQuery.isError || processingQuery.isError || failedQuery.isError || recentQuery.isError
  const showEmptyGuide = !isLoading && kbTotal === 0

  const handleStartChat = () => {
    // 预选知识库集合：本会话已选过则保留；否则用最近上传文档所属的知识库（16.11 多选语义）
    if (selectedCategoryIds.length === 0 && recentDocs.length > 0) {
      setSelectedCategories([recentDocs[0].categoryId])
    }
    navigate('/chat')
  }

  const refresh = () => {
    void categoriesQuery.refetch()
    void processingQuery.refetch()
    void failedQuery.refetch()
    void recentQuery.refetch()
  }

  const statsCards = [
    { title: MESSAGES.overview.statsKbCount, value: kbTotal, onClick: () => navigate('/kb'), highlight: false },
    { title: MESSAGES.overview.statsDocCount, value: docTotal, onClick: () => navigate('/documents'), highlight: false },
    { title: MESSAGES.overview.statsChunkCount, value: chunkTotal, onClick: undefined, highlight: false },
    {
      title: MESSAGES.overview.statsActive,
      value: `${processingCount} / ${failedCount}`,
      onClick: failedCount > 0 ? () => navigate('/documents?status=FAILED') : undefined,
      highlight: failedCount > 0,
    },
  ]

  return (
    <div>
      <Typography.Title level={1}>{MESSAGES.pages.overview}</Typography.Title>
      {hasError ? (
        <Alert
          type='error'
          showIcon
          title={MESSAGES.overview.loadFailed}
          action={(
            <Button size='small' onClick={refresh}>
              {MESSAGES.overview.retry}
              </Button>
          )}
        />
      ) : isLoading ? (
        <OverviewSkeleton />
      ) : showEmptyGuide ? (
        <Empty description={MESSAGES.overview.emptyGuide}>
          <Button type='primary' onClick={() => navigate('/kb')}>{MESSAGES.kb.newButton}</Button>
        </Empty>
      ) : (
        <>
          <Row gutter={[16, 16]}>
            {statsCards.map((card) => (
              <Col key={card.title} xs={24} sm={12} lg={6}>
                <Card
                  hoverable={card.onClick !== undefined}
                  onClick={card.onClick}
                  styles={{ body: { padding: 16 } }}
                  style={card.highlight ? { borderColor: 'var(--kb-color-warning)', borderWidth: 2 } : undefined}
                >
                  <Statistic
                    title={card.title}
                    value={card.value}
                    valueStyle={card.highlight ? { color: 'var(--kb-color-warning)' } : undefined}
                  />
                  {card.highlight && (
                    <Typography.Text style={{ color: 'var(--kb-color-warning)' }}>
                      {MESSAGES.overview.statsActiveHintFailed.replace('{n}', String(failedCount))}
                    </Typography.Text>
                    )}
                </Card>
              </Col>
            ))}
          </Row>
          <Row gutter={[16, 16]} style={{ marginTop: 16 }}>
            <Col span={24}>
              <Card title={MESSAGES.overview.quickTitle}>
                <Space wrap>
                  <Button type='primary' icon={<CloudUploadOutlined />} onClick={() => setUploadOpen(true)}>
                    {MESSAGES.overview.quickUpload}
                  </Button>
                  <Button icon={<GlobalOutlined />} onClick={() => setWebOpen(true)}>
                    {MESSAGES.overview.quickWeb}
                  </Button>
                  <Button icon={<MessageOutlined />} onClick={handleStartChat}>
                    {MESSAGES.overview.quickChat}
                  </Button>
                </Space>
              </Card>
            </Col>
          </Row>
          <Row gutter={[16, 16]} style={{ marginTop: 16 }}>
            <Col span={24}>
              <Card title={MESSAGES.overview.recentTitle}>
                <List
                  dataSource={recentDocs}
                  locale={{ emptyText: MESSAGES.overview.recentEmpty }}
                  renderItem={(doc: DocumentItem) => (
                    <List.Item
                      className='cursor-pointer'
                      onClick={() => navigate(`/documents?documentId=${doc.id}`)}
                    >
                      <List.Item.Meta
                        title={doc.title}
                        description={doc.categoryName}
                      />
                      <Space wrap>
                        <StatusBadge status={doc.status} reason={doc.errorMessage} />
                        <Typography.Text type='secondary' title={formatDateTime(doc.updatedAt)}>
                          {formatRelativeTime(doc.updatedAt)}
                        </Typography.Text>
                      </Space>
                    </List.Item>
                  )}
                />
              </Card>
            </Col>
          </Row>
        </>
      )}
      <UploadModal
        open={uploadOpen}
        onClose={() => { setUploadOpen(false); refresh() }}
      />
      <WebCollectModal
        open={webOpen}
        onClose={() => { setWebOpen(false); refresh() }}
      />
    </div>
  )
}

function OverviewSkeleton() {
  return (
    <div>
      <Row gutter={[16, 16]}>
        {[0, 1, 2, 3].map((n) => (
          <Col key={n} xs={24} sm={12} lg={6}>
            <Card><Skeleton active paragraph={{ rows: 1 }} /></Card>
          </Col>
        ))}
      </Row>
      <Card style={{ marginTop: 16 }}><Skeleton active paragraph={{ rows: 6 }} /></Card>
    </div>
  )
}
