import { useState } from 'react'
import { App, Button, Space, Typography } from 'antd'
import { useQuery, useQueryClient } from '@tanstack/react-query'
import { z } from 'zod'
import { request } from '@/shared/api/client'
import { generateId } from '@/shared/id/generateId'
import { formatBytes } from '@/shared/format/formatBytes'
import type { DocumentItem } from '../schemas'

const historySchema = z.array(z.object({
  revision: z.number(), generation: z.number(), fileName: z.string().nullable(),
  size: z.number(), digest: z.string().nullable(), current: z.boolean(),
}))
const choicesSchema = z.array(z.object({
  id: z.uuid(), fileName: z.string(), revision: z.number(), linked: z.boolean(), allowed: z.boolean(),
  primaryPages: z.number(), secondaryPages: z.number(), confirmation: z.string(),
}))
const diffSchema = z.array(z.object({ index: z.number(), before: z.string().nullable(), after: z.string().nullable() }))
const resultSchema = z.object({ documentId: z.uuid(), revision: z.number(), state: z.string() })

export function RevisionPanel({ doc }: { doc: DocumentItem }) {
  const { message, modal } = App.useApp()
  const cache = useQueryClient()
  const [busy, setBusy] = useState(false)
  const [notice, setNotice] = useState('')
  const path = '/documents/' + doc.id + '/revisions'
  const history = useQuery({
    queryKey: ['revisions', doc.categoryId, doc.id],
    queryFn: () => request(historySchema, path + '?categoryId=' + doc.categoryId),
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
      await request(z.unknown(), path + '/pending/' + operation + '/cancel?categoryId=' + doc.categoryId, { method: 'POST' })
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
    const params = new URLSearchParams({
      categoryId: doc.categoryId, baseline: String(current.revision), generation: String(current.generation), operation,
    })
    const target = typeof input === 'number' ? path + '/' + input + '/restore' : path
    const form = new FormData()
    if (typeof input !== 'number') form.append('file', input)
    modal.confirm({
      title: typeof input === 'number' ? `将 V${input} 恢复为新版本？` : `使用「${input.name}」更新「${doc.title}」？`,
      content: `准备期间继续使用 V${current.revision}。更新可能使相关 Wiki 页面退出检索，需人工复核。`,
      okText: '确认更新', cancelText: '取消',
      onOk: async () => {
        setBusy(true)
        setNotice('正在解析和建立索引，原版本仍可用')
        try {
          const result = await request(resultSchema, target + '?' + params, { method: 'POST', body: form })
          const text = result.state === 'UNCHANGED' ? '内容相同，未生成新版本'
            : result.state === 'PUBLISHED' ? `已切换至 V${result.revision}` : '请刷新查看更新状态'
          setNotice(text)
          message.info(text)
        } catch (error) {
          setNotice(error instanceof Error ? error.message : '更新未确认，请刷新查看当前版本')
        } finally {
          await cache.invalidateQueries()
          setBusy(false)
        }
      },
    })
  }

  return (
    <section aria-label="文件版本" style={{ marginTop: 12, overflowWrap: 'anywhere' }}>
      <Space wrap>
        <strong>当前生效 V{current.revision}</strong>
        {pending.data?.map((item) => (
          <Button key={item.operation} onClick={() => void cancel(item.operation)}>取消基于 V{item.baseline} 的更新</Button>
        ))}
        <label>
          上传新版本
          <input type="file" aria-label="上传新版本" disabled={busy || Boolean(pending.data?.length)} style={{ maxWidth: '100%' }}
            onChange={(event) => {
              const file = event.target.files?.[0]
              event.target.value = ''
              if (file) confirmUpdate(file)
            }} />
        </label>
      </Space>
      <div role="status">{notice}</div>
      <details>
        <summary>查看历史与文件差异</summary>
        {history.data?.map((item) => (
          <div key={item.revision} style={{ paddingBlock: 8 }}>
            <div>V{item.revision} · {item.fileName} · {formatBytes(item.size)} · 入库代 {item.generation}</div>
            <div>SHA-256 {item.digest ?? '未知'}</div>
            <a href={`${import.meta.env.VITE_API_BASE_URL ?? ''}/api/v1${path}/${item.revision}/file?categoryId=${doc.categoryId}`}
              download={item.fileName ?? 'document'}>下载 V{item.revision}</a>
            {!item.current && <Button type="link" onClick={() => void compare(item.revision)}>对比正文</Button>}
            {!item.current && <Button type="link" disabled={busy} onClick={() => confirmUpdate(item.revision)}>
              恢复 V{item.revision}
            </Button>}
          </div>
        ))}
      </details>
      {copies.data?.map((copy) => <div key={copy.id}>
        <p>{copy.linked ? '已关联副本' : '相同内容'} · {copy.fileName} V{copy.revision} · {copy.id}</p>
        <div>主文档关联 {copy.primaryPages} 页 Wiki，副本关联 {copy.secondaryPages} 页</div>
        {copy.allowed ? <Button disabled={busy} onClick={() => confirmCopy(copy)}>
          {copy.linked ? '解除归并' : '设当前文档为主文档'}
        </Button> : '存在引用、任务或其他关联，暂不能归并'}
      </div>)}
    </section>
  )
}
