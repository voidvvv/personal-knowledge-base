import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import {
  clearMemoDraft,
  EMPTY_MEMO_DRAFT,
  hasMemoDraftContent,
  isMemoDraftEmpty,
  MAX_MEMO_DRAFT_IMAGES,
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
      images: [{ name: 'card.jpg', type: 'image/jpeg', size: 128, lastModified: 1_760_000_000_000 }],
    })
    expect(readMemoDraft()).toEqual({
      content: '供应商 A 换联系人',
      categoryId: 'cat-1',
      validFrom: '2026-12-01',
      validUntil: '2026-12-31',
      occurredAt: '2026-12-02',
      images: [{ name: 'card.jpg', type: 'image/jpeg', size: 128, lastModified: 1_760_000_000_000 }],
    })
  })

  it('imageRefs_areMetadataOnly_neverBytes', () => {
    writeMemoDraft({
      ...EMPTY_MEMO_DRAFT,
      images: [{ name: 'card.jpg', type: 'image/jpeg', size: 128, lastModified: 1_760_000_000_000 }],
    })
    const raw = JSON.parse(localStorage.getItem(MEMO_DRAFT_STORAGE_KEY) ?? '{}') as {
      images?: Array<Record<string, unknown>>
    }
    expect(Object.keys(raw.images?.[0] ?? {}).sort()).toEqual(['lastModified', 'name', 'size', 'type'])
    expect(raw.images?.[0]).not.toHaveProperty('data')
    expect(raw.images?.[0]).not.toHaveProperty('content')
    expect(raw.images?.[0]).not.toHaveProperty('bytes')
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
      images: [],
    })
  })

  it('read_filtersBadImageRefsAndCapsAtNine', () => {
    const good = { name: 'a.jpg', type: 'image/jpeg', size: 1, lastModified: 1 }
    localStorage.setItem(MEMO_DRAFT_STORAGE_KEY, JSON.stringify({
      content: '',
      images: [
        good,
        null,
        'bad',
        { name: '', type: 'image/jpeg', size: 1, lastModified: 1 },
        { name: 'b.jpg', type: 9, size: 'x', lastModified: -1 },
        ...Array.from({ length: 12 }, (_item, index) => ({ ...good, name: `many-${String(index)}.jpg` })),
      ],
    }))
    const draft = readMemoDraft()
    expect(draft?.images).toHaveLength(MAX_MEMO_DRAFT_IMAGES)
    expect(draft?.images[0]).toEqual(good)
    expect(draft?.images[1]).toEqual({
      name: 'b.jpg', type: '', size: 0, lastModified: 0,
    })
  })

  it('hasContent_ignoresACategoryOnlyDraft_butCountsImageRefs', () => {
    expect(hasMemoDraftContent({ ...EMPTY_MEMO_DRAFT, categoryId: 'cat-1' })).toBe(false)
    expect(hasMemoDraftContent({ ...EMPTY_MEMO_DRAFT, content: '  ' })).toBe(false)
    expect(hasMemoDraftContent({ ...EMPTY_MEMO_DRAFT, occurredAt: '2026-12-02' })).toBe(true)
    expect(hasMemoDraftContent({
      ...EMPTY_MEMO_DRAFT,
      images: [{ name: 'a.jpg', type: 'image/jpeg', size: 1, lastModified: 1 }],
    })).toBe(true)
  })

  it('isEmpty_onlyWhenEveryFieldIsBlank', () => {
    expect(isMemoDraftEmpty(EMPTY_MEMO_DRAFT)).toBe(true)
    expect(isMemoDraftEmpty({ ...EMPTY_MEMO_DRAFT, categoryId: 'cat-1' })).toBe(false)
    expect(isMemoDraftEmpty({ ...EMPTY_MEMO_DRAFT, content: 'x' })).toBe(false)
    expect(isMemoDraftEmpty({
      ...EMPTY_MEMO_DRAFT,
      images: [{ name: 'a.jpg', type: 'image/jpeg', size: 1, lastModified: 1 }],
    })).toBe(false)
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
