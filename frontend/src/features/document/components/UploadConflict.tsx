import { useId, useRef, useState } from 'react'
import { App, Button } from 'antd'
import { skipToken, useQuery, useQueryClient } from '@tanstack/react-query'
import { GlassButton } from '@/components/liquid-glass'
import { formatDateTime } from '@/shared/format/time'
import { formatBytes } from '@/shared/format/formatBytes'
import { generateId } from '@/shared/id/generateId'
import { ApiError } from '@/shared/api/client'
import { cancelRevision, fetchHistory, revisionNotice, submitRevision } from '../revisions'
import type { FileEntry } from './UploadModal'
import './revisions.css'

type Result = NonNullable<FileEntry['result']>

export function UploadConflict({
  categoryId,
  file,
  result,
  disabled,
  setBusy,
  finish,
  keep,
  skip,
}: {
  categoryId: string
  file: File
  result: Result
  disabled: boolean
  setBusy: (value: boolean) => void
  finish: (value: Result) => void
  keep: () => void
  skip: () => void
}) {
  const { modal } = App.useApp()
  const group = useId()
  const cache = useQueryClient()
  const matches = result.matches ?? []
  const enabled = import.meta.env.VITE_FILE_REVISIONS === 'true' && !result.accepted
  const selectable = (match: (typeof matches)[number]) =>
    enabled && match.fileName === result.fileName && match.status === 'READY'
  const [selection, select] = useState('')
  const [notice, setNotice] = useState('')
  const [running, setRunning] = useState('')
  const cancelled = useRef('')
  const retry = useRef<{ key: string; operation: string } | null>(null)
  const target = matches.find((match) => selectable(match) && (matches.length === 1 || selection === match.id))
  const history = useQuery({
    queryKey: ['revisions', categoryId, target?.id],
    queryFn: target ? () => fetchHistory(target.id, categoryId) : skipToken,
    retry: false,
  })
  const current = history.data?.find((item) => item.current)
  const stale =
    current && (!current.digest || current.digest !== target?.digest || current.fileName !== target?.fileName)
  const ready = target && current && !stale && !history.isFetching && !history.isError
  const impact = '更新后，相关 Wiki 页面可能退出检索，需人工复核。'

  function confirm() {
    if (!target || !current || !ready) return
    const key = [target.id, current.revision, current.generation].join('/')
    const operation = retry.current?.key === key ? retry.current.operation : generateId()
    modal.confirm({
      title: `为「${target.fileName}」生成 V${current.revision + 1}？`,
      content: (
        <div style={{ overflowWrap: 'anywhere' }}>
          <p>
            目标文档 · {formatDateTime(target.createdAt)} 创建 · {formatBytes(target.fileSize ?? 0)}
          </p>
          <p>
            准备期间继续使用 V{current.revision}。关联 Wiki 页面（含历史）{target.wikiPages ?? '未知'}。{impact}
          </p>
          <details>
            <summary>核对目标 ID</summary>
            {target.id}
          </details>
        </div>
      ),
      okText: '确认生成新版本',
      cancelText: '取消',
      onOk: () => {
        void publish()
      },
    })
    async function publish() {
      if (!target || !current) return
      retry.current = { key, operation }
      setBusy(true)
      setRunning(operation)
      setNotice('正在解析和建立索引，原版本仍可用')
      try {
        const response = await submitRevision(target.id, categoryId, current, operation, file)
        const message = revisionNotice(response)
        if (response.state === 'PUBLISHED' || response.state === 'UNCHANGED') {
          finish({ fileName: file.name, accepted: true, documentId: target.id, message })
        } else {
          if (['FAILED', 'CANCELLED'].includes(response.state)) retry.current = null
          setNotice(message)
        }
      } catch (error) {
        if (cancelled.current === operation) {
          retry.current = null
          setNotice('更新已取消，原版本仍可用')
        } else if (error instanceof ApiError && error.status === 409) {
          retry.current = null
          setNotice(error.message + '。请核对最新版本后再确认。')
        } else {
          setNotice(error instanceof Error ? error.message : '更新未确认，请核对版本后重试')
        }
      } finally {
        await cache.invalidateQueries()
        setRunning('')
        setBusy(false)
      }
    }
  }

  async function cancel() {
    if (!target) return
    try {
      await cancelRevision(target.id, categoryId, running)
      cancelled.current = running
      setNotice('更新已取消，原版本仍可用')
    } catch {
      setNotice('更新状态已改变，请等待处理结果')
    }
  }

  return (
    <section className="revision-card" aria-label={file.name}>
      <h3>{file.name}</h3>
      <div className="revision-reason">{result.message}</div>
      {matches.some(selectable) && matches.length > 1 && <p>请选择要更新的同名文档</p>}
      {matches.map((match, index) => (
        <div key={match.id} className="revision-target">
          {matches.length > 1 && selectable(match) && (
            <label>
              <input
                type="radio"
                name={group}
                checked={selection === match.id}
                disabled={disabled}
                onChange={() => {
                  select(match.id)
                  setNotice('')
                }}
              />{' '}
              选择文档 {index + 1}
            </label>
          )}
          目标文档{' '}
          <a href={`/documents?documentId=${match.id}`} target="_blank" rel="noreferrer">
            {match.fileName}
          </a>
          {target === match && ready && (
            <strong className="revision-live">
              V{current.revision} → V{current.revision + 1}
            </strong>
          )}
          {match.status !== 'READY' && <div>该文档尚未就绪，暂不能生成新版本</div>}
          <div className="revision-meta">
            {formatBytes(match.fileSize ?? 0)} · {formatDateTime(match.createdAt)} 创建 · 关联 Wiki{' '}
            {match.wikiPages ?? '未知'} 页（含历史）
          </div>
          <details>
            <summary>文档 ID 与校验信息</summary>ID {match.id}
            <br />
            SHA-256 {match.digest ?? '未知'}
          </details>
        </div>
      ))}
      {target && <p>{impact}</p>}
      <div role="status">
        {history.isFetching
          ? '正在核对版本…'
          : stale
            ? '目标已变化，请重新上传核对。'
            : target && (!current || history.isError)
              ? '无法读取当前版本，请稍后重试。'
              : notice}
      </div>
      <div className="revision-actions">
        {running ? (
          <Button onClick={() => void cancel()}>取消更新</Button>
        ) : (
          matches.some(selectable) && (
            <GlassButton
              material="tinted"
              className="bg-indigo-600 text-white"
              disabled={disabled || !ready}
              onClick={confirm}
            >
              生成新版本
            </GlassButton>
          )
        )}
        <Button disabled={disabled} onClick={keep}>
          保留为独立文档
        </Button>
        <Button type="text" disabled={disabled} onClick={skip}>
          {result.accepted ? '完成' : '跳过'}
        </Button>
      </div>
      <div className="revision-meta">独立保留后，两份文件均可被检索。</div>
    </section>
  )
}
