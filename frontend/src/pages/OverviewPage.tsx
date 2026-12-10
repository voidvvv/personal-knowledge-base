import { Alert, Button, Card, Col, Empty, Row, Skeleton } from 'antd'
import { AppstoreOutlined, CloudUploadOutlined, DatabaseOutlined, FileTextOutlined, GlobalOutlined, MessageOutlined, ReloadOutlined, WarningOutlined } from '@ant-design/icons'
import { useMemo, useState } from 'react'
import { useNavigate } from 'react-router'
import { MESSAGES } from '@/i18n/zh-CN'
import { formatDateTime, formatRelativeTime } from '@/shared/format/time'
import { PageHeader } from '@/shared/components/PageHeader'
import { useCategories } from '@/features/category/hooks'
import { useDocuments } from '@/features/document/hooks'
import { StatusBadge } from '@/features/document/components/StatusBadge'
import { UploadModal } from '@/features/document/components/UploadModal'
import { WebCollectModal } from '@/features/webingest/components/WebCollectModal'
import { useUiStore } from '@/stores/uiStore'
import type { DocumentItem } from '@/features/document/schemas'
const RECENT_LIMIT = 10
const KB_LIMIT = 100

/** 上传入口副文案的文件类型清单（与 UploadModal 的 SUPPORTED_EXTENSIONS 对齐）。 */
const SUPPORTED_TYPES_TEXT = ['txt', 'md', 'pdf', 'docx', 'xlsx', 'xls', 'csv'].join('、')

/** 统计卡图标块（效果图 stat-ic：软底圆角块 + 语义色图标）。 */
function iconTile(color: 'accent' | 'green' | 'amber', icon: React.ReactNode) {
  const bgByColor = {
    accent: 'var(--kb-color-primary-soft)',
    green: 'var(--kb-color-success-soft)',
    amber: 'var(--kb-color-warning-soft)',
  } as const
  const fgByColor = {
    accent: 'var(--kb-color-link)',
    green: 'var(--kb-color-success)',
    amber: 'var(--kb-color-warning)',
  } as const
  return (
    <div
      className="kb-stat-icon"
      style={{ background: bgByColor[color], color: fgByColor[color] }}
    >
      {icon}
    </div>
  )
}

/** 统计卡（效果图 stat-card：顶部渐变条 + 图标块 + 标签 + 大数）。 */
function StatCard(props: {
  label: string
  value: string
  warn?: boolean
  icon: React.ReactNode
  tileColor: 'accent' | 'green' | 'amber'
  onClick?: () => void
  hint?: string
}) {
  return (
    <div
      className={props.onClick !== undefined ? 'kb-stat-card kb-stat-card-link' : 'kb-stat-card'}
      onClick={props.onClick}
    >
      {iconTile(props.tileColor, props.icon)}
      <div className="kb-stat-label">{props.label}</div>
      <div className={props.warn === true ? 'kb-stat-value kb-stat-value-warn' : 'kb-stat-value'}>
        {props.value}
      </div>
      {props.hint !== undefined && <div className="kb-stat-hint">{props.hint}</div>}
    </div>
  )
}

/** 常用入口卡（效果图 quick-card：图标块 + 标题 + 副文案，悬停上浮）。 */
function QuickCard(props: { icon: React.ReactNode; title: string; sub: string; onClick: () => void }) {
  return (
    <button type="button" className="kb-quick-card" onClick={props.onClick}>
      <span className="kb-quick-icon">{props.icon}</span>
      <span className="kb-quick-main">
        <span className="kb-quick-title">{props.title}</span>
        <span className="kb-quick-sub">{props.sub}</span>
      </span>
    </button>
  )
}

