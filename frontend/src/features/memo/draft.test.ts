import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import {
  clearMemoDraft,
  EMPTY_MEMO_DRAFT,
  hasMemoDraftContent,
  isMemoDraftEmpty,
  MEMO_DRAFT_STORAGE_KEY,
  readMemoDraft,
  writeMemoDraft,
} from './draft'

beforeEach(() => {
  localStorage.clear()
})

afterEach(() => {
  localStorage.clear()
  vi.restoreAllMocks()
})

describe('memo draft (FR-K12 / 19.7 D68)', () => {
  it('write_then_read_roundTripsAllFields', () => {
    writeMemoDraft({
      content: '供应商 A 换联系人',
      categoryId: 'cat-1',
      validFrom: '2026-12-01',
      validUntil: '2026-12-31',
      occurredAt: '2026-12-02',
    })
    expect(readMemoDraft()).toEqual({
      content: '供应商 A 换联系人',
      categoryId: 'cat-1',
      validFrom: '2026-12-01',
      validUntil: '2026-12-31',
      occurredAt: '2026-12-02',
    })
  })

  it('clear_removesTheOnlyKey', () => {
    writeMemoDraft({ ...EMPTY_MEMO_DRAFT, content: '草稿' })
    expect(localStorage.getItem(MEMO_DRAFT_STORAGE_KEY)).not.toBeNull()
    clearMemoDraft()
    expect(localStorage.getItem(MEMO_DRAFT_STORAGE_KEY)).toBeNull()
    expect(readMemoDraft()).toBeNull()
  })

  it('read_badJsonOrNonObject_returnsNull', () => {
    localStorage.setItem(MEMO_DRAFT_STORAGE_KEY, '{not json')
    expect(readMemoDraft()).toBeNull()
    localStorage.setItem(MEMO_DRAFT_STORAGE_KEY, '[1,2]')
    expect(readMemoDraft()).toBeNull()
    localStorage.setItem(MEMO_DRAFT_STORAGE_KEY, 'null')
    expect(readMemoDraft()).toBeNull()
  })

  it('read_fillsMissingOrWrongTypesWithEmptyValues', () => {
    localStorage.setItem(MEMO_DRAFT_STORAGE_KEY, JSON.stringify({ content: '只有正文', occurredAt: 5 }))
    expect(readMemoDraft()).toEqual({
      content: '只有正文',
      categoryId: null,
      validFrom: '',
      validUntil: '',
      occurredAt: '',
    })
  })

  it('hasContent_ignoresACategoryOnlyDraft', () => {
    expect(hasMemoDraftContent({ ...EMPTY_MEMO_DRAFT, categoryId: 'cat-1' })).toBe(false)
    expect(hasMemoDraftContent({ ...EMPTY_MEMO_DRAFT, content: '  ' })).toBe(false)
    expect(hasMemoDraftContent({ ...EMPTY_MEMO_DRAFT, occurredAt: '2026-12-02' })).toBe(true)
  })

  it('isEmpty_onlyWhenEveryFieldIsBlank', () => {
    expect(isMemoDraftEmpty(EMPTY_MEMO_DRAFT)).toBe(true)
    expect(isMemoDraftEmpty({ ...EMPTY_MEMO_DRAFT, categoryId: 'cat-1' })).toBe(false)
    expect(isMemoDraftEmpty({ ...EMPTY_MEMO_DRAFT, content: 'x' })).toBe(false)
  })

  it('storageFailures_doNotThrow', () => {
    vi.spyOn(Storage.prototype, 'getItem').mockImplementation(() => { throw new Error('denied') })
    vi.spyOn(Storage.prototype, 'setItem').mockImplementation(() => { throw new Error('denied') })
    vi.spyOn(Storage.prototype, 'removeItem').mockImplementation(() => { throw new Error('denied') })
    expect(readMemoDraft()).toBeNull()
    expect(() => writeMemoDraft(EMPTY_MEMO_DRAFT)).not.toThrow()
    expect(() => clearMemoDraft()).not.toThrow()
  })
})
