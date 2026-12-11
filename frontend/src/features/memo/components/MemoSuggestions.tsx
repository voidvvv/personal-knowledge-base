import { Alert, Button, Typography } from 'antd'
import type { Memo, MemoSuggestion, MemoSuggestionType } from '@/features/memo/schemas'
import { formatBeijingDateTime } from '@/shared/format/time'
import { MESSAGES } from '@/i18n/zh-CN'

const t = MESSAGES.memo.detail
const s = t.suggestions

function kindLabel(value: string | null | undefined): string {
  if (!value) {
    return t.kindEmpty
  }
  return t.kindLabels[value as keyof typeof t.kindLabels] ?? value
}

function beijing(value: string | null | undefined): string {
  if (!value) {
    return ''
  }
  return formatBeijingDateTime(value) ?? value
}

function suggestionText(suggestion: MemoSuggestion): string {
  switch (suggestion.type) {
    case 'kind':
      return s.kindValue.replace('{kind}', kindLabel(suggestion.value))
    case 'validity': {
      const parts: string[] = []
      if (suggestion.validFrom) {
        parts.push(s.validFrom.replace('{from}', beijing(suggestion.validFrom)))
      }
      parts.push(s.validityRange.replace('{until}', beijing(suggestion.validUntil) || t.notSet))
      return parts.join(' · ')
    }
    case 'supersede':
      return `${s.target}：${suggestion.targetPreview || s.targetMissing}`
  }
}

/**
 * 17.8.3/17.8.4 详情页的整理建议区：类别、期限（含依据原文）、取代（含目标正文前 30 字）。
 * 只给老板看，点采纳/忽略才生效；整理中/失败/无建议给轻提示，失败不弹错误框（FR-L4）。
 */
export default function MemoSuggestions(props: {
  memo: Memo
  pending: boolean
  errorText: string | null
  onAdopt: (type: MemoSuggestionType) => void
  onIgnore: (type: MemoSuggestionType) => void
}) {
  const pendingItems = (props.memo.suggestions ?? [])
    .filter((suggestion) => suggestion.state === 'PENDING')
  const organizing = props.memo.organizeStatus === 'PENDING'
  const failed = props.memo.organizeStatus === 'FAILED'
  const noSuggestion = props.memo.organizeStatus === 'NO_SUGGESTION'
  if (!organizing && !failed && !noSuggestion && pendingItems.length === 0) {
    return null
  }
  return (
    <section aria-label={s.title} data-testid="memo-suggestions" style={{ marginTop: 16 }}>
      <Typography.Title level={5}>{s.title}</Typography.Title>
      {organizing && (
        <Typography.Text type="secondary" data-testid="memo-suggestions-processing">
          {s.processing}
        </Typography.Text>
      )}
      {failed && (
        <Typography.Text type="secondary" data-testid="memo-suggestions-failed">
          {s.failed}
        </Typography.Text>
      )}
      {noSuggestion && (
        <Typography.Text type="secondary" data-testid="memo-suggestions-none">
          {s.none}
        </Typography.Text>
      )}
      {props.errorText !== null && (
        <Alert
          style={{ marginTop: 8 }}
          type="error"
          showIcon
          message={props.errorText}
          data-testid="memo-suggestions-error"
        />
      )}
      <div style={{ display: 'grid', gap: 12, marginTop: 8 }}>
        {pendingItems.map((suggestion) => (
          <article
            key={suggestion.type}
            data-testid={`memo-suggestion-${suggestion.type}`}
            style={{
              border: '1px solid var(--kb-color-border, #e5e7eb)',
              borderRadius: 8,
              padding: 12,
              wordBreak: 'break-word',
            }}
          >
            <Typography.Text strong>{suggestionText(suggestion)}</Typography.Text>
            {suggestion.type === 'validity' && suggestion.evidence && (
              <Typography.Paragraph type="secondary" style={{ margin: '8px 0 0' }}>
                {s.evidence}：{suggestion.evidence}
              </Typography.Paragraph>
            )}
            {suggestion.type === 'supersede' && suggestion.reason && (
              <Typography.Paragraph type="secondary" style={{ margin: '8px 0 0' }}>
                {s.reason}：{suggestion.reason}
              </Typography.Paragraph>
            )}
            <div className="kb-touch-row" style={{ marginTop: 8 }}>
              <Button
                type="primary"
                className="kb-touch-target"
                data-testid={`memo-suggestion-adopt-${suggestion.type}`}
                disabled={props.pending}
                onClick={() => props.onAdopt(suggestion.type)}
              >
                {s.adopt}
              </Button>
              <Button
                className="kb-touch-target"
                data-testid={`memo-suggestion-ignore-${suggestion.type}`}
                disabled={props.pending}
                onClick={() => props.onIgnore(suggestion.type)}
              >
                {s.ignore}
              </Button>
            </div>
          </article>
        ))}
      </div>
    </section>
  )
}
