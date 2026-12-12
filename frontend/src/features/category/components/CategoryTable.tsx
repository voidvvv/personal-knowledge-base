import { Button, Table } from 'antd'
import type { TableColumnsType } from 'antd'
import dayjs from 'dayjs'
import { MESSAGES } from '@/i18n/zh-CN'
import type { Category, Page } from '@/shared/api/schemas'

interface CategoryTableProps {
  data: Page<Category> | undefined
  isLoading: boolean
  page: number
  limit: number
  onPageChange: (page: number, limit: number) => void
  onEdit: (category: Category) => void
  onDelete: (category: Category) => void
}

const TIME_FORMAT = 'YYYY-MM-DD HH:mm'

/** 16.13.6 表格列样式（类名锁在 global.css，供组件测试断言）。 */
const CELL_TITLE = () => ({ className: 'kb-cell-title' })
const CELL_DIM = () => ({ className: 'kb-cell-dim' })
const CELL_NUM = () => ({ className: 'kb-cell-num' })

/** 9.3 列表：名称、描述、文档数、创建时间；行内操作是编辑和删除。列样式按 16.13.6 表格行。 */
export function CategoryTable(props: CategoryTableProps) {
  const columns: TableColumnsType<Category> = [
    { title: MESSAGES.kb.columns.name, dataIndex: 'name', onCell: CELL_TITLE },
    {
      title: MESSAGES.kb.columns.description,
      dataIndex: 'description',
      onCell: CELL_DIM,
      render: (_, category) => (
        <>
          {category.description ?? ''}
          {!category.descriptionPresent && (
            // antd Tag 预设色板（color='warning' 的金色）不随主题令牌，对比度 1.83 不达标；
            // 改用语义令牌软底胶囊（16.13.6 徽标口径）。
            <span className='kb-status-badge kb-status-warning' style={{ marginLeft: 8 }} data-testid='missing-description-badge'>
              <span className='kb-status-dot' aria-hidden='true' />
              {MESSAGES.kb.missingDescriptionBadge}
            </span>
          )}
        </>
      ),
    },
    { title: MESSAGES.kb.columns.documentCount, dataIndex: 'documentCount', width: 90, onCell: CELL_NUM },
    { title: MESSAGES.kb.columns.memoCount, dataIndex: 'memoCount', width: 90, onCell: CELL_NUM },
    {
      title: MESSAGES.kb.columns.createdAt,
      dataIndex: 'createdAt',
      onCell: CELL_DIM,
      render: (value: string) => dayjs(value).format(TIME_FORMAT),
    },
    {
      title: MESSAGES.kb.columns.actions,
      key: 'actions',
      render: (_, category) => (
        <>
          <Button type='link' size='small' onClick={() => props.onEdit(category)}>
            {MESSAGES.kb.editAction}
          </Button>
          <Button type='link' danger size='small' onClick={() => props.onDelete(category)}>
            {MESSAGES.kb.deleteAction}
          </Button>
        </>
      ),
    },
  ]
  return (
    <Table<Category> className="folio-categories"
      rowKey='id'
      columns={columns}
      dataSource={props.data?.items ?? []}
      loading={props.isLoading}
      locale={{ emptyText: MESSAGES.kb.emptyGuide }}
      pagination={{
        current: props.page,
        pageSize: props.limit,
        total: props.data?.total ?? 0,
        showSizeChanger: true,
        pageSizeOptions: [10, 20, 50],
        onChange: (nextPage, nextLimit) => props.onPageChange(nextPage, nextLimit),
      }}
    />
  )
}
