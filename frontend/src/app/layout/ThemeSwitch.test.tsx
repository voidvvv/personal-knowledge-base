import { render, screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it } from 'vitest'
import { useThemeStore } from '@/stores/themeStore'
import { ThemeSwitch } from './ThemeSwitch'

/** 三态切换控件（16.13）：三态可见、反映当前模式、点击切换并持久化。 */
describe('ThemeSwitch', () => {
  beforeEach(() => {
    window.localStorage.clear()
    useThemeStore.setState({ mode: 'system' })
  })

  it('rendersThreeModes', () => {
    render(<ThemeSwitch />)
    expect(screen.getByRole('radio', { name: /明亮/ })).toBeInTheDocument()
    expect(screen.getByRole('radio', { name: /黑暗/ })).toBeInTheDocument()
    expect(screen.getByRole('radio', { name: /跟随系统/ })).toBeInTheDocument()
  })

  it('reflectsCurrentStoreMode', () => {
    useThemeStore.setState({ mode: 'dark' })
    render(<ThemeSwitch />)
    expect(screen.getByRole('radio', { name: /黑暗/ })).toBeChecked()
  })

  it('clickingLightSwitchesAndPersists', async () => {
    const user = userEvent.setup()
    render(<ThemeSwitch />)
    // 胶囊输入 radio 本身 pointer-events:none（视觉隐藏），点击其标签文本触发。
    await user.click(screen.getByText('明亮'))
    expect(useThemeStore.getState().mode).toBe('light')
    expect(window.localStorage.getItem('kb.theme')).toBe('light')
  })

  it('clickingSystemSwitchesAndPersists', async () => {
    const user = userEvent.setup()
    useThemeStore.setState({ mode: 'dark' })
    render(<ThemeSwitch />)
    await user.click(screen.getByText('跟随系统'))
    expect(useThemeStore.getState().mode).toBe('system')
    expect(window.localStorage.getItem('kb.theme')).toBe('system')
  })

  /** 窄屏顶栏紧凑形态（19.4）：只显图标，可访问名保持三态全名，切换行为不变。 */
  it('compact_keepsAccessibleNames_andSwitching', async () => {
    const user = userEvent.setup()
    render(<ThemeSwitch compact />)
    // 视觉文本不再渲染（kb-theme-option-text 不在紧凑形态出现）。
    expect(document.querySelector('.kb-theme-option-text')).toBeNull()
    // 读屏隐藏文本在 DOM 里，radio 可访问名保持全名。
    expect(screen.getByRole('radio', { name: /明亮/ })).toBeInTheDocument()
    expect(screen.getByRole('radio', { name: /黑暗/ })).toBeInTheDocument()
    expect(screen.getByRole('radio', { name: /跟随系统/ })).toBeInTheDocument()
    // 切换行为不变。
    await user.click(screen.getByText('黑暗'))
    expect(useThemeStore.getState().mode).toBe('dark')
    expect(window.localStorage.getItem('kb.theme')).toBe('dark')
  })
})