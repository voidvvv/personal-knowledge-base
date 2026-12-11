/**
 * 02·19.7 第 4 项（D68 / FR-K12）：本地草稿只存在本设备的本机 localStorage，
 * 键固定为 `kb.memoDraft`；不上传、不同步、不进任何接口。
 *
 * 草稿存正文、可选项与「本地图片引用」。图片引用只记文件元数据（名称、类型、大小、
 * 修改时间），**不存图片字节、不存 Blob、不走 IndexedDB**——localStorage 写不下照片，
 * 文档也写的是「图片引用为辅」。浏览器不允许页面重开后拿回 File，所以重开时这些引用
 * 只用于提示「原先选了哪几张、需重新选择」，不会伪造出可保存的图片。
 *
 * 只有一份草稿（新建区只有一个）：单键、后写覆盖先写；没有时间过期清理，
 * 只在保存成功、手工清空或所有字段为空时删键。损坏/旧版草稿按空字段归一化。
 */

export const MEMO_DRAFT_STORAGE_KEY = 'kb.memoDraft'

/** 02·20.5：单条备忘最多 9 张图片；草稿引用同样封顶，不扩大保留范围。 */
export const MAX_MEMO_DRAFT_IMAGES = 9

/** 本地图片引用（仅元数据，不是可上传的 File/Blob）。 */
export interface MemoDraftImageRef {
  name: string
  type: string
  size: number
  lastModified: number
}

export interface MemoDraft {
  content: string
  categoryId: string | null
  validFrom: string
  validUntil: string
  occurredAt: string
  images: MemoDraftImageRef[]
}

export const EMPTY_MEMO_DRAFT: MemoDraft = {
  content: '',
  categoryId: null,
  validFrom: '',
  validUntil: '',
  occurredAt: '',
  images: [],
}


/** 读 localStorage 可能被浏览器设置禁用（隐私模式、配额），一律按「没有草稿」处理。 */
function draftStorage(): Storage | null {
  try {
    return typeof window === 'undefined' ? null : window.localStorage
  } catch {
    return null
  }
}

function asText(value: unknown): string {
  return typeof value === 'string' ? value : ''
}

function asImageRefs(value: unknown): MemoDraftImageRef[] {
  if (!Array.isArray(value)) {
    return []
  }
  const refs: MemoDraftImageRef[] = []
  for (const item of value) {
    if (refs.length >= MAX_MEMO_DRAFT_IMAGES) {
      break
    }
    if (item === null || typeof item !== 'object' || Array.isArray(item)) {
      continue
    }
    const record = item as Record<string, unknown>
    const name = asText(record.name)
    const type = asText(record.type)
    const size = typeof record.size === 'number' && Number.isFinite(record.size) && record.size >= 0
      ? record.size : 0
    const lastModified = typeof record.lastModified === 'number'
      && Number.isFinite(record.lastModified) && record.lastModified >= 0
      ? record.lastModified : 0
    if (name === '') {
      continue
    }
    refs.push({ name, type, size, lastModified })
  }
  return refs
}

/**
 * 读取草稿。内容不是合法 JSON、不是对象或字段类型不对时一律返回 null；
 * 缺字段按空串 / null / 空数组补齐，旧版（没有 images 的）草稿也能读。
 */
export function readMemoDraft(): MemoDraft | null {
  const storage = draftStorage()
  if (storage === null) {
    return null
  }
  let raw: string | null
  try {
    raw = storage.getItem(MEMO_DRAFT_STORAGE_KEY)
  } catch {
    return null
  }
  if (raw === null || raw.trim() === '') {
    return null
  }
  let parsed: unknown
  try {
    parsed = JSON.parse(raw)
  } catch {
    return null
  }
  if (parsed === null || typeof parsed !== 'object' || Array.isArray(parsed)) {
    return null
  }
  const record = parsed as Record<string, unknown>
  return {
    content: asText(record.content),
    categoryId: typeof record.categoryId === 'string' && record.categoryId !== '' ? record.categoryId : null,
    validFrom: asText(record.validFrom),
    validUntil: asText(record.validUntil),
    occurredAt: asText(record.occurredAt),
    images: asImageRefs(record.images),
  }
}

/** 草稿是否有值得恢复的内容；只选了知识库不算（图片引用算）。 */
export function hasMemoDraftContent(draft: MemoDraft): boolean {
  return draft.content.trim() !== ''
    || draft.validFrom.trim() !== ''
    || draft.validUntil.trim() !== ''
    || draft.occurredAt.trim() !== ''
    || draft.images.length > 0
}

/** 所有字段都空：不写 localStorage，顺手把旧键清掉。 */
export function isMemoDraftEmpty(draft: MemoDraft): boolean {
  return draft.content === ''
    && draft.categoryId === null
    && draft.validFrom === ''
    && draft.validUntil === ''
    && draft.occurredAt === ''
    && draft.images.length === 0
}

export function writeMemoDraft(draft: MemoDraft): void {
  const storage = draftStorage()
  if (storage === null) {
    return
  }
  try {
    storage.setItem(MEMO_DRAFT_STORAGE_KEY, JSON.stringify(draft))
  } catch {
    // 配额满或被禁用：草稿写不进去不能让保存流程崩掉。
  }
}

export function clearMemoDraft(): void {
  const storage = draftStorage()
  if (storage === null) {
    return
  }
  try {
    storage.removeItem(MEMO_DRAFT_STORAGE_KEY)
  } catch {
    // 同上，清不掉不阻塞保存成功后的收尾。
  }
}
