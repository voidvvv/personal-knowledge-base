import { useState } from 'react'
import {
  Alert, Button, Drawer, Empty, Input, Popconfirm, Select, Space, Table, Typography, message,
} from 'antd'
import { MESSAGES } from '@/i18n/zh-CN'
import { SoftBadge } from '@/shared/components/SoftBadge'
import { useCategories } from '@/features/category/hooks'
import { ApiError } from '@/shared/api/client'
import type { Memo, MemoFact } from '@/features/memo/schemas'
import {
  useArchiveMemo,
  useConfirmFact,
  useCreateFact,
  useCreateMemo,
  useCurrentFact,
  useFactHistory,
  useFacts,
  useMemos,
  usePurgeMemo,
  useRestoreMemo,
  useRevisions,
  useUpdateMemo,
} from '@/features/memo/hooks'
import type { FactQuery } from '@/features/memo/api'

const PRESET_MEMO_NAME = '备忘'

function factInterval(fact: MemoFact): string {
  const from = new Date(fact.validFrom).toLocaleString('zh-CN', { timeZone: 'Asia/Shanghai' })
  const to = fact.validUntil === null
    ? MESSAGES.memo.now
    : new Date(fact.validUntil).toLocaleString('zh-CN', { timeZone: 'Asia/Shanghai' })
  return `${from} → ${to}`
}

