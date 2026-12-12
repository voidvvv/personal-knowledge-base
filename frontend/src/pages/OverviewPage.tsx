import { Alert, Button, Card, Col, Empty, Row, Skeleton } from 'antd';
import {
  SearchOutlined,
  CloudUploadOutlined,
  DatabaseOutlined,
  FileTextOutlined,
  GlobalOutlined,
  MessageOutlined,
  ReloadOutlined,
} from '@/shared/icons';
import { useMemo, useState } from 'react';
import { useNavigate } from 'react-router';
import { MESSAGES } from '@/i18n/zh-CN';
import { formatDateTime, formatRelativeTime } from '@/shared/format/time';
import { PageHeader } from '@/shared/components/PageHeader';
import { useCategories } from '@/features/category/hooks';
import { useDocuments } from '@/features/document/hooks';
import { StatusBadge } from '@/features/document/components/StatusBadge';
import { UploadModal } from '@/features/document/components/UploadModal';
import { WebCollectModal } from '@/features/webingest/components/WebCollectModal';
import { useUiStore } from '@/stores/uiStore';
import type { DocumentItem } from '@/features/document/schemas';
const RECENT_LIMIT = 10;
const KB_LIMIT = 100;

/** 上传入口副文案的文件类型清单（与 UploadModal 的 SUPPORTED_EXTENSIONS 对齐）。 */
const SUPPORTED_TYPES_TEXT = ['txt', 'md', 'pdf', 'docx', 'xlsx', 'xls', 'csv'].join('、');

function StatCard(props: {
  label: string;
  value: string;
  warn?: boolean;
  onClick?: () => void;
  hint?: string;
}) {
  return (
    <button
      type="button"
      disabled={!props.onClick}
      className={props.onClick !== undefined ? 'kb-stat-card kb-stat-card-link' : 'kb-stat-card'}
      onClick={props.onClick}
    >
      <div className="kb-stat-label">{props.label}</div>
      <div className={props.warn === true ? 'kb-stat-value kb-stat-value-warn' : 'kb-stat-value'}>
        {props.value}
      </div>
      {props.hint !== undefined && <div className="kb-stat-hint">{props.hint}</div>}
    </button>
  );
}

function QuickCard(props: {
  icon: React.ReactNode;
  title: string;
  sub: string;
  onClick: () => void;
}) {
  return (
    <button type="button" className="kb-quick-card" onClick={props.onClick}>
      <span className="kb-quick-icon">{props.icon}</span>
      <span className="kb-quick-main">
        <span className="kb-quick-title">{props.title}</span>
        <span className="kb-quick-sub">{props.sub}</span>
      </span>
    </button>
  );
}

