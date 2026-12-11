import { useState } from 'react'
import { Alert, Button, Drawer, Empty, Input, Space, Typography } from 'antd'
import { ApiError } from '@/shared/api/client'
import { MESSAGES } from '@/i18n/zh-CN'
import type { Memo, MemoFact } from '@/features/memo/schemas'
import type { FactQuery } from '@/features/memo/api'
import { useConfirmFact, useCreateFact, useCurrentFact, useFactHistory, useFacts } from '@/features/memo/hooks'

const t = MESSAGES.memo

function factInterval(fact: MemoFact): string {
  const from = new Date(fact.validFrom).toLocaleString('zh-CN', { timeZone: 'Asia/Shanghai' })
  const to = fact.validUntil === null
    ? t.now
    : new Date(fact.validUntil).toLocaleString('zh-CN', { timeZone: 'Asia/Shanghai' })
  return `${from} → ${to}`
}

/**
 * 事实版本与历史抽屉（docs/05 §2.4，里程碑三已交付的接口层在列表页的既有使用路径）。
 * 本批不改接口、不把它搬到详情页；只随列表页重做原样保留入口，避免已有路径回退。
 */
export function MemoFactsDrawer(props: { memo: Memo | null; onClose: () => void }) {
  const [subject, setSubject] = useState('')
  const [attribute, setAttribute] = useState('值班电话')
  const [value, setValue] = useState('')
  const [validFrom, setValidFrom] = useState('')
  const [lookup, setLookup] = useState<FactQuery | null>(null)

  const memoId = props.memo?.id ?? null
  const factsQuery = useFacts(memoId)
  const currentQuery = useCurrentFact(lookup)
  const historyQuery = useFactHistory(lookup)
  const createFact = useCreateFact()
  const confirmFact = useConfirmFact()

  const currentValue = currentQuery.error instanceof ApiError && currentQuery.error.code === 'MEMO_CURRENT_VALUE_MISSING'
    ? t.currentMissing
    : currentQuery.data?.valueText ?? ''

  return (
    <Drawer
      open={props.memo !== null}
      title={t.factsTitle}
      onClose={props.onClose}
      size={620}
      destroyOnHidden
    >
      <Space direction="vertical" style={{ width: '100%' }} size="middle">
        <Space wrap>
          <Input
            aria-label={t.subject}
            placeholder={t.subject}
            value={subject}
            onChange={(event) => setSubject(event.target.value)}
          />
          <Input
            aria-label={t.attribute}
            placeholder={t.attribute}
            value={attribute}
            onChange={(event) => setAttribute(event.target.value)}
          />
          <Input
            aria-label={t.value}
            placeholder={t.value}
            value={value}
            onChange={(event) => setValue(event.target.value)}
          />
          <Input
            aria-label={t.validFrom}
            placeholder={t.validFrom}
            value={validFrom}
            onChange={(event) => setValidFrom(event.target.value)}
          />
          <Button
            data-testid="memo-fact-add"
            onClick={() => {
              if (props.memo === null) return
              createFact.mutate({
                memoId: props.memo.id,
                input: {
                  subjectKey: subject,
                  attributeKey: attribute,
                  valueText: value,
                  validFrom,
                  confirm: true,
                },
              })
            }}
          >
            {t.addFact}
          </Button>
        </Space>
        <Space wrap>
          <Button
            data-testid="memo-fact-lookup"
            onClick={() => {
              if (props.memo === null) return
              setLookup({
                categoryId: props.memo.categoryId,
                subjectKey: subject,
                attributeKey: attribute,
                asOfValid: validFrom === '' ? undefined : validFrom,
              })
            }}
          >
            {t.lookup}
          </Button>
          <Typography.Text type="secondary">{t.currentValue}：{currentValue}</Typography.Text>
        </Space>
        <Typography.Text strong>{t.factList}</Typography.Text>
        {(factsQuery.data ?? []).length === 0 && <Empty />}
        {(factsQuery.data ?? []).map((fact) => (
          <Alert
            key={fact.id}
            type={fact.status === 'CONFIRMED' ? 'success' : 'warning'}
            message={`${fact.subjectKey} / ${fact.attributeKey} = ${fact.valueText}`}
            description={`${factInterval(fact)} · ${fact.status}`}
            action={fact.status === 'CANDIDATE' ? (
              <Button
                size="small"
                data-testid={`memo-fact-confirm-${fact.id}`}
                onClick={() => props.memo && confirmFact.mutate({ memoId: props.memo.id, factId: fact.id })}
              >
                {t.confirm}
              </Button>
            ) : null}
          />
        ))}
        <Typography.Text strong>{t.history}</Typography.Text>
        {(historyQuery.data ?? []).length === 0 && <Empty />}
        {(historyQuery.data ?? []).map((fact) => (
          <Alert
            key={`history-${fact.id}`}
            type="info"
            message={`${fact.subjectKey} / ${fact.attributeKey} = ${fact.valueText}`}
            description={`${factInterval(fact)} · ${fact.status}`}
          />
        ))}
      </Space>
    </Drawer>
  )
}
