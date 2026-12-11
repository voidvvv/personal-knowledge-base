import { describe, expect, it, vi } from 'vitest'
import {
  assertSafeE2eDbName,
  FORBIDDEN_E2E_DB_NAMES,
  runGuardedDbCommand,
  UnsafeE2eDatabaseError,
} from '../../e2e/db-guard'

describe('e2e db guard（无 DB 回归）', () => {
  it('缺省/空白 KB_E2E_DB_NAME 在 Docker 前拒绝', () => {
    expect(() => assertSafeE2eDbName(undefined)).toThrow(UnsafeE2eDatabaseError)
    expect(() => assertSafeE2eDbName(null)).toThrow(/KB_E2E_DB_NAME 未设置/)
    expect(() => assertSafeE2eDbName('')).toThrow(/KB_E2E_DB_NAME 未设置/)
    expect(() => assertSafeE2eDbName('   ')).toThrow(/KB_E2E_DB_NAME 未设置/)
  })

  it('共享验收库（含大小写/空白变体）一律拒绝', () => {
    for (const forbidden of FORBIDDEN_E2E_DB_NAMES) {
      expect(() => assertSafeE2eDbName(forbidden)).toThrow(/共享\/验收库/)
      expect(() => assertSafeE2eDbName(`  ${forbidden.toUpperCase()}  `)).toThrow(/共享\/验收库/)
    }
  })

  it('专用测试库名通过并去除首尾空白', () => {
    expect(assertSafeE2eDbName('  knowledge_base_review_m4c_demo  ')).toBe('knowledge_base_review_m4c_demo')
  })

  it('闸门拒绝时真实 runner 零调用', () => {
    const run = vi.fn()
    expect(() => runGuardedDbCommand(undefined, run)).toThrow(UnsafeE2eDatabaseError)
    expect(run).not.toHaveBeenCalled()
    expect(() => runGuardedDbCommand('knowledge_base_dev', run)).toThrow(UnsafeE2eDatabaseError)
    expect(run).not.toHaveBeenCalled()
  })

  it('闸门通过后才调用 runner', () => {
    const run = vi.fn()
    runGuardedDbCommand('knowledge_base_review_m4c_demo', run)
    expect(run).toHaveBeenCalledTimes(1)
  })
})
