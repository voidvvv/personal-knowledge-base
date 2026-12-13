import { skipToken, useQuery } from '@tanstack/react-query'
import { Alert, Button, Drawer, Input, Select, Space, Typography } from 'antd'
import { useState } from 'react'
import { fetchDocuments } from '@/features/document/api'
import { pageTypes, wiki, type WikiBlock, type WikiDraft, type WikiSource, type WikiVersion } from './api'
import { pageTypeNames, wikiSlug } from './WikiReader'

const newBlock = (): WikiBlock => ({ markdown: '', citations: [] })

export function WikiEditor({ category, slug, version, baseline, onClose, onSaved }: {
  category: string
  slug?: string
  version?: WikiVersion
  baseline?: number | null
  onClose: () => void
  onSaved: () => void
}) {
  const [draft, setDraft] = useState<WikiDraft>(() => ({
    slug: slug ?? '', title: version?.title ?? '', pageType: version?.pageType ?? 'CONCEPT',
    aliases: version?.aliases ?? [], blocks: version?.blocks ?? [newBlock()], conflicts: [],
  }))
  const [aliases, setAliases] = useState(draft.aliases.join('、'))
  const [document, setDocument] = useState<string>()
  const [sourceOffset, setSourceOffset] = useState(0)
  const [blockIndex, setBlockIndex] = useState(0)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')
  const documents = useQuery({
    queryKey: ['wiki', 'ready-documents', category],
    queryFn: () => fetchDocuments({ categoryId: category, status: 'READY', limit: 100 }),
  })
  const chunks = useQuery({
    queryKey: ['wiki', 'source-chunks', category, document, sourceOffset],
    queryFn: document ? () => wiki.sources(category, document, sourceOffset) : skipToken,
  })

  function updateBlock(index: number, update: (previous: WikiBlock) => WikiBlock) {
    setDraft(value => ({ ...value, blocks: value.blocks.map((block, number) => number === index ? update(block) : block) }))
  }

  function attach(source: WikiSource) {
    updateBlock(blockIndex, block => block.citations.some(citation => citation.chunkId === source.chunkId)
      ? block : { ...block, citations: [...block.citations, { chunkId: source.chunkId, quote: source.content.trim().slice(0, 2000) }] })
  }

  async function submit() {
    setBusy(true)
    setError('')
    try {
      await wiki.edit(category, baseline ?? null, {
        ...draft, slug: slug ?? (draft.slug || wikiSlug(draft.title)),
        aliases: aliases.split(/[、，,\n]/).map(item => item.trim()).filter(Boolean),
      })
      onSaved()
    } catch (cause) {
      setError(cause instanceof Error ? cause.message : '保存失败')
    } finally {
      setBusy(false)
    }
  }

  return <Drawer open size="large" title={version ? '编辑 Wiki 建议' : '新建 Wiki 页面'} onClose={onClose}
    extra={<Button type="primary" onClick={() => void submit()} loading={busy}>提交审核</Button>}>
    <div className="wiki-editor">
      {error && <Alert type="error" showIcon title={error} />}
      <label>标题<Input value={draft.title} maxLength={255}
        onChange={event => setDraft(value => ({ ...value, title: event.target.value }))} /></label>
      <label>页面名称<Input value={slug ?? (draft.slug || wikiSlug(draft.title))} disabled={Boolean(slug)}
        placeholder="名称用于页面链接"
        onChange={event => setDraft(value => ({ ...value, slug: wikiSlug(event.target.value) }))} /></label>
      <div className="wiki-editor-grid">
        <label>页面类型<Select value={draft.pageType}
          options={pageTypes.map(type => ({ value: type, label: pageTypeNames[type] }))}
          onChange={pageType => setDraft(value => ({ ...value, pageType }))} /></label>
        <label>别名<Input value={aliases} onChange={event => setAliases(event.target.value)} placeholder="使用顿号分隔" /></label>
      </div>
      <div className="wiki-section-head"><h3>Markdown 内容块</h3>
        <Typography.Text type="secondary">链接写法 [[页面名|显示文字]]</Typography.Text></div>
      {draft.blocks.map((block, index) => <section className="wiki-edit-block" key={index}>
        <div className="wiki-section-head">
          <strong>内容块 {index + 1}</strong>
          <Button size="small" danger disabled={draft.blocks.length === 1} onClick={() => {
            setDraft(value => ({ ...value, blocks: value.blocks.filter((_item, number) => number !== index) }))
            setBlockIndex(0)
          }}>删除块</Button>
        </div>
        <Input.TextArea aria-label={`内容块 ${index + 1}`} rows={5} value={block.markdown} maxLength={8000}
          onChange={event => updateBlock(index, previous => ({ ...previous, markdown: event.target.value }))} />
        {block.citations.map((citation, position) => <div className="wiki-citation-edit" key={position}>
          <Input.TextArea rows={2} value={citation.quote} maxLength={2000} aria-label={`引句 ${position + 1}`}
            onChange={event => updateBlock(index, previous => ({ ...previous, citations: previous.citations.map(
              (item, number) => number === position ? { ...item, quote: event.target.value } : item,
            ) }))} />
          <Button size="small" onClick={() => updateBlock(index, previous => ({
            ...previous, citations: previous.citations.filter((_item, number) => number !== position),
          }))}>移除引句</Button>
        </div>)}
        {block.citations.length === 0 && <Typography.Text type="secondary">请从下方附上至少一条逐字原文。</Typography.Text>}
      </section>)}
      <Button onClick={() => {
        setBlockIndex(draft.blocks.length)
        setDraft(value => ({ ...value, blocks: [...value.blocks, newBlock()] }))
      }}>添加内容块</Button>
      <section className="wiki-edit-block">
        <h3>附加原文证据</h3>
        <Space wrap>
          <Select aria-label="目标内容块" value={blockIndex} onChange={setBlockIndex}
            options={draft.blocks.map((_block, index) => ({ value: index, label: `内容块 ${index + 1}` }))} />
          <Select showSearch optionFilterProp="label" value={document} aria-label="选择原始文档"
            placeholder="选择已就绪文档" style={{ minWidth: 210 }} loading={documents.isLoading}
            options={(documents.data?.items ?? []).map(item => ({ label: item.title, value: item.id }))}
            onChange={id => { setDocument(id); setSourceOffset(0) }} />
        </Space>
        {chunks.isError && <Alert type="error" title="原文分块加载失败" />}
        {chunks.data?.map(source => <div key={source.chunkId} className="wiki-source-option">
          <span title={source.content}>{source.headingPath ?? '分块'} {source.chunkIndex + 1} · {source.content.slice(0, 115)}</span>
          <Button size="small" onClick={() => attach(source)}>附加</Button>
        </div>)}
        {document && <Space>
          <Button size="small" disabled={sourceOffset === 0} onClick={() => setSourceOffset(previous => previous - 25)}>上一页</Button>
          <Button size="small" disabled={(chunks.data?.length ?? 0) < 25} onClick={() => setSourceOffset(previous => previous + 25)}>下一页</Button>
        </Space>}
      </section>
    </div>
  </Drawer>
}
