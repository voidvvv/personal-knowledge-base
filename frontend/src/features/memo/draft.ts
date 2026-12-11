/**
 * 02·19.7 第 4 项（D68 / FR-K12）：本地草稿只存在本设备的本机 localStorage，
 * 键固定为 `kb.memoDraft`；不上传、不同步、不进任何接口。
 *
 * 草稿只存正文与可选项文本（生效时间、有效期至、发生日期、所属知识库）。
 * 图片按 19.7 仍是「本地图片引用」的预留位：当前表单的图片是内存里的 File，
 * 关页面即丢；没发出去时正文与可选项照旧保留，联网后由老板手动点保存。
 */

export const MEMO_DRAFT_STORAGE_KEY = 'kb.memoDraft'

export interface MemoDraft {
  content: string
  categoryId: string | null
  validFrom: string
  validUntil: string
  occurredAt: string
}

export const EMPTY_MEMO_DRAFT: MemoDraft = {
  content: '',
  categoryId: null,
  validFrom: '',
  validUntil: '',
  occurredAt: '',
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

/**
 * 读取草稿。内容不是合法 JSON、不是对象或字段类型不对时一律返回 null；
 * 缺字段按空串 / null 补齐，旧版本草稿也能读。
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
  }
}

/** 草稿是否有值得恢复的内容；只选了知识库不算。 */
export function hasMemoDraftContent(draft: MemoDraft): boolean {
  return draft.content.trim() !== ''
    || draft.validFrom.trim() !== ''
    || draft.validUntil.trim() !== ''
    || draft.occurredAt.trim() !== ''
}

/** 所有字段都空：不写 localStorage，顺手把旧键清掉。 */
export function isMemoDraftEmpty(draft: MemoDraft): boolean {
  return draft.content === ''
    && draft.categoryId === null
    && draft.validFrom === ''
    && draft.validUntil === ''
    && draft.occurredAt === ''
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
