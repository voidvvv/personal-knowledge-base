import { readFileSync } from 'node:fs'
import { join } from 'node:path'
import { describe, expect, it } from 'vitest'

/**
 * 缺陷回归（2026-12-06 群反馈）：知识库测试页对话后切侧边栏菜单，菜单项消失。
 * 根因：@ant-design/x 与 antd 解析到两份 @ant-design/cssinjs（2.2.0 / 2.1.2），
 * 测试页卸载时其中一份实例的 token 清理（cleanTokenStyle → removeStyleTags）按共享
 * data-token-hash="css-var-*" 清扫 document，把布局菜单仍需要的 css-var <style> 一并移除。
 * 防回归手段：pnpm-workspace.yaml overrides 强制全仓单一 cssinjs 版本；
 * 本用例锁住 lockfile 的单一性——再出现两份实例直接红。
 */
describe('依赖单一性（防 cssinjs 双实例回归）', () => {
  it('antDesignCssinjs_resolvesToSingleVersion', () => {
    const lockfile = readFileSync(join(process.cwd(), 'pnpm-lock.yaml'), 'utf-8')
    const versions = new Set<string>()
    for (const match of lockfile.matchAll(/@ant-design\/cssinjs@(\d+\.\d+\.\d+)/g)) {
      versions.add(match[1])
    }
    expect(versions.size, `expected single cssinjs version, got: ${[...versions].join(', ')}`).toBe(1)
    // 意图显式化：overrides 里必须保留这条强制规则
    const workspace = readFileSync(join(process.cwd(), 'pnpm-workspace.yaml'), 'utf-8')
    expect(workspace).toMatch(/@ant-design\/cssinjs/)
  })
})
