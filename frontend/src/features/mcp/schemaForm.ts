/**
 * 16.12 试调表单映射：tools/list 的 inputSchema（JSON Schema）→ 字段描述符 →
 * 表单初值 → tools/call 的 arguments。本期支持 string/number/boolean/array
 * （array 按 items.type=string 的标签输入）；其余类型标 unsupported，表单不可编辑。
 */

export type SchemaFieldType = 'string' | 'number' | 'boolean' | 'array' | 'unsupported'

export interface SchemaField {
  name: string
  type: SchemaFieldType
  required: boolean
  description: string
}

export function toSchemaFields(inputSchema: unknown): SchemaField[] {
  if (inputSchema === null || typeof inputSchema !== 'object') {
    return []
  }
  const schema = inputSchema as { properties?: unknown; required?: unknown }
  if (schema.properties === null || typeof schema.properties !== 'object') {
    return []
  }
  const requiredNames = Array.isArray(schema.required) ? schema.required.filter(isNonEmptyString) : []
  return Object.entries(schema.properties as Record<string, unknown>).map(([name, property]) =>
    toField(name, property, requiredNames.includes(name)))
}

function toField(name: string, property: unknown, required: boolean): SchemaField {
  const record = (property ?? {}) as Record<string, unknown>
  return {
    name,
    type: toFieldType(record),
    required,
    description: typeof record.description === 'string' ? record.description : '',
  }
}

function toFieldType(property: Record<string, unknown>): SchemaFieldType {
  if (property.type === 'string') {
    return 'string'
  }
  if (property.type === 'number' || property.type === 'integer') {
    return 'number'
  }
  if (property.type === 'boolean') {
    return 'boolean'
  }
  if (property.type === 'array' && arrayItemsAreStrings(property.items)) {
    return 'array'
  }
  return 'unsupported'
}

function arrayItemsAreStrings(items: unknown): boolean {
  if (items === null || typeof items !== 'object') {
    return false
  }
  return (items as { type?: unknown }).type === 'string'
}

function isNonEmptyString(value: unknown): value is string {
  return typeof value === 'string' && value !== ''
}

export function buildInitialValues(fields: SchemaField[]): Record<string, unknown> {
  const values: Record<string, unknown> = {}
  for (const field of fields) {
    values[field.name] = initialValueOf(field)
  }
  return values
}

function initialValueOf(field: SchemaField): unknown {
  if (field.type === 'string') {
    return ''
  }
  if (field.type === 'number') {
    return null
  }
  if (field.type === 'array') {
    return []
  }
  return false
}

export function formValuesToArgs(fields: SchemaField[], values: Record<string, unknown>): Record<string, unknown> {
  const args: Record<string, unknown> = {}
  for (const field of fields) {
    const value = values[field.name]
    if (field.type === 'unsupported' || !isMeaningfulValue(field.type, value)) {
      continue
    }
    args[field.name] = field.type === 'string' ? String(value).trim() : value
  }
  return args
}

/**
 * 组参规则（自定细节，报告已列）：字符串去空白后非空才带；数字 0 也带；
 * 布尔只带 true（Switch 关=未设置）；数组非空才带；unsupported 不带。
 */
function isMeaningfulValue(type: SchemaFieldType, value: unknown): boolean {
  if (value === undefined || value === null) {
    return false
  }
  if (type === 'number') {
    return typeof value === 'number' && Number.isFinite(value)
  }
  if (type === 'boolean') {
    return value === true
  }
  if (type === 'array') {
    return Array.isArray(value) && value.length > 0
  }
  return String(value).trim() !== ''
}
