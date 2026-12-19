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
  const current = history.data?.find((item) => item.current)
  if (history.isError) return <Typography.Text type="warning">暂时无法读取文件版本</Typography.Text>
  if (!current) return null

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
        <label>
          上传新版本
          <input type="file" aria-label="上传新版本" disabled={busy} style={{ maxWidth: '100%' }}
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
            {!item.current && <Button type="link" disabled={busy} onClick={() => confirmUpdate(item.revision)}>
              恢复 V{item.revision}
            </Button>}
          </div>
        ))}
      </details>
    </section>
  )
}
