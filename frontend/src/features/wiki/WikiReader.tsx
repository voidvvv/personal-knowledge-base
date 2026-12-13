import { XMarkdown } from '@ant-design/x-markdown'
import { Empty, Typography } from 'antd'
import { SoftBadge } from '@/shared/components/SoftBadge'
import { Link } from 'react-router'
import { type WikiEvidence, type WikiPageType, type WikiVersion } from './api'

export const pageTypeNames: Record<WikiPageType, string> = {
  INDEX: '索引', CONCEPT: '概念', ENTITY: '实体', GUIDE: '指南', DECISION: '决策', SYNTHESIS: '综合',
}
export const stateNames: Record<string, string> = {
  REVIEW: '待审核', PUBLISHED: '已发布', REJECTED: '已驳回', STALE: '证据已过期',
  PENDING: '等待编译', RUNNING: '编译中', DONE: '编译完成', FAILED: '编译失败',
}
export const originNames: Record<string, string> = {
  COMPILE: '文档编译', MANUAL: '人工编辑', CHAT: '对话沉淀', ROLLBACK: '版本回滚',
}

export function wikiSlug(text: string) {
  return text.normalize('NFKC').toLowerCase().replace(/[^\p{L}\p{N}]+/gu, '-')
    .slice(0, 140).replace(/^-+|-+$/g, '')
}
export function documentHref(document: string, chunk?: string, chunkIndex?: number) {
  const params = new URLSearchParams({ documentId: document })
  if (chunk) params.set('chunkId', chunk)
  if (chunkIndex !== undefined) params.set('chunkIndex', String(chunkIndex))
  return '/documents?' + params.toString()
}
export function wikiHref(category: string, page?: string) {
  const params = new URLSearchParams({ category })
  if (page) params.set('page', page)
  return '/wiki?' + params.toString()
}

export function WikiMarkdown({ content, category }: { content: string; category?: string }) {
  const rewritten = content.replace(/\[\[([^\]|\r\n]+)(?:\|([^\]\r\n]+))?\]\]/g,
    (_match, slug: string, label?: string) => {
      const target = wikiSlug(slug)
      const text = (label ?? slug).replace(/[\\[\]\\]/g, character => '\\' + character)
      if (!category || !target) return text
      const params = new URLSearchParams({ category, slug: target })
      return `[${text}](/wiki?${params.toString()})`
    })
  return <XMarkdown content={rewritten} escapeRawHtml
    dompurifyConfig={{ ALLOWED_URI_REGEXP: /^(?:https?:|\/wiki\?)/i }} />
}

export function WikiArticle({ version, sources, category }: { version: WikiVersion; sources: WikiEvidence[]; category?: string }) {
  return <article className="wiki-article">
    <div className="wiki-tags">
      <SoftBadge tone="neutral" text={pageTypeNames[version.pageType]} />
      <SoftBadge tone={version.state === 'PUBLISHED' ? 'success' : 'warning'} text={stateNames[version.state] ?? version.state} />
      <SoftBadge tone="neutral" text={`版本 ${version.version}`} />
      {version.aliases.map(alias => <SoftBadge tone="neutral" key={alias} text={alias} />)}
    </div>
    <h2>{version.title}</h2>
    {version.blocks.map((block, index) => {
      const blockSources = sources.filter(source => source.blockNumber === index)
      return <section className="wiki-block" key={index}>
        <WikiMarkdown content={block.markdown} category={category} />
        {blockSources.length > 0 && <div className="wiki-tags" aria-label="内容块证据">
          {blockSources.map((source, position) =>
            <a key={position} href={`#wiki-source-${index}-${position}`} className="wiki-cite">
              [{index + 1}.{position + 1}] {source.documentTitle}
            </a>)}
        </div>}
      </section>
    })}
  </article>
}

export function WikiSources({ sources }: { sources: WikiEvidence[] }) {
  const positions = new Map<number, number>()
  if (sources.length === 0) return <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="当前无有效来源" />
  return <ol className="wiki-evidence">
    {sources.map((source, index) => {
      const position = positions.get(source.blockNumber) ?? 0
      positions.set(source.blockNumber, position + 1)
      return <li id={`wiki-source-${source.blockNumber}-${position}`} key={index}>
        <Link to={documentHref(source.documentId, source.chunkId, source.chunkIndex)}>{source.documentTitle}</Link>
        <Typography.Text type="secondary">
          {source.headingPath ? ` · ${source.headingPath}` : ''} · 分块 {source.chunkIndex + 1} · 入库代 {source.publishedIngestRevision}
        </Typography.Text>
        <blockquote>{source.quote}</blockquote>
        <details>
          <summary>定位信息</summary>
          <div>引句字符起点 {source.quoteStart}</div>
          <code>{source.contentHash}</code>
        </details>
      </li>
    })}
  </ol>
}
