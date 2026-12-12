import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { clearPrivateClientState } from './cleanup'

describe('退出登录清理浏览器侧数据', () => {
  beforeEach(() => {
    window.localStorage.clear()
    window.sessionStorage.clear()
  })

  afterEach(() => {
    vi.unstubAllGlobals()
  })

  it('只清本应用 kb.* 键，保留主题与其他应用的存储', async () => {
    window.localStorage.setItem('kb.theme', 'dark')
    window.localStorage.setItem('kb.memoDraft', '私有草稿')
    window.localStorage.setItem('kb.mcpAdmin.lastAddress', 'localhost:8789')
    window.localStorage.setItem('other.app.token', '无关数据')
    window.sessionStorage.setItem('kb.temp', '临时')
    window.sessionStorage.setItem('other.app.temp', '无关会话')

    await clearPrivateClientState()

    expect(window.localStorage.getItem('kb.theme')).toBe('dark')
    expect(window.localStorage.getItem('kb.memoDraft')).toBeNull()
    expect(window.localStorage.getItem('kb.mcpAdmin.lastAddress')).toBeNull()
    expect(window.localStorage.getItem('other.app.token')).toBe('无关数据')
    expect(window.sessionStorage.getItem('kb.temp')).toBeNull()
    expect(window.sessionStorage.getItem('other.app.temp')).toBe('无关会话')
  })

  it('只删除 kb-/pkb- 前缀的 Cache Storage，保留无关缓存', async () => {
    const deleteCache = vi.fn(async () => true)
    vi.stubGlobal('caches', {
      keys: vi.fn(async () => ['kb-v1', 'pkb-images', 'unrelated-app-cache']),
      delete: deleteCache,
    })

    await clearPrivateClientState()

    expect(deleteCache).toHaveBeenCalledWith('kb-v1')
    expect(deleteCache).toHaveBeenCalledWith('pkb-images')
    expect(deleteCache).not.toHaveBeenCalledWith('unrelated-app-cache')
  })

  it('只注销根作用域 Service Worker，只删除 kb/pkb 前缀 IndexedDB', async () => {
    const rootUnregister = vi.fn(async () => true)
    const otherUnregister = vi.fn(async () => true)
    Object.defineProperty(navigator, 'serviceWorker', {
      configurable: true,
      value: {
        getRegistrations: vi.fn(async () => [
          { scope: new URL('/', window.location.origin).href, unregister: rootUnregister },
          { scope: new URL('/other/', window.location.origin).href, unregister: otherUnregister },
        ]),
      },
    })
    const deleteDatabase = vi.fn()
    Object.defineProperty(window, 'indexedDB', {
      configurable: true,
      value: {
        databases: vi.fn(async () => [
          { name: 'kb-cache' },
          { name: 'pkb-images' },
          { name: 'other-db' },
        ]),
        deleteDatabase,
      },
    })

    await clearPrivateClientState()

    expect(rootUnregister).toHaveBeenCalledTimes(1)
    expect(otherUnregister).not.toHaveBeenCalled()
    expect(deleteDatabase).toHaveBeenCalledWith('kb-cache')
    expect(deleteDatabase).toHaveBeenCalledWith('pkb-images')
    expect(deleteDatabase).not.toHaveBeenCalledWith('other-db')
  })

  it('存储 API 不可用时静默完成', async () => {
    vi.stubGlobal('caches', undefined)
    Object.defineProperty(navigator, 'serviceWorker', { configurable: true, value: undefined })
    Object.defineProperty(window, 'indexedDB', { configurable: true, value: undefined })

    await expect(clearPrivateClientState()).resolves.toBeUndefined()
  })
})