/** 总览页（需求 P1 + 16.13.6 总览页）：统计卡片 + 常用入口 + 最近上传，流萤结构。 */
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
  const memoTotal = useMemo(() => (categoriesQuery.data?.items ?? []).reduce((sum, c) => sum + c.memoCount, 0), [categoriesQuery.data])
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
    { key: 'kb', label: MESSAGES.overview.statsKbCount, value: String(kbTotal), icon: <DatabaseOutlined />, tile: 'accent' as const, onClick: () => navigate('/kb') },
    { key: 'doc', label: MESSAGES.overview.statsDocCount, value: String(docTotal), icon: <FileTextOutlined />, tile: 'accent' as const, onClick: () => navigate('/documents') },
    { key: 'memo', label: MESSAGES.overview.statsMemoCount, value: String(memoTotal), icon: <MessageOutlined />, tile: 'accent' as const, onClick: undefined },
    { key: 'chunk', label: MESSAGES.overview.statsChunkCount, value: String(chunkTotal), icon: <AppstoreOutlined />, tile: 'green' as const, onClick: undefined },
    {
      key: 'active',
      label: MESSAGES.overview.statsActive,
      value: `${processingCount} / ${failedCount}`,
      icon: <WarningOutlined />,
      tile: 'amber' as const,
      onClick: failedCount > 0 ? () => navigate('/documents?status=FAILED') : undefined,
      warn: failedCount > 0,
      hint: failedCount > 0 ? MESSAGES.overview.statsActiveHintFailed.replace('{n}', String(failedCount)) : undefined,
    },
  ]

  return (
    <div>
      <PageHeader
        title={MESSAGES.pages.overview}
        description={MESSAGES.pages.overviewDesc}
        extra={<Button icon={<ReloadOutlined />} onClick={refresh}>{MESSAGES.overview.refreshAction}</Button>}
      />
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
              <Col key={card.key} xs={24} sm={12} lg={6}>
                <StatCard
                  label={card.label}
                  value={card.value}
                  icon={card.icon}
                  tileColor={card.tile}
                  onClick={card.onClick}
                  warn={card.warn === true}
                  hint={card.hint}
                />
              </Col>
            ))}
          </Row>
          <Row gutter={[16, 16]} style={{ marginTop: 16 }}>
            <Col span={24}>
              <Card title={(
                <div className="kb-card-head">
                  <span className="kb-card-head-title">{MESSAGES.overview.quickTitle}</span>
                  <span className="kb-card-head-sub">{MESSAGES.overview.quickSubHead}</span>
                </div>
              )}>
                <div className="kb-quick-row">
                  <QuickCard
                    icon={<CloudUploadOutlined />}
                    title={MESSAGES.overview.quickUpload}
                    sub={MESSAGES.overview.quickUploadSub.replace('{types}', SUPPORTED_TYPES_TEXT)}
                    onClick={() => setUploadOpen(true)}
                  />
                  <QuickCard
                    icon={<GlobalOutlined />}
                    title={MESSAGES.overview.quickWeb}
                    sub={MESSAGES.overview.quickWebSub}
                    onClick={() => setWebOpen(true)}
                  />
                  <QuickCard
                    icon={<MessageOutlined />}
                    title={MESSAGES.overview.quickChat}
                    sub={MESSAGES.overview.quickChatSub}
                    onClick={handleStartChat}
                  />
                </div>
              </Card>
            </Col>
          </Row>
          <Row gutter={[16, 16]} style={{ marginTop: 16 }}>
            <Col span={24}>
              <Card title={(
                <div className="kb-card-head">
                  <span className="kb-card-head-title">{MESSAGES.overview.recentTitle}</span>
                  <span className="kb-card-head-sub">{MESSAGES.overview.recentSubHead}</span>
                </div>
              )}>
                <div data-testid="recent-list">
                  {recentDocs.map((doc: DocumentItem) => (
                    <div
                      key={doc.id}
                      className="kb-recent-row"
                      onClick={() => navigate(`/documents?documentId=${doc.id}`)}
                    >
                      <div className="kb-recent-main">
                        <div className="kb-recent-title">{doc.title}</div>
                        <div className="kb-recent-sub">{doc.categoryName}</div>
                      </div>
                      <div className="kb-recent-side">
                        <StatusBadge status={doc.status} reason={doc.errorMessage} />
                        <span className="kb-recent-time" title={formatDateTime(doc.updatedAt)}>
                          {formatRelativeTime(doc.updatedAt)}
                        </span>
                      </div>
                    </div>
                  ))}
                  {recentDocs.length === 0 && (
                    <div className="kb-recent-empty">{MESSAGES.overview.recentEmpty}</div>
                  )}
                </div>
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

/** 加载骨架：四张统计卡位 + 一块大卡。 */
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
