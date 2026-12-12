// @vitest-environment node
import { readdirSync } from 'node:fs'
import { join, relative, sep } from 'node:path'
import { describe, expect, it } from 'vitest'

/**
 * Pages Functions 路由结构守卫：
 * - functions/_lib 下的测试/辅助文件不会被 Pages 注册成入口；
 * - 除 _middleware.ts 外，可被外部访问的入口只有预期三个端点；
 * - 任何 .test.ts / test-helpers.ts 都必须位于 _lib 下。
 */
const FUNCTIONS_DIR = join(process.cwd(), 'functions')

function walk(directory: string): string[] {
  const files: string[] = []
  for (const entry of readdirSync(directory, { withFileTypes: true })) {
    const full = join(directory, entry.name)
    if (entry.isDirectory()) files.push(...walk(full))
    else files.push(relative(FUNCTIONS_DIR, full).split(sep).join('/'))
  }
  return files
}

describe('Pages Functions 目录结构', () => {
  const files = walk(FUNCTIONS_DIR)

  it('对外路由只有登录端点、API 404 与私有代理（外加 _middleware）', () => {
    const exposed = files.filter((file) => !file.startsWith('_lib/') && file !== '_middleware.ts')
    expect(exposed.sort()).toEqual([
      'api/[[path]].ts',
      'api/session.ts',
      'personal-kb/[[path]].ts',
    ])
  })

  it('测试与辅助文件全部位于 _lib 下，不会被注册成路由', () => {
    const testFiles = files.filter(
      (file) => file.includes('.test.') || file.endsWith('test-helpers.ts'),
    )
    expect(testFiles.length).toBeGreaterThan(0)
    for (const file of testFiles) {
      expect(file.startsWith('_lib/'), file).toBe(true)
    }
  })
})
