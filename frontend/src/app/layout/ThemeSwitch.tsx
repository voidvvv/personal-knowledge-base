import { MonitorOutlined, MoonOutlined, SunOutlined } from '@ant-design/icons'
import { Segmented } from 'antd'
import { MESSAGES } from '@/i18n/zh-CN'
import { parseStoredThemeMode } from '@/shared/theme/types'
import { useThemeStore } from '@/stores/themeStore'
import type { ThemeMode } from '@/shared/theme/types'

/**
 * Top-bar tri-state theme switch (16.13 / mockup): light / dark / follow-system.
 * Pill-shaped track with a thumb block; the selected block gets the brand
 * gradient via a custom CSS class (antd tokens take solid colors only, per
 * 16.13.5 fallback rule). Icons are aria-hidden so option names stay clean.
 */

interface ThemeOption {
  readonly value: ThemeMode
  readonly label: string
  readonly icon: React.ReactNode
}

interface ThemeSwitchProps {
  /** 窄屏顶栏紧凑形态（19.4）：只显图标；文字换成视觉隐藏文本，可访问名保持三态全名。 */
  readonly compact?: boolean
}

const THEME_OPTIONS: readonly ThemeOption[] = [
  { value: 'light', label: MESSAGES.theme.light, icon: <SunOutlined /> },
  { value: 'dark', label: MESSAGES.theme.dark, icon: <MoonOutlined /> },
  { value: 'system', label: MESSAGES.theme.system, icon: <MonitorOutlined /> },
]

export function ThemeSwitch({ compact = false }: ThemeSwitchProps) {
  const mode = useThemeStore((state) => state.mode)
  const setMode = useThemeStore((state) => state.setMode)

  const handleChange = (value: string | number): void => {
    // Boundary validation: only the three known modes pass through to the store.
    const mode = parseStoredThemeMode(value)
    if (mode !== null) {
      setMode(mode)
    }
  }

  return (
    <Segmented
      value={mode}
      onChange={handleChange}
      options={THEME_OPTIONS.map(({ value, label, icon }) => ({
        value,
        label: (
          <span className="kb-theme-option">
            <span className="kb-theme-option-icon" aria-hidden="true">
              {icon}
            </span>
            {compact ? (
              <span className="kb-theme-option-sr">{label}</span>
            ) : (
              <span className="kb-theme-option-text">{label}</span>
            )}
          </span>
        ),
      }))}
      aria-label={MESSAGES.theme.label}
      className="kb-theme-switch"
    />
  )
}
