import { Select } from 'antd'
import { useCategories } from '../hooks'
import { MESSAGES } from '@/i18n/zh-CN'

/**
 * 单选知识库选择器（v1 行为）：文档页过滤与网页采集的目标库选择。
 * 16.11 把可复用的 CategorySelect 改为多选（对话页多选知识库），
 * 单选场景由本组件承接，数据形状与 v1 一致。
 */
const SELECTOR_LIMIT = 100

export function CategorySingleSelect(props: {
  value?: string
  onChange?: (value: string | undefined) => void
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
      onChange={(next: string | undefined) => props.onChange?.(next)}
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
