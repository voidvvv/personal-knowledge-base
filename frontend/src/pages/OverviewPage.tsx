import { GlassButton } from '@/components/liquid-glass';
import { GlassSearch } from '@/components/liquid-glass/glass-search';
import { fetchDocuments } from '@/features/document/api';
import { Alert, Button, Card, Col, Empty, Row, Skeleton } from 'antd';
import {
  CloudUploadOutlined,
  DatabaseOutlined,
  FileTextOutlined,
  GlobalOutlined,
  MessageOutlined,
  ReloadOutlined,
  ReadOutlined,
} from '@/shared/icons';
import { useMemo, useState } from 'react';
import { useNavigate } from 'react-router';
import { MESSAGES } from '@/i18n/zh-CN';
import { formatDateTime, formatRelativeTime } from '@/shared/format/time';

import { useCategories } from '@/features/category/hooks';
import { useDocuments } from '@/features/document/hooks';
import { StatusBadge } from '@/features/document/components/StatusBadge';
import { UploadModal } from '@/features/document/components/UploadModal';
import { WebCollectModal } from '@/features/webingest/components/WebCollectModal';
import { useUiStore } from '@/stores/uiStore';
import type { DocumentItem } from '@/features/document/schemas';
const RECENT_LIMIT = 10;
const KB_LIMIT = 100;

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

  const [sector, setSector] = useState(0);
  const libraries = categoriesQuery.data?.items;
  const layers = useMemo(
    () => [
      {
        value: 'library',
        label: '知识库',
        icon: <DatabaseOutlined />,
        items: libraries?.map((c) => ({ value: c.id, label: c.name })),
      },
      {
        value: 'doc',
        label: '文档',
        icon: <FileTextOutlined />,
        search: async (query: string, signal: AbortSignal) => {
          const page = await fetchDocuments({ keyword: query, limit: 20 });
          return signal.aborted
            ? []
            : [
                ...page.items.map((d) => ({
                  label: d.title,
                  value: d.id,
                  description: d.categoryName,
                })),
                { value: 'all', label: '查看全部搜索结果', description: query },
              ];
        },
      },
    ],
    [libraries],
  );
  const sectors = Math.max(1, Math.ceil((libraries?.length ?? 0) / 3));
  const start = (sector % sectors) * 3;
  return (
    <div>
      <div className="cosmos" data-theme="dark">
        <div className="skymap">
          <img alt="" src="/halo.webp" />
          {libraries?.slice(start, start + 3).map((c, i) => (
            <button
              className={'planet planet-' + i}
              key={c.id}
              onClick={() => navigate('/documents?category=' + encodeURIComponent(c.id))}
            >
              <i style={{ width: 12 + Math.min(14, Math.sqrt(c.documentCount) * 2) }} />
              <span>{c.name}</span>
              <small>{c.documentCount} 篇</small>
            </button>
          ))}
          {sectors > 1 && (
            <button className="next-sector" onClick={() => setSector((sector + 1) % sectors)}>
              下一组 · {(sector % sectors) + 1}/{sectors} →
            </button>
          )}
        </div>
        <div className="mission">
          <div className="eyebrow">✧ ASTRAL / KNOWLEDGE ATLAS</div>
          <h1>知识星图</h1>
          <p>
            {categoriesQuery.data ? kbTotal : '—'} 个知识库 / {recentQuery.data?.total ?? '—'}{' '}
            篇文档
          </p>
          <GlassSearch
            tint={0.64}
            blur={10}
            className="w-full"
            layers={layers}
            label="搜索文档标题"
            placeholder="搜索知识库、文档标题…"
            empty="没有匹配的资料"
            onAction={(item, layer) =>
              navigate(
                '/documents?' +
                  (layer.value === 'library'
                    ? 'category=' + encodeURIComponent(item.value)
                    : item.value === 'all'
                      ? 'q=' + encodeURIComponent(item.description ?? '')
                      : 'documentId=' + encodeURIComponent(item.value)),
              )
            }
          />
          <section className="launch" aria-label={MESSAGES.overview.quickTitle}>
            <GlassButton
              material="tinted"
              className="bg-indigo-600 text-white"
              icon={<MessageOutlined />}
              onClick={handleStartChat}
            >
              {MESSAGES.overview.quickChat}
            </GlassButton>
            <GlassButton
              tint={0.4}
              icon={<CloudUploadOutlined />}
              onClick={() => setUploadOpen(true)}
              aria-label={MESSAGES.overview.quickUpload}
            >
              <span className="hidden sm:inline">{MESSAGES.overview.quickUpload}</span>
            </GlassButton>
            <GlassButton
              tint={0.4}
              icon={<GlobalOutlined />}
              onClick={() => setWebOpen(true)}
              aria-label={MESSAGES.overview.quickWeb}
            >
              <span className="hidden sm:inline">{MESSAGES.overview.quickWeb}</span>
            </GlassButton>
            <GlassButton tint={0.4} icon={<ReadOutlined />} onClick={() => navigate('/wiki')} aria-label="知识 Wiki">
              <span className="hidden sm:inline">知识 Wiki</span>
            </GlassButton>
          </section>
        </div>
      </div>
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
          <Button
            icon={<ReloadOutlined />}
            aria-label={MESSAGES.overview.refreshAction}
            onClick={refresh}
          />
          <Button type="primary" onClick={() => navigate('/kb')}>
            {MESSAGES.kb.newButton}
          </Button>
        </Empty>
      ) : (
        <>
          <div className="folio-desk">
            <section>
              <header>
                <h2>{MESSAGES.overview.recentTitle}</h2>
                <span>
                  {MESSAGES.overview.recentSubHead}
                  <button aria-label={MESSAGES.overview.refreshAction} onClick={refresh}>
                    <ReloadOutlined />
                  </button>
                </span>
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
                <h2>索引概况</h2>
                {kbTotal > KB_LIMIT && <span>文档、备忘及切片仅计前 {KB_LIMIT} 个库</span>}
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
