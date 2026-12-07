import { Button } from 'antd'
import { ReadOutlined } from '@ant-design/icons'
import { useNavigate } from 'react-router'
import { MESSAGES } from '@/i18n/zh-CN'
import type { ChatCitation } from '@/shared/sse/useChatStream'

const PREVIEW_LENGTH = 60

/**
 * 16.13.6 引用来源卡片：页面底色卡 + 左侧 3px 主色描边 + 圆角 10 + 渐变序号圆点；
 * 库名徽标 = 主色浅底胶囊；「查看切片」= 链接色文字按钮（跳转文档页并定位切片，P1）。
 */
export function CitationPanel({ citations }: { citations: readonly ChatCitation[] }) {
  const navigate = useNavigate()
  if (citations.length === 0) {
    return null
  }
  return (
    <div className="kb-citations" data-testid="citation-panel">
      <div className="kb-citations-title">
        <ReadOutlined aria-hidden="true" className="kb-citations-title-icon" />
        <span>{MESSAGES.chat.citationsTitle.replace('{n}', String(citations.length))}</span>
      </div>
      {citations.map((citation) => (
        <div key={`${citation.rank}-${citation.chunkId}`} className="kb-cite-item">
          <span className="kb-cite-no" aria-hidden="true">{citation.rank}</span>
          <div className="kb-cite-main">
            <div className="kb-cite-doc">
              <span className="kb-cite-doc-title">{citation.documentTitle}</span>
              {citation.categoryName !== null && citation.categoryName !== '' && (
                <span className="kb-cite-kb" data-testid="citation-category-badge">
                  <span className="kb-cite-kb-dot" aria-hidden="true" />
                  {citation.categoryName}
                </span>
              )}
            </div>
            <div className="kb-cite-snip">{citation.content.slice(0, PREVIEW_LENGTH)}{citation.content.length > PREVIEW_LENGTH ? '…' : ''}</div>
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
      ))}
    </div>
  )
}
