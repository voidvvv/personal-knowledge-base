import { describe, expect, it } from 'vitest'
import { XMarkdown } from '@ant-design/x-markdown'
import Latex from '@ant-design/x-markdown/plugins/Latex'
import { renderWithProviders } from '@/test/utils'

/**
 * katex 0.18.2 override（pnpm-workspace.yaml）公式渲染回归：
 * @ant-design/x-markdown 的 Latex 插件是依赖树里唯一的 katex 消费方，
 * 这里按其官方用法（config.extensions）渲染行内与块级公式，
 * 断言 katex 0.18.2 下公式正常产出 KaTeX 标记。
 */
describe('katex override 公式渲染回归', () => {
  it('inlineAndBlockFormulas_renderKatexMarkup', () => {
    const { container } = renderWithProviders(
      <XMarkdown
        config={{ extensions: Latex() }}
        content={'行内公式 $E=mc^2$ 与块级公式：\n\n$$\n\\int_0^1 x^2 dx\n$$\n'}
      />,
    )
    const inline = container.querySelector('.katex')
    expect(inline).not.toBeNull()
    expect(inline?.textContent).toContain('E=mc2')
    expect(container.querySelector('.katex-display')).not.toBeNull()
    expect(container.textContent).toContain('行内公式')
  })
})