/** 总览页（需求 P1 + 16.13.6 总览页）：统计卡片 + 常用入口 + 最近上传，流萤结构。 */
export default function OverviewPage() {
  const navigate = useNavigate();
  const categoriesQuery = useCategories({ limit: KB_LIMIT });
  const processingQuery = useDocuments({ status: 'PROCESSING', page: 1, limit: 1 });
  const failedQuery = useDocuments({ status: 'FAILED', page: 1, limit: 1 });
  const recentQuery = useDocuments({ sort: 'createdAt,desc', page: 1, limit: RECENT_LIMIT });
  const setSelectedCategories = useUiStore((s) => s.setSelectedCategories);
  const selectedCategoryIds = useUiStore((s) => s.selectedCategoryIds);
  const [uploadOpen, setUploadOpen] = useState(false);
  const [webOpen, setWebOpen] = useState(false);

  const kbTotal = categoriesQuery.data?.total ?? 0;
  const docTotal = useMemo(
    () => (categoriesQuery.data?.items ?? []).reduce((sum, c) => sum + c.documentCount, 0),
    [categoriesQuery.data],
  );
  const memoTotal = useMemo(
    () => (categoriesQuery.data?.items ?? []).reduce((sum, c) => sum + c.memoCount, 0),
    [categoriesQuery.data],
  );
  const chunkTotal = useMemo(
    () => (categoriesQuery.data?.items ?? []).reduce((sum, c) => sum + c.chunkCount, 0),
    [categoriesQuery.data],
  );
  const processingCount = processingQuery.data?.total ?? 0;
  const failedCount = failedQuery.data?.total ?? 0;
  const recentDocs = recentQuery.data?.items ?? [];
  const isLoading = categoriesQuery.isLoading || recentQuery.isLoading;
  const hasError =
    categoriesQuery.isError ||
    processingQuery.isError ||
    failedQuery.isError ||
    recentQuery.isError;
  const showEmptyGuide = !isLoading && kbTotal === 0;

  const handleStartChat = () => {
    // 预选知识库集合：本会话已选过则保留；否则用最近上传文档所属的知识库（16.11 多选语义）
    if (selectedCategoryIds.length === 0 && recentDocs.length > 0) {
      setSelectedCategories([recentDocs[0].categoryId]);
    }
    navigate('/chat');
  };

  const refresh = () => {
    void categoriesQuery.refetch();
    void processingQuery.refetch();
    void failedQuery.refetch();
    void recentQuery.refetch();
  };

  const statsCards = [
    {
      key: 'kb',
      label: MESSAGES.overview.statsKbCount,
      value: String(kbTotal),
      onClick: () => navigate('/kb'),
    },
    {
      key: 'doc',
      label: MESSAGES.overview.statsDocCount,
      value: String(docTotal),
      onClick: () => navigate('/documents'),
    },
    {
      key: 'memo',
      label: MESSAGES.overview.statsMemoCount,
      value: String(memoTotal),
      onClick: () => navigate('/memos'),
    },
    {
      key: 'chunk',
      label: MESSAGES.overview.statsChunkCount,
      value: String(chunkTotal),
      onClick: undefined,
    },
    {
      key: 'active',
      label: MESSAGES.overview.statsActive,
      value: `${processingCount} / ${failedCount}`,
      onClick: failedCount > 0 ? () => navigate('/documents?status=FAILED') : undefined,
      warn: failedCount > 0,
      hint:
        failedCount > 0
          ? MESSAGES.overview.statsActiveHintFailed.replace('{n}', String(failedCount))
          : undefined,
    },
  ];

  return (
    <div>
      <PageHeader
        title={MESSAGES.pages.overview}
        description={MESSAGES.pages.overviewDesc}
        extra={
          <Button icon={<ReloadOutlined />} onClick={refresh}>
            {MESSAGES.overview.refreshAction}
          </Button>
        }
      />
      {hasError ? (
        <Alert
          type="error"
          showIcon
          title={MESSAGES.overview.loadFailed}
          action={
            <Button size="small" onClick={refresh}>
              {MESSAGES.overview.retry}
            </Button>
          }
        />
      ) : isLoading ? (
        <OverviewSkeleton />
      ) : showEmptyGuide ? (
        <Empty description={MESSAGES.overview.emptyGuide}>
          <Button type="primary" onClick={() => navigate('/kb')}>
            {MESSAGES.kb.newButton}
          </Button>
        </Empty>
      ) : (
        <>
          <form
            className="folio-search"
            onSubmit={(event) => {
              event.preventDefault();
              const q = String(new FormData(event.currentTarget).get('title') ?? '').trim();
              navigate('/documents?q=' + encodeURIComponent(q));
            }}
          >
            <SearchOutlined />
            <input
              name="title"
              aria-label="搜索文档标题"
              placeholder="在所有知识库中搜索文档标题"
            />
            <Button type="primary" htmlType="submit">
              检索
            </Button>
          </form>
          <section className="folio-tools" aria-label={MESSAGES.overview.quickTitle}>
            <span className="sr-only">{MESSAGES.overview.quickSubHead}</span>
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
          </section>
          <div className="folio-desk">
            <section>
              <header>
                <h2>{MESSAGES.overview.recentTitle}</h2>
                <span>{MESSAGES.overview.recentSubHead}</span>
              </header>
              <div data-testid="recent-list">
                {recentDocs.map((doc: DocumentItem) => (
                  <button
                    type="button"
                    key={doc.id}
                    className="kb-recent-row"
                    onClick={() => navigate(`/documents?documentId=${doc.id}`)}
                  >
                    <span className="file-kind">
                      {doc.sourceType === 'WEB' ? <GlobalOutlined /> : <FileTextOutlined />}
                    </span>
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
                  </button>
                ))}
                {recentDocs.length === 0 && (
                  <div className="kb-recent-empty">{MESSAGES.overview.recentEmpty}</div>
                )}
              </div>
            </section>
            <aside>
              <header>
                <h2>按库浏览</h2>
                <button onClick={() => navigate('/kb')}>管理</button>
              </header>
              {categoriesQuery.data?.items.slice(0, 6).map((c) => (
                <button
                  key={c.id}
                  className="folio-shelf"
                  onClick={() => navigate('/documents?category=' + encodeURIComponent(c.id))}
                >
                  <DatabaseOutlined />
                  <span>{c.name}</span>
                  <small>{c.documentCount} 篇</small>
                </button>
              ))}
              <header>
                <h2>索引概况</h2>{kbTotal>KB_LIMIT && <span>文档、备忘及切片仅计前 {KB_LIMIT} 个库</span>}
              </header>
              <div className="folio-index">
                {statsCards.map((card) => (
                  <StatCard
                    key={card.key}
                    label={card.label}
                    value={card.value}
                    onClick={card.onClick}
                    warn={card.warn === true}
                    hint={card.hint}
                  />
                ))}
              </div>
            </aside>
          </div>
        </>
      )}
      <UploadModal
        open={uploadOpen}
        onClose={() => {
          setUploadOpen(false);
          refresh();
        }}
      />
      <WebCollectModal
        open={webOpen}
        onClose={() => {
          setWebOpen(false);
          refresh();
        }}
      />
    </div>
  );
}

/** 加载骨架：四张统计卡位 + 一块大卡。 */
function OverviewSkeleton() {
  return (
    <div>
      <Row gutter={[16, 16]}>
        {[0, 1, 2, 3].map((n) => (
          <Col key={n} xs={24} sm={12} lg={6}>
            <Card>
              <Skeleton active paragraph={{ rows: 1 }} />
            </Card>
          </Col>
        ))}
      </Row>
      <Card style={{ marginTop: 16 }}>
        <Skeleton active paragraph={{ rows: 6 }} />
      </Card>
    </div>
  );
}
