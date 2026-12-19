import { fetchImpact } from '@/shared/api/impact'
import { ImpactSummary } from '@/shared/components/ImpactSummary'
import {GlassButton} from '@/components/liquid-glass'
import { App, Button, Card, Input } from 'antd'
import { SearchOutlined } from '@/shared/icons'
import { useCallback, useState } from 'react'
import { ApiError } from '@/shared/api/client'
import { MESSAGES } from '@/i18n/zh-CN'
import { PageHeader } from '@/shared/components/PageHeader'
import { useDebouncedValue } from '@/shared/hooks/useDebouncedValue'
import { useCategories, useDeleteCategory } from '@/features/category/hooks'
import { CategoryFormModal } from '@/features/category/components/CategoryFormModal'
import { CategoryTable } from '@/features/category/components/CategoryTable'
import type { Category } from '@/shared/api/schemas'

const DEFAULT_PAGE = 1
const DEFAULT_LIMIT = 20
const SEARCH_DEBOUNCE_MS = 300

/**
 * 9.3 知识库管理页：列表 + 行内操作 + 新建/编辑弹窗 + 两级删除确认。
 */
export default function KbPage() {
  const { modal, message } = App.useApp()
  const [page, setPage] = useState(DEFAULT_PAGE)
  const [limit, setLimit] = useState(DEFAULT_LIMIT)
  const [searchText, setSearchText] = useState('')
  const keyword = useDebouncedValue(searchText, SEARCH_DEBOUNCE_MS)
  const params = { page, limit, keyword: keyword || undefined }
  const query = useCategories(params)
  const deleteMutation = useDeleteCategory()
  const [formOpen, setFormOpen] = useState(false)
  const [editing, setEditing] = useState<Category | null>(null)

  const openCreate = useCallback(() => {
    setEditing(null)
    setFormOpen(true)
  }, [])

  const openEdit = useCallback((category: Category) => {
    setEditing(category)
    setFormOpen(true)
  }, [])

  const handlePageChange = useCallback((nextPage: number, nextLimit: number) => {
    setPage(nextPage)
    setLimit(nextLimit)
  }, [])

  const confirmForceDelete = useCallback(async (category: Category, reason: string) => {
    let impact
    try {
      impact = await fetchImpact('categories', category.id)
    } catch (error) {
      message.error(error instanceof Error ? error.message : MESSAGES.kb.deleteFailed)
      return
    }
    modal.confirm({
      title: MESSAGES.kb.forceDeleteTitle,
      content: <>{reason}。{MESSAGES.kb.forceDeleteContent}<ImpactSummary impact={impact} /></>,
      okText: MESSAGES.kb.forceDeleteOk,
      okButtonProps: { danger: true },
      cancelText: MESSAGES.common.cancel,
      onOk: async () => {
        try {
          await deleteMutation.mutateAsync({ id: category.id, force: true, confirmation: impact.confirmation })
          message.success(MESSAGES.kb.deletedMessage)
        } catch (error) {
          message.error(error instanceof Error && error.message ? error.message : MESSAGES.kb.deleteFailed)
        }
      },
    })
  }, [modal, message, deleteMutation])

  const handleDelete = useCallback((category: Category) => {
    modal.confirm({
      title: MESSAGES.kb.deleteConfirmTitlePrefix + '“' + category.name + '”？',
      content: MESSAGES.kb.deleteEmptyConfirm,
      okText: MESSAGES.kb.deleteOk,
      okButtonProps: { danger: true },
      cancelText: MESSAGES.common.cancel,
      onOk: async () => {
        try {
          await deleteMutation.mutateAsync({ id: category.id, force: false })
          message.success(MESSAGES.kb.deletedMessage)
        } catch (error) {
          if (error instanceof ApiError && error.code === 'CATEGORY_NOT_EMPTY') {
            await confirmForceDelete(category, error.message)
          } else {
            message.error(error instanceof Error ? error.message : MESSAGES.kb.deleteFailed)
          }
        }
      },
    })
  }, [modal, message, deleteMutation, confirmForceDelete])

  return (
    <div>
      <PageHeader
        title={MESSAGES.pages.kb}
        description={MESSAGES.pages.kbDesc}
        extra={(
          <GlassButton material="tinted" className="bg-indigo-600 text-white" onClick={openCreate}>
            {MESSAGES.kb.newButton}
          </GlassButton>
        )}
      />
      <Card styles={{ body: { padding: 0 } }}>
        <div className='kb-table-search'>
          <Input
            allowClear
            placeholder={MESSAGES.kb.searchPlaceholder}
            value={searchText}
            onChange={(event) => {
              setSearchText(event.target.value)
              setPage(DEFAULT_PAGE)
            }}
            prefix={<SearchOutlined aria-hidden="true" className='kb-search-icon' />}
            style={{ maxWidth: 320 }}
          />
        </div>
        {query.isError && <Button danger onClick={()=>void query.refetch()}>知识库加载失败，点击重试</Button>}
        <CategoryTable
          data={query.data}
          isLoading={query.isLoading}
          page={page}
          limit={limit}
          onPageChange={handlePageChange}
          onEdit={openEdit}
          onDelete={handleDelete}
        />
      </Card>
      <CategoryFormModal open={formOpen} initial={editing} onClose={() => setFormOpen(false)} />
    </div>
  )
}