/** 常规备忘界面（docs/05 §2）：保存、修改、归档/恢复/清除、事实与历史查询的最小闭环。 */
export default function MemosPage() {
  const categoriesQuery = useCategories({ limit: 100 })
  const [categoryId, setCategoryId] = useState<string | undefined>()
  const [includeArchived, setIncludeArchived] = useState(false)
  const [newContent, setNewContent] = useState('')
  const [newOccurredAt, setNewOccurredAt] = useState('')
  const [editing, setEditing] = useState<Memo | null>(null)
  const [editContent, setEditContent] = useState('')
  const [editOccurredAt, setEditOccurredAt] = useState('')
  const [factsFor, setFactsFor] = useState<Memo | null>(null)
  const [revisionsFor, setRevisionsFor] = useState<Memo | null>(null)
  const [factSubject, setFactSubject] = useState('')
  const [factAttribute, setFactAttribute] = useState('值班电话')
  const [factValue, setFactValue] = useState('')
  const [factFrom, setFactFrom] = useState('')
  const [lookup, setLookup] = useState<FactQuery | null>(null)

  const memosQuery = useMemos({ categoryId, includeArchived })
  const factsQuery = useFacts(factsFor?.id ?? null)
  const revisionsQuery = useRevisions(revisionsFor?.id ?? null)
  const currentQuery = useCurrentFact(lookup)
  const historyQuery = useFactHistory(lookup)
  const createMemo = useCreateMemo()
  const updateMemo = useUpdateMemo()
  const archiveMemo = useArchiveMemo()
  const restoreMemo = useRestoreMemo()
  const purgeMemo = usePurgeMemo()
  const createFact = useCreateFact()
  const confirmFact = useConfirmFact()

  const categories = categoriesQuery.data?.items ?? []
  const preset = categories.find((item) => item.name === PRESET_MEMO_NAME)
  const effectiveCategoryId = categoryId ?? preset?.id ?? categories[0]?.id

  const currentValue = currentQuery.error instanceof ApiError && currentQuery.error.code === 'MEMO_CURRENT_VALUE_MISSING'
    ? MESSAGES.memo.currentMissing
    : currentQuery.data?.valueText ?? ''

  return (
    <div>
      <Typography.Title level={4}>{MESSAGES.memo.title}</Typography.Title>
      <Space wrap style={{ marginBottom: 16 }}>
        <Select
          style={{ width: 240 }}
          placeholder={MESSAGES.memo.selectCategory}
          value={effectiveCategoryId}
          onChange={setCategoryId}
          options={categories.map((item) => ({ value: item.id, label: item.name }))}
        />
        <Select
          style={{ width: 180 }}
          value={includeArchived ? 'all' : 'visible'}
          onChange={(value) => setIncludeArchived(value === 'all')}
          options={[
            { value: 'visible', label: MESSAGES.memo.onlyVisible },
            { value: 'all', label: MESSAGES.memo.includeArchived },
          ]}
        />
      </Space>

      <Space.Compact style={{ width: '100%', marginBottom: 16 }}>
        <Input.TextArea
          rows={2}
          value={newContent}
          onChange={(event) => setNewContent(event.target.value)}
          placeholder={MESSAGES.memo.newPlaceholder}
        />
        <Input
          style={{ width: 180 }}
          value={newOccurredAt}
          onChange={(event) => setNewOccurredAt(event.target.value)}
          placeholder={MESSAGES.memo.occurredAt}
        />
        <Button
          type="primary"
          onClick={() => {
            createMemo.mutate({
              content: newContent,
              categoryId: effectiveCategoryId,
              occurredAt: newOccurredAt === '' ? undefined : newOccurredAt,
            }, {
              onSuccess: () => {
                setNewContent('')
                setNewOccurredAt('')
                void message.success(MESSAGES.memo.saved)
              },
            })
          }}
        >
          {MESSAGES.memo.save}
        </Button>
      </Space.Compact>

      <Table<Memo>
        rowKey="id"
        loading={memosQuery.isLoading}
        dataSource={memosQuery.data?.items ?? []}
        pagination={false}
        columns={[
          {
            title: MESSAGES.memo.columns.content,
            dataIndex: 'content',
            render: (_value, memo) => (
              <Space direction="vertical" size={0}>
                <Typography.Text>{memo.content === '' ? MESSAGES.memo.purged : memo.content}</Typography.Text>
                {memo.archivedAt !== null && <SoftBadge tone="neutral" text={MESSAGES.memo.archived} />}
                {memo.purgedAt !== null && <SoftBadge tone="danger" text={MESSAGES.memo.purged} />}
              </Space>
            ),
          },
          {
            title: MESSAGES.memo.columns.validity,
            dataIndex: 'validity',
            width: 110,
            render: (value: string) => (
              <SoftBadge
                tone={value === 'VALID' ? 'success' : value === 'EXPIRED' ? 'warning' : 'neutral'}
                text={MESSAGES.memo.validity[value as keyof typeof MESSAGES.memo.validity] ?? value}
              />
            ),
          },
          { title: MESSAGES.memo.columns.version, dataIndex: 'version', width: 80 },
          {
            title: MESSAGES.memo.columns.actions,
            width: 420,
            render: (_value, memo) => (
              <Space wrap>
                <Button size="small" disabled={memo.purgedAt !== null} onClick={() => {
                  setEditing(memo)
                  setEditContent(memo.content)
                  setEditOccurredAt(memo.occurredAt ?? '')
                }}>{MESSAGES.memo.edit}</Button>
                <Popconfirm title={MESSAGES.memo.archiveConfirm} onConfirm={() => archiveMemo.mutate(memo.id)}>
                  <Button size="small" disabled={memo.archivedAt !== null}>{MESSAGES.memo.archive}</Button>
                </Popconfirm>
                <Button size="small" disabled={memo.archivedAt === null || memo.purgedAt !== null}
                  onClick={() => restoreMemo.mutate(memo.id)}>{MESSAGES.memo.restore}</Button>
                <Popconfirm title={MESSAGES.memo.purgeConfirm} onConfirm={() => purgeMemo.mutate(memo.id)}>
                  <Button size="small" danger disabled={memo.purgedAt !== null}>{MESSAGES.memo.purge}</Button>
                </Popconfirm>
                <Button size="small" onClick={() => setFactsFor(memo)}>{MESSAGES.memo.facts}</Button>
                <Button size="small" onClick={() => setRevisionsFor(memo)}>{MESSAGES.memo.revisions}</Button>
              </Space>
            ),
          },
        ]}
      />

      <Drawer
        open={editing !== null}
        title={MESSAGES.memo.editTitle}
        onClose={() => setEditing(null)}
        width={520}
        extra={(
          <Button type="primary" onClick={() => {
            if (editing === null) return
            // 修改是全量替换：正文/发生时间之外的类别与有效期没有编辑入口，必须原样带回，
            // 否则后端会按“传空表示清除”把它们清掉（已过期/已生效的行会因此复活或错乱）。
            updateMemo.mutate({ id: editing.id, version: editing.version, content: editContent,
              occurredAt: editOccurredAt === '' ? undefined : editOccurredAt,
              kind: editing.kind, validFrom: editing.validFrom, validUntil: editing.validUntil }, {
              onSuccess: () => {
                setEditing(null)
                void message.success(MESSAGES.memo.saved)
              },
            })
          }}>{MESSAGES.memo.save}</Button>
        )}
      >
        <Input.TextArea data-testid="memo-edit-content" rows={6} value={editContent}
          onChange={(event) => setEditContent(event.target.value)} />
        <Input data-testid="memo-edit-occurred-at" style={{ marginTop: 12 }} value={editOccurredAt}
          onChange={(event) => setEditOccurredAt(event.target.value)}
          placeholder={MESSAGES.memo.occurredAt} />
      </Drawer>

      <Drawer open={factsFor !== null} title={MESSAGES.memo.factsTitle} onClose={() => setFactsFor(null)} width={620}>
        <Space direction="vertical" style={{ width: '100%' }} size="middle">
          <Space wrap>
            <Input placeholder={MESSAGES.memo.subject} value={factSubject} onChange={(e) => setFactSubject(e.target.value)} />
            <Input placeholder={MESSAGES.memo.attribute} value={factAttribute} onChange={(e) => setFactAttribute(e.target.value)} />
            <Input placeholder={MESSAGES.memo.value} value={factValue} onChange={(e) => setFactValue(e.target.value)} />
            <Input placeholder={MESSAGES.memo.validFrom} value={factFrom} onChange={(e) => setFactFrom(e.target.value)} />
            <Button onClick={() => {
              if (factsFor === null) return
              createFact.mutate({
                memoId: factsFor.id,
                input: {
                  subjectKey: factSubject,
                  attributeKey: factAttribute,
                  valueText: factValue,
                  validFrom: factFrom,
                  confirm: true,
                },
              })
            }}>{MESSAGES.memo.addFact}</Button>
          </Space>
          <Space wrap>
            <Button onClick={() => {
              if (factsFor === null) return
              setLookup({
                categoryId: factsFor.categoryId,
                subjectKey: factSubject,
                attributeKey: factAttribute,
                asOfValid: factFrom === '' ? undefined : factFrom,
              })
            }}>{MESSAGES.memo.lookup}</Button>
            <Typography.Text type="secondary">{MESSAGES.memo.currentValue}：{currentValue}</Typography.Text>
          </Space>
          <Typography.Text strong>{MESSAGES.memo.factList}</Typography.Text>
          {(factsQuery.data ?? []).length === 0 && <Empty />}
          {(factsQuery.data ?? []).map((fact) => (
            <Alert
              key={fact.id}
              type={fact.status === 'CONFIRMED' ? 'success' : 'warning'}
              message={`${fact.subjectKey} / ${fact.attributeKey} = ${fact.valueText}`}
              description={`${factInterval(fact)} · ${fact.status}`}
              action={fact.status === 'CANDIDATE' ? (
                <Button size="small" onClick={() => factsFor && confirmFact.mutate({ memoId: factsFor.id, factId: fact.id })}>
                  {MESSAGES.memo.confirm}
                </Button>
              ) : null}
            />
          ))}
          <Typography.Text strong>{MESSAGES.memo.history}</Typography.Text>
          {(historyQuery.data ?? []).length === 0 && <Empty />}
          {(historyQuery.data ?? []).map((fact) => (
            <Alert key={`history-${fact.id}`} type="info"
              message={`${fact.subjectKey} / ${fact.attributeKey} = ${fact.valueText}`}
              description={`${factInterval(fact)} · ${fact.status}`} />
          ))}
        </Space>
      </Drawer>

      <Drawer open={revisionsFor !== null} title={MESSAGES.memo.revisionsTitle} onClose={() => setRevisionsFor(null)} width={520}>
        {(revisionsQuery.data ?? []).length === 0 && <Empty />}
        {(revisionsQuery.data ?? []).map((revision) => (
          <Alert key={revision.id} style={{ marginBottom: 8 }}
            message={`v${revision.version} · ${revision.changeType}`}
            description={revision.content} />
        ))}
      </Drawer>
    </div>
  )
}
