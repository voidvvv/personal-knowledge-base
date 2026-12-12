// @vitest-environment node
import { describe, expect, it } from 'vitest'
import {
  configFromEnv,
  normalizeLoginPassword,
  resolveLoginPassword,
} from './config.ts'
import { TEST_PASSWORD, TEST_SECRET } from './test-helpers.ts'

const BASE_ENV = {
  SESSION_SECRET: TEST_SECRET,
  PKB_UPSTREAM_PASSWORD: TEST_PASSWORD,
} as const

describe('服务端配置：独立登录口令', () => {
  it('未设置 PKB_LOGIN_PASSWORD 时回退上游口令', () => {
    const config = configFromEnv(BASE_ENV)
    expect(config.loginPassword).toBe(TEST_PASSWORD)
    expect(config.upstreamPassword).toBe(TEST_PASSWORD)
  })

  it('设置 PKB_LOGIN_PASSWORD 时优先使用，且不改写代理使用的上游口令', () => {
    const config = configFromEnv({ ...BASE_ENV, PKB_LOGIN_PASSWORD: '  mobile-pass  ' })
    expect(config.loginPassword).toBe('mobile-pass')
    expect(config.upstreamPassword).toBe(TEST_PASSWORD)
  })

  it('空白值不会成为登录口令：有上游口令时回退，没有时 fail closed', () => {
    for (const blank of ['', '   ', '\t\r\n']) {
      expect(configFromEnv({ ...BASE_ENV, PKB_LOGIN_PASSWORD: blank }).loginPassword).toBe(
        TEST_PASSWORD,
      )
      expect(
        configFromEnv({ SESSION_SECRET: TEST_SECRET, PKB_LOGIN_PASSWORD: blank }).loginPassword,
      ).toBeNull()
    }
  })

  it('上游口令仅空白时也不作为登录口令', () => {
    const config = configFromEnv({ SESSION_SECRET: TEST_SECRET, PKB_UPSTREAM_PASSWORD: '   ' })
    expect(config.upstreamPassword).toBe('   ')
    expect(config.loginPassword).toBeNull()
  })
})

describe('独立登录口令解析', () => {
  it('忽略首尾空白，空值视为未设置', () => {
    expect(normalizeLoginPassword(undefined)).toBeNull()
    expect(normalizeLoginPassword('')).toBeNull()
    expect(normalizeLoginPassword('   ')).toBeNull()
    expect(normalizeLoginPassword('  abc  ')).toBe('abc')
  })

  it('无有效独立口令时回退非空上游口令，否则返回 null', () => {
    expect(resolveLoginPassword(undefined, 'upstream')).toBe('upstream')
    expect(resolveLoginPassword('   ', 'upstream')).toBe('upstream')
    expect(resolveLoginPassword(undefined, null)).toBeNull()
    expect(resolveLoginPassword('   ', null)).toBeNull()
    expect(resolveLoginPassword('login', 'upstream')).toBe('login')
  })
})
