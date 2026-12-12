/**
 * 退出/会话失效时清理本应用自己的浏览器侧数据。
 *
 * 只处理 kb.* 命名空间与 kb-/pkb- 前缀的 Cache Storage / IndexedDB，
 * 不调用 localStorage.clear()/sessionStorage.clear()，避免误删同一 origin 下
 * 其他应用的键。主题偏好（kb.theme）不属于隐私数据，保留以免退出后闪变。
 * 会话 Cookie 是 HttpOnly，前端读不到也删不掉，由服务端 Set-Cookie 清除。
 */
const THEME_KEY = 'kb.theme'
const APP_KEY_PREFIX = 'kb.'
const CACHE_PREFIXES = ['kb-', 'pkb-']
const DATABASE_PREFIXES = ['kb', 'pkb']

function hasPrefix(value: string, prefixes: readonly string[]): boolean {
  return prefixes.some((prefix) => value.startsWith(prefix))
}

export async function clearPrivateClientState(): Promise<void> {
  try {
    const keys = Object.keys(window.localStorage)
    for (const key of keys) {
      if (key.startsWith(APP_KEY_PREFIX) && key !== THEME_KEY) {
        window.localStorage.removeItem(key)
      }
    }
  } catch {
    // 隐私模式/禁用存储时忽略
  }

  try {
    const keys = Object.keys(window.sessionStorage)
    for (const key of keys) {
      if (key.startsWith(APP_KEY_PREFIX)) {
        window.sessionStorage.removeItem(key)
      }
    }
  } catch {
    // 同上
  }

  try {
    if (typeof caches !== 'undefined') {
      const keys = await caches.keys()
      await Promise.all(
        keys.filter((key) => hasPrefix(key, CACHE_PREFIXES)).map((key) => caches.delete(key)),
      )
    }
  } catch {
    // 不支持 Cache Storage 时忽略
  }

  try {
    if (typeof navigator !== 'undefined' && 'serviceWorker' in navigator) {
      const rootScope = new URL('/', window.location.origin).href
      const registrations = await navigator.serviceWorker.getRegistrations()
      await Promise.all(
        registrations
          .filter((registration) => registration.scope === rootScope)
          .map((registration) => registration.unregister()),
      )
    }
  } catch {
    // 不支持 Service Worker 时忽略
  }

  try {
    const factory = window.indexedDB as IDBFactory & {
      databases?: () => Promise<Array<{ name?: string }>>
    }
    if (factory !== undefined && typeof factory.databases === 'function') {
      const databases = await factory.databases()
      for (const database of databases) {
        if (typeof database.name === 'string' && hasPrefix(database.name, DATABASE_PREFIXES)) {
          window.indexedDB.deleteDatabase(database.name)
        }
      }
    }
  } catch {
    // 不支持 IndexedDB 时忽略
  }
}
