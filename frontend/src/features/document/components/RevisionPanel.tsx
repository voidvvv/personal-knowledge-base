import { useRef, useState } from 'react'
import { App, Button, Typography } from 'antd'
import { useQuery, useQueryClient } from '@tanstack/react-query'
import { z } from 'zod'
import { request } from '@/shared/api/client'
import { generateId } from '@/shared/id/generateId'
import { formatBytes } from '@/shared/format/formatBytes'
import type { DocumentItem } from '../schemas'
import { GlassButton } from '@/components/liquid-glass'
import { CloudUploadOutlined } from '@/shared/icons'
import { formatDateTime } from '@/shared/format/time'
import { cancelRevision, fetchHistory, revisionNotice, submitRevision } from '../revisions'
import './revisions.css'

const choicesSchema = z.array(z.object({
  id: z.uuid(), fileName: z.string(), revision: z.number(), linked: z.boolean(), allowed: z.boolean(),
  primaryPages: z.number(), secondaryPages: z.number(), confirmation: z.string(),
}))
const diffSchema = z.array(z.object({ index: z.number(), before: z.string().nullable(), after: z.string().nullable() }))
export function RevisionPanel({ doc }: { doc: DocumentItem }) {
  const { message, modal } = App.useApp()
  const picker = useRef<HTMLInputElement>(null)
  const cache = useQueryClient()
  const [busy, setBusy] = useState(false)
  const [notice, setNotice] = useState('')
  const path = '/documents/' + doc.id + '/revisions'
  const history = useQuery({
    queryKey: ['revisions', doc.categoryId, doc.id],
    queryFn: () => fetchHistory(doc.id, doc.categoryId),
    retry: false,
  })
  const pending = useQuery({
    queryKey: ['revisionPending', doc.categoryId, doc.id],
    queryFn: () => request(z.array(z.object({ operation: z.uuid(), baseline: z.number() })), path + '/pending?categoryId=' + doc.categoryId),
    refetchInterval: (query) => busy || query.state.data?.length ? 1500 : false,
    retry: false,
  })
  async function cancel(operation: string) {
    try {
      await cancelRevision(doc.id, doc.categoryId, operation)
      message.info('更新已取消，原版本仍可用')
    } catch {
      message.warning('更新状态已改变，请查看当前版本')
    } finally {
      await cache.invalidateQueries()
    }
  }
  const copies = useQuery({
    queryKey: ['copies', doc.categoryId, doc.id],
    queryFn: () => request(choicesSchema, path + '/copies?categoryId=' + doc.categoryId),
    retry: false,
  })
  const current = history.data?.find((item) => item.current)
  if (history.isError) return <Typography.Text type="warning">暂时无法读取文件版本</Typography.Text>
  if (!current) return null

  async function compare(revision: number) {
    if (!current) return
    try {
      const changes = await request(diffSchema, `${path}/${revision}/compare?categoryId=${doc.categoryId}&baseline=${current.revision}`)
      modal.info({
        title: `V${revision} 与 V${current.revision} 的分块差异`,
        width: 720,
        content: <div style={{ maxHeight: '55dvh', overflow: 'auto', whiteSpace: 'pre-wrap', overflowWrap: 'anywhere' }}>
          {changes.length === 0 && '未发现差异，请确认版本仍然有效'}
          {changes.map((change) => <section key={change.index}>
            <strong>第 {change.index + 1} 块</strong>
            <p>原文 {change.before ?? '无'}</p><p>当前 {change.after ?? '无'}</p>
          </section>)}
        </div>,
      })
    } catch {
      message.error('版本对比失败，请刷新')
    }
  }

  function confirmCopy(copy: z.infer<typeof choicesSchema>[number]) {
    const params = new URLSearchParams({ categoryId: doc.categoryId, confirmation: copy.confirmation, merge: String(!copy.linked) })
    modal.confirm({
      title: copy.linked ? '恢复副本的独立检索？' : '将副本归入当前文档？',
      content: `主文档「${doc.title}」继续生效。副本「${copy.fileName}」V${copy.revision}（${copy.id}）将${copy.linked ? '恢复' : '退出'}独立检索。保留两份原件和历史。`,
      okText: copy.linked ? '确认解除' : '确认归并', cancelText: '取消',
      onOk: async () => {
        try {
          await request(z.unknown(), `${path}/copies/${copy.id}?${params}`, { method: 'POST' })
        } catch (error) {
          message.error(error instanceof Error ? error.message : '副本状态变化，请重试')
        } finally {
          await cache.invalidateQueries()
        }
      },
    })
  }

  function confirmUpdate(input: File | number) {
    if (!current) return
    const operation = generateId()
    modal.confirm({
      title: typeof input === 'number' ? `将 V${input} 恢复为新版本？` : `使用「${input.name}」更新「${doc.title}」？`,
      content: `准备期间继续使用 V${current.revision}。更新可能使相关 Wiki 页面退出检索，需人工复核。`,
      okText: '确认更新', cancelText: '取消',
      onOk: () => { void update() },
    })
    async function update() {
      if (!current) return
      setBusy(true)
      setNotice('正在解析和建立索引，原版本仍可用')
      try {
        const result = await submitRevision(doc.id, doc.categoryId, current, operation, input)
        const text = revisionNotice(result)
        setNotice(text)
        message.info(text)
      } catch (error) {
        setNotice(error instanceof Error ? error.message : '更新未确认，请刷新查看当前版本')
      } finally {
        await cache.invalidateQueries()
        setBusy(false)
      }
    }
  }

  const locked = busy || Boolean(pending.data?.length)
  return (
    <section aria-label="文件版本" className="revision-card">
      <div className="revision-line">
        <div>
          <h3>文件版本 <span className="revision-live">当前生效 V{current.revision}</span></h3>
          <div className="revision-meta">文档更新时间 <time dateTime={doc.updatedAt}>{formatDateTime(doc.updatedAt)}</time></div>
        </div>
        <GlassButton material="tinted" className="bg-indigo-600 text-white" icon={<CloudUploadOutlined />}
          disabled={locked} onClick={() => picker.current?.click()}>上传新版本</GlassButton>
        <input ref={picker} type="file" aria-label="选择新版本文件" className="sr-only" tabIndex={-1} disabled={locked}
          onChange={(event) => {
            const file = event.target.files?.[0]
            event.target.value = ''
            if (file) confirmUpdate(file)
          }} />
      </div>
      {pending.data?.map((item) => (
        <Button key={item.operation} onClick={() => void cancel(item.operation)}>取消基于 V{item.baseline} 的更新</Button>
      ))}
      <div role="status">{notice}</div>
      <details className="revision-history">
        <summary>版本历史与文件差异（{history.data?.length}）</summary>
        {history.data?.map((item) => (
          <div key={item.revision} style={{ paddingBlock: 8 }}>
            <div>V{item.revision} · {item.fileName} · {formatBytes(item.size)} · 入库代 {item.generation}</div>
            <details><summary>文件校验信息</summary>SHA-256 {item.digest ?? '未知'}</details>
            <a href={`${import.meta.env.VITE_API_BASE_URL ?? ''}/api/v1${path}/${item.revision}/file?categoryId=${doc.categoryId}`}
              download={item.fileName ?? 'document'}>下载 V{item.revision}</a>
            {!item.current && <Button type="link" onClick={() => void compare(item.revision)}>对比正文</Button>}
            {!item.current && <Button type="link" disabled={locked} onClick={() => confirmUpdate(item.revision)}>
              恢复 V{item.revision}
            </Button>}
          </div>
        ))}
      </details>
      {copies.data?.map((copy) => <div key={copy.id}>
        <p>{copy.linked ? '已关联副本' : '相同内容'} · {copy.fileName} V{copy.revision}</p><details><summary>副本 ID</summary>{copy.id}</details>
        <div>主文档关联 {copy.primaryPages} 页 Wiki，副本关联 {copy.secondaryPages} 页</div>
        {copy.allowed ? <Button disabled={locked} onClick={() => confirmCopy(copy)}>
          {copy.linked ? '解除归并' : '设当前文档为主文档'}
        </Button> : '存在引用、任务或其他关联，暂不能归并'}
      </div>)}
    </section>
  )
}
