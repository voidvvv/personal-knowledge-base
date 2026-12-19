import { type UseQueryResult, skipToken, useQuery, useQueryClient } from '@tanstack/react-query'
import { Alert, App, Button, Card, Empty, Input, Modal, Select, Space, Spin, Switch, Tabs, Typography } from 'antd'
import { useRef, useState } from 'react'
import { Link, useNavigate, useSearchParams } from 'react-router'
import { useCategories } from '@/features/category/hooks'
import { fetchDocuments } from '@/features/document/api'
import { WikiEditor } from '@/features/wiki/WikiEditor'
import { WikiHistory } from '@/features/wiki/WikiHistory'
import { documentHref, originNames, pageTypeNames, stateNames, wikiHref, WikiArticle, WikiSources } from '@/features/wiki/WikiReader'
import { useWikiStatus, wiki, type WikiPolicy, type WikiReview, type WikiVersion } from '@/features/wiki/api'
import { PageHeader } from '@/shared/components/PageHeader'
import { SoftBadge } from '@/shared/components/SoftBadge'
import { formatDateTime } from '@/shared/format/time'
import { MessageOutlined, ReadOutlined, ReloadOutlined } from '@/shared/icons'
import { useChatSession } from '@/features/chat/hooks'
import { useChatStore } from '@/features/chat/chatStore'
import { MESSAGES } from '@/i18n/zh-CN'
import { useUiStore } from '@/stores/uiStore'
import './wiki.css'

type Editor = { slug?: string; version?: WikiVersion; baseline?: number | null }
type Tab = 'pages' | 'reviews' | 'tasks' | 'changes' | 'issues'

export default function WikiPage() {
  // 以实际库为边界重置搜索、审核选择和弹窗，包括浏览器前进、后退。
  const [params] = useSearchParams()
  const status = useWikiStatus()
  const ready = status.data?.enabled === true
  const policies = useQuery({ queryKey: ['wiki', 'policies'], queryFn: wiki.policies, enabled: ready })
  const category = params.get('category') ?? policies.data?.find(policy => policy.enabled)?.categoryId
    ?? policies.data?.[0]?.categoryId
  return <WikiWorkspace key={category} category={category} status={status} policies={policies} />
}

