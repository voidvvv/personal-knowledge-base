import { useQuery } from '@tanstack/react-query'
import { App, Button, Modal, Select } from 'antd'
import { useState } from 'react'
import { useNavigate } from 'react-router'
import { useCategories } from '@/features/category/hooks'
import type { ChatMessageView } from '@/features/chat/chatStore'
import { useWikiStatus, wiki } from './api'

export function WikiCaptureAction({ message, categoryIds }: { message: ChatMessageView; categoryIds: readonly string[] }) {
  const status = useWikiStatus()
  const enabled = status.data?.enabled === true
  const policy = useQuery({ queryKey: ['wiki', 'policies'], queryFn: wiki.policies, enabled })
  const categories = useCategories({ limit: 100 })
  const navigate = useNavigate()
  const { message: notification } = App.useApp()
  const [open, setOpen] = useState(false)
  const [category, setCategory] = useState<string>()
  const [busy, setBusy] = useState(false)
  const names = new Set(message.citations.filter(citation => citation.sourceType !== 'MEMO').map(citation => citation.categoryName))
  const choices = (categories.data?.items ?? []).filter(item => categoryIds.includes(item.id)
    && policy.data?.some(flags => flags.categoryId === item.id && flags.enabled)
    && (names.has(null) || names.has(item.name)))
  const destination = category ?? choices[0]?.id

  async function capture() {
    if (!destination) return
    setBusy(true)
    try {
      await wiki.capture(message.id, destination)
      setOpen(false)
      notification.success('已生成待审核的 Wiki 建议')
      navigate(`/wiki?category=${destination}&tab=reviews`)
    } catch (cause) {
      notification.error(cause instanceof Error ? cause.message : '生成 Wiki 建议失败')
    } finally {
      setBusy(false)
    }
  }

  if (!enabled || choices.length === 0) return null
  return <>
    <Button size="small" onClick={() => setOpen(true)}>沉淀到 Wiki</Button>
    <Modal open={open} title="生成 Wiki 建议" okText="生成待审核建议" confirmLoading={busy} onCancel={() => setOpen(false)}
      onOk={() => void capture()}>
      <p>选择引用原文所在的知识库。</p>
      <Select aria-label="选择 Wiki 知识库" value={destination} onChange={setCategory} style={{ width: '100%' }}
        options={choices.map(item => ({ value: item.id, label: item.name }))} />
    </Modal>
  </>
}
