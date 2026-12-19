import { useState } from 'react'
import { Button } from 'antd'
import { ReadOutlined } from '@/shared/icons'
import { useQuery } from '@tanstack/react-query'
import { useNavigate } from 'react-router'
import { MESSAGES } from '@/i18n/zh-CN'
import { memoImageThumbnailUrl } from '@/features/memo/api'
import { fetchCitationImages } from '@/features/chat/api'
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

/**
 * FR-N6 引用缩略图：只对现存 MEMO 引用懒加载最小图片元数据，再用既有
 * 最小权限缩略图接口取图；已删引用完全不请求。发现失败/图片 404 时静默不显示，
 * 不读无关备忘、不暴露存储键或路径。
 */
function CitationThumbnail({ memoId }: { memoId: string }) {
  const [failed, setFailed] = useState(false)
  const images = useQuery({
    queryKey: ['citation-images', memoId],
    queryFn: () => fetchCitationImages(memoId),
    enabled: memoId.length > 0,
    retry: false,
    staleTime: Infinity,
  })
  const image = images.data?.[0]
  if (failed || image === undefined) {
    return null
  }
  return (
    <img
      className="kb-cite-thumb"
      data-testid="citation-thumbnail"
      src={memoImageThumbnailUrl(memoId, image.imageId)}
      alt={MESSAGES.chat.citationThumbnailAlt}
      loading="lazy"
      decoding="async"
      onError={() => setFailed(true)}
    />
  )
}

/** 17.6.6 引用来源卡片 + FR-N6 类型/时间标注 + FR-N8 备忘可点进详情。
 * 备忘引用跳 /memos/:id（M4 详情路由），文档引用仍跳 /documents 切片深链接；
 * 已删除来源（documentExists=false）只显示快照提示、不给跳转、也不加载缩略图。 */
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
        const isMemo = citation.sourceType === MEMO_SOURCE_TYPE
        const typeBadgeText = isMemo
          ? MESSAGES.chat.citeBadgeMemo
          : MESSAGES.chat.citeBadgeDocument
        return (
        <div key={citation.rank + '-' + citation.chunkId} className="kb-cite-item">
          <span className="kb-cite-no" aria-hidden="true">{citation.rank}</span>
          <div className="kb-cite-main">
            {isMemo && citation.documentExists !== false && (
              <CitationThumbnail memoId={citation.documentId} />
            )}
            <div className="kb-cite-doc">
              <span className="kb-cite-doc-title">{citation.documentTitle}</span>
              <span
                className="kb-cite-type"
                data-testid={isMemo ? 'citation-type-memo' : 'citation-type-document'}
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
            {/* 裁决八（docs/06 §2.8）：对话的引用卡暂不放事实——接口字段（ChatCitation.facts）照旧带着，MCP 侧要用；等事实的界面定了再议。 */}
            {citation.documentExists === false && (
              <div className="kb-cite-deleted" data-testid="citation-deleted-hint">
                {isMemo ? MESSAGES.chat.memoDeleted : MESSAGES.chat.documentDeleted}
              </div>
            )}
          </div>
          {citation.fileState === 'HISTORICAL' && citation.fileRevision && citation.fileCategory && (
            <a href={`${import.meta.env.VITE_API_BASE_URL ?? ''}/api/v1/documents/${citation.documentId}/revisions/${citation.fileRevision}/file?categoryId=${citation.fileCategory}`}>
              历史版本 V{citation.fileRevision}
            </a>
          )}
          {citation.documentExists !== false && citation.fileState !== 'HISTORICAL' && (
            <div className="kb-cite-actions">
              {/* FR-N8：引用里的备忘可点进详情（/memos/:id）；文档引用仍跳文档页的切片深链接。 */}
              <Button
                type="link"
                size="small"
                onClick={() => {
                  if (isMemo) {
                    navigate(`/memos/${citation.documentId}`)
                  } else {
                    navigate(`/documents?documentId=${citation.documentId}&chunkId=${citation.chunkId}`)
                  }
                }}
                data-testid={isMemo ? 'citation-memo-link' : 'citation-doc-link'}
              >
                {isMemo ? MESSAGES.chat.jumpToMemo : MESSAGES.chat.jumpToChunk}
              </Button>
            </div>
          )}
        </div>
        )
      })}
    </div>
  )
}

