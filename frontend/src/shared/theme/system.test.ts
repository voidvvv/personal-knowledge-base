import { describe, expect, it, vi } from 'vitest'
import { subscribeToSystemTheme, systemPrefersDark } from './system'

/**
 * 系统深浅色订阅：matchMedia 的最小桩，可手工派发 change 事件，
 * 并记录 add/removeEventListener 调用供断言（切出 system 必须移除监听）。
 */
function installMatchMediaStub(initialMatches: boolean) {
  const listeners = new Set<(event: { matches: boolean }) => void>()
  const added: string[] = []
  const removed: string[] = []
  const mql = {
    matches: initialMatches,
    addEventListener: (_type: string, listener: (event: { matches: boolean }) => void) => {
      added.push(_type)
      listeners.add(listener)
    },
    removeEventListener: (_type: string, listener: (event: { matches: boolean }) => void) => {
      removed.push(_type)
      listeners.delete(listener)
    },
    dispatch(matches: boolean) {
      for (const listener of [...listeners]) {
        listener({ matches })
      }
    },
  }
  vi.stubGlobal('matchMedia', vi.fn().mockReturnValue(mql))
  return { mql, added, removed, dispatch: (matches: boolean) => mql.dispatch(matches) }
}

/** system 模块：读系统偏好 + 订阅变化（返回退订函数）。 */
describe('system theme subscription', () => {
  it('systemPrefersDark_readsMatchesFlag', () => {
    installMatchMediaStub(true)
    expect(systemPrefersDark()).toBe(true)
    installMatchMediaStub(false)
    expect(systemPrefersDark()).toBe(false)
  })

  it('subscribe_returnsUnsubscribe_andRemovesListener', () => {
    const stub = installMatchMediaStub(false)
    const seen: boolean[] = []
    const unsubscribe = subscribeToSystemTheme((isDark) => seen.push(isDark))
    expect(stub.added).toEqual(['change'])

    stub.dispatch(true)
    stub.dispatch(false)
    expect(seen).toEqual([true, false])

    unsubscribe()
    expect(stub.removed).toEqual(['change'])
    stub.dispatch(true)
    expect(seen).toEqual([true, false])
  })

  it('subscribe_passesLatestMatchesFlag', () => {
    const stub = installMatchMediaStub(true)
    let latest = false
    const unsubscribe = subscribeToSystemTheme((isDark) => {
      latest = isDark
    })
    stub.dispatch(false)
    expect(latest).toBe(false)
    unsubscribe()
  })
})