function WikiWorkspace({ category, status, policies }: {
  category?: string
  status: ReturnType<typeof useWikiStatus>
  policies: UseQueryResult<WikiPolicy[]>
}) {
  const { message, modal } = App.useApp()
  const selected = useUiStore(state => state.selectedCategoryIds)
  const { clearSession } = useChatSession(selected)
  const navigate = useNavigate()
  const selectCategory = useUiStore(state => state.setSelectedCategories)
  const ready = status.data?.enabled === true
  const [params, setParams] = useSearchParams()
  const [tab, setTab] = useState<Tab>(params.get('tab') === 'tasks' ? 'tasks' : params.get('tab') === 'reviews' ? 'reviews' : 'pages')
  const [term, setTerm] = useState('')
  const reader = useRef<HTMLDivElement>(null)
  const [edit, setEdit] = useState<Editor>()
  const [history, setHistory] = useState<{ page: string; slug: string; current: number | null }>()
  const [settings, setSettings] = useState<WikiPolicy>()
  const [selectedReview, setSelectedReview] = useState<WikiReview>()
  const [targetDoc, setTargetDoc] = useState<string | undefined>(params.get('document') ?? undefined)
  const [busy, setBusy] = useState(false)
  const cache = useQueryClient()
  const categories = useCategories({ limit: 100 })
  const policy = policies.data?.find(item => item.categoryId === category)
  const enabled = ready && policy?.enabled === true
  const pages = useQuery({
    queryKey: ['wiki', 'pages', category], queryFn: enabled && category ? () => wiki.index(category) : skipToken,
  })
  const search = useQuery({
    queryKey: ['wiki', 'search', category, term], queryFn: enabled && category && term ? () => wiki.search(category, term) : skipToken,
  })
  const visible = term ? search.data?.pages.map(hit => hit.page) : pages.data
  const slug = params.get('slug')
  const active = params.get('page') ?? (slug ? undefined : visible?.[0]?.id)
  const article = useQuery({
    queryKey: ['wiki', 'page', category, active, slug],
    queryFn: enabled && tab === 'pages' && category && slug ? () => wiki.bySlug(category, slug)
      : enabled && tab === 'pages' && active ? () => wiki.detail(active) : skipToken,
  })
  const reviews = useQuery({
    queryKey: ['wiki', 'reviews', category], queryFn: enabled && tab === 'reviews' && category ? () => wiki.reviews(category) : skipToken,
    refetchInterval: 5000,
  })
  const tasks = useQuery({
    queryKey: ['wiki', 'tasks', category], queryFn: enabled && tab === 'tasks' && category ? () => wiki.tasks(category) : skipToken,
    refetchInterval: 3000,
  })
  const issues = useQuery({
    queryKey: ['wiki', 'issues', category], queryFn: enabled && tab === 'issues' && category ? () => wiki.issues(category) : skipToken,
  })
  const changes = useQuery({
    queryKey: ['wiki', 'changes', category], queryFn: enabled && tab === 'changes' && category ? () => wiki.changes(category) : skipToken,
  })
  const documents = useQuery({
    queryKey: ['wiki', 'ready-documents', category],
    queryFn: () => fetchDocuments({ categoryId: category, status: 'READY', limit: 100 }),
    enabled: enabled && tab === 'tasks',
  })
  const reviewEvidence = useQuery({
    queryKey: ['wiki', 'evidence', selectedReview?.page.id, selectedReview?.version.version],
    queryFn: selectedReview ? () => wiki.evidence(selectedReview.page.id, selectedReview.version.version) : skipToken,
  })

  function refresh() { void cache.invalidateQueries({ queryKey: ['wiki'] }) }
  async function mutate(work: () => Promise<unknown>, success: string, onSuccess?: () => void) {
    setBusy(true)
    try {
      await work()
      refresh()
      message.success(success)
      onSuccess?.()
    } catch (cause) {
      message.error(cause instanceof Error ? cause.message : '操作失败，请稍后重试')
    } finally {
      setBusy(false)
    }
  }
  function selectPage(id: string) {
    if (category) setParams({ category, page: id })
    setTab('pages')
    if (window.matchMedia('(max-width: 760px)').matches) {
      requestAnimationFrame(() => reader.current?.scrollIntoView({ block: 'start' }))
    }
  }
  function switchLibrary(id: string) {
    setParams({ category: id })
  }

  const mismatch = article.data && article.data.page.categoryId !== category
  const current = mismatch ? undefined : article.data
  const errors = [policies, pages, search, reviews, tasks, changes, issues].some(result => result.isError)
  return <main className="wiki-workbench">
    <PageHeader title="知识 Wiki" description="按知识库整理可回查原文的知识页面。"
      extra={enabled && <Button type="primary" icon={<ReadOutlined />} onClick={() => setEdit({})}>新建页面</Button>} />
    {status.isLoading && <Spin />}
    {status.isError && <Alert type="error" showIcon title="无法加载 Wiki 状态" />}
    {status.data && !ready && <Card><Empty description="Wiki 拓展尚未启用" /></Card>}
    {ready && <>
      <div className="wiki-toolbar">
        <Select value={category} aria-label="Wiki 知识库" placeholder="选择知识库" loading={policies.isLoading}
          className="wiki-library" onChange={switchLibrary}
          options={policies.data?.map(item => ({
            value: item.categoryId,
            label: categories.data?.items.find(candidate => candidate.id === item.categoryId)?.name ?? item.categoryId,
          }))} />
        {policy && <Button onClick={() => setSettings(policy)}>知识库策略</Button>}
        {enabled && <Button icon={<ReloadOutlined />} onClick={refresh}>刷新</Button>}
        {enabled && <Button icon={<MessageOutlined />} onClick={() => {
          if (!category) return
          const openChat = () => {
            selectCategory([category])
            navigate('/chat')
          }
          const chat = useChatStore.getState()
          const sameLibrary = selected.length === 1 && selected[0] === category
          if (!sameLibrary && (chat.sessionId !== null || chat.messages.length > 0)) {
            modal.confirm({
              title: MESSAGES.chat.switchConfirm,
              onOk: async () => { await clearSession(); openChat() },
            })
          } else {
            openChat()
          }
        }}>在此库提问</Button>}
        {enabled && <Button href={`/api/v1/wiki/categories/${category}/markdown`}>导出全库 Markdown</Button>}
      </div>
      {errors && <Alert type="error" showIcon title="部分 Wiki 数据加载失败" action={<Button onClick={refresh}>重试</Button>} />}
      {policy && !enabled && <Card><Empty description="该知识库尚未开启 Wiki">
        <Button type="primary" onClick={() => setSettings({ ...policy, enabled: true })}>配置 Wiki</Button>
      </Empty></Card>}
      {enabled && <Tabs activeKey={tab} onChange={key => setTab(key as Tab)} items={[
        { key: 'pages', label: '页面检索' }, { key: 'reviews', label: '待审核' },
        { key: 'tasks', label: '编译任务' }, { key: 'changes', label: '变更记录' }, { key: 'issues', label: '质量问题' },
      ]} />}
      {enabled && tab === 'pages' && <div className="wiki-columns">
        <Card title="页面索引" className="wiki-list-card">
          <Input.Search defaultValue={term} aria-label="搜索 Wiki 和原文" placeholder="搜索 Wiki 和原文" allowClear loading={search.isFetching}
            onSearch={query => { setTerm(query.trim()); if (category) setParams({ category }) }} />
          <div className="wiki-page-list">
            {visible?.map(item => <button type="button" className="wiki-page-link" key={item.id}
              aria-current={(current?.page.id ?? active) === item.id ? 'page' : undefined} onClick={() => selectPage(item.id)}>
              <span>{item.title}</span><SoftBadge tone="neutral" text={pageTypeNames[item.pageType]} />
            </button>)}
            {!pages.isFetching && !search.isFetching && !visible?.length && <Empty image={Empty.PRESENTED_IMAGE_SIMPLE}
              description={term ? '没有找到匹配的发布页面' : '暂无发布页面'} />}
          </div>
          {term && search.data && <div className="wiki-raw-results">
            <h3>原文检索</h3>
            {search.data.originalSources.length === 0 && <Typography.Text type="secondary">没有命中的原文分块</Typography.Text>}
            {search.data.originalSources.map(source => <Link key={source.chunkId}
              to={documentHref(source.documentId, source.chunkId, source.chunkIndex)}>
              <strong>{source.documentTitle}</strong>
              <span>{source.content.slice(0, 110)}</span>
            </Link>)}
          </div>}
        </Card>
        <div className="wiki-reading" ref={reader}>
          {mismatch && <Alert type="warning" title="此页面不属于当前知识库" />}
          {article.isFetching && <Spin />}
          {article.isError && !article.isFetching && active && <Alert title="当前发布页面不可用"
            action={pages.data?.some(item => item.id === active) && <Button onClick={() => setHistory({ page: active, slug: '', current: null })}>查看历史</Button>} />}
          {article.isError && !active && slug && <Alert type="warning" title="链接目标尚无已发布页面" />}
          {current && <>
            <Card>
              <div className="wiki-section-head">
                <Space wrap>
                  <Button onClick={() => setEdit({ slug: current.page.slug, version: current.version, baseline: current.version.version })}>提出编辑</Button>
                  <Button onClick={() => setHistory({ page: current.page.id, slug: current.page.slug, current: current.page.currentVersion })}>版本历史</Button>
                  <Button href={`/api/v1/wiki/pages/${current.page.id}/markdown`}>导出 Markdown</Button>
                </Space>
                <label className="wiki-policy-row">
                  <Switch size="small" checked={current.page.protectedPage} loading={busy}
                    onChange={checked => void mutate(() => wiki.protect(current.page.id, checked), '已更新人工保护')} />
                  人工保护
                </label>
              </div>
              <WikiArticle version={current.version} sources={current.sources} category={category} />
              {current.version.warnings.map(warning => <SoftBadge tone="warning" key={warning} text={warning} />)}
            </Card>
            <Card title="原文证据"><WikiSources sources={current.sources} /></Card>
            <Card title="关联页面">
              <div className="wiki-graph">
                <div><h4>引用此页</h4>{current.backlinks.map(link => <button type="button" key={link.id}
                  onClick={() => selectPage(link.id)}>{link.title}</button>)}
                  {current.backlinks.length === 0 && <Typography.Text type="secondary">暂无反链</Typography.Text>}</div>
                <strong>{current.version.title}</strong>
                <div><h4>此页引用</h4>{current.links.map(link => <button type="button" key={link.id}
                  onClick={() => selectPage(link.id)}>{link.title}</button>)}
                  {current.links.length === 0 && <Typography.Text type="secondary">暂无出链</Typography.Text>}</div>
              </div>
            </Card>
          </>}
          {!active && !slug && <Card><Empty description="选择发布页面以打开正文" /></Card>}
        </div>
      </div>}
      {enabled && tab === 'reviews' && <div className="wiki-columns">
        <Card title="待审核建议">
          {reviews.data?.map(item => <button type="button" className="wiki-page-link"
            key={item.page.id + ':' + item.version.version} onClick={() => setSelectedReview(item)}>
            <span>{item.version.title}</span><SoftBadge tone="neutral" text={`版本 ${item.version.version}`} />
          </button>)}
          {!reviews.isFetching && !reviews.data?.length && <Empty description="暂无待审核建议" />}
        </Card>
        <Card>
          {selectedReview ? <>
            <div className="wiki-section-head">
              <Space wrap>
                <Button type="primary" loading={busy} onClick={() => void mutate(
                  () => wiki.decide(selectedReview.page.id, selectedReview.version.version, true), '页面已发布',
                  () => { setSelectedReview(undefined); selectPage(selectedReview.page.id) },
                )}>审核发布</Button>
                <Button onClick={() => setEdit({
                  slug: selectedReview.page.slug, version: selectedReview.version, baseline: selectedReview.page.currentVersion,
                })}>调整建议</Button>
                <Button onClick={() => setHistory({
                  page: selectedReview.page.id, slug: selectedReview.page.slug, current: selectedReview.page.currentVersion,
                })}>版本及差异</Button>
                <Button danger loading={busy} onClick={() => void mutate(
                  () => wiki.decide(selectedReview.page.id, selectedReview.version.version, false), '已驳回建议',
                  () => setSelectedReview(undefined),
                )}>驳回</Button>
              </Space>
            </div>
            {selectedReview.version.warnings.map(warning => <Alert key={warning} type="warning" title={warning} />)}
            <WikiArticle version={selectedReview.version} sources={reviewEvidence.data ?? []} category={category} />
            <WikiSources sources={reviewEvidence.data ?? []} />
          </> : <Empty description="选择建议以检查内容和来源" />}
        </Card>
      </div>}
      {enabled && tab === 'tasks' && <Card title="编译任务"
        extra={<Space wrap>
          <Select aria-label="选择待编译文档" showSearch optionFilterProp="label" value={targetDoc}
            placeholder="选择已就绪文档" className="wiki-library" onChange={setTargetDoc}
            options={documents.data?.items.map(item => ({ label: item.title, value: item.id }))} />
          <Button type="primary" disabled={!targetDoc} loading={busy}
            onClick={() => targetDoc && void mutate(() => wiki.compile(targetDoc), '已登记编译任务')}>编译文档</Button>
        </Space>}>
        {!tasks.isFetching && !tasks.data?.length && <Empty description="暂无编译任务" />}
        {tasks.data?.map(task => <div key={task.id} className="wiki-record">
          <div><Link to={documentHref(task.documentId)}>{documents.data?.items.find(doc => doc.id === task.documentId)?.title ?? task.documentId}</Link>
            {' '}<SoftBadge tone={task.state === 'FAILED' ? 'danger' : 'neutral'} text={stateNames[task.state] ?? task.state} />
            <div className="wiki-muted">入库代 {task.ingestRevision} · 第 {task.attempts} 次尝试 · {formatDateTime(task.updatedAt)}</div>
            {task.model && <div className="wiki-muted">{task.model} · 输入 {task.promptTokens ?? '—'} token · 输出 {task.completionTokens ?? '—'} token</div>}
            {task.errorMessage && <Typography.Text type="danger">{task.errorMessage}</Typography.Text>}
          </div>
          {task.state === 'FAILED' && <Button loading={busy}
            onClick={() => void mutate(() => wiki.retry(task.id), '已安排重试')}>重试</Button>}
        </div>)}
      </Card>}
      {enabled && tab === 'issues' && <Card title="质量问题">
        {issues.data?.lastRun && <p className="wiki-muted">
          最近巡检 {formatDateTime(issues.data.lastRun.checkedAt)} · 已扫描 {issues.data.lastRun.pagesChecked} 页
        </p>}
        {!issues.isFetching && !issues.data?.items.length && <Empty description="暂无 Wiki 质量问题" />}
        {issues.data?.items.map((item, index) => <div key={item.pageId + ':' + index} className="wiki-record">
          <div><strong>{item.title}</strong><div>{item.message}</div></div>
          {item.kind === 'STALE'
            ? <Button onClick={() => setHistory({ page: item.pageId, slug: item.slug, current: null })}>查看并修复</Button>
            : <Button onClick={() => selectPage(item.pageId)}>查看页面</Button>}
        </div>)}
      </Card>}
      {enabled && tab === 'changes' && <Card title="发布记录">
        {!changes.isFetching && !changes.data?.length && <Empty description="暂无发布记录" />}
        {changes.data?.map(change => <div key={change.pageId + ':' + change.version} className="wiki-record">
          <Link to={wikiHref(category ?? '', change.pageId)} onClick={() => setTab('pages')}>{change.title}</Link>
          <span>版本 {change.version} · {originNames[change.origin] ?? change.origin} · {formatDateTime(change.publishedAt)}</span>
        </div>)}
      </Card>}
    </>}
    {settings && <Modal open title="知识库 Wiki 策略" onCancel={() => setSettings(undefined)} confirmLoading={busy}
      okText="保存策略" onOk={() => void mutate(() => wiki.savePolicy(settings), '策略已保存', () => setSettings(undefined))}>
      <div className="wiki-policies">
        <label className="wiki-policy-row"><Switch checked={settings.enabled}
          onChange={enabledFlag => setSettings({ ...settings, enabled: enabledFlag })} />启用此知识库的 Wiki</label>
        <label className="wiki-policy-row"><Switch checked={settings.autoCompile} disabled={!status.data?.autoCompileEnabled}
          onChange={autoCompile => setSettings({ ...settings, autoCompile })} />新文档入库后自动编译</label>
        <label className="wiki-policy-row"><Switch checked={settings.autoPublish}
          onChange={autoPublish => setSettings({ ...settings, autoPublish })} />允许自动发布无告警的编译结果</label>
        <Typography.Text type="secondary">默认审核后发布。人工保护、证据冲突和质量告警会触发人工审核。</Typography.Text>
      </div>
    </Modal>}
    {edit && category && <WikiEditor category={category} slug={edit.slug} version={edit.version} baseline={edit.baseline}
      onClose={() => setEdit(undefined)} onSaved={() => { setEdit(undefined); setTab('reviews'); refresh(); message.success('已提交审核') }} />}
    {history && <WikiHistory page={history.page} current={history.current} onClose={() => setHistory(undefined)}
      onChange={() => { setHistory(undefined); setTab('pages'); refresh(); message.success('已回滚并发布') }}
      onEdit={version => {
        setEdit({ slug: history.slug || undefined, version, baseline: history.current })
        setHistory(undefined)
      }} />}
  </main>
}
