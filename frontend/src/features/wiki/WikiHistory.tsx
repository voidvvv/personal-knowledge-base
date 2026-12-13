import { skipToken, useQuery } from '@tanstack/react-query'
import { Alert, Button, Drawer, Empty, Space, Typography } from 'antd'
import { useState } from 'react'
import { formatDateTime } from '@/shared/format/time'
import { SoftBadge } from '@/shared/components/SoftBadge'
import { wiki, type WikiVersion } from './api'
import { originNames, stateNames, WikiArticle, WikiSources } from './WikiReader'

export function WikiHistory({ page, current, onClose, onChange, onEdit }: {
  page: string
  current: number | null
  onClose: () => void
  onChange: () => void
  onEdit: (version: WikiVersion) => void
}) {
  const [selected, setSelected] = useState<number>()
  const [compare, setCompare] = useState(false)
  const [error, setError] = useState('')
  const [busy, setBusy] = useState(false)
  const history = useQuery({ queryKey: ['wiki', 'history', page], queryFn: () => wiki.history(page) })
  const version = history.data?.find(item => item.version === selected) ?? history.data?.[0]
  const evidence = useQuery({
    queryKey: ['wiki', 'evidence', page, version?.version],
    queryFn: version ? () => wiki.evidence(page, version.version) : skipToken,
  })
  const diff = useQuery({
    queryKey: ['wiki', 'diff', page, current, version?.version],
    queryFn: compare && version ? () => wiki.diff(page, current ?? 0, version.version) : skipToken,
  })

  async function rollback() {
    if (!version) return
    setBusy(true)
    setError('')
    try {
      await wiki.rollback(page, version.version, current)
      onChange()
    } catch (cause) {
      setError(cause instanceof Error ? cause.message : '回滚失败')
    } finally {
      setBusy(false)
    }
  }

  return <Drawer title="Wiki 版本历史" open size="large" onClose={onClose}>
    {history.isError && <Alert type="error" title="加载版本历史失败" />}
    {error && <Alert type="error" title={error} />}
    {!history.isLoading && !version && <Empty description="暂无版本" />}
    <div className="wiki-history">
      <div className="wiki-version-list">
        {history.data?.map(item => <Button key={item.version} type={version?.version === item.version ? 'primary' : 'default'}
          onClick={() => { setSelected(item.version); setCompare(false) }}>
          版本 {item.version} · {stateNames[item.state] ?? item.state}
        </Button>)}
      </div>
      {version && <>
        <Typography.Paragraph type="secondary">
          {originNames[version.origin] ?? version.origin} · {formatDateTime(version.createdAt)}
        </Typography.Paragraph>
        <Space wrap>
          <Button onClick={() => setCompare(!compare)}>{compare ? '关闭差异' : '与当前页面比较'}</Button>
          <Button onClick={() => onEdit(version)}>基于此版编辑</Button>
          {version.state === 'PUBLISHED' && version.version !== current &&
            <Button onClick={() => void rollback()} loading={busy}>回滚并发布为新版本</Button>}
        </Space>
        {compare && <pre className="wiki-diff">{diff.data?.map((line, index) =>
          <span key={index} data-kind={line.kind}>{line.kind === 'ADDED' ? '+ ' : line.kind === 'REMOVED' ? '− ' : '  '}
            {line.text}{'\n'}</span>)}</pre>}
        <WikiArticle version={version} sources={evidence.data ?? []} />
        {version.warnings.map(warning => <SoftBadge tone="warning" key={warning} text={warning} />)}
        <WikiSources sources={evidence.data ?? []} />
      </>}
    </div>
  </Drawer>
}
