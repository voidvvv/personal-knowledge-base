import { Button, Select, Space } from 'antd'
import { useCategories } from '../hooks'
import { MESSAGES } from '@/i18n/zh-CN'

/**
 * 13.3/16.11 知识库选择器（多选）：数据来自 GET /api/v1/categories?limit=100，
 * 每一项带文档数与切片数。最多选 10 个（选满后不能再选）、支持全选、保留搜索。
 */
const SELECTOR_LIMIT = 100

export const CATEGORY_MAX_COUNT = 10

export function CategorySelect(props: {
  value?: string[]
  onChange?: (value: string[]) => void
  placeholder?: string
  disabled?: boolean
}) {
  const query = useCategories({ page: 1, limit: SELECTOR_LIMIT })
  const items = query.data?.items ?? []
  const options = items.map((category) => ({
    value: category.id,
    label: `${category.name}（${category.documentCount} 文档 / ${category.chunkCount} 切片）`,
    name: category.name,
  }))
  const isFull = (props.value?.length ?? 0) >= CATEGORY_MAX_COUNT
  const selectAll = () => {
    props.onChange?.([...items.slice(0, CATEGORY_MAX_COUNT).map((category) => category.id)])
  }
  return (
    <Space.Compact block>
      <Select
        mode='multiple'
        value={props.value}
        onChange={(next) => props.onChange?.([...next])}
        options={options}
        optionLabelProp='name'
        loading={query.isLoading}
        showSearch
        optionFilterProp='label'
        placeholder={props.placeholder ?? MESSAGES.kb.selectorPlaceholder}
        disabled={props.disabled}
        allowClear
        maxCount={CATEGORY_MAX_COUNT}
        notFoundContent={MESSAGES.kb.selectorEmpty}
        style={{ minWidth: 240 }}
        data-testid='category-select'
      />
      <Button data-testid='select-all-categories' disabled={isFull} onClick={selectAll}>
        {MESSAGES.chat.selectAll}
      </Button>
    </Space.Compact>
  )
}
