import { describe, expect, it } from 'vitest'
import { buildInitialValues, formValuesToArgs, toSchemaFields } from './schemaForm'

/** 16.12 试调表单映射：入参 schema → 字段描述符 → 表单初值 → 调用参数。 */
describe('toSchemaFields', () => {
  it('mapsSearchSchema_stringNumberRequired', () => {
    const fields = toSchemaFields({
      type: 'object',
      properties: {
        question: { type: 'string', description: '用户的原始问题' },
        limit: { type: 'integer', description: '返回条数上限' },
      },
      required: ['question'],
    })
    expect(fields).toEqual([
      { name: 'question', type: 'string', required: true, description: '用户的原始问题' },
      { name: 'limit', type: 'number', required: false, description: '返回条数上限' },
    ])
  })

  it('mapsArrayOfStrings', () => {
    const fields = toSchemaFields({
      type: 'object',
      properties: {
        knowledgeBaseIds: { type: 'array', items: { type: 'string' }, description: '库 id 列表' },
      },
      required: ['knowledgeBaseIds'],
    })
    expect(fields).toEqual([
      { name: 'knowledgeBaseIds', type: 'array', required: true, description: '库 id 列表' },
    ])
  })

  it('mapsBoolean_andUnsupportedType', () => {
    const fields = toSchemaFields({
      type: 'object',
      properties: {
        flag: { type: 'boolean' },
        weird: { anyOf: [{ type: 'string' }, { type: 'null' }] },
      },
    })
    expect(fields).toEqual([
      { name: 'flag', type: 'boolean', required: false, description: '' },
      { name: 'weird', type: 'unsupported', required: false, description: '' },
    ])
  })

  it('emptySchema_returnsNoFields', () => {
    expect(toSchemaFields({ type: 'object' })).toEqual([])
    expect(toSchemaFields(undefined)).toEqual([])
    expect(toSchemaFields('not-an-object')).toEqual([])
  })
})

describe('buildInitialValues', () => {
  it('buildsEmptyStringNullAndArray', () => {
    const fields = [
      { name: 'question', type: 'string' as const, required: true, description: '' },
      { name: 'limit', type: 'number' as const, required: false, description: '' },
      { name: 'ids', type: 'array' as const, required: true, description: '' },
      { name: 'flag', type: 'boolean' as const, required: false, description: '' },
    ]
    expect(buildInitialValues(fields)).toEqual({
      question: '',
      limit: null,
      ids: [],
      flag: false,
    })
  })
})

describe('formValuesToArgs', () => {
  const FIELDS = [
    { name: 'question', type: 'string' as const, required: true, description: '' },
    { name: 'limit', type: 'number' as const, required: false, description: '' },
    { name: 'ids', type: 'array' as const, required: true, description: '' },
    { name: 'flag', type: 'boolean' as const, required: false, description: '' },
    { name: 'weird', type: 'unsupported' as const, required: false, description: '' },
  ]

  it('keepsFilledValues_trimsStrings_skipsEmptyOptionals_andUnsupported', () => {
    expect(formValuesToArgs(FIELDS, {
      question: '  会议室怎么订  ',
      limit: null,
      ids: ['id-1', 'id-2'],
      flag: false,
      weird: 'x',
    })).toEqual({ question: '会议室怎么订', ids: ['id-1', 'id-2'] })
  })

  it('keepsZeroNumber_andTrueBoolean', () => {
    expect(formValuesToArgs(FIELDS, {
      question: 'q',
      limit: 0,
      ids: [],
      flag: true,
    })).toEqual({ question: 'q', limit: 0, flag: true })
  })
})
