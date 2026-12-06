import { Collapse, Tag, Typography } from 'antd'
import { useNavigate } from 'react-router'
import { MESSAGES } from '@/i18n/zh-CN'
import type { ChatCitation } from '@/shared/sse/useChatStream'

const PREVIEW_LENGTH = 60

/**
 * 9.3 回答下方的引用来源折叠区：文档名 + 片段预览；点击跳转文档页并定位切片（P1）。
 */
export function CitationPanel({ citations }: { citations: readonly ChatCitation[] }) {
  const navigate = useNavigate()
  if (citations.length === 0) {
    return null
  }
  return (
    <Collapse
      size='small'
      data-testid='citation-panel'
      items={citations.map((citation) => ({
        key: `${citation.rank}-${citation.chunkId}`,
        label: (
          <span>
            [{citation.rank}] {citation.documentTitle}
            {citation.categoryName != null && citation.categoryName !== '' && (
              <Tag style={{ marginLeft: 8 }} data-testid='citation-category-badge'>
                {citation.categoryName}
              </Tag>
            )}
          </span>
        ),
        children: (
          <div>
            {citation.documentExists === false && (
              <Typography.Paragraph type='warning' style={{ marginBottom: 8 }} data-testid='citation-deleted-hint'>
                {MESSAGES.chat.documentDeleted}
              </Typography.Paragraph>
            )}
            <Typography.Paragraph style={{ whiteSpace: 'pre-wrap', marginBottom: 8 }}>
              {citation.content.slice(0, PREVIEW_LENGTH)}
              {citation.content.length > PREVIEW_LENGTH ? '…' : ''}
            </Typography.Paragraph>
            {citation.documentExists !== false && (
              <Typography.Link
                onClick={() => {
                  navigate(`/documents?documentId=${citation.documentId}&chunkId=${citation.chunkId}`)
                }}
              >
                {MESSAGES.chat.jumpToChunk}
              </Typography.Link>
            )}
          </div>
        ),
      }))}
    />
  )
}
