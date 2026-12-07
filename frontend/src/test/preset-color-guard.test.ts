import { readdirSync, readFileSync } from 'node:fs'
import { join } from 'node:path'
import { describe, expect, it } from 'vitest'

/**
 * M5B 评审 M1 的防回归门禁：antd Tag 的预设色板（color='success' 等）不随主题令牌，
 * 明亮主题下对比度实测低至 2.21（WCAG AA 4.5 线的约一半）。生产代码已全部改用
 * SoftBadge 令牌软底胶囊（b5dbf39 同类改法），本用例锁住「生产代码不再使用 antd Tag」——
 * 没有 Tag 就没有预设色板入口。src/pages/dev（样式对照页，仅 DEV 路由注册）与测试文件豁免。
 */
describe('预设色板防回归（M5B 评审 M1）', () => {
  const SRC_ROOT = join(process.cwd(), 'src')
  const FORBIDDEN = [/<Tag[\s/>]/, /import\s*\{[^}]*\bTag\b[^}]*\}\s*from\s*['"]antd['"]/]
  const EXEMPT = [/[/\\]pages[/\\]dev[/\\]/, /\.test\./, /[/\\]test[/\\]/]

  it('production_src_never_usesAntdTag', () => {
    const offenders: string[] = []
    for (const file of listTsFiles(SRC_ROOT)) {
      const relative = file.slice(SRC_ROOT.length)
      if (EXEMPT.some((pattern) => pattern.test(relative))) {
        continue
      }
      const content = readFileSync(file, 'utf-8')
      for (const pattern of FORBIDDEN) {
        if (pattern.test(content)) {
          offenders.push(relative + ' 命中 /' + pattern.source + '/（改用 SoftBadge 令牌软底胶囊）')
          break
        }
      }
    }
    expect(offenders).toEqual([])
  })
})

function listTsFiles(root: string): string[] {
  const out: string[] = []
  for (const entry of readdirSync(root, { recursive: true })) {
    const name = entry.toString()
    if (name.endsWith('.tsx') || name.endsWith('.ts')) {
      out.push(join(root, name))
    }
  }
  return out
}
