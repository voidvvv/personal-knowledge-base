import { afterEach, describe, expect, it, vi } from 'vitest'
import { generateId } from './generateId'

/** F1 修复的自测：三种环境形态下都能生成不重复的标识符。 */
describe('generateId', () => {
  afterEach(() => {
    vi.unstubAllGlobals()
  })

  it('secureContext_usesRandomUUID', () => {
    vi.stubGlobal('crypto', { randomUUID: () => 'fixed-uuid' })
    expect(generateId()).toBe('fixed-uuid')
  })

  it('lanHttp_fallsBackToGetRandomValues_uuidShapeAndUnique', () => {
    // 局域网 http 地址的形态：crypto 存在（getRandomValues 可用）但没有 randomUUID
    vi.stubGlobal('crypto', {
      getRandomValues: (arr: Uint8Array) => {
        for (let i = 0; i < arr.length; i += 1) {
          arr[i] = Math.floor(Math.random() * 256)
        }
        return arr
      },
    })
    const ids = new Set(Array.from({ length: 200 }, () => generateId()))
    expect(ids.size).toBe(200)
    const id = generateId()
    expect(id).toMatch(/^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/)
  })

  it('noCryptoAtAll_stillUnique', () => {
    vi.stubGlobal('crypto', undefined)
    const ids = new Set(Array.from({ length: 100 }, () => generateId()))
    expect(ids.size).toBe(100)
  })
})
