import { readFileSync } from 'node:fs'
import { describe, expect, it } from 'vitest'
import { DESIGN_TOKENS } from './tokens'

/** tokens.css 与 tokens.ts 必须一致（antd 与 Tailwind 共用同一组值）。 */
describe('design tokens', () => {
  it('cssVariables_matchTsConstants', () => {
    const css = readFileSync('src/styles/tokens.css', 'utf-8')
    for (const value of Object.values(DESIGN_TOKENS)) {
      expect(css).toContain(value)
    }
  })
})
