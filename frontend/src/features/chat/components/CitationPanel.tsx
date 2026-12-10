import { Button } from 'antd'
import { ReadOutlined } from '@ant-design/icons'
import { useNavigate } from 'react-router'
import { MESSAGES } from '@/i18n/zh-CN'
import { formatBeijingDate, formatBeijingDateTime } from '@/shared/format/time'
import type { ChatCitation, ChatTimeFilter } from '@/shared/sse/useChatStream'

const PREVIEW_LENGTH = 60

const MEMO_SOURCE_TYPE = 'MEMO'

/** 17.6.6 / docs/05 §2.5 时间筛选横幅：解析失败单独提示；有效时间口径加前缀；
 * 时间点显示「某日 当天有效」，范围显示起止，开放端另行措辞。 */
function timeFilterBannerText(timeFilter: ChatTimeFilter): string {
  if (timeFilter.status === 'FAILED') {
    return MESSAGES.chat.timeFilterParseFailed
  }
  let range = ''
  if (timeFilter.type === 'point') {
    const at = formatBeijingDate(timeFilter.at)
    if (at !== null) {
      range = MESSAGES.chat.timeFilterPoint.replace('{date}', at)
    }
  }
  if (timeFilter.type === 'range') {
    const from = timeFilter.from === null ? null : formatBeijingDate(timeFilter.from)
    const to = timeFilter.to === null ? null : formatBeijingDate(timeFilter.to)
    if (from !== null && to !== null) {
      range = MESSAGES.chat.timeFilterRange.replace('{from}', from).replace('{to}', to)
    } else if (from !== null) {
      range = MESSAGES.chat.timeFilterOpenEndedFrom.replace('{from}', from)
    } else if (to !== null) {
      range = MESSAGES.chat.timeFilterOpenEndedTo.replace('{to}', to)
    }
  }
  if (range === '') {
    return ''
  }
  return timeFilter.field === 'valid' || timeFilter.field === 'event'
    ? MESSAGES.chat.timeFilterValidField.replace('{range}', range)
    : range
}

/** docs/05 §2.4/§2.5：单条事实的实际有效区间（同一天午间更替会显示两段）。 */
function factText(fact: NonNullable<ChatCitation['facts']>[number]): string {
  const from = formatBeijingDateTime(fact.validFrom) ?? fact.validFrom
  const to = fact.validUntil === null ? '现在' : formatBeijingDateTime(fact.validUntil) ?? fact.validUntil
  return MESSAGES.chat.factLine
    .replace('{subject}', fact.subjectKey)
    .replace('{attribute}', fact.attributeKey)
    .replace('{value}', fact.valueText)
    .replace('{from}', from)
    .replace('{to}', to)
}

/** 单条引用的时间文案：备忘显示记录时间与事件时间（北京时间到分钟），文档显示入库日期；空值返回空串。 */
function citationTimeText(citation: ChatCitation): string {
  if (citation.sourceType === MEMO_SOURCE_TYPE) {
    const recorded = formatBeijingDateTime(citation.recordedAt)
    const occurred = formatBeijingDateTime(citation.occurredAt)
    const parts: string[] = []
    if (recorded !== null) {
      parts.push(MESSAGES.chat.citeMemoTime.replace('{time}', recorded))
    }
    if (occurred !== null) {
      parts.push(MESSAGES.chat.citeOccurredTime.replace('{time}', occurred))
    }
    return parts.join(' · ')
  }
  const date = formatBeijingDate(citation.recordedAt)
  return date === null
    ? ''
    : MESSAGES.chat.citeDocTime.replace('{date}', date)
}

/** 17.6.6 引用来源卡片 + FR-N6 类型/时间标注。缩略图与点进备忘详情属里程碑四，本批不做。 */
export function CitationPanel({ citations, timeFilter }: {
  citations: readonly ChatCitation[]
  timeFilter?: ChatTimeFilter | null
}) {
  const navigate = useNavigate()
  if (citations.length === 0) {
    return null
  }
  const banner = timeFilter === null || timeFilter === undefined ? '' : timeFilterBannerText(timeFilter)
  return (
    <div className="kb-citations" data-testid="citation-panel">
      {banner !== '' && (
        <div className="kb-cite-timefilter" data-testid="citation-timefilter">
          {MESSAGES.chat.timeFilterBanner.replace('{range}', banner)}
        </div>
      )}
      <div className="kb-citations-title">
        <ReadOutlined aria-hidden="true" className="kb-citations-title-icon" />
        <span>{MESSAGES.chat.citationsTitle.replace('{n}', String(citations.length))}</span>
      </div>
      {citations.map((citation) => {
        const typeBadgeText = citation.sourceType === MEMO_SOURCE_TYPE
          ? MESSAGES.chat.citeBadgeMemo
          : MESSAGES.chat.citeBadgeDocument
        return (
        <div key={citation.rank + '-' + citation.chunkId} className="kb-cite-item">
          <span className="kb-cite-no" aria-hidden="true">{citation.rank}</span>
          <div className="kb-cite-main">
            <div className="kb-cite-doc">
              <span className="kb-cite-doc-title">{citation.documentTitle}</span>
              <span
                className="kb-cite-type"
                data-testid={citation.sourceType === MEMO_SOURCE_TYPE ? 'citation-type-memo' : 'citation-type-document'}
              >
                <span className="kb-cite-type-dot" aria-hidden="true" />
                {typeBadgeText}
              </span>
              {/* 两个标签文案相同时只显示来源类型标签（FR-N6 的类型标注是必须项，库名只是
                  导航上下文；备忘库里的备忘两者都是「备忘」，重复显示是纯冗余，2026-12-10 评审批次 F4） */}
              {citation.categoryName !== null && citation.categoryName !== ''
                && citation.categoryName !== typeBadgeText && (
                <span className="kb-cite-kb" data-testid="citation-category-badge">
                  <span className="kb-cite-kb-dot" aria-hidden="true" />
                  {citation.categoryName}
                </span>
              )}
            </div>
            <div className="kb-cite-time" data-testid="citation-time">
              {citationTimeText(citation)}
            </div>
            {citation.referenced === false && (
              <div className="kb-cite-not-referenced" data-testid="citation-not-referenced">
                {MESSAGES.chat.citeNotReferenced}
              </div>
            )}
            <div className="kb-cite-snip">{citation.content.slice(0, PREVIEW_LENGTH)}{citation.content.length > PREVIEW_LENGTH ? '…' : ''}</div>
            {(citation.facts ?? []).map((fact) => (
              <div key={fact.factId} className="kb-cite-fact" data-testid="citation-fact">
                {factText(fact)}
                {fact.evidenceText !== null && fact.evidenceText !== '' && (
                  <span className="kb-cite-fact-evidence">（原文依据：{fact.evidenceText}）</span>
                )}
              </div>
            ))}
            {citation.documentExists === false && (
              <div className="kb-cite-deleted" data-testid="citation-deleted-hint">
                {MESSAGES.chat.documentDeleted}
              </div>
            )}
          </div>
          {citation.documentExists !== false && (
            <div className="kb-cite-actions">
              <Button
                type="link"
                size="small"
                onClick={() => {
                  navigate(`/documents?documentId=${citation.documentId}&chunkId=${citation.chunkId}`)
                }}
              >
                {MESSAGES.chat.jumpToChunk}
              </Button>
            </div>
          )}
        </div>
        )
      })}
    </div>
  )
}

