import { Select } from 'antd'
import { useCategories } from '../hooks'
import { MESSAGES } from '@/i18n/zh-CN'

/**
 * 13.3 验收 3：知识库选择器，供后续页面复用。
 * 数据来自 GET /api/v1/categories?limit=100，每一项带文档数与切片数。
 */
const SELECTOR_LIMIT = 100

export function CategorySelect(props: {
  value?: string
  onChange?: (value: string) => void
  placeholder?: string
  disabled?: boolean
  allowClear?: boolean
}) {
  const query = useCategories({ page: 1, limit: SELECTOR_LIMIT })
  const options = (query.data?.items ?? []).map((category) => ({
    value: category.id,
    label: `${category.name}（${category.documentCount} 文档 / ${category.chunkCount} 切片）`,
  }))
  return (
    <Select
      value={props.value}
      onChange={(next) => props.onChange?.(next)}
      options={options}
      loading={query.isLoading}
      showSearch
      optionFilterProp='label'
      placeholder={props.placeholder ?? MESSAGES.kb.selectorPlaceholder}
      disabled={props.disabled}
      allowClear={props.allowClear}
      notFoundContent={MESSAGES.kb.selectorEmpty}
      style={{ minWidth: 240 }}
    />
  )
}
