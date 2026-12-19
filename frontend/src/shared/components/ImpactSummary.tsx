import type { Impact } from '@/shared/api/impact'

export function ImpactSummary({ impact }: { impact: Impact }) {
  return (
    <div style={{ overflowWrap: 'anywhere' }}>
      <strong>{impact.categoryName} · {impact.documents.length} 份资料 · {impact.versions.length} 个 Wiki 版本</strong>
      <p>相关会话绑定 {impact.sessions} 个，历史引用 {impact.citations} 条。{impact.allowed && impact.versions.length > 0 && '混合来源版本也将整体删除。'}</p>
      <div style={{ maxHeight: '35dvh', overflowY: 'auto' }}>
        {impact.documents.map((doc) => <div key={doc.id}>{doc.title} · {doc.status} · 入库代 {doc.generation}{doc.revisions > 0 && ` · 共 ${doc.revisions} 个文件版本`}</div>)}
        {impact.versions.map((version) => (
          <div key={version.id + '/' + version.version}>
            {version.title} V{version.version} · {version.current ? '当前' : version.state === 'REVIEW' ? '待审' : '历史'}
            {version.mixed && ' · 混合来源'}
          </div>
        ))}
      </div>
    </div>
  )
}
